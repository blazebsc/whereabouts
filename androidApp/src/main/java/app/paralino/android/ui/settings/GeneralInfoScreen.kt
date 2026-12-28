package app.paralino.android.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.print.PrintManager
import android.provider.Settings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Scaffold
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import app.paralino.android.BuildConfig
import app.paralino.android.safety.CrashModelUpdater
import app.paralino.android.safety.ISafetyManager
import app.paralino.android.safety.SosReason
import app.paralino.android.ui.main.MainAppState
import app.paralino.android.ui.navigation.AppScreen
import app.paralino.android.utils.extensions.contactSupport
import app.paralino.core.app_update.AppUpdateStatus
import app.paralino.core.app_update.IAppUpdateManager
import app.paralino.core.db.AppPrefs
import app.paralino.core.models.base.ConfigData
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.resources.moko.*
import app.paralino.core.presentation.settings.SettingsActionItemType
import app.paralino.core.presentation.settings.general.GeneralInfoViewModel
import app.paralino.core.ui.components.DefaultToolbar
import app.paralino.core.ui.components.SettingsActionItem
import app.paralino.core.ui.components.ToolbarButtons
import app.paralino.core.ui.settings.GeneralInfoScreenCore
import dev.icerock.moko.resources.compose.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.koin.androidx.compose.koinViewModel
import org.koin.core.context.GlobalContext
import java.util.concurrent.TimeUnit

// Fork-specific: the self-hosted fork ships APKs from GitHub releases, not a
// store, so updates are a manual check against the repo's releases.
private const val RELEASES_LATEST_URL = "https://api.github.com/repos/blazebsc/whereabouts/releases/latest"
private const val RELEASES_PAGE_URL = "https://github.com/blazebsc/whereabouts/releases"
// stable asset name — every release carries an apk asset under this name
private const val LATEST_APK_URL = "https://github.com/blazebsc/whereabouts/releases/latest/download/Whereabouts-latest.apk"

/** Parses "v2.7.1" / "2.7.1" into comparable ints. Returns null when unparsable. */
internal fun parseVersion(raw: String): List<Int>? {
    val parts = raw.trim().removePrefix("v").split(".")
    if (parts.isEmpty() || parts.size > 4 || parts.any { it.toIntOrNull() == null }) return null
    return parts.map { it.toInt() }
}

/** -1 when remote is older, 0 when equal, 1 when remote is newer. Unparsable remote -> -1 (stay put). */
internal fun compareVersions(local: String, remote: String): Int {
    val l = parseVersion(local) ?: return -1
    val r = parseVersion(remote) ?: return -1
    for (i in 0 until maxOf(l.size, r.size)) {
        val a = l.getOrElse(i) { 0 }
        val b = r.getOrElse(i) { 0 }
        if (a != b) return if (b > a) 1 else -1
    }
    return 0
}

/** Fetches the latest release tag from the fork's GitHub repo. Runs on IO. */
private suspend fun fetchLatestVersion(): String? = withContext(Dispatchers.IO) {
    val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    try {
        client.newCall(
            Request.Builder()
                .url(RELEASES_LATEST_URL)
                .header("Accept", "application/vnd.github+json")
                .get()
                .build()
        ).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            JSONObject(response.body?.string().orEmpty()).optString("tag_name").takeIf { it.isNotBlank() }
        }
    } catch (e: Exception) {
        null
    }
}

@Composable
fun GeneralInfoScreen(
    appState: MainAppState,
    vm: GeneralInfoViewModel = koinViewModel()
) {
    Scaffold(
        modifier = Modifier.safeDrawingPadding().fillMaxSize().background(MaterialTheme.colors.background),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.settings_section_general_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } }
            )
        },
    ) {
        val context = LocalContext.current
        val uriHandler = LocalUriHandler.current
        val scope = rememberCoroutineScope()
        val appUpdateManager = remember { GlobalContext.get().get<IAppUpdateManager>() }
        val safetyManager = remember { GlobalContext.get().get<ISafetyManager>() }
        val countdown by safetyManager.countdownState.collectAsState()
        val appPrefs = remember { GlobalContext.get().get<AppPrefs>() }
        val updateStatus by appUpdateManager.updateState.collectAsState()
        var isCheckingUpdate by remember { mutableStateOf(false) }
        var pendingRecoveryKit by remember { mutableStateOf<String?>(null) }
        val saveRecoveryKitLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("text/plain")
        ) { uri ->
            val content = pendingRecoveryKit
            pendingRecoveryKit = null
            if (uri != null && content != null) {
                val saved = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(content.toByteArray(Charsets.UTF_8))
                    } ?: error("Could not open destination")
                }.isSuccess
                Toast.makeText(
                    context,
                    if (saved) "Recovery kit saved" else "Could not save recovery kit",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        GeneralInfoScreenCore(
            appState = appState,
            vm = vm,
            paddingValues = it,
            onLicencesClick = {
                appState.navController.navigate(AppScreen.Settings.Licences)
            },
            onShowOnboarding = {
                appState.navController.navigate(AppScreen.Settings.WelcomeOnboarding)
            },
            onContactSupport = {
                context.contactSupport()
            },
            onSmsNumbersSaved = {
                val activity = context as? Activity
                if (activity != null) {
                    activity.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
                    )
                }
            },
            onSaveRecoveryKitFile = { content ->
                pendingRecoveryKit = content
                saveRecoveryKitLauncher.launch("whereabouts-recovery-kit.txt")
            },
            onPrintRecoveryKit = { content ->
                printRecoveryKit(context, content)
            },
            extraItems = {
                // crash countdown banner: when active, SOS escalates unless cancelled
                val countdown by safetyManager.countdownState.collectAsState()
                countdown?.let { cd ->
                    SosCountdownBanner(
                        secondsLeft = cd.secondsLeft,
                        reason = cd.reason,
                        onImOk = { safetyManager.cancelCountdown() }
                    )
                }

                // hardcoded copy: fork-only rows, base-locale only by design
                val rowName = when (val status = updateStatus) {
                    is AppUpdateStatus.Downloading -> {
                        val pct = status.progress
                        if (pct != null) "Downloading… ${(pct * 100).toInt()}%"
                        else "Downloading… ${status.mb ?: ""}"
                    }
                    AppUpdateStatus.Installing -> "Installing…"
                    else -> "Check for updates"
                }
                SettingsActionItem(
                    name = rowName,
                    description = "Latest APK: github.com/blazebsc/whereabouts/releases",
                    icon = CoreAppIcons.DownloadArrow.asPainterResource(),
                    type = if (isCheckingUpdate || updateStatus !is AppUpdateStatus.Idle) {
                        SettingsActionItemType.Loading
                    } else {
                        SettingsActionItemType.Link
                    }
                ) {
                    if (isCheckingUpdate || updateStatus !is AppUpdateStatus.Idle) return@SettingsActionItem
                    isCheckingUpdate = true
                    scope.launch {
                        val remote = fetchLatestVersion()
                        isCheckingUpdate = false
                        when {
                            remote == null ->
                                Toast.makeText(context, "Couldn't reach GitHub. Check your connection.", Toast.LENGTH_SHORT).show()

                            compareVersions(BuildConfig.VERSION_NAME, remote) > 0 -> {
                                Toast.makeText(context, "Downloading update $remote…", Toast.LENGTH_SHORT).show()
                                // reuse the app's own self-update path: download with progress,
                                // then hand the apk to the system installer (PackageInstaller)
                                appUpdateManager.startUpdateProcess(
                                    ConfigData(defaultPremiumPlan = "free", androidAppUrl = LATEST_APK_URL)
                                )
                            }

                            else ->
                                Toast.makeText(context, "You're on the latest version (${BuildConfig.VERSION_NAME}).", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                countdown?.let { cd ->
                    SosCountdownBanner(secondsLeft = cd.secondsLeft, reason = cd.reason, onImOk = { safetyManager.cancelCountdown() })
                }
                SosRecordingRow(safetyManager, context, scope)
                CrashModelRow(context, scope)
                NetworkPrivacyRow(context)
                TimedShareRow(context)
            }
        )
    }
}

/** Red banner shown while a crash countdown is running. */
@Composable
private fun SosCountdownBanner(secondsLeft: Int, reason: SosReason, onImOk: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .background(Color(0xFFD14B28).copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            .padding(16.dp)
    ) {
        Text(
            text = if (reason == SosReason.CRASH) {
                "Possible crash detected — SOS in ${secondsLeft}s"
            } else {
                "SOS in ${secondsLeft}s"
            },
            color = Color(0xFFD14B28),
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.subtitle1
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (reason == SosReason.CRASH) {
                "You haven't responded after a possible crash. Your group members will be alerted."
            } else {
                "All your group members are being alerted."
            },
            style = MaterialTheme.typography.body2
        )
        Spacer(modifier = Modifier.height(10.dp))
        Button(onClick = onImOk) {
            Text("I'm OK")
        }
    }
}

/** SOS & emergency SMS numbers editor (comma-separated), stored locally. */
@Composable
private fun SosSmsSettingsRow(appPrefs: AppPrefs, context: android.content.Context, scope: kotlinx.coroutines.CoroutineScope) {
    var showEditor by remember { mutableStateOf(false) }
    var numbers by remember { mutableStateOf(appPrefs.sosSmsNumbers) }

    SettingsActionItem(
        name = "SOS & emergency SMS",
        description = if (appPrefs.sosSmsNumbers.isBlank()) {
            "No emergency contacts set"
        } else {
            "Texts: ${appPrefs.sosSmsNumbers}"
        },
        icon = CoreAppIcons.Warning.asPainterResource(),
        type = SettingsActionItemType.Link
    ) {
        showEditor = true
    }

    if (showEditor) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showEditor = false }) {
            Column(
                modifier = Modifier
                    .background(MaterialTheme.colors.surface, RoundedCornerShape(16.dp))
                    .padding(22.dp)
            ) {
                Text("Emergency SMS numbers", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.subtitle1)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Comma-separated phone numbers. On SOS or a confirmed crash, each number gets a text with your location.",
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = numbers,
                    onValueChange = { numbers = it },
                    placeholder = { Text("+15551234567, +15557654321") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                    TextButton(onClick = { showEditor = false }) { Text("Cancel") }
                    Spacer(modifier = Modifier.size(8.dp))
                    Button(onClick = {
                        appPrefs.sosSmsNumbers = numbers
                        showEditor = false
                        // ask for SEND_SMS so escalation can actually text
                        val activity = context as? Activity
                        if (activity != null && numbers.isNotBlank()) {
                            activity.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
                            )
                        }
                    }) { Text("Save") }
                }
            }
        }
    }
}

/** Safety data recording toggle + share for model retraining. */
@Composable
private fun SosRecordingRow(safetyManager: ISafetyManager, context: android.content.Context, scope: kotlinx.coroutines.CoroutineScope) {
    var isRecording by remember { mutableStateOf(safetyManager.isRecording) }

    SettingsActionItem(
        name = if (isRecording) "Stop & share sensor recording" else "Record safety data",
        description = if (isRecording) "Recording sensor data for training — tap to stop and share"
        else "Record accelerometer/gyro data while driving to improve the model",
        icon = CoreAppIcons.Sync.asPainterResource(),
        type = if (isRecording) SettingsActionItemType.Loading else SettingsActionItemType.Link
    ) {
        if (isRecording) {
            safetyManager.stopRecording()
            isRecording = false
            // share the CSV
            val file = safetyManager.recordingFilePath?.let { java.io.File(it) }
            if (file != null && file.exists() && file.length() > 0) {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file
                )
                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(android.content.Intent.createChooser(intent, "Share safety data"))
            }
        } else {
            safetyManager.startRecording()
            isRecording = true
            Toast.makeText(context, "Recording started — drive normally, tap to stop", Toast.LENGTH_SHORT).show()
        }
    }
}

/** Crash-model update row: pull from the default HF repo or a custom URL,
 *  or reset to the bundled model. Swap takes effect on next app start. */
@Composable
private fun CrashModelRow(context: android.content.Context, scope: kotlinx.coroutines.CoroutineScope) {
    var showDialog by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf(CrashModelUpdater.DEFAULT_MODEL_URL) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var isCustom by remember { mutableStateOf(CrashModelUpdater.hasCustomModel(context)) }

    SettingsActionItem(
        name = "Crash model",
        description = if (isCustom) "Custom model installed (tap to manage)"
        else "Bundled model (tap to check for updates or use a custom one)",
        icon = CoreAppIcons.Sync.asPainterResource(),
        type = SettingsActionItemType.Link
    ) {
        showDialog = true
    }

    if (showDialog) {
        androidx.compose.material.AlertDialog(
            onDismissRequest = { if (!busy) showDialog = false },
            title = { Text("Crash model") },
            text = {
                Column {
                    Text(
                        if (isCustom) "A custom model is installed. It takes effect on app start."
                        else "Using the bundled model. Download an update or paste any compatible model URL.",
                        style = MaterialTheme.typography.body2
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("Model URL") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    message?.let {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(it, color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy && url.isNotBlank(),
                    onClick = {
                        busy = true
                        message = null
                        scope.launch {
                            val error = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                CrashModelUpdater.downloadAndInstall(context, url.trim())
                            }
                            busy = false
                            if (error == null) {
                                isCustom = true
                                message = "Installed. Takes effect on next app start."
                            } else {
                                message = error
                            }
                        }
                    }
                ) {
                    Text(if (busy) "Downloading..." else "Download & use")
                }
            },
            dismissButton = {
                if (isCustom) {
                    TextButton(enabled = !busy, onClick = {
                        CrashModelUpdater.resetToBundled(context)
                        isCustom = false
                        message = "Reset to bundled. Takes effect on next app start."
                    }) { Text("Reset to bundled") }
                } else {
                    TextButton(enabled = !busy, onClick = { showDialog = false }) { Text("Close") }
                }
            }
        )
    }
}

/**
 * fork: network privacy — route all app traffic through a SOCKS5 proxy.
 * Intended for Orbot (Tor for Android): start Orbot, switch this on, restart
 * the app. Self-hosters running their backend as an .onion service get IP
 * privacy on both ends. Custom lets any SOCKS5 host/port be used.
 */
@Composable
private fun NetworkPrivacyRow(context: android.content.Context) {
    var showDialog by remember { mutableStateOf(false) }
    var customHost by remember { mutableStateOf("127.0.0.1") }
    var customPort by remember { mutableStateOf("") }
    val appPrefs = AppPrefs.instance

    SettingsActionItem(
        name = "Network privacy",
        icon = CoreAppIcons.PrivacyTip.asPainterResource(),
        tag = when (appPrefs.proxyMode) {
            "orbot" -> "Via Orbot (Tor)"
            "custom" -> "Via ${appPrefs.proxyHost}:${appPrefs.proxyPort}"
            else -> "Direct connection"
        },
        type = SettingsActionItemType.Link
    ) {
        customHost = if (appPrefs.proxyHost.isBlank()) "127.0.0.1" else appPrefs.proxyHost
        customPort = appPrefs.proxyPort.toString()
        showDialog = true
    }

    if (showDialog) {
        androidx.compose.material.AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Network privacy") },
            text = {
                Column {
                    Text(
                        "Route all app traffic through a SOCKS5 proxy. " +
                            "With Orbot (Tor) running, your server never sees your IP — " +
                            "and with an .onion server address, neither network sees the other.",
                        style = MaterialTheme.typography.body2
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    listOf(
                        "Direct connection" to "direct",
                        "Via Orbot (Tor) — 127.0.0.1:9050" to "orbot"
                    ).forEach { (label, mode) ->
                        Text(
                            text = label,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    appPrefs.proxyMode = mode
                                    showDialog = false
                                    android.widget.Toast.makeText(
                                        context,
                                        "Applied. Restart the app for it to take effect.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                .padding(vertical = 10.dp),
                            style = MaterialTheme.typography.body1,
                            color = if (appPrefs.proxyMode == mode) MaterialTheme.colors.primary
                            else MaterialTheme.colors.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customHost,
                        onValueChange = { customHost = it },
                        label = { Text("Custom SOCKS5 host") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customPort,
                        onValueChange = { customPort = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Port") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        enabled = customHost.isNotBlank() && customPort.toIntOrNull() in 1..65535,
                        onClick = {
                            appPrefs.proxyMode = "custom"
                            appPrefs.proxyHost = customHost.trim()
                            appPrefs.proxyPort = customPort.toInt()
                            showDialog = false
                            android.widget.Toast.makeText(
                                context,
                                "Applied. Restart the app for it to take effect.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    ) { Text("Use custom proxy") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("Close") }
            }
        )
    }
}


/**
 * fork: timed shares — publish an encrypted live-location trail under an
 * expiring capability link. The recipient opens the link in a browser; the
 * decryption key rides in the URL fragment and never reaches the server.
 */
@Composable
private fun TimedShareRow(context: android.content.Context) {
    val manager: app.paralino.android.sharing.TimedShareManager = org.koin.java.KoinJavaComponent.get(
        app.paralino.android.sharing.TimedShareManager::class.java
    )
    val active by manager.state.collectAsState()
    var showDialog by remember { mutableStateOf(false) }
    var minutes by remember { mutableStateOf(60) }
    val scope = rememberCoroutineScope()

    SettingsActionItem(
        name = "Share location temporarily",
        icon = CoreAppIcons.ShareLocation.asPainterResource(),
        tag = active?.let { "Active until ${it.untilFormatted()} — tap to stop" }
            ?: "Expiring link, no app needed on their side",
        type = if (active != null) SettingsActionItemType.Loading else SettingsActionItemType.Link,
        onClick = {
            if (active != null) {
                manager.stop()
            } else {
                showDialog = true
            }
        }
    )

    if (showDialog) {
        androidx.compose.material.AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Share location temporarily") },
            text = {
                Column {
                    Text(
                        "Creates an expiring link showing your live location. " +
                            "The recipient just opens it in a browser. The link " +
                            "contains the decryption key — the server can't read it.",
                        style = MaterialTheme.typography.body2
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    listOf("15 minutes" to 15, "1 hour" to 60, "4 hours" to 240, "8 hours" to 480).forEach { (label, mins) ->
                        Text(
                            text = label,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    minutes = mins
                                    manager.start(mins)
                                    showDialog = false
                                }
                                .padding(vertical = 10.dp),
                            style = MaterialTheme.typography.body1
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("Cancel") }
            }
        )
    }

    active?.let { share ->
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = share.link,
            style = MaterialTheme.typography.caption,
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    clipboard.setPrimaryClip(
                        android.content.ClipData.newPlainText("Whereabouts share link", share.link)
                    )
                    Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                }
                .padding(horizontal = 20.dp),
            color = MaterialTheme.colors.primary
        )
    }
}

private fun printRecoveryKit(context: Context, content: String) {
    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
    val escaped = content
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
    val html = "<html><body style=\"font-family:monospace;white-space:pre-wrap;word-break:break-all;font-size:10pt\">" +
        escaped + "</body></html>"
    val webView = WebView(context)
    webView.webViewClient = object : WebViewClient() {
        override fun onPageFinished(view: WebView?, url: String?) {
            val adapter = view?.createPrintDocumentAdapter("Whereabouts recovery kit") ?: return
            printManager.print("Whereabouts recovery kit", adapter, null)
        }
    }
    webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
}
