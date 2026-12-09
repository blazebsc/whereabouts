package app.paralino.core.db

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.russhwolf.settings.Settings
import com.russhwolf.settings.SharedPreferencesSettings

actual class AppPrefsProvider(context: Context) {
    // commit = true: synchronous writes. The fork restarts the process right
    // after onboarding server-config changes; async apply() loses them.
    actual val userSettings: Settings = SharedPreferencesSettings(
        encryptedPrefs(context, "paralino_prefs_user"),
        commit = true
    )
    actual val appSettings: Settings = SharedPreferencesSettings(
        encryptedPrefs(context, "paralino_prefs_app"),
        commit = true
    )

    /**
     * EncryptedSharedPreferences with self-heal: the AndroidKeyStore master
     * key can outlive the prefs file (pm clear, OEM keystore bugs), leaving
     * the keyset undecryptable — every read then throws and the app cannot
     * start. Detect that, wipe the stale file, recreate. Users lose stored
     * prefs (re-login), which beats a permanently wedged app.
     */
    private fun encryptedPrefs(context: Context, name: String): SharedPreferences {
        return try {
            EncryptedSharedPreferences(context, name, MasterKey(context))
        } catch (e: Exception) {
            context.deleteSharedPreferences(name)
            EncryptedSharedPreferences(context, name, MasterKey(context))
        }
    }
}