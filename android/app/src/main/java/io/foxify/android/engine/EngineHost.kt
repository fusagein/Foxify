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
import io.foxify.android.data.ServerDirectory
import io.foxify.android.data.Store
import io.foxify.android.data.UsageMeter
import io.foxify.android.net.FxAccounts
import io.foxify.android.net.Guardian
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * One place that owns the engine objects for the process.
 *
 * The UI asks this for what it needs and never constructs a client, a store or a tunnel
 * itself, which keeps the dependency order honest: store -> directory -> core.
 */
object EngineHost {

    lateinit var store: Store
        private set
    lateinit var directory: ServerDirectory
        private set
    lateinit var accounts: FxAccounts
        private set
    lateinit var guardian: Guardian
        private set
    lateinit var usage: UsageMeter
        private set
    lateinit var tunnel: Tunnel
        private set

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The current log, for the copy action on the About screen. */
    /**
     * The log as text, with the environment at the top.
     *
     * Both kinds of line the app produces live here: the short list the Diagnostics page
     * draws, and [LogBook], which keeps every line with a timestamp and its source. The
     * header is what makes a pasted log useful — device, core build and protocol decide
     * half of the diagnoses on their own.
     */
    fun logs(): String {
        val book = LogBook.dump()
        val legacy = CoreController.logs.value
        if (book.lines().size > 7 || legacy.isEmpty()) return book
        return book + "\n# early lines\n" + legacy.joinToString("\n")
    }

    /** Writes the log next to the app's data and returns the file, or null on failure. */
    fun writeLogFile(context: Context): java.io.File? = runCatching {
        val dir = java.io.File(context.filesDir, "logs").apply { mkdirs() }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val file = java.io.File(dir, "foxify-$stamp.log")
        file.writeText(logs())
        file
    }.getOrNull()

    @Volatile
    private var initialised = false

    fun init(context: Context) {
        if (initialised) return
        synchronized(this) {
            if (initialised) return
            val app = context.applicationContext
            store = Store(app)
            directory = ServerDirectory(store)
            accounts = FxAccounts(store)
            guardian = Guardian(store, accounts)
            usage = UsageMeter(store)
            usage.normalise()
            tunnel = Tunnel(app, store, directory, accounts, guardian)
            // The Mozilla directory is worth refreshing in the background: the cache is
            // only a fallback for the first cold start.
            scope.launch { directory.refresh() }
            initialised = true
        }
    }
}
