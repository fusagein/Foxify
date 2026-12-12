package io.foxify.android

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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

    private fun copyToClipboard(text: String) {
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("Foxify", text))
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }
}
