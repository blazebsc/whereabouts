package app.paralino.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import app.paralino.core.models.Payload
import app.paralino.core.models.Resource
import app.paralino.core.models.base.asGroupOrSpaceId
import app.paralino.core.models.data
import app.paralino.core.models.location.LatLng
import app.paralino.core.models.settings.MapsSDKProvider
import app.paralino.core.presentation.common.AlertDialogAction
import app.paralino.core.presentation.groups.edit.CreateGroupScreenEvent
import app.paralino.core.presentation.groups.edit.CreateGroupScreenUiEvent
import app.paralino.core.presentation.groups.edit.CreateGroupViewModel
import app.paralino.core.presentation.history.LocationHistoryScreenEvent
import app.paralino.core.presentation.history.LocationHistoryUiEvent
import app.paralino.core.presentation.map.BottomSheetPosition
import app.paralino.core.presentation.map.MapHomeScreenEvent
import app.paralino.core.presentation.map.MapHomeScreenState
import app.paralino.core.presentation.map.MapHomeScreenUiEvent
import app.paralino.core.presentation.map.MapHomeViewModel
import app.paralino.core.presentation.map.MapPinData
import app.paralino.core.presentation.map.MapPinType
import app.paralino.core.presentation.map.MapScreenViewSourceType
import app.paralino.core.presentation.map.asReady
import app.paralino.core.presentation.onboarding.AccountOnboardingContent
import app.paralino.core.presentation.onboarding.AccountOnboardingScreenEvent
import app.paralino.core.presentation.onboarding.AccountOnboardingScreenUiEvent
import app.paralino.core.presentation.onboarding.AccountOnboardingUiEvent
import app.paralino.core.presentation.onboarding.AccountOnboardingViewModel
import app.paralino.core.ui.rememberCoreUiState
import app.paralino.core.ui.components.MessageDispatcherEffect
import app.paralino.core.ui.components.dialogs.Show
import app.paralino.core.ui.history.LocationHistoryMapCardUi
import app.paralino.core.ui.map.MainMapSheet
import app.paralino.core.ui.map.MapHomeElementMainCards
import app.paralino.core.ui.map.MapHomeScreenElements
import app.paralino.core.ui.map.rememberSwipeableSheetState
import app.paralino.core.ui.theme.LocalScreenDimensionType
import kotlinx.coroutines.flow.collectLatest
import org.maplibre.compose.camera.CameraAnimation
import org.maplibre.compose.camera.CameraFit
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.toDpPadding
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Point
import org.maplibre.spatialk.geojson.Polygon
import org.maplibre.spatialk.geojson.Position
import java.awt.Desktop
import java.net.URI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds

// ponytail: desktop home is a stripped copy of the Android/iOS assembly —
// map + common elements + sheet, no group picker/history controllers.
// Secondary screens surface as a notice bar instead of full flows.

/** Keyless satellite: ESRI World Imagery raster, same as Android. */
private const val KEYLESS_SATELLITE_STYLE = """{
  "version": 8,
  "name": "Whereabouts Satellite",
  "sources": {
    "esri-imagery": {
      "type": "raster",
      "tiles": ["https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"],
      "tileSize": 256,
      "attribution": "Imagery © Esri, Maxar, Earthstar Geographics"
    }
  },
  "layers": [
    { "id": "esri-imagery", "type": "raster", "source": "esri-imagery" }
  ]
}"""

@Composable
fun DesktopHome(onLoggedOut: () -> Unit = {}) {
    val onboardingVM = remember { DesktopKoin.onboardingVM }
    val onboardingState by onboardingVM.uiState.collectAsState()
    var showCreateGroup by remember { mutableStateOf(false) }

    when (val state = onboardingState) {
        is Resource.Ready -> {
            if (showCreateGroup) {
                DesktopCreateGroup(onDone = { showCreateGroup = false })
            } else if (state.data.canDisplayMap) {
                DesktopMapHome(onLoggedOut = onLoggedOut)
            } else {
                DesktopOnboarding(
                    vm = onboardingVM,
                    step = state.data.onboardingStep,
                    personalCode = state.data.personalCode?.code,
                    onOpenCreateGroup = { showCreateGroup = true },
                )
            }
        }

        else -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

@Composable
private fun DesktopOnboarding(
    vm: AccountOnboardingViewModel,
    step: AccountOnboardingContent?,
    personalCode: String?,
    onOpenCreateGroup: () -> Unit,
) {
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vm) {
        vm.events.collectLatest { event ->
            when (event) {
                is AccountOnboardingScreenEvent.OpenGroupCreate -> onOpenCreateGroup()
                is AccountOnboardingScreenEvent.SharePersonalCode -> {
                    DesktopKoin.deviceApiProvider.copyToClipboard(event.code)
                    notice = "Personal code copied: ${event.code}"
                }

                is AccountOnboardingScreenEvent.OpenSharingStart ->
                    notice = "Sharing setup coming soon on desktop"

                is AccountOnboardingScreenEvent.OpenGroupJoinWelcome ->
                    notice = "Joined group ${event.groupId}"

                AccountOnboardingScreenEvent.OpenPersonalCodes ->
                    notice = "Personal codes coming soon on desktop"

                AccountOnboardingScreenEvent.AskNotificationPermission ->
                    notice = "Notifications are enabled on desktop"

                null -> {}
            }
        }
    }

    fun send(event: AccountOnboardingUiEvent) {
        vm.onEvent(AccountOnboardingScreenUiEvent.OnboardingStep(event))
    }

    Column(modifier = Modifier.padding(32.dp)) {
        Text("Welcome to Paralino", style = MaterialTheme.typography.h5)
        notice?.let { Text(it, modifier = Modifier.padding(vertical = 8.dp)) }

        when (step) {
            AccountOnboardingContent.GroupOnboardingIntro -> {
                Text("Share live locations with your group — privately, end-to-end encrypted.")
                Button(onClick = { send(AccountOnboardingUiEvent.ConfirmOnboarding) }) { Text("Next") }
            }

            AccountOnboardingContent.GroupChoice -> {
                Text("Create a group, or join one with a personal code.")
                Button(onClick = { send(AccountOnboardingUiEvent.SelectCreateGroup) }) { Text("Create group") }
                Button(onClick = { send(AccountOnboardingUiEvent.SelectJoinGroup) }) { Text("Join with code") }
                Button(onClick = { send(AccountOnboardingUiEvent.SkipOnboarding) }) { Text("Later") }
            }

            AccountOnboardingContent.GroupCreate -> {
                Text("Create your group — you'll be the admin.")
                Button(onClick = { send(AccountOnboardingUiEvent.ConfirmOnboarding) }) { Text("Continue") }
                Button(onClick = { send(AccountOnboardingUiEvent.SkipOnboarding) }) { Text("Someone invited me") }
            }

            is AccountOnboardingContent.ParalinoID -> {
                Text("Share your personal code so a group admin can invite you.")
                personalCode?.let { Text("Your code: $it", style = MaterialTheme.typography.h6) }
                if (step.didShareCode) {
                    Text("Waiting for an invite…")
                    if (step.canCloseWaiting) {
                        Button(onClick = { send(AccountOnboardingUiEvent.ConfirmOnboarding) }) { Text("Explore app") }
                    }
                } else {
                    Button(onClick = { send(AccountOnboardingUiEvent.SharePersonalCode) }) { Text("Copy code") }
                    Button(onClick = { send(AccountOnboardingUiEvent.ConfirmOnboarding) }) { Text("Next") }
                }
                Button(onClick = { send(AccountOnboardingUiEvent.SkipOnboarding) }) { Text("I'm starting a group instead") }
            }

            AccountOnboardingContent.PushNotifications -> {
                Text("Get notified about group activity.")
                Button(onClick = { send(AccountOnboardingUiEvent.ConfirmOnboarding) }) { Text("Next") }
                Button(onClick = { send(AccountOnboardingUiEvent.SkipOnboarding) }) { Text("Not now") }
            }

            AccountOnboardingContent.PrivacyZonesIntro -> {
                Text("Privacy zones hide your location in places you choose.")
                Button(onClick = { send(AccountOnboardingUiEvent.ConfirmOnboarding) }) { Text("OK") }
            }

            null -> Text("Loading…")
        }
    }
}

@Composable
private fun DesktopCreateGroup(onDone: () -> Unit) {
    val vm: CreateGroupViewModel = remember { DesktopKoin.createGroupVM(null) }
    val state by vm.uiState.collectAsState()

    LaunchedEffect(vm) {
        vm.events.collectLatest { event ->
            if (event is CreateGroupScreenEvent.GroupUpdated) {
                // ponytail: desktop skips the sharing-start screen — start
                // sharing with SharingStart defaults right after creation.
                runCatching { startDesktopSharing(event.groupId) }
                    .onFailure { println("DESKTOP sharing start failed: $it") }
                onDone()
            }
        }
    }

    Column(modifier = Modifier.padding(32.dp)) {
        Text("Create group", style = MaterialTheme.typography.h5)
        when (val payload = state) {
            is Payload.Success -> {
                val data = payload.data
                OutlinedTextField(
                    value = data.name,
                    onValueChange = { vm.onEvent(CreateGroupScreenUiEvent.OnGroupNameChange(it)) },
                    label = { Text("Group name") },
                    singleLine = true,
                    isError = data.hasNameError,
                )
                data.suggestions.forEach { suggestion ->
                    Button(onClick = {
                        vm.onEvent(CreateGroupScreenUiEvent.OnGroupSuggestionClicked(suggestion))
                    }) { Text(suggestion.name) }
                }
                if (data.isLoading) {
                    CircularProgressIndicator()
                } else {
                    Button(onClick = { vm.onEvent(CreateGroupScreenUiEvent.CreateGroup) }) {
                        Text("Create group")
                    }
                }
                Button(onClick = onDone) { Text("Cancel") }
            }

            else -> CircularProgressIndicator()
        }
    }
}

suspend fun startDesktopSharing(groupId: String) {
    val contract = app.paralino.core.models.location.LocationSharingContract(
        groupOrSpaceId = groupId.asGroupOrSpaceId(),
        endTimeUTCPreference = app.paralino.core.models.location.LocationSharingContract.forDuration(
            app.paralino.core.utils.SharingDurationPreset.premiumPresets.last(),
        ),
        endTimeUTCOverride = null,
        shareBattery = true,
        shareSpeed = true,
        shareElevation = true,
        shareNetwork = true,
        shareDeviceStatus = true,
        approximateLocationInMeters = null,
        saveToHistory = true,
        isNotifyOthersOn = false,
        isRealtimeUpdatesOn = true,
        sharingDurationPreset = app.paralino.core.utils.SharingDurationPreset.premiumPresets.last(),
        isEnabled = true,
    )
    DesktopKoin.registerDevice.registerDevice(
        groupId = contract.groupOrSpaceId,
        deviceName = null,
        contract = contract,
        notifyOthers = false,
        isRetry = false,
    )
    app.paralino.core.provider.KoinDesktop.Instances.locationSharingManager.startSharing(contract)
    val perf = DesktopKoin.locationPerformanceManager
    perf.resetTimestamps()
    perf.locationBoostRequested(
        performanceType = app.paralino.core.models.location.LocationPerformanceType.HIGH,
        groupId = contract.groupOrSpaceId,
        from = "desktop sharing started",
    )
    println("DESKTOP sharing started for group $groupId")
}

@Composable
private fun DesktopMapHome(onLoggedOut: () -> Unit = {}) {
    val vm: MapHomeViewModel = remember { DesktopKoin.mapHomeVM }
    val appState = rememberCoreUiState()
    var notice by remember { mutableStateOf<String?>(null) }
    // PARALINO_DETAIL=settings|personalcode|grouppicker opens a detail
    // screen on launch (automated verification on this box).
    var detail by remember {
        mutableStateOf(
            when (System.getenv("PARALINO_DETAIL")) {
                "settings" -> DesktopDetail.Settings
                "personalcode" -> DesktopDetail.PersonalCodes
                "grouppicker" -> DesktopDetail.GroupPicker
                else -> null
            },
        )
    }
    var showCreateGroup by remember { mutableStateOf(false) }

    if (showCreateGroup) {
        DesktopCreateGroup(onDone = { showCreateGroup = false })
        return
    }

    MessageDispatcherEffect(vm, appState)

    // Android sends this from its lifecycle effect: without UI-focus the
    // VM never pings its refresh flow and the state stays Empty forever.
    LaunchedEffect(vm) {
        vm.onEvent(MapHomeScreenUiEvent.UiLifecycleChange(active = true))
    }
    androidx.compose.runtime.DisposableEffect(vm) {
        onDispose { vm.onEvent(MapHomeScreenUiEvent.UiLifecycleChange(active = false)) }
    }

    val uiState by vm.uiState.collectAsState()
    val historyUiState by vm.historyUiState.collectAsState()
    val readyState by rememberUpdatedState(uiState.asReady())
    val density = LocalDensity.current

    val sheetState = rememberSwipeableSheetState(
        initialValue = BottomSheetPosition.HIDDEN,
        collapsedAnchorBottomPaddingPixels = 0f,
        bottomScreenCornerRadius = vm.deviceApiProvider.deviceCornerRadius(),
        confirmValueChange = { it != BottomSheetPosition.HIDDEN },
    )

    // ponytail: desktop has no group-picker sheet/nav — map events that
    // would navigate on mobile become a notice (create-group is wired).
    LaunchedEffect(vm) {
        vm.events.collectLatest { event ->
            when (event) {
                MapHomeScreenEvent.OpenGroupCreateScreen -> showCreateGroup = true
                is MapHomeScreenEvent.OpenCreatePlace ->
                    detail = DesktopDetail.CreatePlace(event.groupId, event.location)

                is MapHomeScreenEvent.OpenCreatePrivacyZone ->
                    detail = DesktopDetail.CreatePrivacyZone(event.groupId, event.location)

                is MapHomeScreenEvent.OpenGroupDetails ->
                    detail = DesktopDetail.GroupDetails(event.groupId)

                is MapHomeScreenEvent.OpenGroupPicker ->
                    detail = DesktopDetail.GroupPicker

                is MapHomeScreenEvent.OpenPlaceDetails ->
                    detail = readyState?.places?.firstOrNull { it.id == event.placeId.toString() }
                        ?.let { DesktopDetail.ZoneInfo(it) }
                        ?: DesktopDetail.Settings

                is MapHomeScreenEvent.OpenPrivacyZoneDetails ->
                    detail = readyState?.privacyZones?.firstOrNull { it.id == event.zoneId.toString() }
                        ?.let { DesktopDetail.ZoneInfo(it) }
                        ?: DesktopDetail.Settings

                is MapHomeScreenEvent.OpenPlaces ->
                    detail = DesktopDetail.Places(event.groupId)

                is MapHomeScreenEvent.OpenPrivacyZones ->
                    detail = DesktopDetail.PrivacyZones(event.groupId)

                is MapHomeScreenEvent.OpenMemberInviteScreen ->
                    detail = DesktopDetail.Invite(event.groupId)

                MapHomeScreenEvent.OpenSettings -> detail = DesktopDetail.Settings
                is MapHomeScreenEvent.OpenSharingStart ->
                    detail = DesktopDetail.Sharing(event.groupId)
                is MapHomeScreenEvent.OpenExternalNavigation -> openInBrowser(event.lat, event.lng)
                MapHomeScreenEvent.OpenPersonalSpace -> vm.onEvent(MapHomeScreenUiEvent.SwitchToPersonalSpace)
                is MapHomeScreenEvent.ShowPlanLimitAlert -> notice = "Plan limit reached"
                MapHomeScreenEvent.OpenMapProviderSettings -> notice = "Map provider settings coming soon on desktop"
                MapHomeScreenEvent.AskNotificationPermission -> notice = "Notifications are enabled on desktop"
                MapHomeScreenEvent.AskLocationServices -> notice = "Location is provided by this device"
                MapHomeScreenEvent.AskLocationPermission -> notice = "Location permission granted (desktop)"
                MapHomeScreenEvent.AskBackgroundLocationPermission -> notice = "Desktop shares while the app is running"
                MapHomeScreenEvent.OpenPersonalCodes -> detail = DesktopDetail.PersonalCodes
                is MapHomeScreenEvent.SharePersonalCode -> {
                    DesktopKoin.deviceApiProvider.copyToClipboard(event.content)
                    notice = "Copied to clipboard"
                }

                is MapHomeScreenEvent.OpenGroupJoinWelcome -> notice = "Joined group ${event.groupId}"
                MapHomeScreenEvent.TriggerSos -> notice = "SOS not available on desktop"
                is MapHomeScreenEvent.SetCheckIn -> notice = event.text ?: "Check-in cleared"
                null -> {}
            }
        }
    }

    LaunchedEffect(vm) {
        vm.historyEvents.collectLatest { event ->
            when (event) {
                LocationHistoryScreenEvent.NavigateBack ->
                    vm.onEvent(MapHomeScreenUiEvent.CloseLocationHistory)

                is LocationHistoryScreenEvent.OpenNavigation -> openInBrowser(event.event.lat, event.event.lng)
                LocationHistoryScreenEvent.OpenHistorySettings -> detail = DesktopDetail.Settings
                is LocationHistoryScreenEvent.OpenRawDataScreen -> notice = "Raw data coming soon on desktop"
                is LocationHistoryScreenEvent.OpenCreatePlace ->
                    detail = DesktopDetail.CreatePlace(event.groupId, event.location)

                is LocationHistoryScreenEvent.OpenCreatePrivacyZone ->
                    detail = DesktopDetail.CreatePrivacyZone(event.groupId, event.location)
                null -> {}
            }
        }
    }

    rememberSaveable {
        vm.onEvent(
            MapHomeScreenUiEvent.SwitchViewSource(
                MapScreenViewSourceType.DefaultGroupOrSpace(null),
            ),
        )
        ""
    }

    val bottomOffset by remember {
        derivedStateOf {
            density.run {
                try {
                    sheetState.offset.toDp()
                } catch (e: Exception) {
                    0.dp
                }
            }
        }
    }

    uiState.alertDialog?.Show {
        vm.onEvent(MapHomeScreenUiEvent.DialogAction(AlertDialogAction(uiState.alertDialog!!, it)))
    }
    historyUiState?.alertDialog?.Show {
        vm.onEvent(LocationHistoryUiEvent.DialogAction(AlertDialogAction(historyUiState!!.alertDialog!!, it)))
    }

    val currentDetail = detail
    if (currentDetail != null) {
        DesktopDetailHost(
            detail = currentDetail,
            readyState = readyState,
            mapVm = vm,
            onBack = { detail = null },
            onNavigate = { detail = it },
            onNotice = { notice = it },
            onLoggedOut = onLoggedOut,
        )
        return
    }

    MainMapSheet(
        appState = appState,
        swipeableState = sheetState,
        screenPaddingValues = PaddingValues(0.dp),
        mapUiState = uiState,
        onEvent = vm::onEvent,
        screenContent = {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                LaunchedEffect(maxWidth, maxHeight, readyState?.mapHomeScreenFocusType?.asLocationHistory) {
                    vm.onEvent(MapHomeScreenUiEvent.OnScreenDensityChange(maxWidth, maxHeight))
                    vm.onEvent(LocationHistoryUiEvent.OnScreenDensityChange(maxWidth, maxHeight))
                }

                var cardHeight by remember { mutableStateOf(0.dp) }

                DesktopMap(
                    readyState = readyState,
                    historyActive = historyUiState != null,
                    sheetVisible = sheetState.currentValue != BottomSheetPosition.HIDDEN,
                    onEvent = vm::onEvent,
                    onHistoryEvent = vm::onEvent,
                )

                val isTopHeaderVisible = if (historyUiState != null) {
                    !historyUiState!!.canCollapseMapHeader
                } else {
                    !uiState.canCollapseMapHeader
                }

                MapHomeScreenElements(
                    modifier = Modifier,
                    state = uiState,
                    isTopHeaderControlVisible = isTopHeaderVisible,
                    isActionRowControlVisible = sheetState.currentValue.order <= BottomSheetPosition.COLLAPSED.order,
                    screenPaddingValues = PaddingValues(16.dp),
                    containerHeight = maxHeight,
                    bottomOffset = bottomOffset,
                    isSheetHidden = sheetState.currentValue == BottomSheetPosition.HIDDEN,
                    sheetFullProgress = sheetState.progress(
                        from = BottomSheetPosition.COLLAPSED,
                        to = BottomSheetPosition.EXPANDED,
                    ),
                    onEvent = vm::onEvent,
                    bottomCards = { sheetPeekHeight ->
                        if (historyUiState != null) {
                            LocationHistoryMapCardUi(
                                uiState = historyUiState!!,
                                isSmallScreenSize = LocalScreenDimensionType.current.maxHeightDp.value < 850,
                                cardHeight = { cardHeight = it },
                                onEvent = vm::onEvent,
                            )
                        } else {
                            MapHomeElementMainCards(
                                readyState = readyState,
                                screenPaddingValues = PaddingValues(16.dp),
                                sheetPeekHeight = sheetPeekHeight,
                                cardHeight = { cardHeight = it },
                                onEvent = vm::onEvent,
                            )
                        }
                    },
                )

                notice?.let { text ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 64.dp)
                            .background(MaterialTheme.colors.surface)
                            .padding(12.dp),
                    ) {
                        Text(text)
                    }
                }
            }
        },
    )
}

private fun openInBrowser(lat: Double, lng: Double) {
    runCatching {
        Desktop.getDesktop().browse(URI("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng"))
    }
}

@Composable
private fun DesktopMap(
    readyState: MapHomeScreenState.Ready?,
    historyActive: Boolean,
    sheetVisible: Boolean,
    onEvent: (MapHomeScreenUiEvent) -> Unit,
    onHistoryEvent: (LocationHistoryUiEvent) -> Unit,
) {
    val markers = if (historyActive) emptyList() else readyState?.visibleMarkers.orEmpty()
    val styleUri = remember(readyState?.isSatelliteModeActive) {
        val provider = readyState?.androidMapSDKProvider as? MapsSDKProvider.MAPLIBRE
            ?: MapsSDKProvider.MAPLIBRE.MAPLIBRE_FREE()
        provider.lightStyleUri(isSatelliteMaps = false)
    }
    val baseStyle = if (readyState?.isSatelliteModeActive == true) {
        BaseStyle.Json(KEYLESS_SATELLITE_STYLE)
    } else {
        BaseStyle.Uri(styleUri)
    }

    val defaultCenter = remember {
        Position(
            longitude = System.getenv("PARALINO_LNG")?.toDoubleOrNull() ?: -21.87029427813266,
            latitude = System.getenv("PARALINO_LAT")?.toDoubleOrNull() ?: 64.18097463676938,
        )
    }

    val mapState = rememberMapState(
        baseStyle = baseStyle,
        initialCameraPosition = CameraPosition(center = defaultCenter, zoom = 13.0),
    ) {
        markers.forEach { marker ->
            DesktopMarker(marker = marker, onClick = { onEvent(MapHomeScreenUiEvent.OnMarkerClick(it)) })
        }
    }

    // ponytail: refit only when group/focus/marker-set changes, not on
    // every pin move (markers arrive async after first composition).
    val markerIds = remember(readyState?.visibleMarkers) {
        readyState?.visibleMarkers?.map { it.markerId }?.toSet()
    }
    LaunchedEffect(readyState?.groupOrSpaceId, readyState?.mapHomeScreenFocusType, markerIds, sheetVisible, mapState) {
        val toFit = markersForFocus(readyState) ?: markers
        if (toFit.isNotEmpty()) {
            mapState.animateCameraToBounds(
                boundingBox = boundsOf(toFit),
                fit = CameraFit(
                    fitPadding = PaddingValues(
                        start = 80.dp,
                        end = 80.dp,
                        top = 120.dp,
                        // ponytail: fixed sheet clearance instead of
                        // Android's progress-derived content padding.
                        bottom = if (sheetVisible) 420.dp else 80.dp,
                    ).toDpPadding(LayoutDirection.Ltr),
                ),
                animation = CameraAnimation.Fly { duration = 800.milliseconds },
            )
        }
    }

    MaplibreMap(modifier = Modifier.fillMaxSize(), state = mapState)
}

private fun markersForFocus(readyState: MapHomeScreenState.Ready?): List<MapPinData>? {
    val focusedId = readyState?.trackingMarker?.markerId ?: return null
    return readyState.visibleMarkers.filter { it.markerId == focusedId }.takeIf { it.isNotEmpty() }
}

private fun boundsOf(markers: List<MapPinData>): BoundingBox {
    var minLat = Double.POSITIVE_INFINITY
    var minLng = Double.POSITIVE_INFINITY
    var maxLat = Double.NEGATIVE_INFINITY
    var maxLng = Double.NEGATIVE_INFINITY
    markers.forEach { marker ->
        val acc = marker.accuracy.toDouble().takeIf { it > 0 } ?: 50.0
        val dLat = acc / 111_320.0
        val dLng = acc / (111_320.0 * cos(Math.toRadians(marker.lat)).coerceAtLeast(0.01))
        minLat = minOf(minLat, marker.lat - dLat)
        maxLat = maxOf(maxLat, marker.lat + dLat)
        minLng = minOf(minLng, marker.lng - dLng)
        maxLng = maxOf(maxLng, marker.lng + dLng)
    }
    // Avoid degenerate bounds for a single point.
    if (maxLat - minLat < 0.001) { minLat -= 0.0005; maxLat += 0.0005 }
    if (maxLng - minLng < 0.001) { minLng -= 0.0005; maxLng += 0.0005 }
    return BoundingBox(west = minLng, south = minLat, east = maxLng, north = maxLat)
}

@Composable
private fun DesktopMarker(marker: MapPinData, onClick: (MapPinData) -> Unit) {
    // ponytail: circle pins instead of Android's compose-rendered bitmap icons.
    val color = when (marker.pinType) {
        MapPinType.MEMBER -> Color(0xFF1565C0)
        MapPinType.PLACE -> Color(0xFF2E7D32)
        MapPinType.PRIVACY_ZONE -> Color(0xFF616161)
    }.copy(alpha = if (marker.active) 1f else 0.45f)

    if (marker.shouldShowApproximateCircle && marker.accuracy > 0f) {
        val polygon = remember(marker.lat, marker.lng, marker.accuracy) {
            accuracyPolygon(LatLng(marker.lat, marker.lng), marker.accuracy.toDouble())
        }
        val circleSource = rememberGeoJsonSource(data = remember(polygon) { GeoJsonData.Features(polygon) })
        FillLayer(
            id = "accuracy-${marker.markerId}",
            source = circleSource,
            color = const(color.copy(alpha = 0.18f)),
            outlineColor = const(color.copy(alpha = 0.5f)),
        )
    }

    val source = rememberGeoJsonSource(
        data = remember(marker.lat, marker.lng) {
            GeoJsonData.Features(Point(longitude = marker.lng, latitude = marker.lat))
        },
    )
    CircleLayer(
        id = "marker-${marker.markerId}",
        source = source,
        color = const(color),
        radius = const(if (marker.focused) 9.dp else 7.dp),
        strokeColor = const(Color.White),
        strokeWidth = const(if (marker.focused) 2.dp else 1.dp),
        onClick = {
            onClick(marker)
            org.maplibre.compose.interaction.ClickResult.Consume
        },
    )
}

private fun accuracyPolygon(center: LatLng, radiusMeters: Double, points: Int = 48): Polygon {
    val ring = mutableListOf<Position>()
    val cosLat = cos(Math.toRadians(center.lat)).coerceAtLeast(0.01)
    repeat(points) { index ->
        val angle = 2 * Math.PI * index / points
        ring.add(
            Position(
                longitude = center.lng + (radiusMeters * cos(angle)) / (111_320.0 * cosLat),
                latitude = center.lat + (radiusMeters * sin(angle)) / 111_320.0,
            ),
        )
    }
    ring.add(ring.first())
    return Polygon(coordinates = listOf(ring))
}
