package io.foxify.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.foxify.android.Crash
import io.foxify.android.data.Format
import io.foxify.android.engine.CoreController

/**
 * Diagnostics.
 *
 * The screen a support conversation needs: what the core is, whether the interface is
 * up, what it has counted, and the last few hundred lines it logged. Logs are local
 * only and can be copied out; nothing is uploaded.
 */
@Composable
fun DiagnosticsScreen(
    state: UiState,
    onRefresh: () -> Unit,
    onCopyLogs: () -> Unit = {},
    onSaveLogs: () -> Unit = {},
    onClearCrash: () -> Unit = {}
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Fx.Page)
            .padding(bottom = 24.dp)
    ) {
        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Core", style = FxType.Caps)
                    Spacer(Modifier.weight(1f))
                    Pill(
                        state.phase.name.lowercase(),
                        when (state.phase) {
                            CoreController.Phase.Connected -> Fx.Ok
                            CoreController.Phase.NoTraffic -> Fx.Err
                            CoreController.Phase.Error -> Fx.Err
                            CoreController.Phase.Connecting -> Fx.Warn
                            else -> Fx.Text3
                        },
                        Fx.Surface2,
                        Fx.Line
                    )
                }
                Spacer(Modifier.height(8.dp))
                StatRow("sing-box", state.coreVersion.ifEmpty { "not loaded" })
                StatRow("Go runtime", state.goVersion)
                StatRow("Edge protocol", state.coreProtocol.ifEmpty { "not probed yet" })
                StatRow("Platform resolver", state.platformDns.ifEmpty { "not probed yet" })
                StatRow("Command channel", state.channel)
                StatRow("Core proxy proof", state.proof.ifEmpty { "not proved yet" })
                StatRow("Tunnel", when (state.phase) {
                    CoreController.Phase.Connected -> "up, carrying traffic"
                    CoreController.Phase.NoTraffic -> "up, nothing passing"
                    CoreController.Phase.Connecting -> "starting"
                    else -> "down"
                })
                StatRow("Location", state.label)
                StatRow("Server list", "${state.directoryCount} countries")
                StatRow("Uplink total", Format.bytes(state.stats.uplinkTotal))
                StatRow("Downlink total", Format.bytes(state.stats.downlinkTotal))
            }
        }

        val crashReport = Crash.pending
        if (!crashReport.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Surface(
                Modifier.fillMaxWidth(),
                color = Fx.Surface,
                radius = Fx.RMd,
                border = Fx.Err.copy(alpha = 0.5f)
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TablerIcon(Tabler.AlertTriangle, size = 14.dp, tint = Fx.Err)
                        Spacer(Modifier.width(8.dp))
                        Text("Last crash", style = FxType.Caps.copy(color = Fx.Err))
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Fx.RSm))
                            .background(Fx.Inset)
                            .padding(10.dp)
                    ) {
                        Text(
                            crashReport.take(2000),
                            style = FxType.Mono.copy(fontSize = 9.5.sp, color = Fx.Text2)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        GhostButton("Copy crash", onCopyLogs)
                        Spacer(Modifier.width(8.dp))
                        GhostButton("Dismiss", onClearCrash, tone = Fx.Text2)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Log", style = FxType.Caps)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${state.logs.size} lines",
                        style = FxType.Dim.copy(fontSize = 10.sp)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // The two ways out of this screen: paste it somewhere, or hand it a
                    // file. A log nobody can retrieve is the same as no log.
                    GhostButton("Copy log", onCopyLogs)
                    GhostButton("Save to file", onSaveLogs)
                }
                Spacer(Modifier.height(8.dp))
                if (state.logs.isEmpty()) {
                    Text("Nothing logged yet.", style = FxType.Dim)
                } else {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Fx.RSm))
                            .background(Fx.Inset)
                            .padding(10.dp)
                    ) {
                        // Newest at the bottom and the view already scrolled there, so
                        // the last thing that happened is the first thing read.
                        Column {
                            for (line in state.logs) {
                                Text(
                                    line,
                                    style = FxType.Mono.copy(
                                        fontSize = 10.sp,
                                        color = logColor(line)
                                    )
                                )
                                Spacer(Modifier.height(2.dp))
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            "Nothing on this screen leaves the device. Copying the log is the only way it moves.",
            style = FxType.Dim.copy(fontSize = 10.sp)
        )
    }
}

private fun logColor(line: String): Color = when {
    line.contains("ERROR", true) || line.contains("FATAL", true) -> Fx.Err
    line.contains("WARN", true) -> Fx.Warn
    else -> Fx.Text2
}

/** About: what this is, what it is built on, and the licences that come with it. */
@Composable
fun AboutScreen(state: UiState, onCopyLogs: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Fx.Page)
            .padding(bottom = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(46.dp)
                    .height(46.dp)
                    .clip(RoundedCornerShape(Fx.RMd))
                    .background(Fx.AccentTint),
                contentAlignment = Alignment.Center
            ) {
                TablerIcon(Tabler.ShieldCheck, size = 24.dp, tint = Fx.Accent)
            }
            Spacer(Modifier.width(13.dp))
            Column {
                Text("Foxify", style = FxType.Title.copy(fontSize = 22.sp))
                Text("Firefox VPN client for Android", style = FxType.Dim)
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Version $FOXIFY_VERSION", style = FxType.Body.copy(fontSize = 12.5.sp))
        Spacer(Modifier.height(4.dp))
        Text("Core ${state.coreVersion.ifEmpty { "—" }}", style = FxType.Dim)

        Spacer(Modifier.height(18.dp))
        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column(Modifier.padding(14.dp)) {
                Text("How it works", style = FxType.Caps)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Foxify signs in to your Firefox Account, asks Mozilla's Guardian service for a " +
                        "short-lived proxy pass, and runs an HTTP/2 tunnel to the nearest Mozilla edge " +
                        "through sing-box. The pass is refreshed on every connection; nothing is proxied " +
                        "to us, because there is no us.",
                    style = FxType.Dim.copy(lineHeight = 17.sp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column(Modifier.padding(14.dp)) {
                Text("Built with", style = FxType.Caps)
                Spacer(Modifier.height(6.dp))
                StatRow("Foxify", "GPL-3.0-or-later")
                StatRow("sing-box / libbox", "GPL-3.0")
                StatRow("Jetpack Compose", "Apache-2.0")
                StatRow("Kotlin", "Apache-2.0")
                Spacer(Modifier.height(6.dp))
                Text(
                    "Foxify is free software licensed under the GNU General Public License v3.0: " +
                        "you may use, study, share and change it, and any version you distribute " +
                        "must carry the same licence and this source. The full licence is shipped " +
                        "with this app (assets/LICENSE.txt) and is at gnu.org/licenses/gpl-3.0. " +
                        "Foxify is an independent client. Firefox, Mozilla VPN and sing-box are " +
                        "the property of their respective owners.",
                    style = FxType.Dim.copy(fontSize = 10.sp, lineHeight = 15.sp)
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        GhostButton("Copy diagnostics log", onCopyLogs, Modifier.fillMaxWidth())
    }
}
