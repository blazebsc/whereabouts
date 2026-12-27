package app.paralino.desktop.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Scaffold
import androidx.compose.material.rememberScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.paralino.core.app_update.AppUpdateStatus
import app.paralino.core.domain.user.AppAccountState
import app.paralino.core.models.Resource
import app.paralino.core.presentation.common.AlertDialogAction
import app.paralino.core.presentation.login.LoginScreenState
import app.paralino.core.presentation.main.MainActivityUiEvent
import app.paralino.core.presentation.main.MainViewModel
import app.paralino.core.utils.DeeplinkType
import app.paralino.core.presentation.onboarding.WelcomeOnboardingViewModel
import app.paralino.core.resources.moko.*
import app.paralino.core.ui.CoreUiState
import app.paralino.core.ui.components.AppSnackbar
import app.paralino.core.ui.components.MessageDispatcherEffect
import app.paralino.core.ui.components.dialogs.LoadingDialog
import app.paralino.core.ui.components.dialogs.Show
import app.paralino.core.ui.onboarding.welcome.WelcomeOnboardingContent
import app.paralino.core.ui.onboarding.welcome.WelcomeOnboardingScreenCore
import app.paralino.desktop.DesktopKoin
import app.paralino.desktop.navigation.AppScreen
import app.paralino.desktop.navigation.DesktopAppState
import app.paralino.desktop.navigation.rememberDesktopAppState
import dev.icerock.moko.resources.compose.stringResource

// Desktop twin of Android's RootApp/AppStartScreen/MainAppScreen:
// same account-state gating, same NavDisplay graph (logged-out
// entries complete; home entries grow in DesktopNavEntries).

@Composable
fun DesktopRootApp(serverEnvOverride: Boolean) {
    val vm: MainViewModel = remember { DesktopKoin.mainVM }
    val appPrefs = remember { DesktopKoin.appPrefs }
    val scaffoldState = rememberScaffoldState()

    // Fork first-launch server setup (mirrors Android RootApp): unless
    // the URL comes from the environment, ask for it before anything
    // account-related. Saving restarts the process to rewire DI.
    if (!serverEnvOverride && !appPrefs.hasSelfHostConfig) {
        ServerSetupScreen(appPrefs = appPrefs, onConfigured = ::restartDesktopApp)
        return
    }

    val rootUiScope = androidx.compose.runtime.rememberCoroutineScope()
    MessageDispatcherEffect(
        vm,
        remember(scaffoldState, rootUiScope) { CoreUiState(scaffoldState, rootUiScope) },
    )

    val uiState by vm.uiState.collectAsState()

    when (val state = uiState.userState) {
        Resource.NotInitialized -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colors.secondary)
            }
        }

        is Resource.Ready -> {
            when (val finalState = state.data) {
                is AppAccountState.ACCOUNT_RESET -> {
                    DesktopAppStartScreen(
                        scaffoldState = scaffoldState,
                        start = AppScreen.LoggedOut.AccountRecovery,
                        pendingDeeplink = uiState.pendingDeeplinkType,
                        onDeeplinkComplete = { vm.setDeeplink(null) },
                    )
                }

                is AppAccountState.NO_PROFILE -> {
                    DesktopAppStartScreen(
                        scaffoldState = scaffoldState,
                        start = AppScreen.LoggedOut.ProfileSetup,
                        pendingDeeplink = uiState.pendingDeeplinkType,
                        onDeeplinkComplete = { vm.setDeeplink(null) },
                    )
                }

                is AppAccountState.EMAIL_VERIFICATION -> {
                    DesktopAppStartScreen(
                        scaffoldState = scaffoldState,
                        start = AppScreen.LoggedOut.EmailVerification,
                        pendingDeeplink = uiState.pendingDeeplinkType,
                        onDeeplinkComplete = { vm.setDeeplink(null) },
                    )
                }

                is AppAccountState.KEY_EXPIRED -> {
                    DesktopAppStartScreen(
                        scaffoldState = scaffoldState,
                        start = AppScreen.LoggedOut.PasswordConfirmation,
                        pendingDeeplink = uiState.pendingDeeplinkType,
                        onDeeplinkComplete = { vm.setDeeplink(null) },
                    )
                }

                is AppAccountState.NO_USER -> {
                    DesktopAppStartScreen(
                        scaffoldState = scaffoldState,
                        start = if (finalState.canRecoverGuest) {
                            AppScreen.LoggedOut.Login()
                        } else {
                            AppScreen.LoggedOut.Welcome
                        },
                        pendingDeeplink = uiState.pendingDeeplinkType,
                        onDeeplinkComplete = { vm.setDeeplink(null) },
                    )
                }

                is AppAccountState.NO_USER_DATA, AppAccountState.DATA_REFRESH -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colors.primary)
                    }
                }

                is AppAccountState.USER_READY -> {
                    DesktopMainAppScreen(
                        scaffoldState = scaffoldState,
                        pendingDeeplink = uiState.pendingDeeplinkType,
                        onDeeplinkComplete = { vm.setDeeplink(null) },
                    )
                }
            }

            uiState.sessionExpiredDialog?.let { dialog ->
                dialog.Show {
                    vm.onEvent(MainActivityUiEvent.DialogAction(AlertDialogAction(dialog, it)))
                }
            }

            uiState.appUpdateDialog?.let { dialog ->
                dialog.Show {
                    vm.onEvent(MainActivityUiEvent.DialogAction(AlertDialogAction(dialog, it)))
                }
            }
        }
    }

    when (val finalState = uiState.appUpdateStatus) {
        AppUpdateStatus.Idle -> {}
        is AppUpdateStatus.Downloading -> {
            LoadingDialog(
                text = listOfNotNull("Downloading...", finalState.mb).joinToString(separator = "\n"),
                progress = finalState.progress,
                isCircular = false,
            )
        }

        AppUpdateStatus.Installing -> {
            LoadingDialog(text = "Installing...")
        }
    }

    if (uiState.dataRefreshBlockingLoadingShown) {
        LoadingDialog(
            text = stringResource(MR.strings.login_step_generic_loading),
            progress = null,
        )
    }
}

@Composable
private fun DesktopAppStartScreen(
    scaffoldState: androidx.compose.material.ScaffoldState,
    start: AppScreen,
    pendingDeeplink: DeeplinkType?,
    onDeeplinkComplete: () -> Unit,
) {
    val appState = key(start) { rememberDesktopAppState(startScreen = start, scaffoldState = scaffoldState) }
    // Mirrors Android AppStartScreen: password-reset deeplinks land on the
    // reset form in the logged-out graph.
    androidx.compose.runtime.LaunchedEffect(pendingDeeplink) {
        kotlinx.coroutines.delay(500)
        if (pendingDeeplink is DeeplinkType.PasswordReset) {
            appState.navController.navigate(AppScreen.LoggedOut.PasswordReset(pendingDeeplink))
            onDeeplinkComplete()
        }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize().escBack(appState),
        scaffoldState = appState.scaffoldState,
        snackbarHost = {
            AppSnackbar(
                drawingPaddingValues = WindowInsets.navigationBars.asPaddingValues(),
                snackbarHostState = it,
            )
        },
    ) { innerPadding ->
        NavDisplay(
            modifier = Modifier.padding(innerPadding),
            backStack = appState.navController.backStack,
            onBack = { appState.navController.popBackStack() },
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
            transitionSpec = { slidePushTransition() },
            popTransitionSpec = { slidePopTransition() },
            predictivePopTransitionSpec = { slidePopTransition() },
            entryProvider = entryProvider { desktopLoggedOutEntries(appState) },
        )
    }
}

@Composable
private fun DesktopMainAppScreen(
    scaffoldState: androidx.compose.material.ScaffoldState,
    pendingDeeplink: DeeplinkType?,
    onDeeplinkComplete: () -> Unit,
) {
    val appState = rememberDesktopAppState(
        startScreen = AppScreen.MainHome.MainMap(),
        scaffoldState = scaffoldState,
    )
    // Mirrors Android MainAppScreen deeplink routing.
    androidx.compose.runtime.LaunchedEffect(pendingDeeplink) {
        kotlinx.coroutines.delay(500)
        when (pendingDeeplink) {
            is DeeplinkType.ParalinoID -> {
                appState.navController.navigate(
                    AppScreen.MainHome.GroupMemberAdd(
                        groupId = null,
                        code = pendingDeeplink.paralinoID,
                        isOnboarding = false,
                    )
                )
                onDeeplinkComplete()
            }

            is DeeplinkType.PaywallScreen -> {
                // fork: no billing — billing deeplinks are dropped
                onDeeplinkComplete()
            }

            is DeeplinkType.PushNotificationServiceScreen -> {
                appState.navController.navigate(AppScreen.Settings.NotificationSocket)
                onDeeplinkComplete()
            }

            else -> {}
        }
    }
    // Automation hook (PARALINO_OPEN=places|groupdetail|sharingstart|
    // createplace|privacyzones|settings) for GUI verification.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1_500)
        val gid = DesktopKoin.appPrefs.selectedGroupId
        when (System.getenv("PARALINO_OPEN")) {
            "places" -> gid?.let { appState.navController.navigate(AppScreen.MainHome.PlacesList(it)) }
            "groupdetail" -> gid?.let { appState.navController.navigate(AppScreen.MainHome.GroupDetails(it)) }
            "sharingstart" -> appState.navController.navigate(AppScreen.MainHome.SharingStart(gid))
            "createplace" -> gid?.let {
                appState.navController.navigate(AppScreen.MainHome.PlaceCreate(it, null, null))
            }

            "privacyzones" -> gid?.let {
                appState.navController.navigate(AppScreen.MainHome.PrivacyZonesList(it))
            }

            "settings" -> appState.navController.navigate(AppScreen.Settings.SettingsRoot)
            "account" -> appState.navController.navigate(AppScreen.Settings.ProfileDetails)
            "appsettings" -> appState.navController.navigate(AppScreen.Settings.AppSettings)
            "locationsettings" -> appState.navController.navigate(AppScreen.Settings.LocationSettings)
            "status" -> appState.navController.navigate(AppScreen.Settings.AppStatus)
            "generalinfo" -> appState.navController.navigate(AppScreen.Settings.GeneralInfo)
            "personalspace" -> appState.navController.navigate(AppScreen.MainHome.PersonalSpace)
            "editprofile" -> appState.navController.navigate(AppScreen.Settings.ProfileDetails.EditProfile)
        }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize().escBack(appState),
        scaffoldState = appState.scaffoldState,
        snackbarHost = {
            AppSnackbar(
                drawingPaddingValues = WindowInsets.navigationBars.asPaddingValues(),
                snackbarHostState = it,
            )
        },
    ) { innerPadding ->
        NavDisplay(
            modifier = Modifier.padding(innerPadding),
            backStack = appState.navController.backStack,
            onBack = { appState.navController.popBackStack() },
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
            transitionSpec = { slidePushTransition() },
            popTransitionSpec = { slidePopTransition() },
            predictivePopTransitionSpec = { slidePopTransition() },
            entryProvider = entryProvider {
                desktopHomeEntries(appState)
                desktopSettingsEntries(appState)
                desktopCommonEntries(appState)
            },
        )
    }
}

// Desktop back key: Android routes system back through the nav graph;
// on desktop ESC is the equivalent. ponytail: ESC pops even when a
// bottom sheet is open (sheet gets the same pop instead of just
// closing) — acceptable for a keyboard shortcut Android reaches via
// predictive back.
private fun Modifier.escBack(appState: DesktopAppState): Modifier = onPreviewKeyEvent { event ->
    if (event.key == androidx.compose.ui.input.key.Key.Escape &&
        event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
        appState.navController.backStack.size > 1
    ) {
        appState.navController.popBackStack()
        true
    } else {
        false
    }
}

private fun AnimatedContentTransitionScope<*>.slidePushTransition(): ContentTransform =
    slideIntoContainer(towards = AnimatedContentTransitionScope.SlideDirection.Start) togetherWith
        slideOutOfContainer(towards = AnimatedContentTransitionScope.SlideDirection.Start, targetOffset = { it / 4 })

private fun AnimatedContentTransitionScope<*>.slidePopTransition(): ContentTransform =
    slideIntoContainer(towards = AnimatedContentTransitionScope.SlideDirection.Start, initialOffset = { -it / 4 }) togetherWith
        slideOutOfContainer(towards = AnimatedContentTransitionScope.SlideDirection.End)

private fun androidx.navigation3.runtime.EntryProviderScope<androidx.navigation3.runtime.NavKey>.desktopLoggedOutEntries(
    appState: DesktopAppState,
) {
    entry<AppScreen.LoggedOut.Welcome> {
        DesktopLoggedOutWelcome(appState)
    }
    entry<AppScreen.LoggedOut.WelcomeOnboarding> {
        val vm: WelcomeOnboardingViewModel = remember { DesktopKoin.welcomeOnboardingVM }
        val step = rememberSaveable { mutableStateOf(WelcomeOnboardingContent.entries.first()) }
        WelcomeOnboardingScreenCore(
            vm = vm,
            isDemo = false,
            step = step,
            onFinish = {
                appState.navController.navigate(
                    screen = AppScreen.LoggedOut.Login(app.paralino.core.presentation.login.LoginScreenUiType.SIGNUP),
                    popUpTo = AppScreen.LoggedOut.WelcomeOnboarding::class,
                    inclusive = true,
                )
            },
        )
    }
    entry<AppScreen.LoggedOut.Login> {
        DesktopLogin(appState, it.screenUiType ?: LoginScreenState.defaultStartScreen)
    }
    entry<AppScreen.LoggedOut.ProfileSetup> {
        DesktopProfileSetup(appState)
    }
    entry<AppScreen.LoggedOut.AccountRecovery> {
        DesktopRecoverKeys(appState)
    }
    entry<AppScreen.LoggedOut.PasswordConfirmation> {
        DesktopPasswordConfirmation(appState)
    }
    entry<AppScreen.LoggedOut.EmailVerification> {
        DesktopVerifyEmail(appState)
    }
    entry<AppScreen.LoggedOut.ChangeEmail> {
        DesktopLoggedOutChangeEmail(appState)
    }
    entry<AppScreen.LoggedOut.PasswordReset> {
        DesktopResetPassword(appState, it.userId, it.secret)
    }
}
