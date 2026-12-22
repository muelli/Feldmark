// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.github.muelli.feldmark

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import io.github.muelli.feldmark.engine.EngineConnection
import io.github.muelli.feldmark.engine.EngineService.Companion.clientHome
import io.github.muelli.feldmark.log.Log
import io.github.muelli.feldmark.log.LogLevel
import io.github.muelli.feldmark.log.LogSink
import io.github.muelli.feldmark.log.Redactor
import io.github.muelli.feldmark.log.RotatingLogFile
import io.github.muelli.feldmark.store.CardStore
import io.github.muelli.feldmark.store.DictionaryStore
import io.github.muelli.feldmark.store.EngagementLog
import io.github.muelli.feldmark.store.LineFile
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Runs once in each process: the UI, and `:engine`. */
class FeldmarkApplication : Application() {
    /** For the UI process only. */
    val engine by lazy { EngineConnection(this) }
    val cards by lazy { CardStore(File(filesDir, "cards")) }
    val dictionaries by lazy { DictionaryStore(File(filesDir, "dictionaries")) }

    /** For all files of the library: one thread at a time, so that changes reach the disk in their order. */
    val io = Dispatchers.IO.limitedParallelism(1)
    val engagement by lazy { EngagementLog(File(filesDir, "engagement.log")) }
    val history by lazy { LineFile(File(filesDir, "history.txt")) }
    val snippets by lazy { LineFile(File(filesDir, "snippets.txt"), TerminalViewModel.SNIPPETS) }
    val journal by lazy { Journal(engagement, scope, io) }
    private val scope = CoroutineScope(SupervisorJob())
    val work by lazy {
        val keys = { name: String -> ClientDictionaries(this).read(name).decodeToString() }
        CardWork(engine.session, journal, cards, dictionaries, clientHome, keys, scope, io)
    }

    override fun onCreate() {
        super.onCreate()
        val process = getProcessName().substringAfter(':', "ui")
        val files = LogStorage(this)
        Log.install(process, files.level, listOf(RotatingLogFile(files.dir, process), Logcat))
        Log.info("App") { "process start: version ${versionName()}, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}" }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            Log.error("App", error) { "crash" }
            previous?.uncaughtException(thread, error)
        }
        if (process == "ui") {
            journal.follow(engine.session)
            engine.find()
        }
    }
}

fun Context.versionName(): String = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

/** The log folder and the recorded level. Not in any backup or device transfer: logs hold keys. */
class LogStorage(private val context: Context) {
    val dir = File(context.noBackupFilesDir, "log")
    private val levelFile = File(context.noBackupFilesDir, "log-level")

    /** What this phone records. Debug builds default to TRACE, release builds to INFO. */
    var level: LogLevel
        get() = try {
            LogLevel.entries.firstOrNull { it.name == levelFile.readText() } ?: defaultLevel
        } catch (_: IOException) {
            defaultLevel
        }
        set(value) = levelFile.writeText(value.name)

    private val defaultLevel: LogLevel
        get() = if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) LogLevel.TRACE else LogLevel.INFO
}

/** Always redacted: logcat leaves the app, for example in an Android bug report. */
private val Logcat = LogSink { entry ->
    val priority = when (entry.level) {
        LogLevel.TRACE -> android.util.Log.VERBOSE
        LogLevel.DEBUG -> android.util.Log.DEBUG
        LogLevel.INFO -> android.util.Log.INFO
        LogLevel.WARN -> android.util.Log.WARN
        LogLevel.ERROR -> android.util.Log.ERROR
    }
    android.util.Log.println(priority, "Feldmark/${entry.tag}", Redactor.redact(entry.message))
}
