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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
import app.paralino.core.models.base.asGroupOrSpaceId
import app.paralino.core.presentation.login.LoginScreenUiEvent
import app.paralino.core.presentation.login.LoginScreenUiType
import app.paralino.core.presentation.login.LoginViewModel
import app.paralino.core.presentation.login.LoggedOutViewModel
import app.paralino.core.ui.login.WelcomeScreen
import app.paralino.core.ui.theme.AppTheme
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import app.paralino.core.models.data
import app.paralino.core.repo.api.runAndWait
import org.koin.core.parameter.parametersOf

// Held for process lifetime so the single-instance file lock stays taken.
private var instanceLockChannel: java.nio.channels.FileChannel? = null
private var instanceLock: java.nio.channels.FileLock? = null

object DesktopKoin : KoinComponent {
    val loggedOutVM: LoggedOutViewModel get() = get()
    fun loginVM(type: LoginScreenUiType): LoginViewModel = get { parametersOf(type) }
    val coreAppManager: app.paralino.core.CoreAppManager get() = get()
    val deviceApiProvider: app.paralino.core.provider.IDeviceApiProvider get() = get()
    val remoteConfig: app.paralino.core.repo.base.RemoteConfigRepository get() = get()
    val onboardingVM: app.paralino.core.presentation.onboarding.AccountOnboardingViewModel get() = get()
    val mapHomeVM: app.paralino.core.presentation.map.MapHomeViewModel get() = get()
    fun createGroupVM(groupId: String?): app.paralino.core.presentation.groups.edit.CreateGroupViewModel =
        get { parametersOf(groupId) }
    val userRepo: app.paralino.core.repo.user.UserRepository get() = get()
    val registerDevice: app.paralino.core.domain.location.RegisterDeviceForSharingUseCase get() = get()
    val locationPerformanceManager: app.paralino.core.repo.location.LocationPerformanceManager get() = get()
    val groupLocalDataSource: app.paralino.core.repo.group.UserGroupLocalDataSource get() = get()
    val locationUploadEngine: app.paralino.core.domain.location.LocationUploadEngine get() = get()
    val oneTimeLocationProvider: app.paralino.core.provider.IOneTimeLocationProvider get() = get()
    val locationSharingManager: app.paralino.core.repo.LocationSharingManager get() = get()
    val personalCodeVM: app.paralino.core.presentation.paralinoid.PersonalCodeViewModel get() = get()
    val logoutUseCase: app.paralino.core.domain.user.LogoutUseCase get() = get()
    val clearLocationUseCase: app.paralino.core.domain.location.ClearUserLocationUseCase get() = get()
    fun createPlaceVM(
        groupId: String,
        placeId: String?,
        editStep: app.paralino.core.presentation.places.create.CreatePlaceScreenStep?,
        lat: Double?,
        lng: Double?,
    ): app.paralino.core.presentation.places.create.CreatePlaceViewModel =
        get { parametersOf(groupId, placeId, editStep, lat, lng) }

    fun createPrivacyZoneVM(
        groupId: String,
        zoneId: String?,
        editStep: app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneScreenStep?,
        lat: Double?,
        lng: Double?,
    ): app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneViewModel =
        get { parametersOf(groupId, zoneId, editStep, lat, lng) }

    fun memberInviteVM(
        groupId: String?,
        code: String? = null,
        isOnboarding: Boolean = false,
    ): app.paralino.core.presentation.groups.add_member.MemberInviteViewModel =
        get { parametersOf(groupId, code, isOnboarding) }

    val preRefreshUseCase: app.paralino.core.domain.group.GroupPreRefreshUseCase get() = get()
    suspend fun preRefresh(groupId: String) = preRefreshUseCase.refreshGroupWithMembers(groupId)
    val memberDeviceKeyRotation: app.paralino.core.domain.crypto.group.IMemberDeviceKeyRotation get() = get()
    val memberCryptoKeyRotation: app.paralino.core.domain.crypto.group.IMemberCryptoKeyRotation get() = get()
    val cryptoKEKRepo: app.paralino.core.domain.crypto.group.CryptoKEKLocalRepository get() = get()
    fun groupDetailVM(groupId: String): app.paralino.core.presentation.groups.detail.GroupDetailViewModel =
        get { parametersOf(groupId) }
    fun groupSettingsVM(groupId: String): app.paralino.core.presentation.groups.settings.GroupSettingsViewModel =
        get { parametersOf(groupId) }
    fun batteryNotificationsVM(groupId: String): app.paralino.core.presentation.groups.settings.BatteryNotificationsViewModel =
        get { parametersOf(groupId) }
    fun placesVM(groupId: String, isOnboarding: Boolean): app.paralino.core.presentation.places.list.PlacesViewModel =
        get { parametersOf(groupId, isOnboarding) }
    fun placeDetailVM(groupId: String, placeId: String): app.paralino.core.presentation.places.detail.PlaceDetailViewModel =
        get { parametersOf(groupId, placeId) }
    fun privacyZonesVM(groupId: String, isOnboarding: Boolean): app.paralino.core.presentation.privacyzones.list.PrivacyZonesViewModel =
        get { parametersOf(groupId, isOnboarding) }
    fun privacyZoneDetailVM(groupId: String, zoneId: String): app.paralino.core.presentation.privacyzones.detail.PrivacyZoneDetailViewModel =
        get { parametersOf(groupId, zoneId) }
    fun sharingStartVM(
        groupId: String?,
        presentation: app.paralino.core.presentation.share.SharingStartPresentationType,
    ): app.paralino.core.presentation.share.SharingStartViewModel =
        get { parametersOf(groupId, presentation) }
    fun groupJoinWelcomeVM(groupId: String): app.paralino.core.presentation.onboarding.GroupJoinWelcomeViewModel =
        get { parametersOf(groupId) }
    fun locationHistoryDeleteVM(groupId: String): app.paralino.core.presentation.history.LocationHistoryDeleteViewModel =
        get { parametersOf(groupId) }
    fun rawDataVM(type: app.paralino.core.models.settings.RawPresentationDataType): app.paralino.core.presentation.rawdata.RawDataPresentationViewModel =
        get { parametersOf(type) }
    fun placeSensitivityVM(groupId: String, placeId: String): app.paralino.core.presentation.places.detail.PlaceSensitivityViewModel =
        get { parametersOf(groupId, placeId) }
    fun placeImprovementsVM(groupId: String, placeId: String): app.paralino.core.presentation.places.detail.PlaceImprovementsViewModel =
        get { parametersOf(groupId, placeId) }
    fun falseLocationsVM(groupId: String, placeId: String): app.paralino.core.presentation.places.detail.FalseLocationsViewModel =
        get { parametersOf(groupId, placeId) }
    fun wifiNetworksVM(placeId: String?): app.paralino.core.presentation.places.detail.WifiNetworksViewModel =
        get { parametersOf(placeId) }
    val settingsVM: app.paralino.core.presentation.settings.SettingsViewModel get() = get()
    val appSettingsVM: app.paralino.core.presentation.settings.generic.AppSettingsViewModel get() = get()
    val generalInfoVM: app.paralino.core.presentation.settings.general.GeneralInfoViewModel get() = get()
    val locationSettingsVM: app.paralino.core.presentation.settings.location.LocationSettingsViewModel get() = get()
    val appStatusVM: app.paralino.core.presentation.settings.status.AppStatusViewModel get() = get()
    val appStatusDebugVM: app.paralino.core.presentation.settings.appstatus.AppStatusDebugViewModel get() = get()
    val blocklistVM: app.paralino.core.presentation.settings.blocklist.BlocklistViewModel get() = get()
    val userDevicesVM: app.paralino.core.presentation.settings.userdevices.UserDevicesViewModel get() = get()
    val changePasswordVM: app.paralino.core.presentation.settings.passwordchange.ChangePasswordViewModel get() = get()
    val convertAccountVM: app.paralino.core.presentation.settings.convertaccount.ConvertAccountViewModel get() = get()
    val personalSpaceVM: app.paralino.core.presentation.personal_space.PersonalSpaceViewModel get() = get()
    val personalSpaceSettingsVM: app.paralino.core.presentation.personal_space.settings.PersonalSpaceSettingsViewModel get() = get()
    val appThemeVM: app.paralino.core.presentation.settings.generic.AppThemeViewModel get() = get()
    val measurementSystemVM: app.paralino.core.presentation.settings.generic.MeasurementSystemViewModel get() = get()
    val notificationsGroupingVM: app.paralino.core.presentation.settings.generic.NotificationsGroupingViewModel get() = get()
    val mapInteractionsVM: app.paralino.core.presentation.settings.generic.maps.MapInteractionsViewModel get() = get()
    val placeSearchSettingsVM: app.paralino.core.presentation.settings.generic.PlaceSearchSettingsViewModel get() = get()
    val personalSpaceFeatureSettingsVM: app.paralino.core.presentation.settings.generic.PersonalSpaceFeatureSettingsViewModel get() = get()
    val mapsProviderVM: app.paralino.core.presentation.settings.generic.maps.MapsProviderViewModel get() = get()
    val refreshEverything: app.paralino.core.domain.user.RefreshEverythingUseCase get() = get()
    val mainVM: app.paralino.core.presentation.main.MainViewModel get() = get()
    val appPrefs: app.paralino.core.db.AppPrefs get() = get()
    val editProfileVM: app.paralino.core.presentation.settings.editprofile.EditProfileViewModel get() = get()
    val verifyEmailVM: app.paralino.core.presentation.login.emailverify.VerifyEmailViewModel get() = get()
    val passwordConfirmationVM: app.paralino.core.presentation.login.password_confirmation.PasswordConfirmationViewModel get() = get()
    val recoverKeysVM: app.paralino.core.presentation.login.recover.RecoverKeysViewModel get() = get()
    val changeEmailVM: app.paralino.core.presentation.settings.emailchange.ChangeEmailViewModel get() = get()
    val welcomeOnboardingVM: app.paralino.core.presentation.onboarding.WelcomeOnboardingViewModel get() = get()
    val functionsApi: app.paralino.core.repo.api.IFunctionsApi get() = get()
    val cryptoCore: app.paralino.core.crypto.ICryptoServiceProvider get() = get()
    val pushProviderManager: app.paralino.core.repo.user.IPushProviderManager get() = get()
    val pushHandler: app.paralino.core.domain.notifications.PushNotificationHandler get() = get()
    fun resetPasswordVM(userId: String, secret: String): app.paralino.core.presentation.login.passwordreset.ResetPasswordViewModel =
        get { parametersOf(userId, secret) }
}

fun main() {
    // java.util.prefs (desktop settings incl. master key) defaults to
    // user.home/.java — inside the Flatpak sandbox user.home is the
    // masked real home, so writes vanish and sessions don't survive
    // restarts. Anchor prefs under XDG_DATA_HOME (persistent in both
    // host and sandbox) before anything touches Preferences.
    if (System.getProperty("java.util.prefs.userRoot") == null) {
        val dataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            ?: "${System.getProperty("user.home")}/.local/share"
        System.setProperty("java.util.prefs.userRoot", "$dataHome/paralino/prefs")
    }

    // Android is singleTask; a second desktop process on the same
    // profile risks SQLite/prefs contention. Lock lives for the
    // process lifetime (OS releases it on exit, drives included).
    run {
        val dataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            ?: "${System.getProperty("user.home")}/.local/share"
        val dir = java.io.File(dataHome, "paralino").apply { mkdirs() }
        val lockFile = java.io.File(dir, "instance.lock")
        val channel = java.io.RandomAccessFile(lockFile, "rw").channel
        val lock = channel.tryLock()
        if (lock == null) {
            println("Paralino is already running for this profile; exiting.")
            runCatching { app.paralino.desktop.ui.DesktopTray.signalExistingInstance() }
            kotlin.system.exitProcess(0)
        }
        instanceLockChannel = channel
        instanceLock = lock
    }

    // Server resolution (mirrors Android fork): env override wins,
    // then the self-host config saved by the first-run setup screen,
    // then the production default.
    val envServerUrl = System.getenv("PARALINO_SERVER_URL")
        ?.trim()
        ?.trimEnd('/')
        ?.removeSuffix("/v1")
        ?.trimEnd('/')
        ?.takeIf { it.isNotBlank() }
    val bootstrapPrefs = app.paralino.core.db.AppPrefs(app.paralino.core.db.AppPrefsProvider())
    val selfHosted = bootstrapPrefs.hasSelfHostConfig
    // Env override wins for the whole triple (no mixing with stale
    // self-host project/public values from a previous server).
    val prodServerConfig = when {
        envServerUrl != null -> ApiServerConfig(
            serverUrl = envServerUrl,
            projectId = "standalone",
            publicServerUrl = envServerUrl,
        )
        selfHosted -> ApiServerConfig(
            serverUrl = bootstrapPrefs.selfHostServerUrl,
            projectId = bootstrapPrefs.selfHostProjectId,
            publicServerUrl = bootstrapPrefs.selfHostPublicUrl,
        )
        else -> ApiServerConfig(
            serverUrl = "https://wb.blake7.eu.org",
            projectId = "standalone",
            publicServerUrl = "https://wb.blake7.eu.org",
        )
    }
    val buildConfig = AppBuildConfig(
        prodServerConfig = prodServerConfig,
        devServerConfig = null,
        billingRCApiKey = null,
        iOSTeamId = "",
        iOSAppGroup = "",
        appPackageName = "app.paralino.desktop",
        appHost = AppHost.MAIN_APP,
        isDevMode = false,
        hasPreviewFeatures = true,
        logToConsole = System.getenv("PARALINO_DEBUG") != null,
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
    if (System.getenv("PARALINO_DRIVE") == "login") {
        val ok = runDriveLogin()
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "creategroup") {
        val ok = runDriveCreateGroup()
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "profile") {
        val ok = kotlinx.coroutines.runBlocking {
            val name = System.getenv("DRV_NAME") ?: "Fresh One"
            val vm = DesktopKoin.editProfileVM
            vm.onNameChange(name)
            val done = kotlinx.coroutines.CompletableDeferred<Unit>()
            val job = launch {
                vm.events.collect { event ->
                    if (event is app.paralino.core.presentation.settings.editprofile.EditProfileScreenEvent.ProfileUpdated) {
                        done.complete(Unit)
                    }
                }
            }
            vm.proceed()
            try {
                kotlinx.coroutines.withTimeout(60_000) { done.await() }
                println("DRIVE-PROFILE OK name=$name")
                true
            } catch (e: Exception) {
                println("DRIVE-PROFILE FAILED state=${vm.uiState} cause=$e")
                false
            } finally {
                job.cancel()
            }
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "createplace") {
        val ok = kotlinx.coroutines.runBlocking {
            val groupId = System.getenv("DRV_GROUP_ID")?.takeIf { it.isNotBlank() }
                ?: kotlinx.coroutines.withTimeoutOrNull(20_000) {
                    DesktopKoin.groupLocalDataSource.allGroupsState.first {
                        it is app.paralino.core.models.Resource.Ready && !it.data.isNullOrEmpty()
                    }.data!!.first().id
                }
            val loc = DesktopKoin.oneTimeLocationProvider.getLastLocation(
                app.paralino.core.provider.IOneTimeLocationProvider.RequestType.Fetch(
                    timeoutMillis = 15_000,
                    type = app.paralino.core.models.location.LocationPerformanceType.BALANCED,
                ),
            )
            println("DRIVE-CREATEPLACE group=$groupId loc=$loc")
            if (groupId == null || loc == null) return@runBlocking false
            val vm = DesktopKoin.createPlaceVM(groupId, null, null, loc.lat, loc.lng)
            kotlinx.coroutines.withTimeoutOrNull(20_000) {
                vm.uiState.first { it is app.paralino.core.models.Payload.Success }
            }
            vm.onEvent(app.paralino.core.presentation.places.create.CreatePlaceScreenUiEvent.OnNameChanged("Home"))
            vm.onEvent(app.paralino.core.presentation.places.create.CreatePlaceScreenUiEvent.OnRadiusChanged(200))
            vm.onEvent(
                app.paralino.core.presentation.places.create.CreatePlaceScreenUiEvent.OnMapTap(loc.lat, loc.lng),
            )
            vm.onEvent(
                app.paralino.core.presentation.places.create.CreatePlaceScreenUiEvent.OnMapPositionChanged(
                    app.paralino.core.models.location.LatLng(loc.lat, loc.lng),
                ),
            )
            val done = kotlinx.coroutines.CompletableDeferred<Unit>()
            val job = launch {
                vm.events.collect { event ->
                    if (event is app.paralino.core.presentation.places.create.CreatePlaceScreenEvent.PlaceUpdated) {
                        done.complete(Unit)
                    }
                }
            }
            vm.onEvent(app.paralino.core.presentation.places.create.CreatePlaceScreenUiEvent.CreatePlace)
            kotlinx.coroutines.delay(1_000)
            vm.onEvent(app.paralino.core.presentation.places.create.CreatePlaceScreenUiEvent.CreatePlace)
            try {
                kotlinx.coroutines.withTimeout(60_000) { done.await() }
                println("DRIVE-CREATEPLACE OK")
                true
            } catch (e: Exception) {
                println("DRIVE-CREATEPLACE FAILED state=${vm.uiState.value} cause=$e")
                false
            } finally {
                job.cancel()
            }
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "logout") {
        val ok = kotlinx.coroutines.runBlocking {
            runCatching {
                DesktopKoin.logoutUseCase.fullLogout(logoutLocallyOnError = true)
            }.onFailure { println("DRIVE-LOGOUT FAILED $it") }.isSuccess
        }
        println("DRIVE-LOGOUT result=$ok cachedUser=${DesktopKoin.userRepo.cachedUser}")
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "serversetup") {
        val ok = kotlinx.coroutines.runBlocking {
            val url = System.getenv("DRV_URL") ?: "http://127.0.0.1:8100"
            val prefs = DesktopKoin.appPrefs
            val status = app.paralino.desktop.ui.connect(url, prefs) {
                println("DRIVE-SERVERSETUP configured callback")
            }
            runCatching {
                java.util.prefs.Preferences.userRoot().node("paralino.prefs_user").flush()
            }
            println("DRIVE-SERVERSETUP status=$status hasConfig=${prefs.hasSelfHostConfig} serverUrl=${prefs.selfHostServerUrl}")
            prefs.hasSelfHostConfig
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "code") {
        val ok = kotlinx.coroutines.runBlocking {
            val vm = DesktopKoin.personalCodeVM
            var code = kotlinx.coroutines.withTimeoutOrNull(20_000) {
                vm.uiState.first { it.activeCode != null }
            }?.activeCode?.code
            if (code == null) {
                vm.onEvent(app.paralino.core.presentation.paralinoid.PersonalCodeScreenUiEvent.CreateCode)
                code = kotlinx.coroutines.withTimeoutOrNull(45_000) {
                    vm.uiState.first { it.activeCode != null }
                }?.activeCode?.code
            }
            println("DRIVE-CODE result=$code state=${vm.uiState.value}")
            code != null
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "invite") {
        val ok = kotlinx.coroutines.runBlocking {
            val code = System.getenv("DRV_CODE") ?: ""
            val groupId = System.getenv("DRV_GROUP_ID")?.takeIf { it.isNotBlank() }
                ?: kotlinx.coroutines.withTimeoutOrNull(20_000) {
                    DesktopKoin.groupLocalDataSource.allGroupsState.first {
                        it is app.paralino.core.models.Resource.Ready && !it.data.isNullOrEmpty()
                    }.data!!.first().id
                }
            println("DRIVE-INVITE group=$groupId code=$code")
            if (groupId == null || code.isBlank()) {
                println("DRIVE-INVITE FAILED missing group/code")
                return@runBlocking false
            }
            val vm = DesktopKoin.memberInviteVM(groupId)
            val added = kotlinx.coroutines.CompletableDeferred<Unit>()
            val job = launch {
                vm.events.collect { event ->
                    if (event is app.paralino.core.presentation.groups.add_member.MemberInviteScreenEvent.MemberAdded) {
                        added.complete(Unit)
                    }
                }
            }
            vm.codeChanged(code)
            // First call loads the member by code, second adds them.
            vm.addOrLoadMember()
            kotlinx.coroutines.withTimeoutOrNull(20_000) {
                vm.uiState.first { it.loadedState != null }
            }
            vm.addOrLoadMember()
            try {
                kotlinx.coroutines.withTimeout(90_000) { added.await() }
                println("DRIVE-INVITE OK group=$groupId members=${vm.uiState.value.members.size}")
                true
            } catch (e: Exception) {
                println("DRIVE-INVITE FAILED state=${vm.uiState.value} cause=$e")
                false
            } finally {
                job.cancel()
            }
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "rotate") {
        val ok = kotlinx.coroutines.runBlocking {
            val groupId = System.getenv("DRV_GROUP_ID") ?: ""
            DesktopKoin.preRefresh(groupId)
            val group = DesktopKoin.groupLocalDataSource.getGroupWithMembersOnce(groupId)
            if (group == null) {
                println("DRIVE-ROTATE FAILED group not found locally")
                return@runBlocking false
            }
            group.members.forEach { m ->
                val pk = runCatching {
                    DesktopKoin.cryptoKEKRepo.getMemberPublicKey(groupId, m.member.userId)
                }
                println("DRIVE-ROTATE pubkey user=${m.member.userId.take(8)} verified=${m.member.isVerified} -> $pk")
            }
            val memberResult = runCatching {
                DesktopKoin.memberCryptoKeyRotation.rotateMemberKeys(group, force = true)
            }
            val deviceResult = runCatching {
                DesktopKoin.memberDeviceKeyRotation.rotateDeviceKeys(group, force = true)
            }
            println("DRIVE-ROTATE member=$memberResult device=$deviceResult")
            deviceResult.isSuccess
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "loc") {
        val ok = kotlinx.coroutines.runBlocking {
            val loc = DesktopKoin.oneTimeLocationProvider.getLastLocation(
                app.paralino.core.provider.IOneTimeLocationProvider.RequestType.Fetch(
                    timeoutMillis = 30_000,
                    type = app.paralino.core.models.location.LocationPerformanceType.BALANCED,
                ),
            )
            println("DRIVE-LOC result=$loc")
            loc != null
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "mapstate") {
        val ok = kotlinx.coroutines.runBlocking {
            val vm = DesktopKoin.mapHomeVM
            vm.onEvent(app.paralino.core.presentation.map.MapHomeScreenUiEvent.UiLifecycleChange(active = true))
            vm.onEvent(
                app.paralino.core.presentation.map.MapHomeScreenUiEvent.SwitchViewSource(
                    app.paralino.core.presentation.map.MapScreenViewSourceType.DefaultGroupOrSpace(null),
                ),
            )
            repeat(6) { i ->
                kotlinx.coroutines.delay(10_000)
                val s = vm.uiState.value
                println("DRIVE-MAPSTATE t=${(i + 1) * 10}s class=${s::class.simpleName} group=${s.selectedGroupId} personal=${s.isPersonalSpace}")
            }
            val state = vm.uiState.value
            println("DRIVE-MAPSTATE class=${state::class.simpleName} group=${state.selectedGroupId} personal=${state.isPersonalSpace} sheetEnabled=${state.isSheetEnabled}")
            val group = kotlinx.coroutines.withTimeoutOrNull(10_000) {
                DesktopKoin.groupLocalDataSource.getGroupWithMembers("gb747cde8e404b3c277459950d0ca5fdc").first { it != null }
            }
            println("DRIVE-MAPSTATE localGroup members=${group?.members?.size}")
            group?.members?.forEach { member ->
                println("DRIVE-MAPSTATE localMember name=${member.member.name} locations=${member.locations.size}")
                member.locations.forEach { loc ->
                    println("DRIVE-MAPSTATE localLocation id=${loc.id} data=${loc.locationData} deviceData=${loc.deviceData}")
                }
            }
            (state as? app.paralino.core.presentation.map.MapHomeScreenState.Ready)?.let { ready ->
                println("DRIVE-MAPSTATE groupName=${ready.groupOrSpaceName} members=${ready.allMembersOrDevices.size} markers=${ready.markers.size} errors=${ready.errors}")
                ready.markers.forEach { m ->
                    println("DRIVE-MAPSTATE marker id=${m.markerId} type=${m.pinType} lat=${m.lat} lng=${m.lng} hidden=${m.hidden} active=${m.active} acc=${m.accuracy}")
                }
                ready.allMembersOrDevices.forEach {
                    println("DRIVE-MAPSTATE member key=${it.keyId} name=${it.memberState.name} verified=${it.memberState.isVerified} locPresent=${it.singleLocation?.locationId} locLat=${it.singleLocation?.lat}")
                }
            }
            true
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "members") {
        val ok = kotlinx.coroutines.runBlocking {
            val groupId = System.getenv("DRV_GROUP_ID") ?: ""
            DesktopKoin.preRefresh(groupId)
            val group = DesktopKoin.groupLocalDataSource.getGroupWithMembersOnce(groupId)
            if (group == null) {
                println("DRIVE-MEMBERS FAILED group not found locally")
                return@runBlocking false
            }
            println("DRIVE-MEMBERS group=${group.id} name=${group.name} verified=${group.isGroupVerified}")
            group.members.forEach { m ->
                println("DRIVE-MEMBERS member user=${m.member.userId} name=${m.member.name} verified=${m.member.isVerified} result=${m.member.verificationResult} locations=${m.locations.size} hasLocation=${m.hasLocation} active=${m.isActive}")
                println("DRIVE-MEMBERS verification user=${m.member.userId} value=${m.member.verification}")
                val pk = DesktopKoin.cryptoKEKRepo.getMemberPublicKey(groupId, m.member.userId)
                    as? app.paralino.core.crypto.GroupMemberMainPublicKey.Valid
                val ownerPk = DesktopKoin.cryptoKEKRepo.getMemberPublicKey(groupId, group.ownerUserId)
                    as? app.paralino.core.crypto.GroupMemberMainPublicKey.Valid
                val payload = ownerPk?.let {
                    DesktopKoin.cryptoCore.verifySignature(m.member.verification, it.identityKey.key)
                }
                fun h(data: String) = DesktopKoin.cryptoCore.computeHash(
                    data = data,
                    type = app.paralino.core.crypto.HashType.GENERIC_256,
                )
                println(
                    "DRIVE-MEMBERS diag user=${m.member.userId} payload=$payload " +
                        "hIdentity=${pk?.let { h(it.identityKey.key) }} " +
                        "hMembership=${pk?.let { h(it.membershipKey) }} " +
                        "hKey=${pk?.let { h(it.key) }} " +
                        "identity=${pk?.identityKey?.key} membership=${pk?.membershipKey}",
                )
            }
            true
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "focus") {
        val ok = kotlinx.coroutines.runBlocking {
            val payload = app.paralino.core.models.raw.LocationFocusGroupPayload(
                groupId = System.getenv("DRV_GROUP_ID") ?: "",
                userId = System.getenv("DRV_USER_ID"),
                locationId = System.getenv("DRV_LOC_ID"),
            )
            runCatching {
                val r = DesktopKoin.functionsApi.runAndWait(
                    app.paralino.core.repo.api.ServerFunction.LOCATION_FOCUS_MEMBER,
                    data = payload,
                )
                println("DRIVE-FOCUS OK response=${r.response}")
            }.onFailure { println("DRIVE-FOCUS FAILED $it") }.isSuccess
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "sos") {
        // Same call the map sheet SOS button makes (Android SafetyManager).
        val ok = kotlinx.coroutines.runBlocking {
            runCatching {
                val r = DesktopKoin.functionsApi.runAndWait(app.paralino.core.repo.api.ServerFunction.SOS, null)
                println("DRIVE-SOS OK response=${r.response} statusCode=${r.statusCode}")
            }.onFailure { println("DRIVE-SOS FAILED $it") }.isSuccess
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "pushsync") {
        val ok = kotlinx.coroutines.runBlocking {
            val r = DesktopKoin.pushHandler.checkForPushNotifications()
            println("DRIVE-PUSHSYNC result=$r")
            r.isSuccess
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    if (System.getenv("PARALINO_DRIVE") == "share") {
        val groupId = System.getenv("DRV_GROUP_ID") ?: ""
        val ok = kotlinx.coroutines.runBlocking {
            runCatching { startDesktopSharing(groupId) }
                .onFailure { println("DRIVE-SHARE FAILED $it") }
                .isSuccess
                .also { if (it) println("DRIVE-SHARE OK group=$groupId") }
        }
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }

    // Desktop has no OS push channel and no location service pushing
    // fixes (Android's socket service / LocationService do): poll the
    // shared handlers instead. Push sync mirrors Android's periodic
    // socket poll; the handler itself is execution-locked + cached.
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob()).launch {
        while (true) {
            runCatching { DesktopKoin.pushProviderManager.syncPushNotifications() }
                .onFailure { println("DESKTOP push poll failed: $it") }
            kotlinx.coroutines.delay(60_000)
        }
    }

    // Poll the one-time provider and feed the shared upload engine,
    // which applies the common filtering. Interval derives from the
    // current performance model exactly like Android's
    // LocationRequestModels (HIGH types: Android requests 1s fixes and
    // lets the filter decide; desktop polls at the 3s HighPerformance
    // config instead of spinning on GeoClue).
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob()).launch {
        // Restored-session launches never hit the mobile login path that
        // triggers a full refresh, and the fallback skips when no
        // refresh timestamp exists yet — groups would never sync for a
        // fresh/restored profile. Force one refresh on session restore.
        runCatching {
            kotlinx.coroutines.withTimeoutOrNull(20_000) {
                DesktopKoin.userRepo.localUser.first {
                    it is app.paralino.core.models.Resource.Ready && it.data?.data != null
                }
            }
        }
        runCatching {
            DesktopKoin.refreshEverything.refreshEverything(forceGroupRefresh = true)
        }.onFailure { println("DESKTOP startup refresh failed: $it") }

        kotlinx.coroutines.delay(5_000)
        while (true) {
            var intervalMs = 30_000L
            runCatching {
                val perfModel = DesktopKoin.locationPerformanceManager.locationPerformanceType.value
                intervalMs = when (perfModel.current) {
                    app.paralino.core.models.location.LocationPerformanceType.HIGH,
                    app.paralino.core.models.location.LocationPerformanceType.HIGHER_FOCUS,
                    app.paralino.core.models.location.LocationPerformanceType.VERY_HIGH,
                    app.paralino.core.models.location.LocationPerformanceType.MANUAL_BOOST -> 3_000L

                    app.paralino.core.models.location.LocationPerformanceType.MEDIUM_HIGH -> 10_000L

                    // Android sets updateInterval + minUpdateInterval on the
                    // provider and gets movement-triggered fixes in between;
                    // desktop polling at the min interval is the equivalent
                    // (the common filter drops unchanged fixes).
                    app.paralino.core.models.location.LocationPerformanceType.BALANCED ->
                        perfModel.balancedPerformanceSettings.config.minUpdateInterval.inWholeMilliseconds

                    app.paralino.core.models.location.LocationPerformanceType.BATTERY_SAVER ->
                        perfModel.batterySaverPerformanceSettings.config.minUpdateInterval.inWholeMilliseconds

                    app.paralino.core.models.location.LocationPerformanceType.HIGH_BATTERY_SAVER ->
                        app.paralino.core.repo.location.LocationPerformanceSettingsType.BatterySaver.Level1.minUpdateInterval.inWholeMilliseconds
                }
                val sharing = DesktopKoin.locationSharingManager.isSharingActiveMaybe()
                val loc = if (sharing) {
                    DesktopKoin.oneTimeLocationProvider.getLastLocation(
                        app.paralino.core.provider.IOneTimeLocationProvider.RequestType.Fetch(
                            timeoutMillis = 15_000,
                            type = perfModel.current,
                        ),
                    )
                } else {
                    null
                }
                println("DESKTOP feed sharing=$sharing perf=${perfModel.current} intervalMs=$intervalMs loc=${loc?.lat},${loc?.lng}")
                loc?.let { DesktopKoin.locationUploadEngine.registerNewLocation(it) }
            }.onFailure { println("DESKTOP location feed failed: $it") }
            kotlinx.coroutines.delay(intervalMs.coerceAtLeast(3_000L))
        }
    }

    application {
        // Phone-proportioned default size (overridable for tiling WMs
        // that resize windows anyway): the common screens are laid out
        // for ~400dp width, so a maximized desktop window stretches
        // them away from the Android look.
        // Persisted geometry (tiling WMs ignore it, floating ones
        // restore where the user left the window last time).
        val windowPrefs = remember {
            java.util.prefs.Preferences.userRoot().node("paralino.window")
        }
        val savedX = windowPrefs.getInt("xDp", Int.MIN_VALUE)
        val savedY = windowPrefs.getInt("yDp", Int.MIN_VALUE)
        val windowState = androidx.compose.ui.window.rememberWindowState(
            width = windowPrefs.getInt("widthDp", 400).dp,
            height = windowPrefs.getInt("heightDp", 850).dp,
            position = if (savedX != Int.MIN_VALUE && savedY != Int.MIN_VALUE) {
                androidx.compose.ui.window.WindowPosition.Absolute(savedX.dp, savedY.dp)
            } else {
                androidx.compose.ui.window.WindowPosition.PlatformDefault
            },
        )
        LaunchedEffect(windowState) {
            androidx.compose.runtime.snapshotFlow { windowState.size to windowState.position }
                .collect { (size, position) ->
                    kotlinx.coroutines.delay(600)
                    windowPrefs.putInt("widthDp", size.width.value.toInt())
                    windowPrefs.putInt("heightDp", size.height.value.toInt())
                    if (position is androidx.compose.ui.window.WindowPosition.Absolute) {
                        windowPrefs.putInt("xDp", position.x.value.toInt())
                        windowPrefs.putInt("yDp", position.y.value.toInt())
                    }
                    runCatching { windowPrefs.flush() }
                }
        }
        Window(
            // ponytail: no hide-to-tray — hide AND show both segfault
            // in X11 with the MapLibre AWT canvas hosted (verified on
            // niri/XWayland). Tray icon only raises the window.
            onCloseRequest = ::exitApplication,
            title = "Paralino",
            state = windowState,
        ) {
            LaunchedEffect(Unit) {
                runCatching {
                    val url = javaClass.getResource("/app_icon.png")
                    if (url != null) {
                        window.iconImage = java.awt.Toolkit.getDefaultToolkit().getImage(url)
                    }
                }
            }
            LaunchedEffect(Unit) {
                app.paralino.core.provider.DesktopNotifier.onAction = {
                    javax.swing.SwingUtilities.invokeLater {
                        window.extendedState = java.awt.Frame.NORMAL
                        window.isVisible = true
                        window.toFront()
                    }
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                app.paralino.desktop.ui.DesktopTray.install(
                    onToggle = {
                        app.paralino.core.logg.i("tray", "toggle requested")
                        javax.swing.SwingUtilities.invokeLater {
                            window.extendedState = java.awt.Frame.NORMAL
                            window.isVisible = true
                            window.toFront()
                        }
                    },
                    onQuit = {
                        javax.swing.SwingUtilities.invokeLater { exitApplication() }
                    },
                )
                }
            }
            // MapLibre desktop renders via an AWT presentation host tied
            // to this window (upstream demo pattern).
            val mapHost = org.maplibre.compose.desktop.rememberAwtComposeMapPresentationHost(window)
            org.maplibre.compose.desktop.ProvideMapPresentationHost(host = mapHost) {
                AppTheme {
                    Surface(
                        modifier = Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                            // With hide-to-tray there is no menu Quit;
                            // Ctrl+Q is the explicit exit (tray hosts
                            // without dbusmenu just toggle visibility).
                            if (event.key == Key.Q && event.isCtrlPressed &&
                                event.type == KeyEventType.KeyDown
                            ) {
                                exitApplication()
                                true
                            } else {
                                false
                            }
                        },
                        color = MaterialTheme.colors.background,
                    ) {
                        app.paralino.desktop.ui.DesktopRootApp(serverEnvOverride = envServerUrl != null)
                    }
                }
            }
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

private fun runDriveLogin(): Boolean = kotlinx.coroutines.runBlocking {
    val email = System.getenv("DRV_EMAIL") ?: "desktop@test.dev"
    val password = System.getenv("DRV_PASS") ?: "TestPass123!"

    DesktopKoin.coreAppManager.onAppStart()
    val remoteConfig = DesktopKoin.remoteConfig
    val deadline = System.currentTimeMillis() + 20_000
    while (System.currentTimeMillis() < deadline) {
        if (remoteConfig.getCachedConfigOnce().isEmailEnabled) break
        kotlinx.coroutines.delay(500)
    }

    val vm = DesktopKoin.loginVM(LoginScreenUiType.LOGIN)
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
        println("DRIVE-LOGIN OK email=$email")
        true
    } catch (e: Exception) {
        println("DRIVE-LOGIN FAILED state=${vm.uiState.value} cause=$e")
        false
    } finally {
        collectJob.cancel()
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

private fun runDriveCreateGroup(): Boolean = kotlinx.coroutines.runBlocking {
    val groupName = System.getenv("DRV_GROUP") ?: "Desktop Test Group"
    val onboardingVM = DesktopKoin.onboardingVM
    fun onboardingStep(event: app.paralino.core.presentation.onboarding.AccountOnboardingUiEvent) {
        onboardingVM.onEvent(
            app.paralino.core.presentation.onboarding.AccountOnboardingScreenUiEvent.OnboardingStep(event),
        )
    }

    // Wait for the VM to compute its first step (needs local user/groups).
    val firstState = kotlinx.coroutines.withTimeoutOrNull(60_000) {
        onboardingVM.uiState.first { it is app.paralino.core.models.Resource.Ready }
    } ?: return@runBlocking false.also { println("DRIVE-CREATEGROUP FAILED no onboarding state") }
    println("DRIVE-CREATEGROUP step=${firstState.data?.onboardingStep}")

    onboardingStep(app.paralino.core.presentation.onboarding.AccountOnboardingUiEvent.ConfirmOnboarding)
    kotlinx.coroutines.delay(500)
    onboardingStep(app.paralino.core.presentation.onboarding.AccountOnboardingUiEvent.SelectCreateGroup)
    kotlinx.coroutines.delay(500)

    val createRequested = kotlinx.coroutines.CompletableDeferred<Unit>()
    val collectJob = launch {
        onboardingVM.events.collect { event ->
            if (event is app.paralino.core.presentation.onboarding.AccountOnboardingScreenEvent.OpenGroupCreate) {
                createRequested.complete(Unit)
            }
        }
    }
    onboardingStep(app.paralino.core.presentation.onboarding.AccountOnboardingUiEvent.ConfirmOnboarding)
    try {
        kotlinx.coroutines.withTimeoutOrNull(15_000) { createRequested.await() }
            ?: println("DRIVE-CREATEGROUP warn: no OpenGroupCreate event, continuing anyway")
    } finally {
        collectJob.cancel()
    }

    val vm = DesktopKoin.createGroupVM(null)
    kotlinx.coroutines.withTimeoutOrNull(20_000) {
        vm.uiState.first { it is app.paralino.core.models.Payload.Success }
    }
    vm.onEvent(
        app.paralino.core.presentation.groups.edit.CreateGroupScreenUiEvent.OnGroupNameChange(groupName),
    )
    val created = kotlinx.coroutines.CompletableDeferred<String>()
    val groupJob = launch {
        vm.events.collect { event ->
            if (event is app.paralino.core.presentation.groups.edit.CreateGroupScreenEvent.GroupUpdated) {
                created.complete(event.groupId)
            }
        }
    }
    vm.onEvent(app.paralino.core.presentation.groups.edit.CreateGroupScreenUiEvent.CreateGroup)
    try {
        val groupId = kotlinx.coroutines.withTimeout(60_000) { created.await() }
        runCatching { startDesktopSharing(groupId) }
            .onFailure { println("DRIVE-CREATEGROUP sharing start failed: $it") }
        println("DRIVE-CREATEGROUP OK name=$groupName id=$groupId state=${vm.uiState.value}")
        true
    } catch (e: Exception) {
        println("DRIVE-CREATEGROUP FAILED state=${vm.uiState.value} cause=$e")
        false
    } finally {
        groupJob.cancel()
    }
}
