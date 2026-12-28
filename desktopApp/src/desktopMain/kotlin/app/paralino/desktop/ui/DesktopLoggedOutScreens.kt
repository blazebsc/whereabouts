package app.paralino.desktop.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.paralino.core.presentation.login.LoginScreenUiType
import app.paralino.core.presentation.login.LoggedOutViewModel
import app.paralino.core.presentation.login.LoginViewModel
import app.paralino.core.presentation.login.emailverify.VerifyEmailViewModel
import app.paralino.core.presentation.login.password_confirmation.PasswordConfirmationViewModel
import app.paralino.core.presentation.login.recover.RecoverKeysViewModel
import app.paralino.core.presentation.login.passwordreset.ResetPasswordViewModel
import app.paralino.core.presentation.settings.editprofile.EditProfileViewModel
import app.paralino.core.resources.moko.*
import app.paralino.core.ui.components.DefaultToolbar
import app.paralino.core.ui.components.EmojiBottomSheetPicker
import app.paralino.core.ui.components.ToolbarButtons
import app.paralino.core.ui.components.rememberEmojiBottomSheetPickerState
import app.paralino.core.ui.login.LoginScreenCore
import app.paralino.core.ui.login.PasswordConfirmationScreenCore
import app.paralino.core.ui.login.ProfileSetupScreenCore
import app.paralino.core.ui.login.RecoverKeysScreenCore
import app.paralino.core.ui.login.ResetPasswordScreenCore
import app.paralino.core.ui.login.VerifyEmailScreenCore
import app.paralino.core.ui.login.WelcomeScreen
import app.paralino.core.ui.settings.profile.ChangeEmailScreenCore
import app.paralino.core.presentation.settings.emailchange.ChangeEmailViewModel
import app.paralino.desktop.DesktopKoin
import app.paralino.desktop.navigation.AppScreen
import app.paralino.desktop.navigation.DesktopAppState
import dev.icerock.moko.resources.compose.stringResource
import kotlinx.coroutines.launch

// Desktop wrappers mirroring androidApp login wrappers 1:1 (same
// common cores, same navigation actions; no Android BackHandler —
// desktop window close handles exit, Back buttons are in-screen).

@Composable
fun DesktopLoggedOutWelcome(appState: DesktopAppState) {
    WelcomeScreen(
        vm = DesktopKoin.loggedOutVM,
        paddingValues = PaddingValues(),
        onLoginClick = {
            appState.navController.navigate(AppScreen.LoggedOut.Login(LoginScreenUiType.SIGNUP))
        },
        onStartClick = {
            appState.navController.navigate(AppScreen.LoggedOut.WelcomeOnboarding)
        },
    )
}

@Composable
fun DesktopLogin(appState: DesktopAppState, startScreenUiType: LoginScreenUiType) {
    val vm: LoginViewModel = rememberLoginVm(startScreenUiType)
    val canNavigateBack by vm.canNavigateBack.collectAsState(initial = true)
    LoginScreenCore(
        appState = appState,
        vm = vm,
        onExit = {
            if (canNavigateBack) {
                appState.navController.popBackStack()
            }
        },
    )
}

@Composable
private fun rememberLoginVm(type: LoginScreenUiType): LoginViewModel =
    androidx.compose.runtime.remember(type) { DesktopKoin.loginVM(type) }

@Composable
fun DesktopProfileSetup(appState: DesktopAppState) {
    val vm: EditProfileViewModel = androidx.compose.runtime.remember { DesktopKoin.editProfileVM }
    val pickerState = rememberEmojiBottomSheetPickerState()
    ProfileSetupScreenCore(
        appState = appState,
        vm = vm,
        onBottomSheetAction = {
            appState.uiScope.launch {
                pickerState.show(it.emojis)
            }
        },
    )
    EmojiBottomSheetPicker(
        state = pickerState,
        onClick = {
            vm.onImageSelected(it)
            appState.uiScope.launch { pickerState.hide() }
        },
    )
}

@Composable
fun DesktopVerifyEmail(appState: DesktopAppState) {
    val vm: VerifyEmailViewModel = androidx.compose.runtime.remember { DesktopKoin.verifyEmailVM }
    VerifyEmailScreenCore(
        appState = appState,
        vm = vm,
        openChangeEmail = {
            appState.navController.navigate(AppScreen.LoggedOut.ChangeEmail)
        },
    )
}

@Composable
fun DesktopLoggedOutChangeEmail(appState: DesktopAppState) {
    val vm: ChangeEmailViewModel = androidx.compose.runtime.remember { DesktopKoin.changeEmailVM }
    ChangeEmailScreenCore(
        appState = appState,
        vm = vm,
        onNavigateBack = { appState.navController.popBackStack() },
    )
}

@Composable
fun DesktopPasswordConfirmation(appState: DesktopAppState) {
    val vm: PasswordConfirmationViewModel =
        androidx.compose.runtime.remember { DesktopKoin.passwordConfirmationVM }
    PasswordConfirmationScreenCore(
        appState = appState,
        vm = vm,
    )
}

@Composable
fun DesktopRecoverKeys(appState: DesktopAppState) {
    val vm: RecoverKeysViewModel = androidx.compose.runtime.remember { DesktopKoin.recoverKeysVM }
    RecoverKeysScreenCore(
        appState = appState,
        vm = vm,
    )
}

@Composable
fun DesktopResetPassword(appState: DesktopAppState, userId: String, secret: String) {
    val vm: ResetPasswordViewModel = androidx.compose.runtime.remember(userId, secret) {
        DesktopKoin.resetPasswordVM(userId, secret)
    }
    Scaffold(
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.reset_password_screen_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        ResetPasswordScreenCore(
            appState = appState,
            vm = vm,
            openLoginScreen = {
                appState.navController.navigate(
                    screen = AppScreen.LoggedOut.Login(LoginScreenUiType.LOGIN),
                    popUpTo = AppScreen.LoggedOut.PasswordReset::class,
                    inclusive = true,
                )
            },
        )
    }
}
