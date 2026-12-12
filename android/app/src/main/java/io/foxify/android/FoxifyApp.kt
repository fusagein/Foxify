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
 * launch. It is the only reason `App` exists.
 */
class FoxifyApp : Application() {

    override fun onCreate() {
        super.onCreate()
        install(this)

        // Anything the core or the service logged before dying is written out too, so a
        // native failure still leaves a trail behind.
        val previous = Crash.lastReport(this)
        if (previous != null) {
            Crash.pending = previous
            io.foxify.android.engine.CoreController.onDebug("previous run ended with:\n$previous")
        }

        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val report = buildString {
                appendLine("Foxify crash")
                appendLine("time   : ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
                appendLine("thread : ${thread.name}")
                appendLine("device : ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, " +
                    "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
                appendLine("phase  : ${io.foxify.android.engine.CoreController.phase.value}")
                appendLine()
                append(describe(error))
                val tail = io.foxify.android.engine.CoreController.logs.value.takeLast(40)
                if (tail.isNotEmpty()) {
                    appendLine()
                    appendLine("--- log tail ---")
                    tail.forEach { appendLine(it) }
                }
            }
            Crash.save(this, report)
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

/** The crash file itself; small, private, and never uploaded. */
object Crash {

    private const val FILE_NAME = "last-crash.txt"
    private const val MAX_BYTES = 64 * 1024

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

    fun clear() {
        pending = null
        runCatching { file()?.delete() }
    }
}
