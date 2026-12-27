//
//  CrashReportingLogr.swift
//  paralino-ios
//
//  Created by Zelimir on 2024-11-09.
//
import Foundation
import os
import shared

// Parity with Android: no remote crash reporting — errors stay in the
// OS log (logcat on Android, os_log here). Same gating as before:
// build-config opt-in (canLogToRemote) + priority + exception filters.
class CrashReportingLogr: ICrashReportingLogr {

    let canLogToRemote: Bool
    private let logger = Logger(subsystem: "app.whereabouts.ios", category: "crash_reporting")

    init(canLogToRemote: Bool) {
        self.canLogToRemote = canLogToRemote
    }

    override func systemLog(priority: LogPriority, tag: String?, message: String, fullOutput: String, t: KotlinThrowable?) {
        guard canLogToRemote else { return }
        guard priority == LogPriority.error else { return }
        if t is InternalConnectionException
            || t is RemoteConnectionException
            || t is TimeoutException
            || t is MissingGroupKeyException
            || t is KotlinCancellationException {
            return
        }
        // manually checking for HTTPClientError since it gets mapped to a typed exception
        if t?.message?.contains("HTTPClientError") == true { return }

        logger.error("crash_reporting: \(fullOutput, privacy: .public)")
        if let error = t?.description() {
            logger.error("crash_reporting: \(error, privacy: .public)")
        }
    }
}
