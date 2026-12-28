package app.paralino.core.provider

import app.paralino.core.CoreAppManager
import app.paralino.core.app_rating.IAppRatingPresenter
import app.paralino.core.app_update.IAppUpdateManager
import app.paralino.core.db.AppPrefsProvider
import app.paralino.core.db.LogsDatabaseHelper
import app.paralino.core.db.MainDatabaseHelper
import app.paralino.core.db.SqlDriverFactory
import app.paralino.core.db.logs.AppLogsDatabase
import app.paralino.core.db.main.AppMainDatabase
import app.paralino.core.domain.crypto.group.IMemberCryptoKeyRotation
import app.paralino.core.domain.crypto.group.IMemberDeviceKeyRotation
import app.paralino.core.domain.crypto.group.MemberCryptoKeyRotation
import app.paralino.core.domain.crypto.group.MemberDeviceKeyRotation
import app.paralino.core.domain.crypto.user.IPersonalDeviceCryptoKeyRotation
import app.paralino.core.domain.crypto.user.PersonalDeviceCryptoKeyRotation
import app.paralino.core.domain.location.BatteryAlertUploadEngine
import app.paralino.core.domain.location.IBatteryAlertUploadEngine
import app.paralino.core.domain.location.ILocationRequestAutoUpgradeUseCase
import app.paralino.core.domain.location.IReRegisterDeviceUseCase
import app.paralino.core.domain.location.LocationRequestAutoUpgradeUseCase
import app.paralino.core.domain.location.ReRegisterDeviceUseCase
import app.paralino.core.domain.location.history.ILocationHistoryUploadEngine
import app.paralino.core.domain.location.history.LocationHistoryUploadEngine
import app.paralino.core.domain.notifications.IGroupActivityNotificationPresenter
import app.paralino.core.domain.notifications.IInfoMessagesNotificationPresenter
import app.paralino.core.domain.notifications.IPlaceActivityNotificationPresenter
import app.paralino.core.domain.notifications.ISosNotificationPresenter
import app.paralino.core.logg
import app.paralino.core.models.AppBuildConfig
import app.paralino.core.models.AppHost
import app.paralino.core.models.base.asGroupOrSpaceId
import app.paralino.core.models.settings.RawPresentationDataType
import app.paralino.core.presentation.common.NetworkQualityMonitor
import app.paralino.core.presentation.groups.add_member.MemberInviteViewModel
import app.paralino.core.presentation.groups.detail.GroupDetailViewModel
import app.paralino.core.presentation.groups.edit.CreateGroupViewModel
import app.paralino.core.presentation.groups.settings.BatteryNotificationsViewModel
import app.paralino.core.presentation.groups.settings.GroupSettingsViewModel
import app.paralino.core.presentation.history.LocationHistoryDeleteViewModel
import app.paralino.core.presentation.login.LoggedOutViewModel
import app.paralino.core.presentation.login.LoginScreenUiType
import app.paralino.core.presentation.login.LoginViewModel
import app.paralino.core.presentation.login.emailverify.VerifyEmailViewModel
import app.paralino.core.presentation.login.password_confirmation.PasswordConfirmationViewModel
import app.paralino.core.presentation.login.passwordreset.ResetPasswordViewModel
import app.paralino.core.presentation.login.recover.RecoverKeysViewModel
import app.paralino.core.presentation.main.MainViewModel
import app.paralino.core.presentation.map.MapHomeViewModel
import app.paralino.core.presentation.onboarding.AccountOnboardingViewModel
import app.paralino.core.presentation.onboarding.GroupJoinWelcomeViewModel
import app.paralino.core.presentation.onboarding.WelcomeOnboardingViewModel
import app.paralino.core.presentation.paralinoid.PersonalCodeViewModel
import app.paralino.core.presentation.personal_space.PersonalSpaceViewModel
import app.paralino.core.presentation.personal_space.settings.PersonalSpaceSettingsViewModel
import app.paralino.core.presentation.places.create.CreatePlaceScreenStep
import app.paralino.core.presentation.places.create.CreatePlaceViewModel
import app.paralino.core.presentation.places.detail.FalseLocationsViewModel
import app.paralino.core.presentation.places.detail.PlaceDetailViewModel
import app.paralino.core.presentation.places.detail.PlaceImprovementsViewModel
import app.paralino.core.presentation.places.detail.PlaceSensitivityViewModel
import app.paralino.core.presentation.places.detail.WifiNetworksViewModel
import app.paralino.core.presentation.places.list.PlacesViewModel
import app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneScreenStep
import app.paralino.core.presentation.privacyzones.create.CreatePrivacyZoneViewModel
import app.paralino.core.presentation.privacyzones.detail.PrivacyZoneDetailViewModel
import app.paralino.core.presentation.privacyzones.list.PrivacyZonesViewModel
import app.paralino.core.presentation.rawdata.RawDataPresentationViewModel
import app.paralino.core.presentation.settings.SettingsViewModel
import app.paralino.core.presentation.settings.appstatus.AppStatusDebugViewModel
import app.paralino.core.presentation.settings.status.AppStatusViewModel
import app.paralino.core.presentation.settings.blocklist.BlocklistViewModel
import app.paralino.core.presentation.settings.convertaccount.ConvertAccountViewModel
import app.paralino.core.presentation.settings.editprofile.EditProfileViewModel
import app.paralino.core.presentation.settings.emailchange.ChangeEmailViewModel
import app.paralino.core.presentation.settings.general.GeneralInfoViewModel
import app.paralino.core.presentation.settings.generic.AppSettingsViewModel
import app.paralino.core.presentation.settings.generic.AppThemeViewModel
import app.paralino.core.presentation.settings.generic.DefaultNavigationAppViewModel
import app.paralino.core.presentation.settings.generic.MeasurementSystemViewModel
import app.paralino.core.presentation.settings.generic.NotificationsGroupingViewModel
import app.paralino.core.presentation.settings.generic.PersonalSpaceFeatureSettingsViewModel
import app.paralino.core.presentation.settings.generic.PlaceSearchSettingsViewModel
import app.paralino.core.presentation.settings.generic.maps.MapInteractionsViewModel
import app.paralino.core.presentation.settings.generic.maps.MapsProviderViewModel
import app.paralino.core.presentation.settings.location.LocationSettingsViewModel
import app.paralino.core.presentation.settings.passwordchange.ChangePasswordViewModel
import app.paralino.core.presentation.settings.userdevices.UserDevicesViewModel
import app.paralino.core.presentation.share.SharingStartPresentationType
import app.paralino.core.presentation.share.SharingStartViewModel
import app.paralino.core.repo.LocationSharingManager
import app.paralino.core.repo.location.IGeofenceManager
import app.paralino.core.repo.api.IDocumentsApi
import app.paralino.core.repo.api.IFunctionsApi
import app.paralino.core.repo.api.IRealtimeApi
import app.paralino.core.repo.api.IStorageApi
import app.paralino.core.repo.api.IUserApi
import app.paralino.core.repo.location.LocationPerformanceManager
import app.paralino.core.repo.places.IPlacesActivityProcessor
import app.paralino.core.repo.places.PlaceActivityUploadEngine
import app.paralino.core.repo.places.PlacesActivityProcessor
import app.paralino.core.repo.places.PlacesRepository
import app.paralino.core.repo.user.IPushProviderManager
import app.paralino.core.domain.user.RefreshEverythingUseCase
import app.paralino.core.domain.user.UpdateUserDataUseCase
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.module.Module
import org.koin.dsl.bind
import org.koin.dsl.module

/**
 * Desktop DI graph, mirroring KoinIOS for AppHost.MAIN_APP with desktop
 * platform impls (see DesktopProviders.kt). The view-model module is
 * shared verbatim with iOS (extracted from KoinIOS.createViewModelModule).
 */
object KoinDesktop {

    fun modules(appBuildConfig: AppBuildConfig): List<Module> {
        val platform = module {
            single(createdAtStart = true) { AppPrefsProvider() }
            single { appBuildConfig }
            single<IConnectionStatusProvider> { ConnectionStatusProviderDesktop(get()) }
            single<ILocationStatusProvider> { LocationStatusProviderDesktop() }
            single<INotificationStatusProvider> { NotificationStatusProviderDesktop() }
            single<IPushProviderManager> {
                PushProviderManagerDesktop(lazy {
                    get<app.paralino.core.domain.notifications.PushNotificationHandler>()
                })
            }
            single {
                DeviceApiProviderDesktop(get(), get(), get(), get())
            } bind IDeviceApiProvider::class
            single<ICrashReportingLogr> { CrashReportingLogrDesktop() }
            factory { PlaceActivityNotificationPresenterDesktop(get()) } bind IPlaceActivityNotificationPresenter::class
            factory { GroupActivityNotificationPresenterDesktop(get()) } bind IGroupActivityNotificationPresenter::class
            factory { InfoMessagesNotificationPresenterDesktop(get()) } bind IInfoMessagesNotificationPresenter::class
            factory { SosNotificationPresenterDesktop(get()) } bind ISosNotificationPresenter::class
            single<IBillingProvider> { BillingProviderDesktop() }
            single<IGeofenceManager> { GeofenceManagerDesktop() }
            single { RemoteModuleDesktop(get(), get(), get()) }
            single<IDocumentsApi> { DocumentsApiDesktop(get()) }
            single<IUserApi> { UserApiDesktop(get()) }
            single<IFunctionsApi> { FunctionsApiDesktop(get(), get()) }
            single<IRealtimeApi> { RealtimeApiDesktop(get()) }
            single<IStorageApi> { StorageApiDesktop(get()) }
            single<ICoroutineScopeProvider> { CoroutineScopeProviderDesktop() }
            single {
                val driverFactory = SqlDriverFactory()
                MainDatabaseHelper(
                    onError = { message, error -> logg.w(tag = "database", message = message, t = error) }
                ) { AppMainDatabase.create(driverFactory) }
            }
            single { LogsDatabaseHelper(AppLogsDatabase.create(SqlDriverFactory())) }
            single { CryptoFrameworkLibsodiumDesktop() } bind app.paralino.core.crypto.ICryptoServiceProvider::class
            single<IValueFormatter> { ValueFormatterDesktop(get()) }
            single<IAppUpdateManager> { AppUpdateManagerDesktop() }
            single<IAppRatingPresenter> { AppRatingPresenterDesktop() }
            single<IOneTimeLocationProvider> { OneTimeLocationProviderDesktop(get(), get()) }
            single { PlatformUrlHandlerDesktop() } bind IPlatformUrlHandler::class

            single { MemberCryptoKeyRotation(get(), get(), get(), get(), get(), get(), get(), get()) } bind IMemberCryptoKeyRotation::class
            single { MemberDeviceKeyRotation(get(), get(), get(), get(), get(), get(), get(), get()) } bind IMemberDeviceKeyRotation::class
            single { PersonalDeviceCryptoKeyRotation(get(), get(), get(), get(), get(), get(), get(), get()) } bind IPersonalDeviceCryptoKeyRotation::class
            single { ReRegisterDeviceUseCase(get(), get()) } bind IReRegisterDeviceUseCase::class
            single { LocationRequestAutoUpgradeUseCase(get(), get(), get(), get(), get()) } bind ILocationRequestAutoUpgradeUseCase::class
            single { PlacesActivityProcessor(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) } bind IPlacesActivityProcessor::class
            single { LocationHistoryUploadEngine(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) } bind ILocationHistoryUploadEngine::class
            single { BatteryAlertUploadEngine(get(), get(), get(), get(), get()) } bind IBatteryAlertUploadEngine::class
        }
        return listOf(platform, createViewModelModule())
    }

    private fun createViewModelModule(): Module {
        return module {
            factory { AccountOnboardingViewModel(get(), get(), get(), get(), get(), get(), get(), get()) }
            factory {
                MapHomeViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get())
            }
            factory { SettingsViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
            factory { (startScreenType: LoginScreenUiType) ->
                LoginViewModel(get(), get(), get(), get(), startScreenType, get(), get())
            }
            factory { (groupID: String?) -> CreateGroupViewModel(groupID, get(), get(), get(), get(), get()) }
            factory { (groupID: String?, presentationType: SharingStartPresentationType) ->
                SharingStartViewModel(groupID?.asGroupOrSpaceId(), presentationType, get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get())
            }
            factory { LoggedOutViewModel(get(), get()) }
            factory { PersonalCodeViewModel(get(), get(), get(), get()) }
            factory { (groupId: String?, code: String?, isOnboarding: Boolean) ->
                MemberInviteViewModel(
                    groupId = groupId,
                    code = code,
                    isOnboarding = isOnboarding,
                    codeRepo = get(),
                    groupRepo = get(),
                    groupMemberAdd = get(),
                    userRepo = get(),
                    premiumStatusManager = get()
                )
            }
            factory { (groupID: String) ->
                GroupDetailViewModel(groupID, get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get())
            }
            factory { (groupID: String) ->
                GroupSettingsViewModel(groupID, get(), get(), get(), get(), get(), get(), get(), get())
            }
            factory { MainViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
            factory { ChangeEmailViewModel(get(), get(), get()) }
            factory { ChangePasswordViewModel(get(), get(), get(), get()) }
            factory { ConvertAccountViewModel(get(), get(), get()) }
            factory { EditProfileViewModel(get(), get()) }
            factory { RecoverKeysViewModel(get(), get(), get(), get()) }
            factory { PasswordConfirmationViewModel(get(), get(), get()) }
            factory { VerifyEmailViewModel(get(), get(), get(), get(), get()) }
            factory { (userId: String, secret: String) ->
                ResetPasswordViewModel(
                    userId = userId,
                    secret = secret,
                    resetPassword = get()
                )
            }
            factory { (groupID: String, isOnboarding: Boolean) -> PlacesViewModel(groupID, isOnboarding, get(), get(), get(), get(), get(), get(), get(), get()) }
            factory { (groupID: String, placeId: String) ->
                PlaceDetailViewModel(
                    groupId = groupID,
                    placeId = placeId,
                    placesRepo = get(),
                    updatePlaceAlerts = get(),
                    groupRepo = get(),
                    personalSpaceRepo = get(),
                    cryptoCore = get(),
                    appPrefs = get(),
                    premiumStatusManager = get()
                )
            }
            factory { (groupID: String, isOnboarding: Boolean) ->
                PrivacyZonesViewModel(
                    groupId = groupID,
                    isOnboarding = isOnboarding,
                    remoteConfig = get(),
                    getPrivacyZonesUseCase = get(),
                    groupRepo = get(),
                    premiumStatusManager = get(),
                    valueFormatter = get()
                )
            }
            factory { (groupID: String, zoneId: String) ->
                PrivacyZoneDetailViewModel(
                    groupId = groupID,
                    zoneId = zoneId,
                    getPrivacyZonesUseCase = get(),
                    deletePrivacyZoneUseCase = get(),
                    groupRepo = get(),
                    premiumStatusManager = get(),
                    appPrefs = get(),
                    valueFormatter = get()
                )
            }
            factory { (groupID: String, placeId: String?, editStep: CreatePlaceScreenStep?, lat: Double?, lng: Double?) ->
                CreatePlaceViewModel(
                    groupId = groupID,
                    placeId = placeId,
                    editStep = editStep,
                    lat = lat,
                    lng = lng,
                    placesRepo = get(),
                    placesLocalDataSource = get(),
                    premiumStatusManager = get(),
                    refreshEverythingUseCase = get(),
                    valueFormatter = get(),
                    placeAddressSearch = get(),
                    cachedLocation = get()
                )
            }
            factory { (groupID: String, zoneId: String?, editStep: CreatePrivacyZoneScreenStep?, lat: Double?, lng: Double?) ->
                CreatePrivacyZoneViewModel(
                    groupId = groupID,
                    zoneId = zoneId,
                    editStep = editStep,
                    lat = lat,
                    lng = lng,
                    createPrivacyZoneUseCase = get(),
                    updatePrivacyZoneUseCase = get(),
                    privacyZonesLocalDataSource = get(),
                    premiumStatusManager = get(),
                    refreshEverythingUseCase = get(),
                    valueFormatter = get(),
                    placeAddressSearch = get(),
                    cachedLocation = get(),
                    getMemberWithLocations = get(),
                    userRepo = get()
                )
            }
            factory { (rawDataType: RawPresentationDataType) ->
                RawDataPresentationViewModel(
                    rawPresentationType = rawDataType,
                    rawCryptoPresentation = get(),
                    deviceApiProvider = get()
                )
            }
            factory { BlocklistViewModel(get()) }
            factory { UserDevicesViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(),) }
            factory { AppStatusDebugViewModel(get(), get()) }
            factory { AppStatusViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
            factory { GeneralInfoViewModel(get(), get()) }
            factory { LocationSettingsViewModel(get(), get(), get(), get(), get(), get(), get()) }
            factory { WelcomeOnboardingViewModel(get(), get()) }
            factory { (groupID: String) -> GroupJoinWelcomeViewModel(groupID, get(), get(), get(), get(), get(), get()) }
            factory { (groupID: String) -> BatteryNotificationsViewModel(groupID, get(), get(), get(), get(), get()) }
            factory { AppThemeViewModel(get()) }
            factory { MeasurementSystemViewModel(get(), get()) }
            factory { NotificationsGroupingViewModel(get()) }
            factory { MapInteractionsViewModel(get()) }
            factory { MapsProviderViewModel(get(), get(), get(), get(), get(), get()) }
            factory { DefaultNavigationAppViewModel(get()) }
            factory { PlaceSearchSettingsViewModel(get(), get()) }
            factory { PersonalSpaceFeatureSettingsViewModel(get()) }
            factory { (groupId: String) -> LocationHistoryDeleteViewModel(groupId = groupId.asGroupOrSpaceId(), get(), get(), get(), get(), get(), get()) }
            factory { PersonalSpaceViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
            factory { PersonalSpaceSettingsViewModel(get(), get()) }
            factory { (groupId: String, placeId: String) -> PlaceSensitivityViewModel(groupId = groupId, placeId = placeId, get(), get(), get(), get()) }
            factory { (groupId: String, placeId: String) -> PlaceImprovementsViewModel(groupId = groupId, placeId = placeId, get(), get(), get()) }
            factory { (groupId: String, placeId: String) -> FalseLocationsViewModel(groupId = groupId, placeId = placeId, get(), get(), get(), get(), get()) }
            factory { params -> WifiNetworksViewModel(placeId = params.getOrNull<String>(), get(), get(), get(), get()) }
            factory { AppSettingsViewModel(get(), get(), get()) }
        }
    }

    object Instances : KoinComponent {
        val coreAppManager: CoreAppManager get() = get()
        val placesRepo: PlacesRepository get() = get()
        val placesActivityProcessor: PlacesActivityProcessor get() = get()
        val locationSharingManager: LocationSharingManager get() = get()
        val locationPerformanceManager: LocationPerformanceManager get() = get()
        val userDataUpdate: UpdateUserDataUseCase get() = get()
        val refreshEverything: RefreshEverythingUseCase get() = get()
        val pushProvider: IPushProviderManager get() = get()
        val locationStatusProvider: ILocationStatusProvider get() = get()
        val deviceApiProvider: IDeviceApiProvider get() = get()
        val inAppLogger: InAppLogger get() = get()
        val appBuildConfig: AppBuildConfig get() = get()
    }
}
