package app.paralino.core.db

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.NativeSQLiteDriver
import app.paralino.core.db.logs.AppLogsDatabase
import app.paralino.core.db.main.AppMainDatabase
import app.paralino.core.models.AppBuildConfig
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

actual class SqlDriverFactory(private val appBuildConfig: AppBuildConfig) {
    actual fun createMainDatabaseBuilder(): RoomDatabase.Builder<AppMainDatabase> {
        val dbFile = "${databaseDirectory()}/paralino_main.db"

        return Room.databaseBuilder<AppMainDatabase>(
            name = dbFile
        )
            .setDriver(NativeSQLiteDriver())
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
    }

    actual fun createLogsDatabaseBuilder(): RoomDatabase.Builder<AppLogsDatabase> {
        val dbFile = "${databaseDirectory()}/paralino_logs.db"

        return Room.databaseBuilder<AppLogsDatabase>(
            name = dbFile
        )
            .setDriver(NativeSQLiteDriver())
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
    }

    // Sideloaded / self-signed builds without the app-groups entitlement get
    // a null group container URL — fall back to the app Documents directory.
    private fun databaseDirectory(): String {
        val groupPath = NSFileManager.defaultManager
            .containerURLForSecurityApplicationGroupIdentifier(groupIdentifier = appBuildConfig.iOSAppGroup)
            ?.path
        if (groupPath != null) return groupPath

        return NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String
            ?: error("Unable to resolve a database directory")
    }
}
