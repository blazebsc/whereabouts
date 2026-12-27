package app.paralino.core.db

import com.russhwolf.settings.ExperimentalSettingsApi
import com.russhwolf.settings.ExperimentalSettingsImplementation
import com.russhwolf.settings.KeychainSettings
import com.russhwolf.settings.Settings
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Security.kSecAttrAccessGroup
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.Cleaner
import kotlin.native.ref.createCleaner

actual class AppPrefsProvider(iOSTeamId: String, appPackageName: String) {

    // TEAM_ID comes from the developer's Xcode settings; without it (e.g.
    // ad-hoc signed simulator builds) there is no team prefix to build a
    // keychain access group from — fall back to the default group instead
    // of requesting ".<bundle>.SharedItems", which keychain rejects (-34018).
    // Team/package are plain strings (not AppBuildConfig) so Swift can
    // construct this before DI exists to resolve the self-host config
    // for AppBuildConfig (see CoreKoinSetup).
    private val accessGroup = iOSTeamId.takeIf { it.isNotBlank() }
        ?.let { "$it.$appPackageName.SharedItems" }

    private val _userSetting = KeychainSettingsFix(
        service = "paralino_prefs_user",
        accessGroup = accessGroup
    )
    private val _appSettings = KeychainSettingsFix(
        service = "paralino_prefs_app",
        accessGroup = accessGroup
    )

    @OptIn(ExperimentalSettingsImplementation::class)
    actual val userSettings: Settings = _userSetting.settings

    @OptIn(ExperimentalSettingsImplementation::class)
    actual val appSettings: Settings = _appSettings.settings
}


/**
 * Temporary solution
 * Copy of: https://github.com/russhwolf/multiplatform-settings/blob/main/multiplatform-settings/src/appleMain/kotlin/com/russhwolf/settings/KeychainSettings.kt
 * Added kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly options to saving and updating data
 * Added kSecAttrAccessGroup to specific app group to share keychain items
 * TODO remove when and if support is added directly to library
 */

@OptIn(
    ExperimentalForeignApi::class,
    ExperimentalSettingsApi::class,
    ExperimentalSettingsImplementation::class
)
private class KeychainSettingsFix(service: String, accessGroup: String?) {

    @OptIn(ExperimentalNativeApi::class)
    private val serviceCleaner: Cleaner?

    @OptIn(ExperimentalNativeApi::class)
    private val groupCleaner: Cleaner?

    val settings: KeychainSettings

    init {
        val cfService = CFBridgingRetain(service)
        val cfGroup = accessGroup?.let { CFBridgingRetain(it) }

        settings = KeychainSettings(
            *listOfNotNull(
                kSecClass to kSecClassGenericPassword,
                kSecAttrService to cfService,
                cfGroup?.let { kSecAttrAccessGroup to it },
                kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            ).toTypedArray()
        )

        @OptIn(ExperimentalNativeApi::class)
        serviceCleaner = createCleaner(cfService) { CFBridgingRelease(it) }

        @OptIn(ExperimentalNativeApi::class)
        groupCleaner = cfGroup?.let { createCleaner(it) { cf -> CFBridgingRelease(cf) } }
    }
}
