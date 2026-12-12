package app.paralino.desktop.navigation

import androidx.compose.material.ScaffoldState
import androidx.compose.material.rememberScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import app.paralino.core.ui.CoreUiState
import app.paralino.core.utils.extensions.isOlderThan
import app.paralino.core.utils.extensions.nowUTC
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import kotlin.reflect.KClass
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

// Desktop twin of Android's MainAppState/NavControllerWrapper.

class DesktopAppState(
    scaffoldState: ScaffoldState,
    uiScope: CoroutineScope,
    val navController: DesktopNavController,
) : CoreUiState(scaffoldState, uiScope)

private val desktopNavSerializersModule = kotlinx.serialization.modules.SerializersModule {
    polymorphic(androidx.navigation3.runtime.NavKey::class) {
        subclass(AppScreen.LoggedOut.Welcome::class)
        subclass(AppScreen.LoggedOut.WelcomeOnboarding::class)
        subclass(AppScreen.LoggedOut.Login::class)
        subclass(AppScreen.LoggedOut.ProfileSetup::class)
        subclass(AppScreen.LoggedOut.EmailVerification::class)
        subclass(AppScreen.LoggedOut.ChangeEmail::class)
        subclass(AppScreen.LoggedOut.AccountRecovery::class)
        subclass(AppScreen.LoggedOut.PasswordConfirmation::class)
        subclass(AppScreen.LoggedOut.PasswordReset::class)
        subclass(AppScreen.MainHome.MainMap::class)
        subclass(AppScreen.MainHome.SharingStart::class)
        subclass(AppScreen.MainHome.PersonalSpace::class)
        subclass(AppScreen.MainHome.PersonalSpaceSettings::class)
        subclass(AppScreen.MainHome.GroupDetails::class)
        subclass(AppScreen.MainHome.GroupSettings::class)
        subclass(AppScreen.MainHome.BatteryNotificationSettings::class)
        subclass(AppScreen.MainHome.GroupCreate::class)
        subclass(AppScreen.MainHome.GroupJoinWelcome::class)
        subclass(AppScreen.MainHome.GroupMemberAdd::class)
        subclass(AppScreen.MainHome.PlacesList::class)
        subclass(AppScreen.MainHome.PrivacyZonesList::class)
        subclass(AppScreen.MainHome.PrivacyZoneCreate::class)
        subclass(AppScreen.MainHome.PrivacyZoneDetail::class)
        subclass(AppScreen.MainHome.PlaceCreate::class)
        subclass(AppScreen.MainHome.PlaceDetail::class)
        subclass(AppScreen.MainHome.PlaceAlerts::class)
        subclass(AppScreen.MainHome.PlaceSensitivity::class)
        subclass(AppScreen.MainHome.PlaceImprovements::class)
        subclass(AppScreen.MainHome.FalseLocations::class)
        subclass(AppScreen.MainHome.WifiNetworks::class)
        subclass(AppScreen.MainHome.LocationHistoryDelete::class)
        subclass(AppScreen.MainHome.FreePlanNoticeScreen::class)
        subclass(AppScreen.Settings.SettingsRoot::class)
        subclass(AppScreen.Settings.PersonalCodes::class)
        subclass(AppScreen.Settings.BlockList::class)
        subclass(AppScreen.Settings.UserDevices::class)
        subclass(AppScreen.Settings.ProfileDetails::class)
        subclass(AppScreen.Settings.ProfileDetails.EditProfile::class)
        subclass(AppScreen.Settings.ProfileDetails.ChangeEmail::class)
        subclass(AppScreen.Settings.ProfileDetails.ChangePassword::class)
        subclass(AppScreen.Settings.ProfileDetails.ConvertAccount::class)
        subclass(AppScreen.Settings.Licences::class)
        subclass(AppScreen.Settings.AppStatusDebug::class)
        subclass(AppScreen.Settings.AppStatus::class)
        subclass(AppScreen.Settings.GeneralInfo::class)
        subclass(AppScreen.Settings.LocationSettings::class)
        subclass(AppScreen.Settings.WelcomeOnboarding::class)
        subclass(AppScreen.Settings.AppSettings::class)
        subclass(AppScreen.Settings.AppTheme::class)
        subclass(AppScreen.Settings.MeasurementSystem::class)
        subclass(AppScreen.Settings.PlaceSearch::class)
        subclass(AppScreen.Settings.PersonalSpaceFeature::class)
        subclass(AppScreen.Settings.NotificationSocket::class)
        subclass(AppScreen.Settings.NotificationGrouping::class)
        subclass(AppScreen.Settings.MapInteractions::class)
        subclass(AppScreen.Settings.MapsProvider::class)
        subclass(AppScreen.Common.RawDataScreen::class)
    }
}

private val desktopNavSavedStateConfiguration = androidx.savedstate.serialization.SavedStateConfiguration {
    serializersModule = desktopNavSerializersModule
}

@Composable
fun rememberDesktopAppState(
    startScreen: AppScreen,
    scaffoldState: ScaffoldState = rememberScaffoldState(),
    uiScope: CoroutineScope = rememberCoroutineScope(),
): DesktopAppState {
    val backStack = rememberNavBackStack(desktopNavSavedStateConfiguration, startScreen)
    return remember(scaffoldState, uiScope, backStack) {
        DesktopAppState(
            scaffoldState = scaffoldState,
            uiScope = uiScope,
            navController = DesktopNavController(backStack),
        )
    }
}

class DesktopNavController(
    val backStack: NavBackStack<NavKey>,
) {
    private var lastNavigation: Pair<AppScreen, Instant>? = null

    fun navigate(screen: AppScreen) {
        navigateSafeAction(screen) { push(screen) }
    }

    fun navigate(
        screen: AppScreen,
        popUpTo: KClass<out AppScreen>,
        inclusive: Boolean = false,
    ) {
        navigateSafeAction(screen) {
            val index = backStack.indexOfLast { popUpTo.isInstance(it) }
            if (index == -1) {
                push(screen)
            } else {
                val keepCount = if (inclusive) index else index + 1
                backStack.add(screen)
                repeat(backStack.size - 1 - keepCount) { backStack.removeAt(keepCount) }
            }
        }
    }

    private fun navigateSafeAction(
        screen: AppScreen,
        action: () -> Unit,
    ) {
        val last = lastNavigation
        if (last?.first ==screen && !last.second.isOlderThan(500.milliseconds)) {
            return
        }
        lastNavigation = screen to nowUTC()
        action()
    }

    private fun push(screen: AppScreen) {
        if (backStack.lastOrNull() != screen) {
            backStack.add(screen)
        }
    }

    fun popBackStack() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    fun popBackStack(popUpTo: KClass<out AppScreen>, inclusive: Boolean) {
        val index = backStack.indexOfLast { popUpTo.isInstance(it) }
        if (index == -1) return
        val keepCount = (if (inclusive) index else index + 1).coerceAtLeast(1)
        while (backStack.size > keepCount) {
            backStack.removeAt(backStack.lastIndex)
        }
    }
}
