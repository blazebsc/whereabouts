package app.paralino.android.provider

import app.paralino.core.db.AppPrefs
import app.paralino.core.provider.ICrashReportingLogr
import app.paralino.core.provider.LogPriority
import app.paralino.core.repo.base.AppConfigRepository
import app.paralino.core.utils.exceptions.InternalConnectionException
import app.paralino.core.utils.exceptions.MissingGroupKeyException
import app.paralino.core.utils.exceptions.RemoteConnectionException
import kotlinx.coroutines.CancellationException
import java.net.ConnectException
import java.net.SocketTimeoutException

class CrashReportingLogr(
    private val appConfig: AppConfigRepository,
    private val appPrefs: AppPrefs
): ICrashReportingLogr() {
    override fun systemLog(
        priority: LogPriority,
        tag: String?,
        message: String,
        fullOutput: String,
        t: Throwable?
    ) {
        // the pref read decrypts via the keystore — it must NEVER throw inside
        // a log call, or it masks the real exception and can kill the app
        val reportingEnabled = runCatching { appPrefs.errorReporting }.getOrDefault(true)
        if (!reportingEnabled) {
            return
        }

        if (priority != LogPriority.ERROR || !appConfig.logErrorsToRemote) {
            return
        }

        val exceptionAllowed = t != null
                && t !is SocketTimeoutException
                && t !is InternalConnectionException
                && t !is ConnectException
                && t !is MissingGroupKeyException
                && t !is CancellationException
                && t !is RemoteConnectionException

        // fork: no remote crash reporting — errors stay in logcat. Use
        // android.util.Log directly: logging back through logg would re-enter
        // this method and recurse to a StackOverflowError.
        if (t != null) {
            android.util.Log.e("crash_reporting", message, t)
        } else {
            android.util.Log.e("crash_reporting", message)
        }
    }
}