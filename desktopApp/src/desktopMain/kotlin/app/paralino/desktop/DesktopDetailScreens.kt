package app.paralino.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.paralino.core.models.Payload
import app.paralino.core.models.Resource
import app.paralino.core.models.base.asGroupOrSpaceId
import app.paralino.core.models.data
import app.paralino.core.models.location.LatLng
import app.paralino.core.presentation.common.AlertDialogAction
import app.paralino.core.presentation.common.PlaceListItemData
import app.paralino.core.presentation.groups.add_member.MemberInviteScreenEvent
import app.paralino.core.presentation.map.MapHomeScreenState
import app.paralino.core.presentation.map.MapHomeScreenUiEvent
import app.paralino.core.presentation.map.MapHomeViewModel
import app.paralino.core.presentation.map.MapScreenViewSourceType
import app.paralino.core.presentation.paralinoid.PersonalCodeScreenUiEvent
import app.paralino.core.presentation.places.create.CreatePlaceScreenEvent
import app.paralino.core.presentation.places.create.CreatePlaceScreenState
import app.paralino.core.presentation.places.create.CreatePlaceScreenUiEvent
import app.paralino.core.presentation.places.create.CreatePlaceViewModel
import app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneScreenEvent
import app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneScreenUiEvent
import app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneViewModel
import app.paralino.core.ui.components.dialogs.Show
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

// Concrete desktop detail screens for MapHome events that would
// navigate on mobile. Lists render from the already-synced
// MapHomeViewModel state; writes go through the real view models.

sealed interface DesktopDetail {
    data object Settings : DesktopDetail
    data object PersonalCodes : DesktopDetail
    data object GroupPicker : DesktopDetail
    data class Places(val groupId: String) : DesktopDetail
    data class PrivacyZones(val groupId: String) : DesktopDetail
    data class CreatePlace(val groupId: String, val location: LatLng?) : DesktopDetail
    data class CreatePrivacyZone(val groupId: String, val location: LatLng?) : DesktopDetail
    data class ZoneInfo(val item: PlaceListItemData) : DesktopDetail
    data class GroupDetails(val groupId: String) : DesktopDetail
    data class Invite(val groupId: String) : DesktopDetail
    data class Sharing(val groupId: String) : DesktopDetail
}

@Composable
fun DesktopDetailHost(
    detail: DesktopDetail,
    readyState: MapHomeScreenState.Ready?,
    mapVm: MapHomeViewModel,
    onBack: () -> Unit,
    onNavigate: (DesktopDetail) -> Unit,
    onNotice: (String) -> Unit,
    onLoggedOut: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Button(onClick = onBack) { Text("← Back") }
        when (val current = detail) {
            DesktopDetail.Settings -> DetailSettings(onLoggedOut = onLoggedOut)
            DesktopDetail.PersonalCodes -> DetailPersonalCodes()
            DesktopDetail.GroupPicker -> DetailGroupPicker(
                readyState = readyState,
                onPick = {
                    mapVm.onEvent(MapHomeScreenUiEvent.SwitchViewSource(it))
                    onBack()
                },
                onNewGroup = { mapVm.onEvent(MapHomeScreenUiEvent.TryCreateGroup) },
            )

            is DesktopDetail.Places -> DetailZoneList(
                title = "Places",
                items = readyState?.places.orEmpty(),
                onCreate = { onNavigate(DesktopDetail.CreatePlace(current.groupId, null)) },
                onItemClick = { onNavigate(DesktopDetail.ZoneInfo(it)) },
            )

            is DesktopDetail.PrivacyZones -> DetailZoneList(
                title = "Privacy zones",
                items = readyState?.privacyZones.orEmpty(),
                onCreate = { onNavigate(DesktopDetail.CreatePrivacyZone(current.groupId, null)) },
                onItemClick = { onNavigate(DesktopDetail.ZoneInfo(it)) },
            )

            is DesktopDetail.CreatePlace -> DetailCreatePlace(
                groupId = current.groupId,
                location = current.location,
                onDone = onBack,
                onNotice = onNotice,
            )

            is DesktopDetail.CreatePrivacyZone -> DetailCreatePrivacyZone(
                groupId = current.groupId,
                location = current.location,
                onDone = onBack,
                onNotice = onNotice,
            )

            is DesktopDetail.ZoneInfo -> DetailZoneInfo(item = current.item)

            is DesktopDetail.GroupDetails -> DetailGroupDetails(
                readyState = readyState,
                groupId = current.groupId,
                onInvite = { onNavigate(DesktopDetail.Invite(current.groupId)) },
                onSharing = { onNavigate(DesktopDetail.Sharing(current.groupId)) },
            )

            is DesktopDetail.Invite -> DetailInvite(groupId = current.groupId, onDone = onBack)
            is DesktopDetail.Sharing -> DetailSharing(
                groupId = current.groupId,
                isSharing = readyState?.selectedSharingContract != null,
                locationId = readyState?.allMembersOrDevices
                    ?.firstOrNull { it.memberState.isCurrentUser }
                    ?.singleLocation?.locationId,
                onDone = onBack,
            )
        }
    }
}

@Composable
private fun DetailSettings(onLoggedOut: () -> Unit) {
    val scope = rememberCoroutineScope()
    var loggingOut by remember { mutableStateOf(false) }
    val localUser by DesktopKoin.userRepo.localUser.collectAsState()
    val email = localUser.data?.email

    Text("Settings", style = MaterialTheme.typography.h5)
    email?.let { Text("Signed in as $it") }
    Text("Server: ${System.getenv("PARALINO_SERVER_URL") ?: "http://127.0.0.1:8100"}")
    Text("Paralino desktop 1.0.0 (Linux)")
    Text("Location: ${if (System.getenv("PARALINO_LAT") != null) "env override" else "XDG portal (GeoClue) with env fallback"}")

    if (loggingOut) {
        CircularProgressIndicator()
    } else {
        Button(onClick = {
            loggingOut = true
            scope.launch {
                runCatching { DesktopKoin.logoutUseCase.fullLogout(logoutLocallyOnError = true) }
                onLoggedOut()
            }
        }) { Text("Log out") }
    }
}

@Composable
internal fun DetailPersonalCodes() {
    val vm = remember { DesktopKoin.personalCodeVM }
    val state by vm.uiState.collectAsState()

    LaunchedEffect(vm) {
        vm.events.collectLatest { /* snackbars handled via text below */ }
    }

    Text("Your personal code", style = MaterialTheme.typography.h5)
    val active = state.activeCode
    if (active != null) {
        Text(active.code, style = MaterialTheme.typography.h4)
        Text("Share this code so a group admin can invite you.")
        Button(onClick = { vm.onEvent(PersonalCodeScreenUiEvent.CopyPersonalCode) }) {
            Text("Copy code")
        }
        Button(onClick = { vm.onEvent(PersonalCodeScreenUiEvent.DisableCode) }) {
            Text("Disable code")
        }
    } else {
        Text("No active code yet.")
    }
    if (state.canCreateAlternativeId) {
        Button(onClick = { vm.onEvent(PersonalCodeScreenUiEvent.CreateCode) }) {
            Text("Create code")
        }
    }
    state.inactiveCodes.forEach { Text("Inactive: ${it.code}") }

    state.alertDialog?.Show {
        // DialogAction carries the tapped action; confirm = disable.
        vm.onEvent(PersonalCodeScreenUiEvent.DisableCodeConfirm)
    }
}

@Composable
private fun DetailGroupPicker(
    readyState: MapHomeScreenState.Ready?,
    onPick: (MapScreenViewSourceType) -> Unit,
    onNewGroup: () -> Unit,
) {
    val groupsState by DesktopKoin.groupLocalDataSource.allGroupsState.collectAsState()
    Text("Groups", style = MaterialTheme.typography.h5)

    if (readyState?.isPersonalSpaceEnabled == true) {
        Button(onClick = { onPick(MapScreenViewSourceType.PersonalSpace) }) {
            Text("Personal space")
        }
    }
    (groupsState as? Resource.Ready)?.data?.forEach { metadata ->
        Row(modifier = Modifier.padding(vertical = 4.dp)) {
            Button(onClick = {
                onPick(MapScreenViewSourceType.DefaultGroupOrSpace(metadata.id.asGroupOrSpaceId()))
            }) {
                Text("${metadata.name} (${metadata.memberCount})")
            }
        }
    }
    Button(onClick = onNewGroup) { Text("New group") }
}

@Composable
private fun DetailZoneList(
    title: String,
    items: List<PlaceListItemData>,
    onCreate: () -> Unit,
    onItemClick: (PlaceListItemData) -> Unit,
) {
    Text(title, style = MaterialTheme.typography.h5)
    if (items.isEmpty()) {
        Text("Nothing here yet.")
    }
    items.forEach { item ->
        Button(
            onClick = { onItemClick(item) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
        ) {
            Text("${item.name} · ${item.radiusMeters} m")
        }
    }
    Button(onClick = onCreate) { Text("Create") }
}

@Composable
private fun DetailZoneInfo(item: PlaceListItemData) {
    Text(item.name, style = MaterialTheme.typography.h5)
    Text("Type: ${item.type}")
    Text("Radius: ${item.radiusMeters} m")
    Text("Center: ${item.lat ?: "—"}, ${item.lng ?: "—"}")
    if (item.private) Text("Private place")
}

@Composable
private fun DetailCreatePlace(
    groupId: String,
    location: LatLng?,
    onDone: () -> Unit,
    onNotice: (String) -> Unit,
) {
    val vm: CreatePlaceViewModel = remember(groupId, location) {
        DesktopKoin.createPlaceVM(groupId, null, null, location?.lat, location?.lng)
    }
    val payload by vm.uiState.collectAsState()
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vm) {
        vm.events.collectLatest { event ->
            when (event) {
                CreatePlaceScreenEvent.PlaceUpdated -> onDone()
                CreatePlaceScreenEvent.MissingLocation -> notice = "No location yet — wait for a fix or long-press the map."
                CreatePlaceScreenEvent.MissingInfo -> notice = "Name is required."
                CreatePlaceScreenEvent.RequestKeyboardFocusOnAddressInput -> notice = null
                null -> {}
            }
        }
    }

    Text("Create place", style = MaterialTheme.typography.h5)
    notice?.let { Text(it) }
    when (val current = payload) {
        is Payload.Success -> {
            val data = current.data
            OutlinedTextField(
                value = data.name,
                onValueChange = { vm.onEvent(CreatePlaceScreenUiEvent.OnNameChanged(it)) },
                label = { Text("Place name") },
                singleLine = true,
                isError = data.hasNameError,
            )
            Text("Center: ${data.lat ?: "—"}, ${data.lng ?: "—"}")
            Text("Radius: ${data.radiusMeters} m")
            Row {
                CreatePlaceScreenState.radiusSteps.forEachIndexed { index, meters ->
                    if (index % 6 == 0 || meters == data.radiusMeters) {
                        Button(onClick = {
                            vm.onEvent(CreatePlaceScreenUiEvent.OnRadiusChanged(meters))
                        }) { Text("$meters") }
                    }
                }
            }
            if (data.actionLoading) {
                CircularProgressIndicator()
            } else {
                Button(onClick = { vm.onEvent(CreatePlaceScreenUiEvent.CreatePlace) }) {
                    Text("Save place")
                }
            }
            data.alertDialog?.Show {
                vm.onEvent(CreatePlaceScreenUiEvent.DialogAction(AlertDialogAction(data.alertDialog!!, it)))
            }
        }

        else -> CircularProgressIndicator()
    }
}

@Composable
private fun DetailCreatePrivacyZone(
    groupId: String,
    location: LatLng?,
    onDone: () -> Unit,
    onNotice: (String) -> Unit,
) {
    val vm: CreatePrivacyZoneViewModel = remember(groupId, location) {
        DesktopKoin.createPrivacyZoneVM(groupId, null, null, location?.lat, location?.lng)
    }
    val payload by vm.uiState.collectAsState()
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vm) {
        vm.events.collectLatest { event ->
            when (event) {
                CreatePrivacyZoneScreenEvent.ZoneUpdated -> onDone()
                CreatePrivacyZoneScreenEvent.MissingLocation -> notice = "No location yet — wait for a fix or long-press the map."
                CreatePrivacyZoneScreenEvent.MissingInfo -> notice = "Name is required."
                CreatePrivacyZoneScreenEvent.RequestKeyboardFocusOnAddressInput -> notice = null
                null -> {}
            }
        }
    }

    Text("Create privacy zone", style = MaterialTheme.typography.h5)
    notice?.let { Text(it) }
    when (val current = payload) {
        is Payload.Success -> {
            val data = current.data
            OutlinedTextField(
                value = data.name,
                onValueChange = { vm.onEvent(CreatePrivacyZoneScreenUiEvent.OnNameChanged(it)) },
                label = { Text("Zone name") },
                singleLine = true,
                isError = data.hasNameError,
            )
            Text("Center: ${data.lat ?: "—"}, ${data.lng ?: "—"}")
            Text("Radius: ${data.radiusValue.meters} m")
            Row {
                data.radiusPresets.forEachIndexed { index, preset ->
                    Button(onClick = {
                        vm.onEvent(CreatePrivacyZoneScreenUiEvent.OnRadiusChanged(index))
                    }) { Text("${preset.meters}") }
                }
            }
            Button(onClick = { vm.onEvent(CreatePrivacyZoneScreenUiEvent.CreatePrivacyZone) }) {
                Text("Save zone")
            }
            data.alertDialog?.Show {
                vm.onEvent(
                    CreatePrivacyZoneScreenUiEvent.DialogAction(
                        AlertDialogAction(data.alertDialog!!, it),
                    ),
                )
            }
        }

        else -> CircularProgressIndicator()
    }
}

@Composable
private fun DetailGroupDetails(
    readyState: MapHomeScreenState.Ready?,
    groupId: String,
    onInvite: () -> Unit,
    onSharing: () -> Unit,
) {
    Text("Group details", style = MaterialTheme.typography.h5)
    if (readyState == null || readyState.groupOrSpaceId.id != groupId) {
        Text("Group $groupId")
        Text("Open it on the map to see members here.")
        return
    }
    Text(readyState.groupOrSpaceName, style = MaterialTheme.typography.h6)
    Text("${readyState.userCount} members · ${readyState.places.size} places · ${readyState.privacyZones.size} privacy zones")
    Text("Members", style = MaterialTheme.typography.h6)
    readyState.allMembersOrDevices.forEach { member ->
        val displayName = member.memberState.name.takeIf { it.isNotBlank() }
            ?: member.singleLocation?.name
            ?: "Device"
        Text("• $displayName${if (member.memberState.isCurrentUser) " (you)" else ""}")
    }
    Button(onClick = onInvite) { Text("Invite member") }
    Button(onClick = onSharing) { Text("Sharing settings") }
}

@Composable
private fun DetailInvite(groupId: String, onDone: () -> Unit) {
    val vm = remember(groupId) { DesktopKoin.memberInviteVM(groupId) }
    val state by vm.uiState.collectAsState()

    LaunchedEffect(vm) {
        vm.events.collectLatest { event ->
            if (event is MemberInviteScreenEvent.MemberAdded) onDone()
        }
    }

    Text("Invite member", style = MaterialTheme.typography.h5)
    OutlinedTextField(
        value = state.code,
        onValueChange = { vm.codeChanged(it) },
        label = { Text("Personal code") },
        singleLine = true,
        isError = state.hasInputError,
    )
    state.loadedState?.let { loaded ->
        Text("Found: ${loaded.userName}")
    }
    if (state.actionLoading) {
        CircularProgressIndicator()
    } else {
        Button(onClick = { vm.addOrLoadMember() }) {
            Text(if (state.loadedState == null) "Look up code" else "Add to group")
        }
    }
    state.alertDialog?.Show {
        vm.onEvent(
            app.paralino.core.presentation.groups.add_member.MemberInviteScreenUiEvent.DialogAction(
                AlertDialogAction(state.alertDialog!!, it),
            ),
        )
    }
}

@Composable
internal fun DetailSharing(
    groupId: String,
    isSharing: Boolean,
    locationId: String?,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    Text("Location sharing", style = MaterialTheme.typography.h5)
    Text(if (isSharing) "Sharing is active for this group." else "Sharing is not active for this group.")
    message?.let { Text(it) }

    if (busy) {
        CircularProgressIndicator()
    } else if (isSharing) {
        Button(onClick = {
            busy = true
            scope.launch {
                runCatching {
                    val gid = groupId.asGroupOrSpaceId()
                    if (locationId != null) {
                        DesktopKoin.clearLocationUseCase.clearLocation(gid, locationId).firstOrNull()
                    }
                    DesktopKoin.locationSharingManager.stopSharing(gid, deleteContract = true)
                }.onFailure { message = "Stop failed: ${it.message}" }
                busy = false
                onDone()
            }
        }) { Text("Stop sharing") }
    } else {
        Button(onClick = {
            busy = true
            scope.launch {
                runCatching { startDesktopSharing(groupId) }
                    .onFailure { message = "Start failed: ${it.message}" }
                busy = false
                onDone()
            }
        }) { Text("Start sharing") }
    }
}
