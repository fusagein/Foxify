/*
 * Foxify — a client for the Firefox VPN network.
 * Copyright (C) 2026 fusagein
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software Foundation,
 * either version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program. If not, see <https://www.gnu.org/licenses/>.
 */

package io.foxify.android

import android.app.Application
import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * Crash capture.
 *
 * A VPN client that dies on "Connect" without a message is untestable: the user sees the
 * app vanish and the log goes with it. This records the last failure to a file in the
 * app's own directory, keeps the process's own log tail, and reports it on the next
 * launch. It is the only reason [FoxifyApp] exists.
 *
 * Two kinds of death are covered, and they need different evidence:
 *
 *  - a Java/Kotlin exception, caught by the default handler installed here;
 *  - a native abort inside the core (a Go panic cannot be caught from Kotlin), which the
 *    core itself writes to `CrashReport-android.log` in `filesDir`.
 *
 * Both end up in the same report, so the next launch can show one readable story.
 */
class FoxifyApp : Application() {

    override fun onCreate() {
        super.onCreate()
        install(this)
        // Watch the physical network from the first moment: both the core's default
        // interface monitor and the platform DNS resolver need it, and asking
        // ConnectivityManager.activeNetwork while the VPN is up returns the VPN itself.
        io.foxify.android.engine.UnderlyingNetwork.install(this)

        // The previous run's evidence, if it died: the core's own log first (it explains a
        // native abort), then our Java-level report on top of it.
        val coreLog = Crash.takeCoreLog(this)
        val previous = Crash.lastReport(this)
        val combined = listOfNotNull(
            previous?.let { "Java-level report\n-----------------\n$it" },
            coreLog?.let { "Core log (native side)\n----------------------\n$it" }
        ).joinToString("\n\n")
        if (combined.isNotBlank()) {
            Crash.pending = combined
            io.foxify.android.engine.CoreController.onDebug(
                "the previous run ended abnormally; its report is on the Diagnostics screen"
            )
        }

        // If the last run died while starting the tunnel, explain it now — this is the
        // only place that can, because the process that saw it is gone.
        val death = io.foxify.android.engine.StartWatchdog.explain(this)
        if (death != null) {
            Crash.pending = listOfNotNull(Crash.pending, death).joinToString("\n\n")
        }

        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val report = buildString {
                appendLine("Foxify crash")
                appendLine("time   : ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
                appendLine("thread : ${thread.name}")
                appendLine("device : ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, " +
                    "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
                appendLine("abi    : ${android.os.Build.SUPPORTED_ABIS.joinToString()}")
                appendLine("phase  : ${io.foxify.android.engine.CoreController.phase.value}")
                appendLine()
                append(describe(error))
                val tail = io.foxify.android.engine.CoreController.logs.value.takeLast(60)
                if (tail.isNotEmpty()) {
                    appendLine()
                    appendLine("--- log tail ---")
                    tail.forEach { appendLine(it) }
                }
            }
            Crash.save(report)
            // Let Android keep its own crash dialog and process death path.
            defaultHandler?.uncaughtException(thread, error) ?: exitProcess(1)
        }
    }

    private fun describe(error: Throwable): String {
        val writer = StringWriter()
        error.printStackTrace(PrintWriter(writer))
        return writer.toString()
    }

    companion object {
        private var defaultHandler: Thread.UncaughtExceptionHandler? = null

        fun install(app: Application) {
            defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
            Crash.context = app
        }
    }
}

/** The crash files themselves; small, private, and never uploaded. */
object Crash {

    private const val FILE_NAME = "last-crash.txt"
    private const val MAX_BYTES = 128 * 1024

    /** The core's stderr file, as named by `SetupOptions.crashReportSource`. */
    private const val CORE_LOG_NAME = "CrashReport-android.log"

    var context: Context? = null

    /** Set at startup when the previous run died; the Diagnostics screen shows it. */
    @Volatile
    var pending: String? = null

    private fun file(): File? = context?.let { File(it.filesDir, FILE_NAME) }

    fun save(text: String) {
        runCatching {
            val target = file() ?: return
            target.writeText(text.take(MAX_BYTES))
        }
    }

    fun lastReport(context: Context): String? {
        val target = File(context.filesDir, FILE_NAME)
        if (!target.exists()) return null
        val text = runCatching { target.readText() }.getOrNull() ?: return null
        // Read once: the next launch should not keep reporting an old crash.
        runCatching { target.delete() }
        return text
    }

    /**
     * The core's own stderr log, if the last run left one with content.
     *
     * A Go panic prints its goroutine trace here before the process dies. The file is
     * also used by the core as its live stderr sink, so it is only treated as a crash
     * report when it actually contains a panic or fatal line — otherwise every normal
     * run would be reported as a crash.
     */
    fun takeCoreLog(context: Context): String? {
        val target = File(context.filesDir, CORE_LOG_NAME)
        if (!target.exists()) return null
        val text = runCatching { target.readText() }.getOrNull() ?: return null
        val interesting = text.contains("panic:") || text.contains("fatal error:") ||
            text.contains("SIGSEGV") || text.contains("SIGABRT")
        runCatching { target.delete() }
        if (!interesting) return null
        // The trace is long; the first 120 lines carry the reason, the rest is goroutines.
        return text.lines().take(120).joinToString("\n")
    }

    fun clear() {
        pending = null
        context?.let { runCatching { File(it.filesDir, CORE_LOG_NAME).delete() } }
        runCatching { file()?.delete() }
    }
}
