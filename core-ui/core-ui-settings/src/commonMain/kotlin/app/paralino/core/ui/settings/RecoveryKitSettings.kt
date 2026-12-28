package app.paralino.core.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.paralino.core.domain.recovery.RecoveryKitAccountMismatchException
import app.paralino.core.domain.recovery.RecoveryKitCodec
import app.paralino.core.domain.recovery.RecoveryKitException
import app.paralino.core.domain.recovery.RecoveryKitFormatException
import app.paralino.core.domain.recovery.RecoveryKitPassphraseException
import app.paralino.core.domain.recovery.RecoveryKitUseCase
import app.paralino.core.domain.user.ChangeCredentialsStep
import app.paralino.core.presentation.settings.SettingsActionItemType
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.components.SettingsActionItem
import app.paralino.core.utils.exceptions.UnauthorizedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatformTools
import qrcode.raw.ErrorCorrectionLevel
import qrcode.raw.QRCodeProcessor

@Composable
fun RecoveryKitSettingsSection(
    onSaveFile: ((String) -> Unit)? = null,
    onPrint: ((String) -> Unit)? = null,
) {
    val useCase = remember {
        runCatching {
            KoinPlatformTools.defaultContext().get().get<RecoveryKitUseCase>()
        }.getOrNull()
    }
    var showDialog by remember { mutableStateOf(false) }

    SettingsActionItem(
        name = "Master key recovery kit",
        description = "Offline encrypted backup of your master key — save, print or show as QR",
        icon = CoreAppIcons.Key.asPainterResource(),
        type = SettingsActionItemType.Link,
    ) {
        showDialog = true
    }

    if (showDialog) {
        RecoveryKitDialog(
            useCase = useCase,
            onDismiss = { showDialog = false },
            onSaveFile = onSaveFile,
            onPrint = onPrint,
        )
    }
}

@Composable
private fun RecoveryKitDialog(
    useCase: RecoveryKitUseCase?,
    onDismiss: () -> Unit,
    onSaveFile: ((String) -> Unit)?,
    onPrint: ((String) -> Unit)?,
) {
    var restoreMode by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    var passphraseConfirm by remember { mutableStateOf("") }
    var restoreKitText by remember { mutableStateOf("") }
    var restorePassphrase by remember { mutableStateOf("") }
    var currentPassword by remember { mutableStateOf("") }
    var generatedKit by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var restoreDone by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            modifier = Modifier
                .background(MaterialTheme.colors.surface, RoundedCornerShape(16.dp))
                .padding(22.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text("Master key recovery kit", style = MaterialTheme.typography.h6)
            Spacer(Modifier.height(8.dp))
            Text(
                "Your keys never leave this device in plaintext. The kit is encrypted with a separate recovery passphrase — keep it offline, away from your phone.",
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.75f),
            )
            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        restoreMode = false
                        error = null
                        status = null
                    },
                ) { Text(if (!restoreMode) "● Create kit" else "Create kit") }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        restoreMode = true
                        error = null
                        status = null
                    },
                ) { Text(if (restoreMode) "● Restore kit" else "Restore kit") }
            }
            Spacer(Modifier.height(8.dp))

            if (useCase == null) {
                Text("Recovery kit is unavailable in this build.", color = MaterialTheme.colors.error)
            } else if (!restoreMode) {
                if (generatedKit == null) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Recovery passphrase (min ${RecoveryKitCodec.MIN_PASSPHRASE_LENGTH} chars)") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = passphraseConfirm,
                        onValueChange = { passphraseConfirm = it },
                        label = { Text("Confirm recovery passphrase") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
                        Spacer(Modifier.size(8.dp))
                        Button(
                            enabled = !busy,
                            onClick = {
                                error = null
                                status = null
                                when {
                                    passphrase.length < RecoveryKitCodec.MIN_PASSPHRASE_LENGTH -> {
                                        error = "Use at least ${RecoveryKitCodec.MIN_PASSPHRASE_LENGTH} characters for the recovery passphrase."
                                    }
                                    passphrase != passphraseConfirm -> {
                                        error = "Recovery passphrases do not match."
                                    }
                                    else -> {
                                        busy = true
                                        status = "Encrypting recovery kit…"
                                        scope.launch {
                                            runCatching {
                                                withContext(Dispatchers.Default) {
                                                    useCase.exportKit(passphrase)
                                                }
                                            }.onSuccess {
                                                generatedKit = it
                                                status = "Encrypted kit created. Save or print it now — it will not be stored on the server."
                                            }.onFailure {
                                                error = recoveryErrorMessage(it)
                                                status = null
                                            }
                                            busy = false
                                        }
                                    }
                                }
                            },
                        ) { Text(if (busy) "Creating…" else "Create kit") }
                    }
                } else {
                    Text(
                        "Keep this file offline. It is useless without your recovery passphrase.",
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.75f),
                    )
                    Spacer(Modifier.height(10.dp))
                    RecoveryQrCode(
                        compactKit = useCase.compactKit(generatedKit!!),
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                    Spacer(Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 130.dp)
                            .background(MaterialTheme.colors.onSurface.copy(alpha = 0.05f), RoundedCornerShape(8.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                    ) {
                        Text(
                            text = generatedKit!!,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 9.sp,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(generatedKit!!))
                            status = "Kit copied to clipboard."
                        }) { Text("Copy") }
                        onSaveFile?.let { save ->
                            TextButton(enabled = !busy, onClick = { save(generatedKit!!) }) { Text("Save file") }
                        }
                        onPrint?.let { print ->
                            TextButton(enabled = !busy, onClick = { print(generatedKit!!) }) { Text("Print") }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(enabled = !busy, onClick = {
                            generatedKit = null
                            passphrase = ""
                            passphraseConfirm = ""
                            status = null
                            error = null
                        }) { Text("Create another") }
                        Spacer(Modifier.size(8.dp))
                        Button(enabled = !busy, onClick = onDismiss) { Text("Done") }
                    }
                }
            } else {
                if (!restoreDone) {
                    OutlinedTextField(
                        value = restoreKitText,
                        onValueChange = { restoreKitText = it },
                        label = { Text("Recovery kit (paste text or scan QR contents)") },
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = restorePassphrase,
                        onValueChange = { restorePassphrase = it },
                        label = { Text("Recovery passphrase") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = currentPassword,
                        onValueChange = { currentPassword = it },
                        label = { Text("Current account password") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
                        Spacer(Modifier.size(8.dp))
                        Button(
                            enabled = !busy && restoreKitText.isNotBlank() && restorePassphrase.isNotBlank() && currentPassword.isNotBlank(),
                            onClick = {
                                error = null
                                status = null
                                busy = true
                                scope.launch {
                                    try {
                                        useCase.restoreKit(
                                            kitText = restoreKitText,
                                            passphrase = restorePassphrase,
                                            currentPassword = currentPassword,
                                        ).collect { step ->
                                            status = when (step) {
                                                ChangeCredentialsStep.PREPARING -> "Unlocking recovery kit…"
                                                ChangeCredentialsStep.KEY_SETUP -> "Preparing restored keys…"
                                                ChangeCredentialsStep.REVOKING_SESSIONS -> "Updating session keys…"
                                                ChangeCredentialsStep.CHANGING_CREDENTIALS -> "Applying keys…"
                                                ChangeCredentialsStep.KEY_APPLY -> "Saving restored keys…"
                                                ChangeCredentialsStep.DONE -> "Recovery complete."
                                            }
                                        }
                                        restoreDone = true
                                        status = "Recovery complete. Reopen or refresh the app so encrypted data reloads with the restored key."
                                        restorePassphrase = ""
                                        currentPassword = ""
                                    } catch (e: Exception) {
                                        error = recoveryErrorMessage(e)
                                        status = null
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                        ) { Text(if (busy) "Restoring…" else "Restore key") }
                    }
                } else {
                    Text(
                        "Your recovery kit was restored. Reopen the app to reload encrypted conversations, places and history.",
                        style = MaterialTheme.typography.body2,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(onClick = onDismiss) { Text("Close") }
                    }
                }
            }

            status?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.caption, color = MaterialTheme.colors.primary)
            }
            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.caption, color = MaterialTheme.colors.error)
            }
        }
    }
}

@Composable
private fun RecoveryQrCode(compactKit: String, modifier: Modifier = Modifier) {
    val matrix = remember(compactKit) {
        runCatching {
            QRCodeProcessor(compactKit, ErrorCorrectionLevel.LOW).encode()
        }.getOrNull()
    }
    if (matrix == null || matrix.isEmpty()) {
        Text(
            "This kit is too large for a single QR code — save the file or print it instead.",
            style = MaterialTheme.typography.caption,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        )
        return
    }
    val quietZone = 4
    val totalModules = matrix.size + quietZone * 2
    Canvas(
        modifier = modifier
            .size(240.dp)
            .background(Color.White)
    ) {
        val cell = size.minDimension / totalModules
        for (row in matrix.indices) {
            for (col in matrix.indices) {
                if (matrix[row][col].dark) {
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(
                            x = (col + quietZone) * cell,
                            y = (row + quietZone) * cell,
                        ),
                        size = Size(cell + 0.5f, cell + 0.5f),
                    )
                }
            }
        }
    }
}

private fun recoveryErrorMessage(error: Throwable): String = when (error) {
    is RecoveryKitPassphraseException -> "Incorrect recovery passphrase or the kit is damaged."
    is RecoveryKitFormatException -> error.message ?: "Not a valid recovery kit."
    is RecoveryKitAccountMismatchException -> error.message ?: "This recovery kit belongs to a different account."
    is UnauthorizedException -> "Current account password is incorrect."
    is RecoveryKitException -> error.message ?: "Recovery failed."
    else -> error.message ?: "Recovery failed."
}
