package app.paralino.core.provider

import app.paralino.core.db.AppPrefs
import app.paralino.core.db.AppPrefsProvider
import app.paralino.core.models.ApiServerConfig

/**
 * Fork bootstrap (mirrors Android DI + Desktop Main): a previously
 * configured self-hosted server wins over the production default.
 Resolve prod config before DI exists, since AppBuildConfig itself
 * depends on the answer. Called from Swift CoreKoinSetup.
 */
object SelfHostBootstrap {
    fun resolveProdServerConfig(
        iOSTeamId: String,
        appPackageName: String,
        production: ApiServerConfig,
    ): ApiServerConfig {
        val prefs = AppPrefs(AppPrefsProvider(iOSTeamId, appPackageName))
        return if (prefs.hasSelfHostConfig) {
            ApiServerConfig(
                serverUrl = prefs.selfHostServerUrl,
                projectId = prefs.selfHostProjectId,
                publicServerUrl = prefs.selfHostPublicUrl,
            )
        } else {
            production
        }
    }
}
