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

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import io.foxify.android.engine.EngineHost
import io.foxify.android.ui.Fx
import io.foxify.android.ui.Shell

/**
 * The single activity.
 *
 * It does three things the UI library cannot do for itself: initialise the engine before
 * the first frame, ask for the notification permission a foreground service needs, and
 * get out of the way. Everything else lives in Compose.
 */
class MainActivity : ComponentActivity() {

    private val notifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Denial only costs the persistent notification, not the tunnel. */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        EngineHost.init(this)
        askForNotifications()
        setContent {
            Shell(
                modifier = Modifier.fillMaxSize().background(Fx.Bg),
                onCopyLogs = { copyToClipboard(reportText()) },
                onSaveLogs = { saveLogFile() },
                onClearCrash = {
                    io.foxify.android.Crash.clear()
                    Toast.makeText(this, "Crash report dismissed", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** The crash report if there is one, otherwise the live log. */
    private fun reportText(): String {
        val crash = io.foxify.android.Crash.pending
        return if (!crash.isNullOrBlank()) crash else EngineHost.logs()
    }

    /**
     * Puts the same text in a file and offers it to another app.
     *
     * A log that can only be pasted is a log that has to be retyped on the device that
     * needs it; a share sheet gets the file off the phone without a cable.
     */
    private fun saveLogFile() {
        val file = EngineHost.writeLogFile(this)
        if (file == null) {
            Toast.makeText(this, "Could not write the log file", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(
            this, "$packageName.files", file
        )
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Foxify log")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(share, "Save or share the Foxify log"))
    }

    private fun copyToClipboard(text: String) {
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("Foxify", text))
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }
}
