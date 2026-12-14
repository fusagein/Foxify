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

package io.foxify.android.engine

import android.content.Context
import android.net.VpnService
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.SystemProxyStatus

/**
 * The sing-box core, running in this process through the libbox native library.
 *
 * There is no shell, no bundled binary and no interpreter: `libbox.so` is the same Go
 * core the desktop clients ship, loaded through the gomobile bridge. Everything the UI
 * shows comes out of it — connections, throughput, errors — so a bug in this class is a
 * visible bug, not a silent one.
 *
 * Which core, exactly, is a build-time choice. The `play` flavour ships the widely
 * published libbox 1.14.2, which speaks HTTP/1.1 CONNECT to the edge. The `foxify-core`
 * flavour ships the same core build the working Windows client bundles — the one that
 * speaks HTTP/2 to Mozilla's MASQUE edges with a rotating bearer token. That difference
 * is not cosmetic: an edge that expects HTTP/2 answers a CONNECT tunnel with a 400 and
 * the tunnel then carries nothing while still looking "up".
 */
object SingBox {

    /** Bound as soon as libbox is loaded; the Java bridge needs it for class loading. */
    @androidx.annotation.Keep
    @JvmStatic
    var platform: Platform? = null

    private var setupDone = false

    /**
     * The port the core's command channel listens on.
     *
     * Both the core and the status client must agree on it; fixing it here (instead of
     * letting the core choose) is what makes the two halves meet.
     */
    const val COMMAND_PORT = 47101

    /** Fixed name of the core's stderr file, in filesDir (see [io.foxify.android.Crash]). */
    const val CRASH_LOG_SOURCE = "android"

    /** Shared secret for the local command channel; it never leaves the process. */
    private const val COMMAND_SECRET = "foxify-local-command"

    /**
     * The core's own version string, or a sentence saying why it is not there.
     *
     * This used to swallow the failure and return "": an empty label on the Diagnostics
     * screen that told the user and the developer exactly nothing. The error is the
     * interesting part — a native library that will not load means the app has no core
     * at all, whatever the UI says.
     */
    val version: String by lazy {
        try {
            val reported = Libbox.version()
            if (reported.isNullOrBlank()) "loaded, but reported no version" else reported
        } catch (ex: Throwable) {
            "not loaded: " + ex.javaClass.simpleName + (ex.message?.let { ": $it" } ?: "")
        }
    }

    /** True when the native library answered, i.e. there is a core in this process. */
    val available: Boolean
        get() {
            val reported = version
            return !reported.startsWith("not loaded") && !reported.startsWith("loaded, but")
        }

    /** The Go runtime behind the bridge, for the Diagnostics screen. */
    val goVersion: String by lazy {
        runCatching { Libbox.goVersion() }.getOrElse { "unknown" }
    }

    /**
     * Whether this core build can speak HTTP/2 CONNECT with a dynamic bearer token.
     *
     * The field set is not the same across builds and both ways of guessing are silent:
     * send the fields to a core that has no such fields and it rejects the document; omit
     * them on a core that has them and it falls back to HTTP/1.1 and the edge refuses.
     * The Diagnostics screen shows this line so the answer is never a mystery.
     */
    val protocol: String by lazy {
        CoreCapabilities.http2BearerSupported()
    }

    /**
     * One-time native initialisation. `SetupOptions` owns the paths the core writes to:
     * a persistent base path for the cache and a temp path for generated rule sets.
     */
    fun setup(context: Context) {
        if (setupDone) return
        val base = context.filesDir.absolutePath
        val options = SetupOptions().apply {
            basePath = base
            workingPath = base
            tempPath = context.cacheDir.absolutePath
            // The Android stack needs the core's fix for Go's signal handling.
            fixAndroidStack = true
            commandServerListenPort = COMMAND_PORT
            commandServerSecret = COMMAND_SECRET
            /*
             * 300 was too small to be useful: the lines that explain a failure are the
             * ones the core writes while it parses the document, and by the time the user
             * opens Diagnostics they had rolled out of the ring. This is a ring in
             * memory, a few hundred kilobytes at most, and it is the difference between
             * "it does not work" and a sentence naming the reason.
             */
            logMaxLines = 4000
            // Crash reports stay local; nothing is uploaded.
            debug = false
            // The file name the core uses for its own stderr. A Go panic writes its
            // trace here, and this is the only record of an abort that Kotlin cannot
            // catch — so the name is fixed and read back on the next launch.
            crashReportSource = CRASH_LOG_SOURCE
            appVersion = BuildVersion.full(context)
        }
        try {
            Libbox.setup(options)
            setupDone = true
        } catch (ex: Exception) {
            throw IllegalStateException("The VPN core could not start on this device: ${ex.message}", ex)
        }
    }

    /** Validates a configuration document before it is handed to the tunnel. */
    fun check(configJson: String) {
        Libbox.checkConfig(configJson)
    }

    fun newServer(handler: io.nekohasekai.libbox.CommandServerHandler, platform: Platform): io.nekohasekai.libbox.CommandServer =
        Libbox.newCommandServer(handler, platform)

    /** The proxy status the core reports back to its command channel. */
    fun systemProxyOff(): SystemProxyStatus = SystemProxyStatus().apply {
        available = false
        enabled = false
    }

    /** The VPN permission intent, kept next to the core it belongs to. */
    fun prepare(context: Context): android.content.Intent? = VpnService.prepare(context)
}
