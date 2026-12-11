package app.paralino.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import app.paralino.core.ParalinoCore
import app.paralino.core.models.AppBuildConfig
import app.paralino.core.models.AppFlavor
import app.paralino.core.models.AppHost
import app.paralino.core.models.ApiServerConfig
import app.paralino.core.provider.KoinDesktop
import app.paralino.core.presentation.login.LoginScreenEvent
import app.paralino.core.presentation.login.LoginScreenUiEvent
import app.paralino.core.presentation.login.LoginScreenUiType
import app.paralino.core.presentation.login.LoginViewModel
import app.paralino.core.presentation.login.LoggedOutViewModel
import app.paralino.core.ui.login.WelcomeScreen
import app.paralino.core.ui.theme.AppTheme
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import kotlinx.coroutines.launch
import org.koin.core.parameter.parametersOf

object DesktopKoin : KoinComponent {
    val loggedOutVM: LoggedOutViewModel get() = get()
    fun loginVM(type: LoginScreenUiType): LoginViewModel = get { parametersOf(type) }
    val coreAppManager: app.paralino.core.CoreAppManager get() = get()
    val deviceApiProvider: app.paralino.core.provider.IDeviceApiProvider get() = get()
    val remoteConfig: app.paralino.core.repo.base.RemoteConfigRepository get() = get()
}

fun main() {
    val serverUrl = System.getenv("PARALINO_SERVER_URL") ?: "http://127.0.0.1:8100"
    val buildConfig = AppBuildConfig(
        prodServerConfig = ApiServerConfig(
            serverUrl = serverUrl,
            projectId = "standalone",
            publicServerUrl = serverUrl,
        ),
        devServerConfig = null,
        billingRCApiKey = null,
        iOSTeamId = "",
        iOSAppGroup = "",
        appPackageName = "app.paralino.desktop",
        appHost = AppHost.MAIN_APP,
        isDevMode = true,
        hasPreviewFeatures = true,
        logToConsole = true,
        logErrorsToRemote = false,
        hasGoogleMaps = false,
        hasNotificationSocketService = false,
        appFlavor = AppFlavor.ANDROID_DIRECT,
    )
    ParalinoCore.init({ this }, KoinDesktop.modules(buildConfig))
    // Like Android's AppClass: starts session/config/lifecycle jobs.
    // Without this the remote config is never fetched and login stays
    // in guest mode.
    DesktopKoin.coreAppManager.onAppStart()
    DesktopKoin.deviceApiProvider.onAppActive()

    // Headless drive mode for automated verification on this box:
    // PARALINO_DRIVE=signup drives the real LoginViewModel (SIGNUP)
    // against PARALINO_SERVER_URL with DRV_EMAIL/DRV_PASS credentials.
    if (System.getenv("PARALINO_DRIVE") == "signup") {
        val ok = runDriveSignup()
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }

    application {
        Window(onCloseRequest = ::exitApplication, title = "Paralino") {
            AppTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
                    DesktopRoot()
                }
            }
        }
    }
}

private fun runDriveSignup(): Boolean = kotlinx.coroutines.runBlocking {
    val email = System.getenv("DRV_EMAIL") ?: "desktop@test.dev"
    val password = System.getenv("DRV_PASS") ?: "TestPass123!"

    // Populate the remote-config cache first: LoginViewModel reads
    // canUseEmail once at construction.
    DesktopKoin.coreAppManager.onAppStart()
    val remoteConfig = DesktopKoin.remoteConfig
    val deadline = System.currentTimeMillis() + 20_000
    while (System.currentTimeMillis() < deadline) {
        if (remoteConfig.getCachedConfigOnce().isEmailEnabled) break
        kotlinx.coroutines.delay(500)
    }

    val vm = DesktopKoin.loginVM(LoginScreenUiType.SIGNUP)
    vm.onEmailChange(email)
    vm.onPasswordChange(password)
    vm.onPasswordConfirmChange(password)

    val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
    val collectJob = launch {
        vm.events.collect { event ->
            if (event is LoginScreenEvent.UserReady) ready.complete(Unit)
        }
    }
    vm.onEvent(LoginScreenUiEvent.LoginOrSignup)
    try {
        kotlinx.coroutines.withTimeout(60_000) { ready.await() }
        println("DRIVE-SIGNUP OK email=$email")
        true
    } catch (e: Exception) {
        println("DRIVE-SIGNUP FAILED state=${vm.uiState.value} cause=$e")
        false
    } finally {
        collectJob.cancel()
    }
}

private sealed interface Screen {
    data object Welcome : Screen
    data class Login(val type: LoginScreenUiType) : Screen
    data object SignedIn : Screen
}

@Composable
private fun DesktopRoot() {
    var screen by remember { mutableStateOf<Screen>(Screen.Welcome) }
    when (val current = screen) {
        Screen.Welcome -> WelcomeScreen(
            vm = DesktopKoin.loggedOutVM,
            paddingValues = PaddingValues(16.dp),
            onLoginClick = { screen = Screen.Login(LoginScreenUiType.LOGIN) },
            onStartClick = { screen = Screen.Login(LoginScreenUiType.SIGNUP) },
        )

        is Screen.Login -> DesktopLoginForm(
            type = current.type,
            onSuccess = { screen = Screen.SignedIn },
        )

        Screen.SignedIn -> Column(modifier = Modifier.padding(24.dp)) {
            Text("Signed in", style = MaterialTheme.typography.h5)
            Text("Map and sharing screens are the next slice.")
        }
    }
}

@Composable
private fun DesktopLoginForm(type: LoginScreenUiType, onSuccess: () -> Unit) {
    val vm = remember(type) { DesktopKoin.loginVM(type) }
    val state by vm.uiState.collectAsState()

    LaunchedEffect(vm) {
        vm.events.collect { event ->
            if (event is LoginScreenEvent.UserReady) onSuccess()
        }
    }

    Column(modifier = Modifier.padding(24.dp)) {
        Text(
            text = if (type == LoginScreenUiType.SIGNUP) "Create account" else "Log in",
            style = MaterialTheme.typography.h5,
        )
        OutlinedTextField(
            value = state.email,
            onValueChange = { vm.onEmailChange(it) },
            label = { Text("Email") },
            singleLine = true,
            isError = state.hasEmailError,
        )
        OutlinedTextField(
            value = state.password,
            onValueChange = { vm.onPasswordChange(it) },
            label = { Text("Password") },
            singleLine = true,
            isError = state.hasPasswordError,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        )
        if (type == LoginScreenUiType.SIGNUP) {
            OutlinedTextField(
                value = state.passwordConfirm,
                onValueChange = { vm.onPasswordConfirmChange(it) },
                label = { Text("Confirm password") },
                singleLine = true,
                isError = state.hasPasswordConfirmError,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            )
        }
        if (state.actionLoading) {
            CircularProgressIndicator()
        } else {
            Button(onClick = { vm.onEvent(LoginScreenUiEvent.LoginOrSignup) }) {
                Text(if (type == LoginScreenUiType.SIGNUP) "Create account" else "Log in")
            }
        }
        state.stepInfo?.let { Text("Status: $it") }
        state.alertDialog?.let { Text("Dialog: $it") }
    }
}
