package app.paralino.core.presentation.settings.generic

import app.paralino.core.db.AppPrefs
import app.paralino.core.models.base.DeviceType
import app.paralino.core.models.settings.IOSNavigationAppType
import app.paralino.core.presentation.CoreViewModel
import app.paralino.core.provider.NotificationSocketServiceManager
import app.paralino.core.provider.current
import app.paralino.core.repo.base.AppConfigRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class AppSettingsViewModel(
    private val appConfigRepo: AppConfigRepository,
    private val notificationServiceManager: NotificationSocketServiceManager,
    private val appPrefs: AppPrefs,
) : CoreViewModel() {

    private val _uiState = MutableStateFlow(AppSettingsScreenState().copy(blockScreenshots = appPrefs.blockScreenshots))
    val uiState: StateFlow<AppSettingsScreenState> = _uiState.asStateFlow()

    init {
        updateState()
    }

    /** fork: screenshots/app-switcher exposure toggle — applied live in onResume. */
    fun toggleBlockScreenshots() {
        appPrefs.blockScreenshots = !appPrefs.blockScreenshots
        _uiState.update { it.copy(blockScreenshots = appPrefs.blockScreenshots) }
    }

    private fun updateState() {
        _uiState.update {
            it.copy(
                showMapsProvider = DeviceType.current == DeviceType.Android,
                showSystemNotificationSettings = DeviceType.current == DeviceType.Android,
                showNavigationApps = DeviceType.current == DeviceType.iOS && IOSNavigationAppType.supportedMaps().size > 1,
                showNotificationSocket = notificationServiceManager.hasNotificationSocketService(),
                blockScreenshots = appPrefs.blockScreenshots
            )
        }
    }
}
