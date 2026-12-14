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
import android.os.Build
import io.foxify.android.Crash
import java.io.File

/**
 * Turns a silent death into a sentence.
 *
 * The core runs in this process. If it aborts — a Go panic, a native fault — there is no
 * Java exception to catch, no crash dialog and no stack trace: the app simply disappears.
 * Nothing in the app can survive that, but the *next* launch can know it happened, and
 * the difference between the two explanations matters:
 *
 *  - the tunnel is on and the service is running, yet the process was recreated;
 *  - the tunnel is on and the service is gone.
 *
 * So a start is written down before the core is touched, and the next launch reads it.
 * The record is cleared as soon as a start succeeds, so a normal restart of the app is
 * never reported as a crash.
 */
object StartWatchdog {

    private const val MARKER = "tunnel-start.marker"

    private fun marker(context: Context): File = File(context.filesDir, MARKER)

    /** Called immediately before the core is handed the configuration. */
    fun arm(context: Context, label: String) {
        runCatching {
            marker(context).writeText(
                buildString {
                    appendLine(label)
                    appendLine(System.currentTimeMillis())
                    appendLine(Build.MANUFACTURER + " " + Build.MODEL)
                    appendLine("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
                    appendLine(Build.SUPPORTED_ABIS.joinToString())
                }
            )
        }
    }

    /** Called when the core reported a working tunnel: the start was not fatal. */
    fun disarm(context: Context) {
        runCatching { marker(context).delete() }
    }

    /**
     * Explains the previous run, if it died mid-start, or returns null when there is
     * nothing to explain.
     *
     * The wording deliberately blames neither the app nor the device: at this point the
     * only certain fact is that the process ended while the core was starting.
     */
    fun explain(context: Context): String? {
        val file = marker(context)
        if (!file.exists()) return null
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        runCatching { file.delete() }
        if (lines.isEmpty()) return null
        val label = lines.getOrNull(0).orEmpty()
        val tunnelStillUp = vpnInterfaceExists(context)
        val serviceAlive = FoxifyVpnService.isRunning
        val coreLog = Crash.takeCoreLog(context)
        return buildString {
            appendLine("The previous attempt to connect ended in a hard stop.")
            appendLine("location : $label")
            appendLine("device   : ${lines.getOrNull(2).orEmpty()} / ${lines.getOrNull(3).orEmpty()}")
            appendLine("abi      : ${lines.getOrNull(4).orEmpty()}")
            appendLine("tunnel   : " + if (tunnelStillUp) "interface still present" else "interface gone")
            appendLine("service  : " + if (serviceAlive) "still running" else "gone")
            appendLine()
            appendLine("Cause: the core process stopped abnormally (not a handled error, so")
            appendLine("there is no Java stack trace for it). The last thing the core wrote:")
            appendLine()
            if (coreLog.isNullOrBlank()) {
                appendLine("(the core wrote no crash log before it stopped)")
                appendLine()
                appendLine("That usually means the fault was in the tunnel core's native code")
                appendLine("or the app was killed for memory by Android. Foxify now refuses to")
                appendLine("guess: report this text as it is.")
            } else {
                append(coreLog)
            }
        }
    }

    private fun vpnInterfaceExists(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.allNetworks.any { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(
                android.net.NetworkCapabilities.TRANSPORT_VPN
            ) == true
        }
    }.getOrDefault(false)
}
