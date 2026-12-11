package app.paralino.core.db

import com.russhwolf.settings.PreferencesSettings
import com.russhwolf.settings.Settings
import java.io.File
import java.util.prefs.Preferences

// Desktop: java.util.prefs-backed settings (per-user registry/file store).
// ponytail: unencrypted at rest — Android uses EncryptedSharedPreferences;
// revisit if desktop needs parity (e.g. libsecret via JNA).
actual class AppPrefsProvider {
    actual val userSettings: Settings = PreferencesSettings(
        Preferences.userRoot().node("paralino.prefs_user")
    )
    actual val appSettings: Settings = PreferencesSettings(
        Preferences.userRoot().node("paralino.prefs_app")
    )
}
