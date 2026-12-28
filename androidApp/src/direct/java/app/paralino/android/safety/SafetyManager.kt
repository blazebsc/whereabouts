package app.paralino.android.safety

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.paralino.android.R
import app.paralino.android.safety.SosCountdownActivity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.telephony.SmsManager
import app.paralino.android.tracking.LocationInitHandler
import app.paralino.core.db.AppPrefs
import app.paralino.core.domain.safety.CrashDetector
import app.paralino.core.domain.safety.SosRequestPayload
import app.paralino.core.logg
import app.paralino.core.provider.ICoroutineScopeProvider
import app.paralino.core.repo.api.IFunctionsApi
import app.paralino.core.repo.api.ServerFunction
import app.paralino.core.repo.api.runAndWait
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Safety monitoring for the direct (de-Googled) flavor.
 *
 * Feeds the [CrashDetector] with accelerometer + GPS samples from the app's
 * own location pipeline, runs the "are you OK?" countdown on a suspected
 * crash, and escalates to SOS (in-app alerts to every group member + optional
 * SMS to user-configured numbers) when the countdown expires or the panic
 * button is pressed.
 */
class SafetyManager(
    private val context: Context,
    private val locationInitHandler: LocationInitHandler,
    private val functionsApi: IFunctionsApi,
    private val appPrefs: AppPrefs,
    private val scope: ICoroutineScopeProvider,
) : ISafetyManager, SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private var escalationReason: SosReason? = null
    private var escalationSeverity: String? = null
    @Volatile private var crashEnabled: Boolean = appPrefs.crashDetectionEnabled

    private val _countdownState = MutableStateFlow<SosCountdown?>(null)
    override val countdownState: StateFlow<SosCountdown?> = _countdownState

    private var countdownJob: Job? = null

    private val detector = CrashDetector { onSuspectedCrash() }
    private val classifier = run {
        // prefer a downloaded model update over the bundled asset — but only
        // if its size matches the bundled spec (a wrong-size file would
        // otherwise throw at score time, mid-incident)
        val updated = java.io.File(context.filesDir, "crash_model_update.bin")
        if (updated.exists() && updated.length() == CrashModelUpdater.expectedBytes(context).toLong()) {
            try {
                CrashModelClassifier.fromFile(context, updated.absolutePath)
            } catch (e: Exception) {
                logg.w("safety", "Downloaded model failed to load, using bundled: ${e.message}")
                CrashModelClassifier(context)
            }
        } else {
            if (updated.exists()) {
                logg.w("safety", "Downloaded model size mismatch — ignoring, using bundled")
            }
            CrashModelClassifier(context)
        }
    }

    // ring buffer: last 8 s of (x, y, z) at ~50 Hz = 400 samples.
    // Throttled to ~50 Hz regardless of the sensor's delivery rate so an
    // 100 Hz accelerometer does not shrink the 8 s window to 4 s.
    private val windowBuffer = Array(400) { FloatArray(3) }
    private var bufferPos = 0
    private var bufferFilled = 0
    private var lastWindowSampleNs = 0L

    private var lastLat = Double.NaN
    private var lastLng = Double.NaN
    private var lastSpeed = 0f

    init {
        registerCountdownChannel()
        // accelerometer for impact detection + gyroscope/barometer for the
        // anti-coaster discriminators (sustained rotation, altitude swings)
        for (type in intArrayOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_PRESSURE)) {
            sensorManager.getDefaultSensor(type)?.let {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        }

        // GPS speed + position from the app's own tracking pipeline
        scope.defaultIOScope.launch {
            locationInitHandler.currentLocation.collect { payload ->
                val loc = (payload as? app.paralino.core.models.Payload.Success)?.data ?: return@collect
                val speed = loc.speed ?: 0f
                lastLat = loc.lat
                lastLng = loc.lng
                lastSpeed = speed
                crashEnabled = appPrefs.crashDetectionEnabled
                if (!crashEnabled) {
                    detector.disarm()
                    return@collect
                }
                detector.twoWheelerMode = appPrefs.crashDetectionTwoWheeler
                detector.onSpeedSample(speed)
                // crash detector timestamps must share the sensor event time
                // base (CLOCK_BOOTTIME / elapsedRealtime) — epoch millis here
                // made every post-impact location sample look days old
                detector.onLocationSample(speed, loc.lat, loc.lng, SystemClock.elapsedRealtime(), loc.rawHorizontalAccuracy)
            }
        }
    }

    // ---- CrashDetector callbacks ----

    override fun onSensorChanged(event: SensorEvent) {
        val ts = System.currentTimeMillis()
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]; val y = event.values[1]; val z = event.values[2]
                val magnitude = sqrt(x * x + y * y + z * z)
                val eventNs = event.timestamp
                if (lastWindowSampleNs == 0L || eventNs - lastWindowSampleNs >= WINDOW_SAMPLE_INTERVAL_NS) {
                    lastWindowSampleNs = eventNs
                    windowBuffer[bufferPos][0] = x
                    windowBuffer[bufferPos][1] = y
                    windowBuffer[bufferPos][2] = z
                    bufferPos = (bufferPos + 1) % windowBuffer.size
                    if (bufferFilled < windowBuffer.size) bufferFilled++
                }
                if (crashEnabled) detector.onAccelerometerSample(magnitude, eventNs / 1_000_000)
                recordingWriter?.let { w ->
                    w.write("$ts,$x,$y,$z,$lastGyroX,$lastGyroY,$lastGyroZ,$lastPressure,$lastSpeed,$lastLat,$lastLng")
                    w.newLine()
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                lastGyroX = event.values[0]; lastGyroY = event.values[1]; lastGyroZ = event.values[2]
                val omega = sqrt(lastGyroX * lastGyroX + lastGyroY * lastGyroY + lastGyroZ * lastGyroZ)
                if (crashEnabled) detector.onGyroscopeSample(omega, event.timestamp / 1_000_000)
            }
            Sensor.TYPE_PRESSURE -> {
                lastPressure = event.values.firstOrNull() ?: return
                if (crashEnabled) detector.onPressureSample(lastPressure, event.timestamp / 1_000_000)
            }
        }
    }

    private var lastGyroX = 0f
    private var lastGyroY = 0f
    private var lastGyroZ = 0f
    private var lastPressure = 0f

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun onSuspectedCrash() {
        if (!appPrefs.crashDetectionEnabled) {
            detector.resetAfterEscalation()
            return
        }
        if (_countdownState.value != null) return
        val severity = detector.lastCrashSeverityLabel()
        escalationSeverity = severity

        // model confirmation: score the 8 s sensor window. If the ring is not
        // full yet, pad the leading slots by repeating the oldest real sample
        // instead of zeros (zero acceleration reads as free-fall to the model).
        val window = Array(400) { FloatArray(3) }
        if (bufferFilled > 0) {
            val oldestIdx = (bufferPos - bufferFilled + windowBuffer.size) % windowBuffer.size
            val pad = 400 - bufferFilled
            for (i in 0 until 400) {
                val src = if (i < pad) oldestIdx else {
                    (bufferPos - bufferFilled + (i - pad) + windowBuffer.size) % windowBuffer.size
                }
                window[i] = windowBuffer[src]
            }
        }
        if (bufferFilled >= 200) { // only trust the model with a full window
            val score = classifier.score(window)
            logg.i("safety", "Crash model score: %.3f".format(score))
            if (score < 0.3) {
                // model is confident this isn't a crash — extended countdown
                logg.i("safety", "Model says not a crash, extended countdown")
                startCountdown(SosReason.CRASH, seconds = 90, severity = severity)
                return
            }
        }

        logg.i("safety", "Suspected crash — starting countdown")
        startCountdown(SosReason.CRASH, severity = severity)
    }

    private fun registerCountdownChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(COUNTDOWN_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            COUNTDOWN_CHANNEL_ID,
            "Crash countdown",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setBypassDnd(true)
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    // ---- sensor data recording for model training ----

    private var recordingWriter: java.io.BufferedWriter? = null
    private var recordingFile: java.io.File? = null

    override fun startRecording() {
        if (recordingWriter != null) return
        val dir = context.getExternalFilesDir("safety_data") ?: return
        recordingFile = java.io.File(dir, "safety_${System.currentTimeMillis()}.csv")
        recordingWriter = recordingFile!!.bufferedWriter()
        recordingWriter!!.write("timestamp_ms,accel_x,accel_y,accel_z,gyro_x,gyro_y,gyro_z,pressure_pa,speed_mps,lat,lng")
        recordingWriter!!.newLine()
        showRecordingNotification()
        logg.i("safety", "Recording started: ${recordingFile!!.name}")
    }

    private fun showRecordingNotification() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val notification = NotificationCompat.Builder(context, COUNTDOWN_CHANNEL_ID)
            .setContentTitle("Recording safety data")
            .setContentText("Sensor data is being logged for training")
            .setSmallIcon(R.drawable.ic_notification_icon)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        androidx.core.app.NotificationManagerCompat.from(context).notify(RECORDING_NOTIFICATION_ID, notification)
    }

    private fun dismissRecordingNotification() {
        androidx.core.app.NotificationManagerCompat.from(context).cancel(RECORDING_NOTIFICATION_ID)
    }

    override fun stopRecording() {
        dismissRecordingNotification()
        recordingWriter?.flush()
        recordingWriter?.close()
        recordingWriter = null
        logg.i("safety", "Recording stopped")
    }

    override val isRecording: Boolean get() = recordingWriter != null

    override val recordingFilePath: String? get() = recordingFile?.absolutePath

    // ---- countdown ----

    private fun startCountdown(reason: SosReason, seconds: Int = CRASH_COUNTDOWN_SECONDS, severity: String? = null) {
        countdownJob?.cancel()
        escalationReason = reason
        escalationSeverity = severity
        showCountdownNotification(reason)
        countdownJob = scope.defaultIOScope.launch {
            for (left in seconds downTo 1) {
                _countdownState.value = SosCountdown(secondsLeft = left, reason = reason, severity = severity)
                delay(1_000)
            }
            escalate()
        }
    }

    /**
     * Alarm notification whose full-screen intent launches the countdown
     * activity — visible over any app and on the lock screen. Without this
     * the countdown would run invisibly and escalate with no way to cancel.
     */
    private fun showCountdownNotification(reason: SosReason) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            logg.w("safety", "No notification permission — countdown runs without visible surface")
            return
        }

        val intent = Intent(context, SosCountdownActivity::class.java)
        val fullScreenIntent = PendingIntent.getActivity(
            context, 1, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (reason) {
            SosReason.CRASH -> if (escalationSeverity == "severe") "Possible severe crash detected" else "Possible crash detected"
            SosReason.MANUAL -> "SOS countdown"
        }
        val notification = NotificationCompat.Builder(context, COUNTDOWN_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText("SOS will be sent unless you respond")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setSmallIcon(R.drawable.ic_notification_icon)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(fullScreenIntent, true)
            .build()

        androidx.core.app.NotificationManagerCompat.from(context).notify(COUNTDOWN_NOTIFICATION_ID, notification)
    }

    private fun dismissCountdownNotification() {
        androidx.core.app.NotificationManagerCompat.from(context).cancel(COUNTDOWN_NOTIFICATION_ID)
    }

    override fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        dismissCountdownNotification()
        _countdownState.value = null
        escalationReason = null
        escalationSeverity = null
        detector.resetAfterEscalation()
        logg.i("safety", "Crash countdown cancelled by user")
    }

    // ---- escalation ----

    override fun triggerSos() {
        if (_countdownState.value != null) return // crash countdown already escalating
        escalationReason = SosReason.MANUAL
        escalationSeverity = null
        scope.defaultIOScope.launch { escalate() }
    }

    private suspend fun escalate() {
        val reason = escalationReason ?: SosReason.MANUAL
        val severity = escalationSeverity ?: detector.lastCrashSeverityLabel()
        dismissCountdownNotification()
        _countdownState.value = SosCountdown(secondsLeft = 0, reason = reason, severity = severity)

        logg.i("safety", "Escalating SOS ($reason severity=$severity)")

        // 1. in-app alerts to every group member
        try {
            functionsApi.runAndWait(
                function = ServerFunction.SOS,
                data = SosRequestPayload(
                    reason = if (reason == SosReason.CRASH) "crash" else "manual",
                    severity = severity,
                ),
            )
        } catch (e: Exception) {
            logg.w("safety", "SOS call failed: ${e.message}")
        }

        // 2. SMS to the user's configured emergency contacts
        sendEmergencySms(reason, severity)

        // 3. optional auto-dial of the user's emergency number
        maybeDialEmergencyNumber()

        _countdownState.value = null
        escalationReason = null
        escalationSeverity = null
        detector.resetAfterEscalation()
    }

    private fun sendEmergencySms(reason: SosReason, severity: String? = null) {
        val numbers = appPrefs.sosSmsNumbers.split(",", ";").map { it.trim() }.filter { it.isNotBlank() }
        if (numbers.isEmpty()) return

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            logg.w("safety", "SEND_SMS not granted — skipping emergency SMS")
            return
        }

        val label = when (reason) {
            SosReason.CRASH -> if (severity == "severe") "possible severe car crash detected" else "possible car crash detected"
            SosReason.MANUAL -> "SOS triggered"
        }
        val locationLink = if (lastLat.isNaN()) "" else {
            " Location: https://www.openstreetmap.org/?mlat=$lastLat&mlon=$lastLng#map=16/$lastLat/$lastLng"
        }
        val text = "Whereabouts SOS: $label.$locationLink"

        val smsManager = context.getSystemService(SmsManager::class.java)
        for (number in numbers) {
            try {
                val parts = smsManager.divideMessage(text)
                if (parts.size == 1) {
                    smsManager.sendTextMessage(number, null, text, null, null)
                } else {
                    smsManager.sendMultipartTextMessage(number, null, parts, null, null)
                }
                logg.i("safety", "Emergency SMS sent to $number")
            } catch (e: Exception) {
                logg.w("safety", "Emergency SMS to $number failed: ${e.message}")
            }
        }
    }

    private fun maybeDialEmergencyNumber() {
        if (!appPrefs.sosAutoDial) return
        val number = appPrefs.sosEmergencyNumber.trim()
        if (number.isBlank()) return
        val uri = Uri.fromParts("tel", number, null)
        try {
            context.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            logg.i("safety", "Emergency number dialed")
        } catch (e: SecurityException) {
            logg.w("safety", "CALL_PHONE not granted — opening dialer instead")
            try {
                context.startActivity(Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) {
                logg.w("safety", "Could not open dialer: ${e2.message}")
            }
        } catch (e: Exception) {
            logg.w("safety", "Could not dial emergency number: ${e.message}")
        }
    }

    companion object {
        const val CRASH_COUNTDOWN_SECONDS = 45
        const val COUNTDOWN_CHANNEL_ID = "sos_countdown_channel"
        const val COUNTDOWN_NOTIFICATION_ID = 4242
        const val RECORDING_NOTIFICATION_ID = 4243
        // 18 ms threshold keeps ~50 Hz from jittery 20 ms samples and halves
        // 100 Hz sensor streams to ~50 Hz.
        private const val WINDOW_SAMPLE_INTERVAL_NS = 18_000_000L
    }
}
