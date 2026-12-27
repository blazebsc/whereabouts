package app.paralino.desktop.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import app.paralino.core.db.AppPrefs
import app.paralino.core.models.settings.IOSNavigationAppType
import app.paralino.core.presentation.common.AlertDialogAction
import app.paralino.core.presentation.history.LocationHistoryScreenEvent
import app.paralino.core.presentation.history.LocationHistoryScreenUiState
import app.paralino.core.presentation.history.LocationHistoryUiEvent
import app.paralino.core.presentation.map.MapHomeScreenEvent
import app.paralino.core.presentation.map.MapHomeScreenState
import app.paralino.core.presentation.map.MapHomeScreenUiEvent
import app.paralino.core.presentation.map.MapHomeViewModel
import app.paralino.core.repo.api.ServerFunction
import app.paralino.core.ui.components.dialogs.Show
import app.paralino.core.ui.map.SwipeableSheetState
import app.paralino.desktop.DesktopKoin
import app.paralino.desktop.navigation.AppScreen
import app.paralino.desktop.navigation.DesktopAppState
import java.awt.Desktop
import java.net.URI
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

// Desktop twin of Android's MapHomeScreenEventHandler: identical
// navigation mapping; Android permission dialogs/SOS/share intents
// become desktop no-ops/clipboard/browser (statuses are granted).

private const val CHECK_IN_DURATION_MS = 8L * 60 * 60 * 1000

@Composable
internal fun DesktopMapHomeEventHandler(
    vm: MapHomeViewModel,
    appState: DesktopAppState,
    readyState: MapHomeScreenState.Ready?,
    sheetState: SwipeableSheetState,
    showGroupPicker: (app.paralino.core.presentation.common.BottomSheetPickerType.GroupPickerBottomSheet) -> Unit,
) {
    DisposableEffect(vm) {
        vm.onEvent(MapHomeScreenUiEvent.UiLifecycleChange(active = true))
        onDispose {
            vm.onEvent(MapHomeScreenUiEvent.UiLifecycleChange(active = false))
        }
    }

    val scope = rememberCoroutineScope()
    LaunchedEffect(key1 = Unit) {
        vm.events.collectLatest { event ->
            when (event) {
                MapHomeScreenEvent.OpenGroupCreateScreen -> {
                    appState.navController.navigate(AppScreen.MainHome.GroupCreate())
                }

                is MapHomeScreenEvent.OpenCreatePlace -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PlaceCreate(
                            groupId = event.groupId,
                            placeId = null,
                            editStep = null,
                            lat = event.location?.lat,
                            lng = event.location?.lng,
                        ),
                    )
                }

                is MapHomeScreenEvent.OpenCreatePrivacyZone -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PrivacyZoneCreate(
                            groupId = event.groupId,
                            zoneId = null,
                            lat = event.location?.lat,
                            lng = event.location?.lng,
                        ),
                    )
                }

                is MapHomeScreenEvent.OpenGroupDetails -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.GroupDetails(groupId = event.groupId),
                    )
                }

                is MapHomeScreenEvent.OpenGroupPicker -> {
                    val groupPickerState = vm.getGroupPickerState(showPersonalSpace = event.showPersonalSpace)
                    showGroupPicker(groupPickerState)
                }

                is MapHomeScreenEvent.OpenPlaceDetails -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PlaceDetail(
                            groupId = event.groupId,
                            placeId = event.placeId,
                        ),
                    )
                }

                is MapHomeScreenEvent.OpenPrivacyZoneDetails -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PrivacyZoneDetail(
                            groupId = event.groupId,
                            zoneId = event.zoneId,
                        ),
                    )
                }

                is MapHomeScreenEvent.OpenPlaces -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PlacesList(groupId = event.groupId),
                    )
                }

                is MapHomeScreenEvent.OpenPrivacyZones -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PrivacyZonesList(groupId = event.groupId),
                    )
                }

                is MapHomeScreenEvent.OpenMemberInviteScreen -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.GroupMemberAdd(groupId = event.groupId),
                    )
                }

                MapHomeScreenEvent.OpenSettings -> {
                    appState.navController.navigate(AppScreen.Settings.SettingsRoot)
                }

                MapHomeScreenEvent.TriggerSos -> {
                    // Same call as Android's SafetyManager.escalate: POST /sos
                    // fans high-importance sos push docs to every group member
                    // (crash detection/SMS don't exist on desktop — no sensors).
                    scope.launch {
                        runCatching {
                            DesktopKoin.functionsApi.runAndWait(ServerFunction.SOS, null)
                        }.onFailure { println("SOS failed: $it") }
                            .onSuccess { println("SOS sent: ${it.response}") }
                    }
                }

                is MapHomeScreenEvent.SetCheckIn -> {
                    val appPrefs: AppPrefs = DesktopKoin.appPrefs
                    val text = event.text
                    if (text.isNullOrBlank()) {
                        appPrefs.checkInText = ""
                        appPrefs.checkInUntil = 0L
                    } else {
                        appPrefs.checkInText = text
                        appPrefs.checkInUntil = System.currentTimeMillis() + CHECK_IN_DURATION_MS
                    }
                }

                MapHomeScreenEvent.OpenMapProviderSettings -> {
                    appState.navController.navigate(AppScreen.Settings.MapsProvider)
                }

                is MapHomeScreenEvent.OpenSharingStart -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.SharingStart(event.groupId),
                    )
                }

                is MapHomeScreenEvent.OpenExternalNavigation -> {
                    openNavigationInBrowser(event.lat, event.lng, event.name, event.navigationApp)
                }

                is MapHomeScreenEvent.ShowPlanLimitAlert -> {
                    // fork: no billing — plan limits can't trip (unlimited plan)
                }

                MapHomeScreenEvent.OpenPersonalSpace -> {
                    appState.navController.navigate(AppScreen.MainHome.PersonalSpace)
                }

                is MapHomeScreenEvent.SharePersonalCode -> {
                    DesktopKoin.deviceApiProvider.copyToClipboard(event.content)
                }

                MapHomeScreenEvent.AskNotificationPermission,
                MapHomeScreenEvent.AskLocationServices,
                MapHomeScreenEvent.AskLocationPermission,
                MapHomeScreenEvent.AskBackgroundLocationPermission -> {
                    // Desktop statuses are always granted; nothing to ask.
                }

                MapHomeScreenEvent.OpenPersonalCodes -> {
                    appState.navController.navigate(AppScreen.Settings.PersonalCodes)
                }

                is MapHomeScreenEvent.OpenGroupJoinWelcome -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.GroupJoinWelcome(event.groupId),
                    )
                }

                null -> {}
            }
        }
    }
}

@Composable
internal fun DesktopLocationHistoryScreenEventHandler(
    appState: DesktopAppState,
    uiState: LocationHistoryScreenUiState,
    events: Flow<LocationHistoryScreenEvent?>?,
    onDialogEvent: (LocationHistoryUiEvent.DialogAction) -> Unit,
    onCloseHistory: () -> Unit,
) {
    LaunchedEffect(key1 = Unit) {
        events?.collectLatest { event ->
            when (event) {
                LocationHistoryScreenEvent.NavigateBack -> {
                    onCloseHistory()
                }

                is LocationHistoryScreenEvent.OpenNavigation -> {
                    openNavigationInBrowser(
                        event.event.lat,
                        event.event.lng,
                        event.event.name,
                        event.event.navigationApp,
                    )
                }

                LocationHistoryScreenEvent.OpenHistorySettings -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.LocationHistoryDelete(groupId = uiState.groupOrSpaceId.id),
                    )
                }

                is LocationHistoryScreenEvent.OpenRawDataScreen -> {
                    appState.navController.navigate(
                        AppScreen.Common.RawDataScreen(type = event.type),
                    )
                }

                is LocationHistoryScreenEvent.OpenCreatePlace -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PlaceCreate(
                            groupId = event.groupId,
                            placeId = null,
                            editStep = null,
                            lat = event.location?.lat,
                            lng = event.location?.lng,
                        ),
                    )
                }

                is LocationHistoryScreenEvent.OpenCreatePrivacyZone -> {
                    appState.navController.navigate(
                        AppScreen.MainHome.PrivacyZoneCreate(
                            groupId = event.groupId,
                            zoneId = null,
                            lat = event.location?.lat,
                            lng = event.location?.lng,
                        ),
                    )
                }

                null -> {}
            }
        }
    }

    val dialog = uiState.alertDialog
    dialog?.Show {
        onDialogEvent(LocationHistoryUiEvent.DialogAction(AlertDialogAction(dialog, it)))
    }
}

internal fun openNavigationInBrowser(
    lat: Double,
    lng: Double,
    name: String? = null,
    navigationApp: IOSNavigationAppType = IOSNavigationAppType.GOOGLE_MAPS,
) {
    // Web equivalents of the shared event's per-app launch URLs (Android
    // geo: q=lat,lng(name); iOS maps://?ll=&q=). Apps without a desktop
    // web endpoint fall back to Google Maps search/directions.
    val encodedName = name?.let { java.net.URLEncoder.encode(it, "UTF-8") }
    val url = when (navigationApp) {
        IOSNavigationAppType.APPLE_MAPS ->
            "https://maps.apple.com/?ll=$lat,$lng" + (encodedName?.let { "&q=$it" } ?: "")
        IOSNavigationAppType.WAZE ->
            "https://waze.com/ul?ll=$lat,$lng&navigate=yes"
        else ->
            if (encodedName != null) {
                "https://www.google.com/maps/search/?api=1&query=$lat,$lng($encodedName)"
            } else {
                "https://www.google.com/maps/dir/?api=1&destination=$lat,$lng"
            }
    }
    runCatching {
        Desktop.getDesktop().browse(URI(url))
    }
}
