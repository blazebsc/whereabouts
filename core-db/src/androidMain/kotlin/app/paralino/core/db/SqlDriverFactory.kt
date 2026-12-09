package app.paralino.core.db

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase
import app.paralino.core.db.logs.AppLogsDatabase
import app.paralino.core.db.main.AppMainDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver
import java.io.File
import java.security.SecureRandom
import java.util.Base64

actual class SqlDriverFactory(private val context: Context) {

    /** Keystore-backed settings — the passphrase never sits on disk in the clear. */
    private val secureSettings by lazy { AppPrefsProvider(context).appSettings }

    /**
     * Random per-install passphrase, stored in the Keystore-backed encrypted
     * app prefs (never on disk in the clear). Printable so it can be embedded
     * in migration SQL without escaping issues.
     */
    private val dbPassphrase: String by lazy {
        val existing = secureSettings.getString(PASSPHRASE_KEY, "")
        existing.ifBlank {
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
                .also { secureSettings.putString(PASSPHRASE_KEY, it) }
        }
    }

    init {
        runCatching { System.loadLibrary("sqlcipher") }
    }

    /**
     * Converts an existing plaintext database to a SQLCipher-encrypted one
     * via the official `sqlcipher_export` path. On any failure the plaintext
     * files are left untouched and the marker stays false — the app falls
     * back to the previous behavior instead of losing data (worst case the
     * user logs in again after a later successful migration).
     */
    private fun migrateToEncrypted(dbFile: File, markerKey: String) {
        if (!dbFile.exists() || secureSettings.getBoolean(markerKey, false)) return
        // a file that isn't plaintext SQLite is already encrypted (fresh
        // SQLCipher creation or an earlier completed migration) — mark and
        // skip. Opening an encrypted file in plaintext mode fires the default
        // error handler and wedges the opening process.
        if (!isPlaintextSqlite(dbFile)) {
            secureSettings.putBoolean(markerKey, true)
            return
        }
        try {
            // SQLCipher without a passphrase opens a plaintext database
            val plain = SQLiteDatabase.openOrCreateDatabase(dbFile.absolutePath, null)
            plain.use { db ->
                // fold the WAL into the main file so nothing is missed
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
                val encFile = File(dbFile.parentFile, dbFile.name + ".enc")
                encFile.delete()
                db.rawExecSQL(
                    "ATTACH DATABASE '${encFile.absolutePath}' AS encrypted KEY '$dbPassphrase'"
                )
                db.rawExecSQL("SELECT sqlcipher_export('encrypted')")
                db.rawExecSQL("DETACH DATABASE encrypted")
            }
            // swap: remove plaintext files, promote the encrypted one
            File(dbFile.absolutePath + "-wal").delete()
            File(dbFile.absolutePath + "-shm").delete()
            if (dbFile.delete() && File(dbFile.parentFile, dbFile.name + ".enc").renameTo(dbFile)) {
                secureSettings.putBoolean(markerKey, true)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** true when the file carries the standard plaintext SQLite header. */
    private fun isPlaintextSqlite(dbFile: File): Boolean = runCatching {
        java.io.RandomAccessFile(dbFile, "r").use { f ->
            val header = ByteArray(16)
            f.readFully(header)
            String(header, Charsets.US_ASCII) == "SQLite format 3\u0000"
        }
    }.getOrDefault(false)

    /** zetetic's native Room-3-KMP driver: opens/creates SQLCipher-encrypted databases. */
    private fun encryptedDriver(dbFile: File): SQLCipherDriver {
        android.util.Log.w("SqlDriverFactory", "encryptedDriver file=${dbFile.name} exists=${dbFile.exists()} passLen=${dbPassphrase.length}")
        return SQLCipherDriver(
            dbPassphrase.toByteArray(),
            null as net.zetetic.database.sqlcipher.SQLiteDatabaseHook?,
            null as net.zetetic.database.DatabaseErrorHandler?
        )
    }

    actual fun createMainDatabaseBuilder(): RoomDatabase.Builder<AppMainDatabase> {
        val appContext = context.applicationContext
        val dbFile = appContext.getDatabasePath("paralino_main.db")
        migrateToEncrypted(dbFile, MARKER_MAIN)
        return Room.databaseBuilder<AppMainDatabase>(
            context = appContext,
            name = dbFile.absolutePath
        )
            .setDriver(encryptedDriver(dbFile))
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
    }

    actual fun createLogsDatabaseBuilder(): RoomDatabase.Builder<AppLogsDatabase> {
        val appContext = context.applicationContext
        val dbFile = appContext.getDatabasePath("paralino_logs.db")
        migrateToEncrypted(dbFile, MARKER_LOGS)
        return Room.databaseBuilder<AppLogsDatabase>(
            context = appContext,
            name = dbFile.absolutePath
        )
            .setDriver(encryptedDriver(dbFile))
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
    }

    private companion object {
        const val PASSPHRASE_KEY = "prefs.user.databasePassphrase"
        const val MARKER_MAIN = "prefs.user.mainDbEncrypted"
        const val MARKER_LOGS = "prefs.user.logsDbEncrypted"
    }
}
