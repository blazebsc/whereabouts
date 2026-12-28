package app.paralino.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import app.paralino.core.models.base.BackendResourceIDs
import app.paralino.core.models.group.UserGroup
import app.paralino.core.models.location.LatLng
import app.paralino.core.models.settings.RawPresentationDataType
import app.paralino.core.presentation.common.PlaceListItemData
import app.paralino.core.presentation.groups.settings.BatteryNotificationsViewModel
import app.paralino.core.presentation.groups.settings.GroupSettingsViewModel
import app.paralino.core.presentation.places.create.CreatePlaceScreenState
import app.paralino.core.presentation.places.create.makeMapPin
import app.paralino.core.presentation.places.detail.makeMapPin
import app.paralino.core.presentation.privacyzones.create.makeMapPin
import app.paralino.core.presentation.privacyzones.detail.makeMapPin
import app.paralino.core.presentation.places.create.CreatePlaceScreenStep
import app.paralino.core.presentation.places.create.CreatePlaceScreenUiEvent
import app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneScreenState
import app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneScreenStep
import app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneScreenUiEvent
import app.paralino.core.presentation.settings.generic.GenericSettingsDestination
import app.paralino.core.presentation.settings.generic.GenericSettingsScreenUiEvent
import app.paralino.core.presentation.share.SharingStartPresentationType
import app.paralino.core.presentation.share.SharingStartScreenUiEvent
import app.paralino.core.resources.moko.*
import app.paralino.core.ui.components.DefaultEmptyState
import app.paralino.core.ui.components.DefaultToolbar
import app.paralino.core.ui.components.EmojiBottomSheetPicker
import app.paralino.core.ui.components.ToolbarButtons
import app.paralino.core.ui.components.rememberEmojiBottomSheetPickerState
import app.paralino.core.ui.groups.BatteryNotificationsScreenCore
import app.paralino.core.ui.groups.GroupCreateScreenCore
import app.paralino.core.ui.groups.GroupDetailScreenCore
import app.paralino.core.ui.groups.GroupSettingsScreenCore
import app.paralino.core.ui.history.LocationHistoryDeleteScreenCore
import app.paralino.core.ui.invite.MemberInviteScreenCore
import app.paralino.core.ui.invite.manage.PersonalCodeScreenCore
import app.paralino.core.ui.onboarding.GroupJoinWelcomeScreenCore
import app.paralino.core.ui.personal_space.PersonalSpaceScreenCore
import app.paralino.core.ui.personal_space.PersonalSpaceSettingsScreenCore
import app.paralino.core.ui.places.CreatePlaceScreenCore
import app.paralino.core.ui.places.PlaceAlertsSettingsScreenCore
import app.paralino.core.ui.places.PlaceDetailScreenCore
import app.paralino.core.ui.places.PlacesScreenCore
import app.paralino.core.ui.privacyzones.CreatePrivacyZoneScreenCore
import app.paralino.core.ui.privacyzones.PrivacyZoneDetailScreenCore
import app.paralino.core.ui.privacyzones.PrivacyZonesScreenCore
import app.paralino.core.ui.settings.AppSettingsScreenCore
import app.paralino.core.ui.settings.AppStatusDebugScreenCore
import app.paralino.core.ui.settings.AppStatusScreenCore
import app.paralino.core.ui.settings.BlocklistScreenCore
import app.paralino.core.ui.settings.GeneralInfoScreenCore
import app.paralino.core.ui.settings.GenericSettingsScreenCore
import app.paralino.core.ui.settings.LicencesScreenCore
import app.paralino.core.ui.settings.RawDataScreenCore
import app.paralino.core.ui.settings.SettingsScreenCore
import app.paralino.core.ui.settings.location.LocationSettingsScreenCore
import app.paralino.core.ui.settings.profile.AccountScreenCore
import app.paralino.core.ui.settings.profile.ChangeEmailScreenCore
import app.paralino.core.ui.settings.profile.ChangePasswordScreenCore
import app.paralino.core.ui.settings.profile.ConvertAccountScreenCore
import app.paralino.core.ui.settings.profile.UserDevicesScreenCore
import app.paralino.core.ui.share.SharingStartScreenCore
import app.paralino.desktop.DesktopKoin
import app.paralino.desktop.map.GroupBottomSheetPicker
import app.paralino.desktop.map.GroupPickerAction
import app.paralino.desktop.map.SimpleGenericMapComposable
import app.paralino.desktop.map.rememberGroupBottomSheetPickerState
import app.paralino.desktop.navigation.AppScreen
import app.paralino.desktop.navigation.DesktopAppState
import dev.icerock.moko.resources.compose.stringResource
import kotlinx.coroutines.launch

// Desktop twin of Android's MainNavHost entries: same destinations,
// same common cores, same navigation actions. Android-only bits
// (permission dialogs, share intents, SOS) become desktop no-ops,
// clipboard copies, or browser opens.

internal fun EntryProviderScope<NavKey>.desktopHomeEntries(appState: DesktopAppState) {
    entry<AppScreen.MainHome.MainMap> {
        app.paralino.desktop.map.MapHomeScreen(
            appState = appState,
            groupId = it.groupId,
            vm = remember { DesktopKoin.onboardingVM },
            onClose = {},
        )
    }
    entry<AppScreen.MainHome.GroupDetails> {
        DesktopGroupDetail(appState, it.groupId)
    }
    entry<AppScreen.MainHome.GroupSettings> {
        DesktopGroupSettings(appState, it.groupId)
    }
    entry<AppScreen.MainHome.BatteryNotificationSettings> {
        DesktopBatteryNotifications(appState, it.groupId)
    }
    entry<AppScreen.MainHome.GroupCreate> {
        DesktopGroupCreate(appState, it.groupId)
    }
    entry<AppScreen.MainHome.GroupJoinWelcome> {
        DesktopGroupJoinWelcome(appState, it.groupId)
    }
    entry<AppScreen.MainHome.GroupMemberAdd> {
        DesktopMemberInvite(appState, it.groupId, it.code, it.isOnboarding)
    }
    entry<AppScreen.MainHome.SharingStart> {
        DesktopSharingStart(appState, it.groupId, it.presentation)
    }
    entry<AppScreen.MainHome.PlacesList> {
        DesktopPlaces(appState, it.groupId, it.isOnboarding)
    }
    entry<AppScreen.MainHome.PrivacyZonesList> {
        DesktopPrivacyZones(appState, it.groupId, it.isOnboarding)
    }
    entry<AppScreen.MainHome.PrivacyZoneCreate> {
        DesktopCreatePrivacyZone(appState, it.groupId, it.zoneId, it.editStep, it.lat, it.lng)
    }
    entry<AppScreen.MainHome.PrivacyZoneDetail> {
        DesktopPrivacyZoneDetail(appState, it.groupId, it.zoneId)
    }
    entry<AppScreen.MainHome.PlaceDetail> {
        DesktopPlaceDetail(appState, it.groupId, it.placeId)
    }
    entry<AppScreen.MainHome.PlaceAlerts> {
        DesktopPlaceAlerts(appState, it.groupId, it.placeId)
    }
    entry<AppScreen.MainHome.PlaceCreate> { key ->
        DesktopCreatePlace(
            appState = appState,
            groupId = key.groupId,
            placeId = key.placeId,
            editStep = key.editStep,
            lat = key.lat.takeIf { key.lng != null },
            lng = key.lng.takeIf { key.lat != null },
        )
    }
    entry<AppScreen.MainHome.LocationHistoryDelete> {
        DesktopLocationHistoryDelete(appState, it.groupId)
    }
    entry<AppScreen.MainHome.PersonalSpace> {
        DesktopPersonalSpace(appState)
    }
    entry<AppScreen.MainHome.PersonalSpaceSettings> {
        DesktopPersonalSpaceSettings(appState)
    }
    entry<AppScreen.MainHome.PlaceSensitivity> {
        DesktopGenericSettings(appState, remember(it.groupId, it.placeId) {
            DesktopKoin.placeSensitivityVM(it.groupId, it.placeId)
        })
    }
    entry<AppScreen.MainHome.PlaceImprovements> {
        DesktopGenericSettings(appState, remember(it.groupId, it.placeId) {
            DesktopKoin.placeImprovementsVM(it.groupId, it.placeId)
        })
    }
    entry<AppScreen.MainHome.FalseLocations> {
        DesktopGenericSettings(appState, remember(it.groupId, it.placeId) {
            DesktopKoin.falseLocationsVM(it.groupId, it.placeId)
        })
    }
    entry<AppScreen.MainHome.WifiNetworks> {
        DesktopGenericSettings(appState, remember(it.placeId) {
            DesktopKoin.wifiNetworksVM(it.placeId)
        })
    }
}

internal fun EntryProviderScope<NavKey>.desktopSettingsEntries(appState: DesktopAppState) {
    entry<AppScreen.Settings.SettingsRoot> {
        DesktopSettings(appState)
    }
    entry<AppScreen.Settings.ProfileDetails> {
        DesktopAccount(appState)
    }
    entry<AppScreen.Settings.PersonalCodes> {
        DesktopPersonalCodes(appState)
    }
    entry<AppScreen.Settings.BlockList> {
        DesktopBlocklist(appState)
    }
    entry<AppScreen.Settings.UserDevices> {
        DesktopUserDevices(appState)
    }
    entry<AppScreen.Settings.ProfileDetails.EditProfile> {
        DesktopEditProfile(appState)
    }
    entry<AppScreen.Settings.ProfileDetails.ChangeEmail> {
        DesktopSettingsChangeEmail(appState)
    }
    entry<AppScreen.Settings.ProfileDetails.ChangePassword> {
        DesktopChangePassword(appState)
    }
    entry<AppScreen.Settings.ProfileDetails.ConvertAccount> {
        DesktopConvertAccount(appState)
    }
    entry<AppScreen.Settings.Licences> {
        DesktopLicences(appState)
    }
    entry<AppScreen.Settings.AppStatusDebug> {
        DesktopAppStatusDebug(appState)
    }
    entry<AppScreen.Settings.AppStatus> {
        DesktopAppStatus(appState)
    }
    entry<AppScreen.Settings.LocationSettings> {
        DesktopLocationSettings(appState)
    }
    entry<AppScreen.Settings.GeneralInfo> {
        DesktopGeneralInfo(appState)
    }
    entry<AppScreen.Settings.WelcomeOnboarding> {
        val vm = remember { DesktopKoin.welcomeOnboardingVM }
        val step = androidx.compose.runtime.saveable.rememberSaveable {
            mutableStateOf(app.paralino.core.ui.onboarding.welcome.WelcomeOnboardingContent.entries.first())
        }
        app.paralino.core.ui.onboarding.welcome.WelcomeOnboardingScreenCore(
            vm = vm,
            isDemo = true,
            step = step,
            onFinish = { appState.navController.popBackStack() },
        )
    }
    entry<AppScreen.Settings.AppSettings> {
        DesktopAppSettings(appState)
    }
    entry<AppScreen.Settings.AppTheme> {
        DesktopGenericSettings(appState, remember { DesktopKoin.appThemeVM })
    }
    entry<AppScreen.Settings.MeasurementSystem> {
        DesktopGenericSettings(appState, remember { DesktopKoin.measurementSystemVM })
    }
    entry<AppScreen.Settings.NotificationGrouping> {
        DesktopGenericSettings(appState, remember { DesktopKoin.notificationsGroupingVM })
    }
    entry<AppScreen.Settings.MapInteractions> {
        DesktopGenericSettings(appState, remember { DesktopKoin.mapInteractionsVM })
    }
    entry<AppScreen.Settings.PlaceSearch> {
        DesktopGenericSettings(appState, remember { DesktopKoin.placeSearchSettingsVM })
    }
    entry<AppScreen.Settings.PersonalSpaceFeature> {
        DesktopGenericSettings(appState, remember { DesktopKoin.personalSpaceFeatureSettingsVM })
    }
    entry<AppScreen.Settings.NotificationSocket> {
        // Android push-socket service settings; desktop polls instead.
        Scaffold(
            modifier = Modifier.safeDrawingPadding(),
            topBar = {
                DefaultToolbar(
                    title = stringResource(MR.strings.title_settings),
                    navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
                )
            },
        ) {
            DefaultEmptyState(content = "Push notifications are handled by polling on desktop")
        }
    }
    entry<AppScreen.Settings.MapsProvider> {
        DesktopGenericSettings(appState, remember { DesktopKoin.mapsProviderVM })
    }
}

internal fun EntryProviderScope<NavKey>.desktopCommonEntries(appState: DesktopAppState) {
    entry<AppScreen.Common.RawDataScreen> {
        DesktopRawData(appState, it.type)
    }
}

// ---- home wrappers ----

@Composable
private fun DesktopGroupDetail(appState: DesktopAppState, groupId: String?) {
    if (groupId.isNullOrBlank()) {
        DefaultEmptyState(content = stringResource(MR.strings.group_load_error))
        return
    }
    val vm = remember(groupId) { DesktopKoin.groupDetailVM(groupId) }
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = null,
                navigationIcon = { ToolbarButtons.Close { appState.navController.popBackStack() } },
            )
        },
    ) {
        GroupDetailScreenCore(
            appState = appState,
            vm = vm,
            groupId = groupId,
            contentPadding = remember { PaddingValues() },
            openMemberAdd = {
                appState.navController.navigate(AppScreen.MainHome.GroupMemberAdd(groupId = groupId))
            },
            openMap = {
                appState.navController.navigate(
                    AppScreen.MainHome.MainMap(groupId),
                    popUpTo = AppScreen.MainHome.MainMap::class,
                    inclusive = true,
                )
            },
            openPlaces = {
                appState.navController.navigate(AppScreen.MainHome.PlacesList(groupId))
            },
            openPlace = {
                appState.navController.navigate(
                    AppScreen.MainHome.PlaceDetail(groupId = it.groupOrSpaceId.id, placeId = it.itemId),
                )
            },
            openPrivacyZones = {
                appState.navController.navigate(AppScreen.MainHome.PrivacyZonesList(groupId = groupId))
            },
            openPrivacyZone = {
                appState.navController.navigate(
                    AppScreen.MainHome.PrivacyZoneDetail(groupId = it.groupOrSpaceId.id, zoneId = it.itemId),
                )
            },
            openGroupSettings = {
                appState.navController.navigate(AppScreen.MainHome.GroupSettings(groupId))
            },
            openMemberRawData = {
                appState.navController.navigate(
                    AppScreen.Common.RawDataScreen(
                        RawPresentationDataType.GroupMemberPresentation(it),
                    ),
                )
            },
            openSharing = {
                appState.navController.navigate(AppScreen.MainHome.SharingStart(groupId))
            },
            onNavigateBack = { appState.navController.popBackStack() },
            askNotificationPermission = {},
            askLocationService = {},
            askLocationPermission = {},
            askBackgroundLocationPermission = {},
        )
    }
}

@Composable
private fun DesktopGroupSettings(appState: DesktopAppState, groupId: String?) {
    val vm = remember(groupId) { DesktopKoin.groupSettingsVM(groupId.orEmpty()) }
    val groupName by vm.groupNameState.collectAsState(initial = null)
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = groupName ?: stringResource(MR.strings.title_settings),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        GroupSettingsScreenCore(
            appState = appState,
            vm = vm,
            openEditGroup = {
                appState.navController.navigate(AppScreen.MainHome.GroupCreate(vm.groupId))
            },
            openBatteryNotificationsSettings = {
                appState.navController.navigate(
                    AppScreen.MainHome.BatteryNotificationSettings(groupId = vm.groupId),
                )
            },
            onGroupDeleted = {
                appState.navController.navigate(
                    AppScreen.MainHome.MainMap(),
                    popUpTo = AppScreen.MainHome.MainMap::class,
                    inclusive = true,
                )
            },
            openRawDataScreen = {
                appState.navController.navigate(
                    AppScreen.Common.RawDataScreen(
                        RawPresentationDataType.GroupPresentation(vm.groupId),
                    ),
                )
            },
            openLocationHistorySettings = {
                appState.navController.navigate(
                    AppScreen.MainHome.LocationHistoryDelete(groupId = vm.groupId),
                )
            },
        )
    }
}

@Composable
private fun DesktopBatteryNotifications(appState: DesktopAppState, groupId: String) {
    val vm = remember(groupId) { DesktopKoin.batteryNotificationsVM(groupId) }
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.group_settings_battery_notifications_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        BatteryNotificationsScreenCore(
            appState = appState,
            vm = vm,
            contentPadding = it,
        )
    }
}

@Composable
private fun DesktopGroupCreate(appState: DesktopAppState, groupId: String?) {
    val vm = remember(groupId) { DesktopKoin.createGroupVM(groupId) }
    val pickerState = rememberEmojiBottomSheetPickerState()
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = null,
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        GroupCreateScreenCore(
            appState = appState,
            vm = vm,
            onBottomSheetAction = {
                appState.uiScope.launch { pickerState.show(it.emojis) }
            },
            groupUpdated = { newGroupId ->
                if (vm.isGroupCreate()) {
                    appState.navController.navigate(
                        screen = AppScreen.MainHome.GroupMemberAdd(
                            groupId = newGroupId,
                            code = null,
                            isOnboarding = true,
                        ),
                        popUpTo = AppScreen.MainHome.MainMap::class,
                    )
                } else {
                    appState.navController.popBackStack()
                }
            },
        )
    }
    EmojiBottomSheetPicker(
        state = pickerState,
        onClick = {
            vm.onImageSelected(it)
            appState.uiScope.launch { pickerState.hide() }
        },
    )
}

@Composable
private fun DesktopGroupJoinWelcome(appState: DesktopAppState, groupId: String) {
    val vm = remember(groupId) { DesktopKoin.groupJoinWelcomeVM(groupId) }
    Scaffold(modifier = Modifier.safeDrawingPadding()) { paddingValues ->
        GroupJoinWelcomeScreenCore(
            coreUiState = appState,
            vm = vm,
            paddingValues = paddingValues,
            openSharing = {
                appState.navController.navigate(
                    AppScreen.MainHome.SharingStart(
                        groupId = groupId,
                        presentation = SharingStartPresentationType.GROUP_JOIN,
                    ),
                )
            },
            openMap = {
                appState.navController.navigate(
                    AppScreen.MainHome.MainMap(groupId),
                    popUpTo = AppScreen.MainHome.MainMap::class,
                    inclusive = true,
                )
            },
        )
    }
}

@Composable
private fun DesktopMemberInvite(
    appState: DesktopAppState,
    groupId: String?,
    code: String?,
    isOnboarding: Boolean,
) {
    val vm = remember(groupId, code, isOnboarding) {
        DesktopKoin.memberInviteVM(groupId, code, isOnboarding)
    }
    val pickerState = rememberGroupBottomSheetPickerState()
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.invite_connect_screen_title),
                navigationIcon = if (isOnboarding) {
                    null
                } else {
                    { ToolbarButtons.Back { appState.navController.popBackStack() } }
                },
            )
        },
    ) {
        MemberInviteScreenCore(
            appState = appState,
            vm = vm,
            isOnboarding = isOnboarding,
            contentPadding = it,
            onPickGroup = {
                appState.uiScope.launch { pickerState.show(it) }
            },
            onMemberAdded = {
                if (isOnboarding && groupId != null) {
                    appState.navController.navigate(
                        AppScreen.MainHome.PlacesList(groupId = groupId, isOnboarding = isOnboarding),
                    )
                } else {
                    appState.navController.popBackStack()
                }
            },
            onSkipOnboarding = {
                if (groupId != null) {
                    appState.navController.navigate(
                        AppScreen.MainHome.PlacesList(groupId = groupId, isOnboarding = isOnboarding),
                    )
                }
            },
        )
    }
    GroupBottomSheetPicker(
        state = pickerState,
        onClick = {
            when (it) {
                is GroupPickerAction.GroupPicked -> {
                    appState.uiScope.launch { pickerState.hide() }
                    vm.selectGroup(it.group)
                }

                GroupPickerAction.Close -> {
                    appState.uiScope.launch { pickerState.hide() }
                }

                else -> {}
            }
        },
    )
}

@Composable
private fun DesktopSharingStart(
    appState: DesktopAppState,
    groupId: String?,
    presentationType: SharingStartPresentationType,
) {
    val vm = remember(groupId, presentationType) {
        DesktopKoin.sharingStartVM(groupId, presentationType)
    }
    LaunchedEffect(Unit) {
        vm.onEvent(SharingStartScreenUiEvent.ScreenResumed)
    }
    val pickerState = rememberGroupBottomSheetPickerState()
    val isCreateOnboarding = presentationType == SharingStartPresentationType.GROUP_CREATE_ONBOARDING

    fun finishWithSharingScreen(isCreateOnboarding: Boolean) {
        if (isCreateOnboarding) {
            if (vm.isPersonalSpace) {
                appState.navController.popBackStack(
                    popUpTo = AppScreen.MainHome.MainMap::class,
                    inclusive = false,
                )
            } else {
                appState.navController.navigate(
                    AppScreen.MainHome.GroupDetails(groupId = vm.currentGroupId!!),
                    popUpTo = AppScreen.MainHome.MainMap::class,
                )
            }
        } else {
            appState.navController.popBackStack()
        }
    }

    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = if (vm.initialGroupId?.isPersonalSpace == true) {
                    stringResource(resource = MR.strings.personalSpace_tracking_title)
                } else {
                    stringResource(resource = MR.strings.groups_sharing_title)
                },
                navigationIcon = if (isCreateOnboarding) {
                    null
                } else {
                    { ToolbarButtons.Back { appState.navController.popBackStack() } }
                },
            )
        },
    ) {
        SharingStartScreenCore(
            appState = appState,
            vm = vm,
            onSharingStarted = {
                finishWithSharingScreen(isCreateOnboarding = isCreateOnboarding)
            },
            onSkipOnboarding = {
                if (presentationType == SharingStartPresentationType.GROUP_JOIN) {
                    appState.navController.popBackStack()
                } else {
                    finishWithSharingScreen(isCreateOnboarding = true)
                }
            },
            onPickGroup = {
                appState.uiScope.launch { pickerState.show(it) }
            },
            askNotificationPermission = {},
            askLocationService = {},
            askLocationPermission = {},
            askBackgroundLocationPermission = {},
            askBackgroundAccessPermission = {},
            askPushNotificationService = {},
        )
    }

    GroupBottomSheetPicker(
        state = pickerState,
        onClick = {
            when (it) {
                is GroupPickerAction.GroupPicked -> {
                    appState.uiScope.launch { pickerState.hide() }
                    vm.setSelectedGroup(it.group.id)
                }

                GroupPickerAction.Close -> {
                    appState.uiScope.launch { pickerState.hide() }
                }

                else -> {}
            }
        },
    )
}

@Composable
private fun DesktopPlaces(appState: DesktopAppState, groupId: String, isOnboarding: Boolean) {
    val vm = remember(groupId, isOnboarding) { DesktopKoin.placesVM(groupId, isOnboarding) }
    var userScroll by remember { mutableStateOf(true) }
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.places_list_screen_title),
                navigationIcon = if (isOnboarding) {
                    null
                } else {
                    { ToolbarButtons.Back { appState.navController.popBackStack() } }
                },
            )
        },
    ) {
        PlacesScreenCore(
            appState = appState,
            vm = vm,
            userScrollEnabled = userScroll,
            contentPadding = PaddingValues(),
            askNotificationPermission = {},
            addNewPlace = {
                appState.navController.navigate(
                    AppScreen.MainHome.PlaceCreate(groupId = groupId, placeId = null, editStep = null),
                )
            },
            onSkipOnboarding = {
                appState.navController.navigate(
                    AppScreen.MainHome.SharingStart(
                        groupId = groupId,
                        presentation = if (isOnboarding) {
                            SharingStartPresentationType.GROUP_CREATE_ONBOARDING
                        } else {
                            SharingStartPresentationType.FULL
                        },
                    ),
                )
            },
            openPlaceDetails = { place ->
                appState.navController.navigate(
                    AppScreen.MainHome.PlaceDetail(
                        groupId = place.groupOrSpaceId.id,
                        placeId = place.id,
                    ),
                )
            },
            mapContent = { state ->
                SimpleGenericMapComposable(
                    mapsSDKProvider = state.androidMapSDKProvider,
                    markers = state.markers,
                    isSystemInDarkTheme = isSystemInDarkTheme(),
                    fallbackCenterLatLng = null,
                    zoomLevel = 4f,
                    isSatelliteMode = false,
                    canTapOnCircles = true,
                    onMapCameraSettled = {},
                    onMapInteraction = { userScroll = !it },
                    onMapTap = { _, _ -> },
                    onMapLongPress = { _, _ -> },
                )
            },
        )
    }
}

@Composable
private fun DesktopPrivacyZones(appState: DesktopAppState, groupId: String, isOnboarding: Boolean) {
    val vm = remember(groupId, isOnboarding) { DesktopKoin.privacyZonesVM(groupId, isOnboarding) }
    var userScroll by remember { mutableStateOf(true) }
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.privacy_zones_list_screen_title),
                navigationIcon = if (isOnboarding) {
                    null
                } else {
                    { ToolbarButtons.Back { appState.navController.popBackStack() } }
                },
            )
        },
    ) {
        PrivacyZonesScreenCore(
            appState = appState,
            vm = vm,
            userScrollEnabled = userScroll,
            contentPadding = PaddingValues(),
            addNewPrivacyZone = {
                appState.navController.navigate(
                    AppScreen.MainHome.PrivacyZoneCreate(groupId = groupId, zoneId = null),
                )
            },
            onSkipOnboarding = {
                appState.navController.navigate(
                    AppScreen.MainHome.SharingStart(
                        groupId = groupId,
                        presentation = if (isOnboarding) {
                            SharingStartPresentationType.GROUP_CREATE_ONBOARDING
                        } else {
                            SharingStartPresentationType.FULL
                        },
                    ),
                )
            },
            openPrivacyZoneDetails = { zone ->
                appState.navController.navigate(
                    AppScreen.MainHome.PrivacyZoneDetail(
                        groupId = zone.groupOrSpaceId.id,
                        zoneId = zone.id,
                    ),
                )
            },
            mapContent = { state ->
                SimpleGenericMapComposable(
                    mapsSDKProvider = state.androidMapSDKProvider,
                    markers = state.markers,
                    isSystemInDarkTheme = isSystemInDarkTheme(),
                    fallbackCenterLatLng = null,
                    zoomLevel = 4f,
                    isSatelliteMode = false,
                    canTapOnCircles = true,
                    onMapCameraSettled = {},
                    onMapInteraction = { userScroll = !it },
                    onMapTap = { _, _ -> },
                    onMapLongPress = { _, _ -> },
                )
            },
        )
    }
}

@Composable
private fun DesktopCreatePlace(
    appState: DesktopAppState,
    groupId: String,
    placeId: String?,
    editStep: CreatePlaceScreenStep?,
    lat: Double?,
    lng: Double?,
) {
    val vm = remember(groupId, placeId, editStep, lat, lng) {
        DesktopKoin.createPlaceVM(groupId, placeId, editStep, lat, lng)
    }
    val pickerState = rememberEmojiBottomSheetPickerState()
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = when (vm.isNewPlace) {
                    true -> stringResource(MR.strings.places_create_screen_title)
                    false -> stringResource(MR.strings.places_edit_screen_title)
                },
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        CreatePlaceScreenCore(
            appState = appState,
            vm = vm,
            onNavigateBack = { appState.navController.popBackStack() },
            onBottomSheetAction = { screen ->
                appState.uiScope.launch { pickerState.show(screen.emojis) }
            },
            mapContent = { state ->
                DesktopPlaceCreateMap(
                    modifier = Modifier.fillMaxSize(),
                    state = state,
                    onMapTap = { tapLat, tapLng ->
                        vm.onEvent(CreatePlaceScreenUiEvent.OnMapTap(lat = tapLat, lng = tapLng))
                    },
                    onMapLongPress = { tapLat, tapLng ->
                        vm.onEvent(CreatePlaceScreenUiEvent.OnMapTap(lat = tapLat, lng = tapLng))
                    },
                )
            },
        )
    }
    EmojiBottomSheetPicker(
        state = pickerState,
        onClick = {
            vm.onEvent(CreatePlaceScreenUiEvent.OnImageChanged(it))
            appState.uiScope.launch { pickerState.hide() }
        },
    )
}

@Composable
private fun DesktopPlaceCreateMap(
    modifier: Modifier = Modifier,
    state: CreatePlaceScreenState,
    onMapTap: (Double, Double) -> Unit,
    onMapLongPress: (Double, Double) -> Unit,
) {
    val pin = remember(state.lat, state.lng, state.radiusMeters, state.image) {
        if (state.lat != null && state.lng != null) {
            state.makeMapPin()
        } else {
            null
        }
    }
    SimpleGenericMapComposable(
        modifier = modifier,
        mapsSDKProvider = state.androidMapSDKProvider,
        isSystemInDarkTheme = isSystemInDarkTheme(),
        markers = listOfNotNull(pin),
        fallbackCenterLatLng = state.fallbackCenterLatLng?.location,
        zoomLevel = if (state.fallbackCenterLatLng?.isRegion == true) 4f else 10f,
        isSatelliteMode = state.isSatelliteModeActive,
        canTapOnCircles = false,
        onMapCameraSettled = {},
        onMapInteraction = {},
        onMapTap = onMapTap,
        onMapLongPress = onMapLongPress,
    )
}

@Composable
private fun DesktopCreatePrivacyZone(
    appState: DesktopAppState,
    groupId: String,
    zoneId: String?,
    editStep: CreatePrivacyZoneScreenStep?,
    lat: Double?,
    lng: Double?,
) {
    val vm = remember(groupId, zoneId, editStep, lat, lng) {
        DesktopKoin.createPrivacyZoneVM(groupId, zoneId, editStep, lat, lng)
    }
    val pickerState = rememberEmojiBottomSheetPickerState()
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = when (vm.isNewZone) {
                    true -> stringResource(MR.strings.privacy_zones_create_screen_title)
                    false -> stringResource(MR.strings.privacy_zones_edit_screen_title)
                },
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        CreatePrivacyZoneScreenCore(
            appState = appState,
            vm = vm,
            onNavigateBack = { appState.navController.popBackStack() },
            onBottomSheetAction = { screen ->
                appState.uiScope.launch { pickerState.show(screen.emojis) }
            },
            mapContent = { state ->
                DesktopPrivacyZoneCreateMap(
                    modifier = Modifier.fillMaxSize(),
                    state = state,
                    onMapTap = { tapLat, tapLng ->
                        vm.onEvent(CreatePrivacyZoneScreenUiEvent.OnMapTap(tapLat, tapLng))
                    },
                    onMapLongPress = { tapLat, tapLng ->
                        vm.onEvent(CreatePrivacyZoneScreenUiEvent.OnMapTap(tapLat, tapLng))
                    },
                )
            },
        )
    }
    EmojiBottomSheetPicker(
        state = pickerState,
        onClick = {
            vm.onEvent(CreatePrivacyZoneScreenUiEvent.OnImageChanged(it))
            appState.uiScope.launch { pickerState.hide() }
        },
    )
}

@Composable
private fun DesktopPrivacyZoneCreateMap(
    modifier: Modifier = Modifier,
    state: CreatePrivacyZoneScreenState,
    onMapTap: (Double, Double) -> Unit,
    onMapLongPress: (Double, Double) -> Unit,
) {
    val pin = remember(state.lat, state.lng, state.radiusValue.meters, state.image) {
        if (state.lat != null && state.lng != null) {
            state.makeMapPin()
        } else {
            null
        }
    }
    SimpleGenericMapComposable(
        modifier = modifier,
        mapsSDKProvider = state.androidMapSDKProvider,
        isSystemInDarkTheme = isSystemInDarkTheme(),
        markers = listOfNotNull(pin),
        fallbackCenterLatLng = state.fallbackCenterLatLng?.location,
        zoomLevel = if (state.fallbackCenterLatLng?.isRegion == true) 4f else 10f,
        isSatelliteMode = state.isSatelliteModeActive,
        canTapOnCircles = false,
        onMapCameraSettled = {},
        onMapInteraction = {},
        onMapTap = onMapTap,
        onMapLongPress = onMapLongPress,
    )
}

@Composable
private fun DesktopPlaceDetail(appState: DesktopAppState, groupId: String, placeId: String) {
    val vm = remember(groupId, placeId) { DesktopKoin.placeDetailVM(groupId, placeId) }
    var userScroll by remember { mutableStateOf(true) }
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = null,
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        PlaceDetailScreenCore(
            appState = appState,
            vm = vm,
            userScrollEnabled = userScroll,
            contentPadding = remember { PaddingValues() },
            onNavigateBack = { appState.navController.popBackStack() },
            openPlaceRawDataScreen = {
                appState.navController.navigate(
                    AppScreen.Common.RawDataScreen(
                        RawPresentationDataType.GroupPlacePresentation(placeId = placeId),
                    ),
                )
            },
            openPlaceAlertsScreen = {
                appState.navController.navigate(
                    AppScreen.MainHome.PlaceAlerts(groupId = groupId, placeId = placeId),
                )
            },
            openPlaceImprovementsScreen = {
                appState.navController.navigate(
                    AppScreen.MainHome.PlaceImprovements(groupId = groupId, placeId = placeId),
                )
            },
            openPlaceNameEditScreen = {
                appState.navController.navigate(
                    AppScreen.MainHome.PlaceCreate(
                        groupId = groupId,
                        placeId = placeId,
                        editStep = CreatePlaceScreenStep.NAME_AND_IMAGE,
                    ),
                )
            },
            openPlacePositionEditScreen = {
                appState.navController.navigate(
                    AppScreen.MainHome.PlaceCreate(
                        groupId = groupId,
                        placeId = placeId,
                        editStep = CreatePlaceScreenStep.ADDRESS,
                    ),
                )
            },
            mapContent = { state ->
                val pin = remember(state.lat, state.lng, state.radiusMeters, state.image) {
                    if (state.lat != null && state.lng != null) {
                        state.makeMapPin()
                    } else {
                        null
                    }
                }
                SimpleGenericMapComposable(
                    modifier = Modifier.fillMaxSize(),
                    mapsSDKProvider = state.androidMapSDKProvider,
                    isSystemInDarkTheme = isSystemInDarkTheme(),
                    markers = listOfNotNull(pin),
                    fallbackCenterLatLng = null,
                    zoomLevel = 4f,
                    isSatelliteMode = false,
                    canTapOnCircles = true,
                    onMapCameraSettled = {},
                    onMapInteraction = { userScroll = !it },
                    onMapTap = { _, _ -> },
                    onMapLongPress = { _, _ -> },
                )
            },
        )
    }
}

@Composable
private fun DesktopPrivacyZoneDetail(appState: DesktopAppState, groupId: String, zoneId: String) {
    val vm = remember(groupId, zoneId) { DesktopKoin.privacyZoneDetailVM(groupId, zoneId) }
    var userScroll by remember { mutableStateOf(true) }
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = null,
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        PrivacyZoneDetailScreenCore(
            appState = appState,
            vm = vm,
            userScrollEnabled = userScroll,
            contentPadding = remember { PaddingValues() },
            onNavigateBack = { appState.navController.popBackStack() },
            openPrivacyZoneRawDataScreen = {
                appState.navController.navigate(
                    AppScreen.Common.RawDataScreen(
                        RawPresentationDataType.GroupPrivacyZonePresentation(privacyZoneId = zoneId),
                    ),
                )
            },
            openPrivacyZoneNameEditScreen = {
                appState.navController.navigate(
                    AppScreen.MainHome.PrivacyZoneCreate(
                        groupId = groupId,
                        zoneId = zoneId,
                        editStep = CreatePrivacyZoneScreenStep.NAME_SUGGESTION,
                    ),
                )
            },
            openPrivacyZonePositionEditScreen = {
                appState.navController.navigate(
                    AppScreen.MainHome.PrivacyZoneCreate(
                        groupId = groupId,
                        zoneId = zoneId,
                        editStep = CreatePrivacyZoneScreenStep.ADDRESS,
                    ),
                )
            },
            openPrivacyZoneSettingsEditScreen = {
                appState.navController.navigate(
                    AppScreen.MainHome.PrivacyZoneCreate(
                        groupId = groupId,
                        zoneId = zoneId,
                        editStep = CreatePrivacyZoneScreenStep.SETTINGS,
                    ),
                )
            },
            mapContent = { state ->
                val pin = remember(state.lat, state.lng, state.radiusMeters, state.image) {
                    if (state.lat != null && state.lng != null) {
                        state.makeMapPin()
                    } else {
                        null
                    }
                }
                SimpleGenericMapComposable(
                    modifier = Modifier.fillMaxSize(),
                    mapsSDKProvider = state.androidMapSDKProvider,
                    isSystemInDarkTheme = isSystemInDarkTheme(),
                    markers = listOfNotNull(pin),
                    fallbackCenterLatLng = null,
                    zoomLevel = 4f,
                    isSatelliteMode = false,
                    canTapOnCircles = true,
                    onMapCameraSettled = {},
                    onMapInteraction = { userScroll = !it },
                    onMapTap = { _, _ -> },
                    onMapLongPress = { _, _ -> },
                )
            },
        )
    }
}

@Composable
private fun DesktopPlaceAlerts(appState: DesktopAppState, groupId: String, placeId: String) {
    val vm = remember(groupId, placeId) { DesktopKoin.placeDetailVM(groupId, placeId) }
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.place_detail_notification_settings_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        PlaceAlertsSettingsScreenCore(
            appState = appState,
            vm = vm,
            contentPadding = remember { PaddingValues() },
        )
    }
}

@Composable
private fun DesktopLocationHistoryDelete(appState: DesktopAppState, groupId: String) {
    val vm = remember(groupId) { DesktopKoin.locationHistoryDeleteVM(groupId) }
    Scaffold(
        modifier = Modifier
            .background(MaterialTheme.colors.background)
            .safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.history_delete_screen_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        LocationHistoryDeleteScreenCore(
            appState = appState,
            vm = vm,
            onNavigateBack = { appState.navController.popBackStack() },
        )
    }
}

@Composable
private fun DesktopPersonalSpace(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.personalSpaceVM }
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.personalSpace_spaceTitle),
                navigationIcon = { ToolbarButtons.Close { appState.navController.popBackStack() } },
            )
        },
    ) { padding ->
        PersonalSpaceScreenCore(
            appState = appState,
            vm = vm,
            contentPadding = padding,
            openSettings = {
                appState.navController.navigate(AppScreen.MainHome.PersonalSpaceSettings)
            },
            openTimeline = {
                appState.navController.navigate(
                    AppScreen.MainHome.MainMap(UserGroup.groupPersonalDevicesId),
                    popUpTo = AppScreen.MainHome.MainMap::class,
                    inclusive = true,
                )
            },
            openMap = {
                appState.navController.navigate(
                    AppScreen.MainHome.MainMap(UserGroup.groupPersonalDevicesId),
                    popUpTo = AppScreen.MainHome.MainMap::class,
                    inclusive = true,
                )
            },
            openPlaces = {
                appState.navController.navigate(
                    AppScreen.MainHome.PlacesList(groupId = UserGroup.groupPersonalDevicesId),
                )
            },
            openPlace = {
                appState.navController.navigate(
                    AppScreen.MainHome.PlaceDetail(
                        groupId = UserGroup.groupPersonalDevicesId,
                        placeId = it.itemId,
                    ),
                )
            },
            openSharing = {
                appState.navController.navigate(
                    AppScreen.MainHome.SharingStart(UserGroup.groupPersonalDevicesId),
                )
            },
            askNotificationPermission = {},
            askLocationService = {},
            askLocationPermission = {},
            askBackgroundLocationPermission = {},
        )
    }
}

@Composable
private fun DesktopPersonalSpaceSettings(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.personalSpaceSettingsVM }
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.personalSpace_spaceTitle),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        PersonalSpaceSettingsScreenCore(
            appState = appState,
            vm = vm,
            openRawDataScreen = {
                appState.navController.navigate(
                    AppScreen.Common.RawDataScreen(
                        RawPresentationDataType.PersonalSpacePresentation,
                    ),
                )
            },
            openBatteryNotificationsSettings = {
                appState.navController.navigate(
                    AppScreen.MainHome.BatteryNotificationSettings(UserGroup.groupPersonalDevicesId),
                )
            },
            openLocationHistorySettings = {
                appState.navController.navigate(
                    AppScreen.MainHome.LocationHistoryDelete(groupId = UserGroup.groupPersonalDevicesId),
                )
            },
            openMap = {
                appState.navController.navigate(
                    AppScreen.MainHome.MainMap(),
                    popUpTo = AppScreen.MainHome.MainMap::class,
                    inclusive = true,
                )
            },
        )
    }
}

// ---- settings wrappers ----

@Composable
private fun DesktopSettings(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.settingsVM }
    Scaffold(
        modifier = Modifier
            .background(MaterialTheme.colors.background)
            .safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.title_settings),
                navigationIcon = { ToolbarButtons.Close { appState.navController.popBackStack() } },
            )
        },
    ) {
        SettingsScreenCore(
            appState = appState,
            viewModel = vm,
            onShareApp = {
                DesktopKoin.deviceApiProvider.copyToClipboard(it)
            },
            openConvertAccount = {
                appState.navController.navigate(AppScreen.Settings.ProfileDetails.ConvertAccount)
            },
            openProfileDetails = {
                appState.navController.navigate(AppScreen.Settings.ProfileDetails)
            },
            openPersonalCodes = {
                appState.navController.navigate(AppScreen.Settings.PersonalCodes)
            },
            openBlockList = {
                appState.navController.navigate(AppScreen.Settings.BlockList)
            },
            openGeneralInfo = {
                appState.navController.navigate(AppScreen.Settings.GeneralInfo)
            },
            openStatus = {
                appState.navController.navigate(AppScreen.Settings.AppStatus)
            },
            openAppSettings = {
                appState.navController.navigate(AppScreen.Settings.AppSettings)
            },
            openLocationSettings = {
                appState.navController.navigate(AppScreen.Settings.LocationSettings)
            },
            askNotificationPermission = {},
            onShareCode = {
                DesktopKoin.deviceApiProvider.copyToClipboard(it)
            },
        )
    }
}

@Composable
private fun DesktopPersonalCodes(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.personalCodeVM }
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.settings_section_personal_code_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        PersonalCodeScreenCore(
            appState = appState,
            vm = vm,
            askNotificationPermission = {},
            onShare = { DesktopKoin.deviceApiProvider.copyToClipboard(it) },
        )
    }
}

@Composable
private fun DesktopAccount(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.settingsVM }
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.settings_section_account_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        AccountScreenCore(
            appState = appState,
            viewModel = vm,
            openConvertAccount = {
                appState.navController.navigate(AppScreen.Settings.ProfileDetails.ConvertAccount)
            },
            openProfileRawScreen = {
                appState.navController.navigate(
                    AppScreen.Common.RawDataScreen(RawPresentationDataType.UserPresentation),
                )
            },
            openEditProfile = {
                appState.navController.navigate(AppScreen.Settings.ProfileDetails.EditProfile)
            },
            openBlockList = {
                appState.navController.navigate(AppScreen.Settings.BlockList)
            },
            openUserDevices = {
                appState.navController.navigate(AppScreen.Settings.UserDevices)
            },
            openChangeEmail = {
                appState.navController.navigate(AppScreen.Settings.ProfileDetails.ChangeEmail)
            },
            openChangePassword = {
                appState.navController.navigate(AppScreen.Settings.ProfileDetails.ChangePassword)
            },
            askNotificationPermission = {},
            onShare = {
                DesktopKoin.deviceApiProvider.copyToClipboard(it)
            },
        )
    }
}

@Composable
private fun DesktopEditProfile(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.editProfileVM }
    val pickerState = rememberEmojiBottomSheetPickerState()
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.settings_account_edit_profile),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        app.paralino.core.ui.settings.profile.EditProfileScreen(
            appState = appState,
            vm = vm,
            onBottomSheetAction = {
                appState.uiScope.launch { pickerState.show(it.emojis) }
            },
            onExit = { appState.navController.popBackStack() },
        )
    }
    EmojiBottomSheetPicker(
        state = pickerState,
        onClick = {
            vm.onImageSelected(it)
            appState.uiScope.launch { pickerState.hide() }
        },
    )
}

@Composable
private fun DesktopSettingsChangeEmail(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.changeEmailVM }
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.settings_account_edit_email),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        ChangeEmailScreenCore(
            appState = appState,
            vm = vm,
            // Parity with Android/iOS settings variants: don't pop here —
            // email verification flips the account state and the root
            // graph switches on its own.
            onNavigateBack = {},
        )
    }
}

@Composable
private fun DesktopChangePassword(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.changePasswordVM }
    val canNavigateBack by vm.canNavigateBack.collectAsState(initial = true)
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.settings_account_edit_password),
                navigationIcon = {
                    ToolbarButtons.Back {
                        if (canNavigateBack) appState.navController.popBackStack()
                    }
                },
            )
        },
    ) {
        ChangePasswordScreenCore(
            appState = appState,
            vm = vm,
            onNavigateBack = {
                if (canNavigateBack) {
                    appState.navController.popBackStack()
                }
            },
        )
    }
}

@Composable
private fun DesktopConvertAccount(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.convertAccountVM }
    val canNavigateBack by vm.canNavigateBack.collectAsState(initial = true)
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.settings_account_guest_convert),
                navigationIcon = {
                    ToolbarButtons.Back {
                        if (canNavigateBack) appState.navController.popBackStack()
                    }
                },
            )
        },
    ) {
        ConvertAccountScreenCore(
            appState = appState,
            vm = vm,
            contentPadding = it,
            onNavigateBack = {
                if (canNavigateBack) {
                    appState.navController.popBackStack()
                }
            },
        )
    }
}

@Composable
private fun DesktopUserDevices(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.userDevicesVM }
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.settings_account_devices_screen_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) { padding ->
        UserDevicesScreenCore(
            appState = appState,
            vm = vm,
            contentPadding = padding,
        )
    }
}

@Composable
private fun DesktopBlocklist(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.blocklistVM }
    Scaffold(
        modifier = Modifier.safeDrawingPadding().fillMaxSize(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.blocklist_screen_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        BlocklistScreenCore(
            appState = appState,
            vm = vm,
            paddingValues = it,
        )
    }
}

@Composable
private fun DesktopLicences(appState: DesktopAppState) {
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.setting_title_libraries),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        LicencesScreenCore(
            coreUiState = appState,
            contentPadding = it,
        )
    }
}

@Composable
private fun DesktopAppStatusDebug(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.appStatusDebugVM }
    Scaffold(
        modifier = Modifier.safeDrawingPadding().fillMaxSize(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.setting_status_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        AppStatusDebugScreenCore(
            appState = appState,
            vm = vm,
            paddingValues = it,
        )
    }
}

@Composable
private fun DesktopAppStatus(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.appStatusVM }
    Scaffold(
        modifier = Modifier.safeDrawingPadding().fillMaxSize(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.setting_status_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        AppStatusScreenCore(
            appState = appState,
            vm = vm,
            paddingValues = it,
            askNotificationPermission = {},
            askLocationService = {},
            askLocationPermission = {},
            askBackgroundLocationPermission = {},
            askBackgroundAccessPermission = {},
            askPushNotificationService = {},
            openLocationSettings = {
                appState.navController.navigate(AppScreen.Settings.LocationSettings)
            },
            openDebugLogs = {
                appState.navController.navigate(AppScreen.Settings.AppStatusDebug)
            },
        )
    }
}

@Composable
private fun DesktopLocationSettings(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.locationSettingsVM }
    Scaffold(
        modifier = Modifier.safeDrawingPadding().fillMaxSize(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.setting_location_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        LocationSettingsScreenCore(
            coreUiState = appState,
            vm = vm,
            paddingValues = it,
            openWifiNetworks = {
                appState.navController.navigate(AppScreen.MainHome.WifiNetworks(placeId = null))
            },
        )
    }
}

@Composable
private fun DesktopGeneralInfo(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.generalInfoVM }
    Scaffold(
        modifier = Modifier.background(MaterialTheme.colors.background).safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(MR.strings.title_settings),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) { padding ->
        GeneralInfoScreenCore(
            appState = appState,
            vm = vm,
            paddingValues = padding,
            onLicencesClick = {
                appState.navController.navigate(AppScreen.Settings.Licences)
            },
            onShowOnboarding = {
                appState.navController.navigate(AppScreen.Settings.WelcomeOnboarding)
            },
            onContactSupport = {
                runCatching {
                    java.awt.Desktop.getDesktop().browse(
                        java.net.URI("mailto:${BackendResourceIDs.supportEmail}?subject=Paralino%20support"),
                    )
                }
            },
            onSaveRecoveryKitFile = { content ->
                runCatching {
                    val chooser = javax.swing.JFileChooser()
                    chooser.selectedFile = java.io.File("whereabouts-recovery-kit.txt")
                    if (chooser.showSaveDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                        chooser.selectedFile.writeText(content)
                    }
                }
            },
            onPrintRecoveryKit = { content ->
                runCatching {
                    val job = java.awt.print.PrinterJob.getPrinterJob()
                    val lines = content.lines().flatMap { line ->
                        if (line.length <= 96) listOf(line) else line.chunked(96)
                    }
                    val linesPerPage = 58
                    job.setJobName("Whereabouts recovery kit")
                    job.setPrintable { graphics, pageFormat, pageIndex ->
                        val start = pageIndex * linesPerPage
                        if (start >= lines.size) {
                            return@setPrintable java.awt.print.Printable.NO_SUCH_PAGE
                        }
                        val g2 = graphics as java.awt.Graphics2D
                        g2.translate(pageFormat.imageableX, pageFormat.imageableY)
                        g2.font = java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 8)
                        lines.drop(start).take(linesPerPage).forEachIndexed { index, line ->
                            g2.drawString(line, 18f, 24f + index * 11f)
                        }
                        java.awt.print.Printable.PAGE_EXISTS
                    }
                    if (job.printDialog()) {
                        job.print()
                    }
                }
            },
        )
    }
}

@Composable
private fun DesktopAppSettings(appState: DesktopAppState) {
    val vm = remember { DesktopKoin.appSettingsVM }
    Scaffold(
        modifier = Modifier.safeDrawingPadding().fillMaxSize(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.title_settings),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        AppSettingsScreenCore(
            vm = vm,
            appState = appState,
            paddingValues = it,
            onAppThemeClick = {
                appState.navController.navigate(AppScreen.Settings.AppTheme)
            },
            onMeasurementSystemClick = {
                appState.navController.navigate(AppScreen.Settings.MeasurementSystem)
            },
            onNotificationGroupingClick = {
                appState.navController.navigate(AppScreen.Settings.NotificationGrouping)
            },
            onMapInteractionsClick = {
                appState.navController.navigate(AppScreen.Settings.MapInteractions)
            },
            onNavigationAppClick = {},
            onPlaceSearchSettingsClick = {
                appState.navController.navigate(AppScreen.Settings.PlaceSearch)
            },
            onPersonalSpaceSettingsClick = {
                appState.navController.navigate(AppScreen.Settings.PersonalSpaceFeature)
            },
            onNotificationSocketSettingsClick = {
                appState.navController.navigate(AppScreen.Settings.NotificationSocket)
            },
            onMapSourceSettingsClick = {
                appState.navController.navigate(AppScreen.Settings.MapsProvider)
            },
            onSystemNotificationSettingsClick = {},
        )
    }
}

@Composable
private fun DesktopGenericSettings(
    appState: DesktopAppState,
    vm: app.paralino.core.presentation.settings.generic.BaseGenericSettingViewModel,
) {
    val screenTitle by vm.screenTitle.collectAsState(initial = null)
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = screenTitle ?: vm.initialScreenTitle,
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        GenericSettingsScreenCore(
            coreUiState = appState,
            vm = vm,
            paddingValues = remember { PaddingValues() },
            mapContent = { state ->
                key(state.keyId) {
                    SimpleGenericMapComposable(
                        mapsSDKProvider = state.mapSDKProvider,
                        isSystemInDarkTheme = state.isDarkMode ?: isSystemInDarkTheme(),
                        markers = state.markers,
                        fallbackCenterLatLng = state.centerLocation,
                        zoomLevel = state.zoomLevel,
                        isSatelliteMode = false,
                        canTapOnCircles = true,
                        onMapCameraSettled = {},
                        onMapInteraction = {
                            vm.onEvent(
                                GenericSettingsScreenUiEvent.OnMapInteraction(isTouchingMap = it),
                            )
                        },
                        onMapTap = { _, _ -> },
                        onMapLongPress = { _, _ -> },
                    )
                }
            },
            openNotificationSocketChannelSettings = {},
            askNotificationPermission = {},
            askBackgroundAccessPermission = {},
            applyAppTheme = {},
            applyDarkThemeStyle = {},
            openScreen = { destination ->
                appState.navController.navigate(
                    when (destination) {
                        is GenericSettingsDestination.FalseLocations -> AppScreen.MainHome.FalseLocations(
                            groupId = destination.groupId,
                            placeId = destination.placeId,
                        )
                        is GenericSettingsDestination.WifiNetworks -> AppScreen.MainHome.WifiNetworks(
                            placeId = destination.placeId,
                        )
                        is GenericSettingsDestination.PlaceSensitivity -> AppScreen.MainHome.PlaceSensitivity(
                            groupId = destination.groupId,
                            placeId = destination.placeId,
                        )
                    },
                )
            },
        )
    }
}

@Composable
private fun DesktopRawData(appState: DesktopAppState, type: RawPresentationDataType) {
    val vm = remember(type) { DesktopKoin.rawDataVM(type) }
    Scaffold(
        modifier = Modifier.safeDrawingPadding(),
        topBar = {
            DefaultToolbar(
                title = stringResource(resource = MR.strings.raw_data_screen_title),
                navigationIcon = { ToolbarButtons.Back { appState.navController.popBackStack() } },
            )
        },
    ) {
        RawDataScreenCore(
            appState = appState,
            vm = vm,
            paddingValues = it,
        )
    }
}
