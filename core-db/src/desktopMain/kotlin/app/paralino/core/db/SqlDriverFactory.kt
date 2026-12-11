package app.paralino.core.db

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.paralino.core.db.logs.AppLogsDatabase
import app.paralino.core.db.main.AppMainDatabase
import java.io.File

// ponytail: plaintext SQLite on desktop (Android uses SQLCipher) —
// add SQLCipher-JVM/native passphrase later if desktop threat model needs it.
actual class SqlDriverFactory {

    private fun dbFile(name: String): String {
        val base = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
            ?: "${System.getProperty("user.home")}/.local/share"
        val dir = File(base, "paralino").apply { mkdirs() }
        return File(dir, name).absolutePath
    }

    actual fun createMainDatabaseBuilder(): RoomDatabase.Builder<AppMainDatabase> {
        return Room.databaseBuilder<AppMainDatabase>(name = dbFile("paralino_main.db"))
            .setDriver(BundledSQLiteDriver())
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
    }

    actual fun createLogsDatabaseBuilder(): RoomDatabase.Builder<AppLogsDatabase> {
        return Room.databaseBuilder<AppLogsDatabase>(name = dbFile("paralino_logs.db"))
            .setDriver(BundledSQLiteDriver())
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
    }
}
