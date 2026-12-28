package app.paralino.core.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.paralino.core.db.AppPrefs
import app.paralino.core.domain.speedlimit.SpeedLimitPackDownloader
import app.paralino.core.domain.speedlimit.SpeedLimitStore
import app.paralino.core.presentation.settings.SettingsActionItemType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.SettingsActionItem
import kotlinx.coroutines.launch

/**
 * Fork safety rows shown in General Info on every platform: crash detection
 * opt-in/mode/limitations, emergency contacts + optional auto-dial, and
 * offline OSM speed-limit packs.
 */
@Composable
fun ForkSafetySettingsSection(
    onSmsNumbersSaved: () -> Unit = {},
    onSaveRecoveryKitFile: ((String) -> Unit)? = null,
    onPrintRecoveryKit: ((String) -> Unit)? = null,
) {
    val prefs = remember { runCatching { AppPrefs.instance }.getOrNull() } ?: return

    var crashEnabled by remember { mutableStateOf(prefs.crashDetectionEnabled) }
    var twoWheeler by remember { mutableStateOf(prefs.crashDetectionTwoWheeler) }
    var showLimits by remember { mutableStateOf(false) }

    var showEmergency by remember { mutableStateOf(false) }
    var contacts by remember { mutableStateOf(prefs.sosSmsNumbers) }
    var autoDial by remember { mutableStateOf(prefs.sosAutoDial) }
    var emergencyNumber by remember { mutableStateOf(prefs.sosEmergencyNumber) }

    var showSpeed by remember { mutableStateOf(false) }
    var speedEnabled by remember { mutableStateOf(prefs.speedLimitEnabled) }
    var packUrl by remember { mutableStateOf(SpeedLimitStore.defaultPackUrl()) }
    var downloading by remember { mutableStateOf(false) }
    SpeedLimitStore.ensureLoaded(prefs)
    var speedStatus by remember {
        mutableStateOf(
            if (SpeedLimitStore.isLoaded) "Loaded: ${SpeedLimitStore.cellCount} road cells"
            else "No speed-limit pack loaded"
        )
    }
    val scope = rememberCoroutineScope()

    SettingsActionItem(
        name = "Crash detection",
        description = if (crashEnabled) "On — countdown before SOS after a suspected crash" else "Off",
        icon = CoreAppIcons.Warning.asPainterResource(),
        type = SettingsActionItemType.Link
    ) {
        crashEnabled = !crashEnabled
        prefs.crashDetectionEnabled = crashEnabled
    }

    SettingsActionItem(
        name = "Two-wheeler mode",
        description = if (twoWheeler) "On — lower thresholds for cycling / motorcycle" else "Off — car / truck crash thresholds",
        icon = CoreAppIcons.Sync.asPainterResource(),
        type = SettingsActionItemType.Link
    ) {
        twoWheeler = !twoWheeler
        prefs.crashDetectionTwoWheeler = twoWheeler
    }

    SettingsActionItem(
        name = "Crash detection limitations",
        description = "How the detector works, what it ignores, and what it can't do",
        icon = CoreAppIcons.PrivacyTip.asPainterResource(),
        type = SettingsActionItemType.Link
    ) {
        showLimits = true
    }

    SettingsActionItem(
        name = "Emergency contacts & auto-dial",
        description = buildString {
            val c = prefs.sosSmsNumbers
            append(if (c.isBlank()) "No emergency contacts set" else "Texts: $c")
            if (prefs.sosAutoDial && prefs.sosEmergencyNumber.isNotBlank()) {
                append(" · auto-dial ${prefs.sosEmergencyNumber}")
            }
        },
        icon = CoreAppIcons.ShareLocation.asPainterResource(),
        type = SettingsActionItemType.Link
    ) {
        contacts = prefs.sosSmsNumbers
        autoDial = prefs.sosAutoDial
        emergencyNumber = prefs.sosEmergencyNumber
        showEmergency = true
    }

    SettingsActionItem(
        name = "Speed limits",
        description = buildString {
            append(if (prefs.speedLimitEnabled) "On" else "Off")
            append(" · ")
            append(
                if (SpeedLimitStore.isLoaded) "pack loaded (${SpeedLimitStore.cellCount} cells)"
                else "no pack loaded"
            )
        },
        icon = CoreAppIcons.LocationOn.asPainterResource(),
        type = SettingsActionItemType.Link
    ) {
        speedEnabled = prefs.speedLimitEnabled
        packUrl = SpeedLimitStore.defaultPackUrl()
        showSpeed = true
    }

    RecoveryKitSettingsSection(
        onSaveFile = onSaveRecoveryKitFile,
        onPrint = onPrintRecoveryKit,
    )

    if (showLimits) {
        SafetyDialog(title = "Crash detection limitations", onDismiss = { showLimits = false }) {
            LimitsText("Arms only after sustained driving speed (lower in two-wheeler mode).")
            LimitsText("Needs a strong impact, a clear velocity drop, and post-impact stillness. If GPS dies at impact, accelerometer stillness can confirm.")
            LimitsText("Poor GPS accuracy and noisy pre-impact sensor signals reject candidates. Roller coasters, hard braking, and impacts where the vehicle keeps moving are rejected.")
            LimitsText("Crash detection is a best-effort aid, not a guarantee. It cannot call emergency services for you. Keep the phone charged and mounted; call local emergency services yourself if you can.")
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { showLimits = false }) { Text("Close") }
            }
        }
    }

    if (showEmergency) {
        SafetyDialog(title = "Emergency SOS settings", onDismiss = { showEmergency = false }) {
            Text("Emergency contacts", style = MaterialTheme.typography.subtitle2)
            Text(
                "Comma-separated phone numbers. On Android, SOS or a confirmed crash texts each number your location. On iOS, SOS alerts go to your circle and auto-dial opens the call prompt.",
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = contacts,
                onValueChange = { contacts = it },
                placeholder = { Text("+15551234567, +15557654321") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-dial emergency number after crash SOS countdown", modifier = Modifier.weight(1f))
                Switch(checked = autoDial, onCheckedChange = { autoDial = it })
            }
            if (autoDial) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = emergencyNumber,
                    onValueChange = { emergencyNumber = it },
                    label = { Text("Emergency number (e.g. 112 / 911)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Android needs CALL_PHONE permission to dial directly; otherwise the dialer opens prefilled. iOS opens the call prompt.",
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f)
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { showEmergency = false }) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    val changed = contacts != prefs.sosSmsNumbers
                    prefs.sosSmsNumbers = contacts
                    prefs.sosAutoDial = autoDial
                    prefs.sosEmergencyNumber = emergencyNumber
                    showEmergency = false
                    if (changed && contacts.isNotBlank()) onSmsNumbersSaved()
                }) { Text("Save") }
            }
        }
    }

    if (showSpeed) {
        SafetyDialog(title = "Speed limits", onDismiss = { if (!downloading) showSpeed = false }) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Speed-limit badge & over-limit warning", modifier = Modifier.weight(1f))
                Switch(checked = speedEnabled, onCheckedChange = {
                    speedEnabled = it
                    prefs.speedLimitEnabled = it
                })
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Downloads a regional pack generated from OpenStreetMap maxspeed data (ODbL). Lookups run fully on-device — no coordinates leave the phone.",
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = packUrl,
                onValueChange = { packUrl = it },
                label = { Text("Speed-limit pack URL") },
                singleLine = true,
                enabled = !downloading,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(speedStatus, style = MaterialTheme.typography.caption)
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = !downloading, onClick = { showSpeed = false }) { Text("Close") }
                Button(
                    enabled = !downloading && packUrl.isNotBlank(),
                    onClick = {
                        downloading = true
                        speedStatus = "Downloading…"
                        scope.launch {
                            val result = SpeedLimitPackDownloader.downloadAndLoad(packUrl.trim())
                            downloading = false
                            if (result.isSuccess) {
                                prefs.speedLimitPackUrl = packUrl.trim()
                                speedStatus = "Loaded: ${result.getOrNull()} road cells"
                            } else {
                                speedStatus = "Download failed: ${result.exceptionOrNull()?.message ?: "unknown error"}"
                            }
                        }
                    }
                ) { Text(if (downloading) "Downloading…" else "Download / update pack") }
            }
        }
    }
}

@Composable
private fun LimitsText(text: String) {
    Text(
        text = "• $text",
        style = MaterialTheme.typography.body2,
        modifier = Modifier.padding(vertical = 3.dp)
    )
}

@Composable
private fun SafetyDialog(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .background(MaterialTheme.colors.surface, RoundedCornerShape(16.dp))
                .padding(22.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(title, style = MaterialTheme.typography.h6)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}
