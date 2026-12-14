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

package io.foxify.android.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.foxify.android.data.CountryFlags
import io.foxify.android.data.Format
import io.foxify.android.engine.CoreController

/**
 * The connection screen.
 *
 * One control, one state, and the numbers the core actually reports underneath it. If
 * nothing is connected the numbers are zero and the text says so — this screen has no
 * "demo mode".
 */
@Composable
fun HomeScreen(
    state: UiState,
    onToggle: () -> Unit,
    onOpenLocations: () -> Unit,
    onSignIn: () -> Unit,
    onRefreshQuota: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Fx.Page)
            .padding(bottom = 20.dp)
    ) {
        if (!state.signedIn) SignInPrompt(onSignIn)
        else Connector(state = state, onToggle = onToggle)

        Spacer(Modifier.height(14.dp))

        LocationCard(state = state, onOpen = onOpenLocations)

        if (state.error.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            NoticeCard(
                icon = Tabler.AlertTriangle,
                text = state.error,
                tone = Fx.Err,
                title = if (state.phase == CoreController.Phase.NoTraffic) {
                    "Connected, but nothing is passing"
                } else {
                    "Could not connect"
                }
            )
        }

        if (state.connected && state.phase == CoreController.Phase.Connected) {
            Spacer(Modifier.height(12.dp))
            TrafficCard(state = state)
        }

        Spacer(Modifier.height(12.dp))
        AllowanceCard(state = state, onRefresh = onRefreshQuota)

        Spacer(Modifier.height(14.dp))
        Text(
            if (state.signedIn)
                "Traffic is tunnelled through Mozilla's edge in ${state.selectedLabel.ifEmpty { "the chosen location" }}. " +
                    "Local network traffic never leaves your device."
            else
                "Connect is available after you sign in with the Firefox Account that holds your VPN plan.",
            style = FxType.Dim.copy(lineHeight = 17.sp)
        )
    }
}

@Composable
private fun SignInPrompt(onSignIn: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Fx.RLg))
            .background(Brush.verticalGradient(listOf(Fx.Surface2, Fx.Surface)))
            .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RLg))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconTile(Tabler.Lock, Fx.AccentSoft, Fx.AccentTint, size = 38.dp)
        Spacer(Modifier.height(12.dp))
        Text("Connect your Firefox Account", style = FxType.H2, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))
        Text(
            "Foxify uses your own Mozilla VPN subscription. Nothing starts until you sign in.",
            style = FxType.Dim.copy(lineHeight = 17.sp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(14.dp))
        PrimaryButton("Sign in", onSignIn, Modifier.fillMaxWidth())
    }
}

/**
 * The shield.
 *
 * The ring is drawn, not imported: a 270-degree arc that fills and turns accent-coloured
 * when the tunnel is up, with the state text inside it. The glow only exists when there
 * is something to glow about.
 */
@Composable
private fun Connector(state: UiState, onToggle: () -> Unit) {
    val connected = state.connected
    val progressTarget = when (state.phase) {
        CoreController.Phase.Connected -> 1f
        // A full arc would claim the tunnel works; it is up, and that is different.
        CoreController.Phase.NoTraffic -> 0.7f
        CoreController.Phase.Connecting, CoreController.Phase.Preparing -> 0.55f
        CoreController.Phase.Stopping -> 0.25f
        CoreController.Phase.Error -> 0.12f
        CoreController.Phase.Idle -> 0.12f
    }
    val progress by animateFloatAsState(progressTarget, tween(600), label = "arc")
    val accent = when (state.phase) {
        CoreController.Phase.Connected -> Fx.Accent
        CoreController.Phase.NoTraffic -> Fx.Err
        CoreController.Phase.Error -> Fx.Err
        CoreController.Phase.Connecting, CoreController.Phase.Preparing -> Fx.AccentSoft
        else -> Fx.Text3
    }

    Column(
        Modifier.fillMaxWidth().padding(top = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(232.dp)) {
                val stroke = 12.dp.toPx()
                val inset = stroke / 2 + 2.dp.toPx()
                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                // Track
                drawArc(
                    color = Fx.LineSoft,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                // Progress
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(accent.copy(alpha = 0.35f), accent, accent)
                    ),
                    startAngle = 135f,
                    sweepAngle = 270f * progress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                if (connected) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(accent.copy(alpha = 0.10f), Color.Transparent),
                            center = center,
                            radius = size.minDimension / 2
                        ),
                        radius = size.minDimension / 2
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TablerIcon(
                    Tabler.ShieldCheck,
                    size = 34.dp,
                    tint = accent,
                    strokeWidth = 1.4f,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                Text(
                    when (state.phase) {
                        CoreController.Phase.Connected -> "Protected"
                        CoreController.Phase.Connecting -> "Connecting"
                        CoreController.Phase.Preparing -> "Waiting for Android"
                        CoreController.Phase.NoTraffic -> "No traffic"
                        CoreController.Phase.Stopping -> "Disconnecting"
                        CoreController.Phase.Error -> "Not protected"
                        CoreController.Phase.Idle -> "Not protected"
                    },
                    style = FxType.Title.copy(
                        fontSize = 22.sp,
                        color = when (state.phase) {
                            CoreController.Phase.Error, CoreController.Phase.NoTraffic -> Fx.Err
                            else -> Fx.Text
                        }
                    )
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    when (state.phase) {
                        CoreController.Phase.Connected -> state.label
                        CoreController.Phase.Connecting -> "Opening a secure tunnel"
                        CoreController.Phase.Preparing -> "Approve the VPN request"
                        CoreController.Phase.NoTraffic -> "Tunnel is up, nothing passes"
                        CoreController.Phase.Stopping -> "Closing the tunnel"
                        CoreController.Phase.Error -> "The tunnel is down"
                        CoreController.Phase.Idle -> "Your traffic is exposed"
                    },
                    style = FxType.Dim
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // The engine line, always visible: which core build is running and what it can
        // speak. If a report says "no traffic", this line already narrows it down.
        Text(
            "${state.coreVersion} · ${state.coreProtocol}",
            style = FxType.Dim.copy(fontSize = 10.sp),
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(14.dp))

        ConnectButton(state = state, onClick = onToggle)
    }
}

@Composable
private fun ConnectButton(state: UiState, onClick: () -> Unit) {
    val enabled = !state.busy && state.signedIn
    val label = when {
        state.connected || state.phase == CoreController.Phase.NoTraffic -> "Disconnect"
        state.phase == CoreController.Phase.Connecting -> "Connecting…"
        state.phase == CoreController.Phase.Stopping -> "Disconnecting…"
        state.phase == CoreController.Phase.Preparing -> "Approve VPN access"
        !state.signedIn -> "Sign in to connect"
        else -> "Connect"
    }
    val tunnelUp = state.connected || state.phase == CoreController.Phase.NoTraffic
    val background: Brush = when {
        !enabled -> Brush.horizontalGradient(listOf(Fx.Surface2, Fx.Surface2))
        // A deep accent fill, not an inset surface: the previous version stacked three
        // near-black colours (fill, border, ink) and produced an unreadable label that
        // looked like a disabled control.
        tunnelUp -> Brush.horizontalGradient(listOf(Fx.AccentDeep, Fx.AccentDeep))
        else -> Brush.horizontalGradient(listOf(Fx.Accent, Fx.AccentDeep))
    }
    val ink = when {
        !enabled -> Fx.Text3
        tunnelUp -> Color.White
        else -> Fx.AccentInk
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(Fx.RMd))
            .background(background)
            // A hairline of the accent's own family, visible on the grey first paint and
            // on the filled state alike, so the control always reads as a button.
            .border(
                1.dp,
                if (enabled) Fx.Accent.copy(alpha = 0.45f) else Fx.Line,
                RoundedCornerShape(Fx.RMd)
            )
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = ink)
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            TablerIcon(
                if (tunnelUp) Tabler.Power else Tabler.Bolt,
                size = 17.dp,
                tint = ink,
                strokeWidth = 1.9f
            )
            Spacer(Modifier.width(9.dp))
            Text(
                label,
                style = FxType.Body.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ink
                )
            )
        }
    }
}

@Composable
private fun LocationCard(state: UiState, onOpen: () -> Unit) {
    Surface(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Fx.RMd))
            .clickable(onClick = onOpen),
        color = Fx.Surface,
        radius = Fx.RMd
    ) {
        Row(
            Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconTile(Tabler.World, Fx.AccentSoft, Fx.AccentTint)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Location", style = FxType.Caps)
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val flag = if (state.settings.countryCode == "REC") ""
                    else CountryFlags.emoji(state.settings.countryCode)
                    if (flag.isNotEmpty()) {
                        Text(flag, style = FxType.Body.copy(fontSize = 15.sp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        state.label.ifEmpty { state.selectedLabel },
                        style = FxType.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    )
                }
            }
            if (state.directoryLoading) {
                Text("loading", style = FxType.Dim)
                Spacer(Modifier.width(8.dp))
            }
            Text("Change", style = FxType.Dim.copy(color = Fx.AccentSoft))
            Spacer(Modifier.width(2.dp))
            TablerIcon(Tabler.ChevronRight, size = 15.dp, tint = Fx.AccentSoft)
        }
    }
}

@Composable
private fun TrafficCard(state: UiState) {
    val seconds = if (state.sessionStart == 0L) 0 else
        (System.currentTimeMillis() - state.sessionStart) / 1000
    Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("This session", style = FxType.Caps)
                Spacer(Modifier.weight(1f))
                // "live" only when the core's channel is live and bytes have moved.
                val moving = state.stats.uplinkTotal + state.stats.downlinkTotal > 0
                val channelLive = state.channel.startsWith("live")
                when {
                    moving && channelLive -> Pill("live", Fx.Ok, Fx.Surface2, Fx.Line)
                    moving -> Pill("counting", Fx.Warn, Fx.Surface2, Fx.Line)
                    else -> Pill("no data yet", Fx.Text3, Fx.Surface2, Fx.Line)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric(
                    Tabler.ArrowDown,
                    "Download",
                    Format.rate(state.stats.downlink),
                    Fx.Ok,
                    Modifier.weight(1f)
                )
                Metric(
                    Tabler.ArrowUp,
                    "Upload",
                    Format.rate(state.stats.uplink),
                    Fx.AccentSoft,
                    Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric(
                    Tabler.Clock,
                    "Duration",
                    Format.duration(seconds),
                    Fx.Text2,
                    Modifier.weight(1f)
                )
                Metric(
                    Tabler.Activity,
                    "Transferred",
                    Format.bytes(state.stats.uplinkTotal + state.stats.downlinkTotal),
                    Fx.Text2,
                    Modifier.weight(1f)
                )
            }
            if (state.stats.uplinkTotal + state.stats.downlinkTotal == 0L) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "The core has not reported any bytes yet. Open a page or refresh the " +
                        "location list; if this stays at zero, the tunnel is not carrying " +
                        "traffic and Diagnostics says why.",
                    style = FxType.Dim
                )
            }
        }
    }
}

@Composable
private fun Metric(
    icon: String,
    label: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier
            .clip(RoundedCornerShape(Fx.RSm))
            .background(Fx.Inset)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TablerIcon(icon, size = 14.dp, tint = tint)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, style = FxType.Dim.copy(fontSize = 10.sp))
            Spacer(Modifier.height(1.dp))
            Text(value, style = FxType.Mono.copy(fontSize = 13.sp, color = Fx.Text))
        }
    }
}

@Composable
private fun AllowanceCard(state: UiState, onRefresh: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TablerIcon(Tabler.Server, size = 14.dp, tint = Fx.Text3)
                Spacer(Modifier.width(8.dp))
                Text("Your allowance", style = FxType.Caps)
                Spacer(Modifier.weight(1f))
                Text(
                    "refresh",
                    style = FxType.Dim.copy(color = Fx.Text2),
                    modifier = Modifier.clickable(onClick = onRefresh)
                )
            }
            Spacer(Modifier.height(10.dp))
            if (!state.signedIn) {
                Text("Sign in to see the allowance on your account.", style = FxType.Dim)
            } else if (state.quotaUnlimited) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TablerIcon(Tabler.Check, size = 15.dp, tint = Fx.Ok)
                    Spacer(Modifier.width(8.dp))
                    Text("Unlimited on this account", style = FxType.Body)
                }
            } else if (state.quotaMax > 0) {
                val used = (state.quotaMax - state.quotaLeft).coerceAtLeast(0)
                val fraction = (used.toFloat() / state.quotaMax.toFloat()).coerceIn(0f, 1f)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        Format.bytes(state.quotaLeft),
                        style = FxType.Big.copy(fontSize = 26.sp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "left of ${Format.bytes(state.quotaMax)}",
                        style = FxType.Dim,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }
                Spacer(Modifier.height(9.dp))
                Bar(fraction)
            } else {
                Text(
                    "Mozilla did not report an allowance for this account.",
                    style = FxType.Dim
                )
            }
        }
    }
}

@Composable
fun Bar(fraction: Float, tint: Color = Fx.Accent) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Fx.Surface3)
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(tint)
        )
    }
}

@Composable
fun NoticeCard(icon: String, title: String, text: String, tone: Color) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Fx.Surface,
        radius = Fx.RMd,
        border = tone.copy(alpha = 0.35f)
    ) {
        Row(Modifier.padding(12.dp)) {
            TablerIcon(icon, size = 16.dp, tint = tone)
            Spacer(Modifier.width(10.dp))
            Column {
                if (title.isNotEmpty()) {
                    Text(title, style = FxType.Body.copy(fontWeight = FontWeight.Medium, color = tone))
                    Spacer(Modifier.height(3.dp))
                }
                Text(text, style = FxType.Dim.copy(lineHeight = 16.sp, color = Fx.Text2))
            }
        }
    }
}
