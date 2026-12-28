import Foundation
import CoreMotion
import CoreLocation
import QuartzCore
import UIKit
import UserNotifications
import shared

/// iOS counterpart of Android's SafetyManager: feeds CoreMotion + CoreLocation
/// into the shared CrashDetector, shows an "I'm OK" countdown notification,
/// and escalates to circle SOS + optional emergency-number call.
public final class SafetyManagerIOS: NSObject, @unchecked Sendable {
    public static let shared = SafetyManagerIOS()

    private lazy var detector: CrashDetector = CrashDetector(onSuspectedCrash: { [weak self] in
        self?.onSuspectedCrash()
    })
    private let motion = CMMotionManager()
    private let altimeter = CMAltimeter()
    private var countdownWork: DispatchWorkItem?
    private var backgroundTask: UIBackgroundTaskIdentifier = .invalid
    private var pendingReason: String?
    private var pendingSeverity: String?
    private var countdownActive = false
    private var started = false

    private let countdownNotificationId = "whereabouts_sos_countdown"

    private var prefs: AppPrefs { AppPrefs.companion.instance }

    public func start() {
        guard !started else { return }
        started = true
        startMotionUpdates()
        startBarometer()
    }

    private func nowMs() -> Int64 {
        Int64(CACurrentMediaTime() * 1000.0)
    }

    private func startMotionUpdates() {
        guard motion.isAccelerometerAvailable else { return }
        motion.accelerometerUpdateInterval = 1.0 / 50.0
        motion.startAccelerometerUpdates(to: .main) { [weak self] data, _ in
            guard let self, let a = data?.acceleration else { return }
            guard self.prefs.crashDetectionEnabled else {
                self.detector.disarm()
                return
            }
            self.detector.twoWheelerMode = self.prefs.crashDetectionTwoWheeler
            let magnitude = Float(sqrt(a.x * a.x + a.y * a.y + a.z * a.z) * 9.81)
            self.detector.onAccelerometerSample(magnitude: magnitude, timeMs: self.nowMs())
        }

        if motion.isGyroAvailable {
            motion.gyroUpdateInterval = 1.0 / 50.0
            motion.startGyroUpdates(to: .main) { [weak self] data, _ in
                guard let self, let r = data?.rotationRate else { return }
                guard self.prefs.crashDetectionEnabled else { return }
                let omega = Float(sqrt(r.x * r.x + r.y * r.y + r.z * r.z))
                self.detector.onGyroscopeSample(angularSpeedRadPerS: omega, timeMs: self.nowMs())
            }
        }
    }

    private func startBarometer() {
        guard CMAltimeter.isRelativeAltitudeAvailable() else { return }
        altimeter.startRelativeAltitudeUpdates(to: .main) { [weak self] data, _ in
            guard let self, let data else { return }
            guard self.prefs.crashDetectionEnabled else { return }
            let raw = data.pressure.doubleValue
            let pa = raw < 5000.0 ? raw * 1000.0 : raw
            self.detector.onPressureSample(pressurePa: Float(pa), timeMs: self.nowMs())
        }
    }

    /// Called from LocationManager for every CLLocation fix.
    public func onLocation(_ location: CLLocation) {
        guard prefs.crashDetectionEnabled else {
            detector.disarm()
            return
        }
        detector.twoWheelerMode = prefs.crashDetectionTwoWheeler
        let speed: Float = location.speed >= 0 ? Float(location.speed) : 0
        let accuracy: Float = location.horizontalAccuracy >= 0 ? Float(location.horizontalAccuracy) : 9999
        detector.onLocationSample(
            speedMps: speed,
            lat: location.coordinate.latitude,
            lng: location.coordinate.longitude,
            timeMs: nowMs(),
            accuracyMeters: accuracy
        )
    }

    private func onSuspectedCrash() {
        guard prefs.crashDetectionEnabled else {
            detector.resetAfterEscalation()
            return
        }
        let severity = detector.lastCrashSeverityLabel()
        startCountdown(reason: "crash", severity: severity, seconds: 45)
    }

    private func startCountdown(reason: String, severity: String?, seconds: Int) {
        guard !countdownActive else { return }
        countdownActive = true
        pendingReason = reason
        pendingSeverity = severity

        backgroundTask = UIApplication.shared.beginBackgroundTask(withName: "whereabouts-sos-countdown") { [weak self] in
            self?.endBackgroundTask()
        }

        let title = severity == "severe" ? "Possible severe crash detected" : "Possible crash detected"
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = "SOS will be sent to your circle in \(seconds)s unless you respond."
        content.categoryIdentifier = "SOS_COUNTDOWN"
        content.interruptionLevel = .timeSensitive
        content.sound = UNNotificationSound.default
        let request = UNNotificationRequest(identifier: countdownNotificationId, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)

        let work = DispatchWorkItem { [weak self] in
            self?.escalateNow()
        }
        countdownWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + .seconds(seconds), execute: work)
    }

    public func cancelCountdown() {
        countdownWork?.cancel()
        countdownWork = nil
        countdownActive = false
        pendingReason = nil
        pendingSeverity = nil
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [countdownNotificationId])
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [countdownNotificationId])
        endBackgroundTask()
        detector.resetAfterEscalation()
        Logr.i(tag: "safety", message: "Crash countdown cancelled by user")
    }

    public func escalateNow() {
        let reason = pendingReason ?? "crash"
        let severity = pendingSeverity
        countdownWork?.cancel()
        countdownWork = nil
        countdownActive = false
        pendingReason = nil
        pendingSeverity = nil
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [countdownNotificationId])
        endBackgroundTask()
        escalate(reason: reason, severity: severity)
        detector.resetAfterEscalation()
    }

    private func escalate(reason: String, severity: String?) {
        Logr.i(tag: "safety", message: "Escalating SOS (\(reason) severity=\(severity ?? "unknown"))")
        IOSSafety.shared.sendSos(reason: reason, severity: severity)
        if prefs.sosAutoDial {
            let number = prefs.sosEmergencyNumber.trimmingCharacters(in: .whitespacesAndNewlines)
            let digits = number.filter { $0.isNumber || $0 == "+" }
            if !digits.isEmpty, let url = URL(string: "tel://\(digits)") {
                DispatchQueue.main.async {
                    UIApplication.shared.open(url)
                }
            }
        }
    }

    private func endBackgroundTask() {
        if backgroundTask != .invalid {
            UIApplication.shared.endBackgroundTask(backgroundTask)
            backgroundTask = .invalid
        }
    }
}
