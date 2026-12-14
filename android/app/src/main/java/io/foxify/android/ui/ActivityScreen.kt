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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.foxify.android.data.Format
import kotlin.math.max

/**
 * Where the bytes went.
 *
 * Everything on this page is recorded locally from the core's own counters: today, this
 * week, this month, all time, and the last two weeks as bars. There is no server-side
 * analytics and no synthetic "estimated" line.
 */
@Composable
fun ActivityScreen(state: UiState) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Fx.Page)
            .padding(bottom = 20.dp)
    ) {
        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column(Modifier.padding(16.dp)) {
                Text("Today", style = FxType.Caps)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    if (state.usageToday <= 0) {
                        Text("Nothing yet", style = FxType.Big.copy(fontSize = 26.sp))
                    } else {
                        Text(Format.bytes(state.usageToday), style = FxType.Big)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Period("This week", Format.bytes(state.usageWeek), Modifier.weight(1f))
                    Period("This month", Format.bytes(state.usageMonth), Modifier.weight(1f))
                    Period("All time", Format.bytes(state.usageTotal), Modifier.weight(1f))
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Last two weeks", style = FxType.Caps)
                    Spacer(Modifier.weight(1f))
                    Text(
                        peakLabel(state),
                        style = FxType.Dim
                    )
                }
                Spacer(Modifier.height(14.dp))
                Histogram(state.chart)
                Spacer(Modifier.height(6.dp))
                if (state.usageTotal == 0L) {
                    Text(
                        "No traffic recorded yet. Connect and the graph fills in.",
                        style = FxType.Dim
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (state.connected) {
            Surface(Modifier.fillMaxWidth(), color = Fx.Inset, radius = Fx.RMd) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Live throughput", style = FxType.Caps)
                        Spacer(Modifier.weight(1f))
                        Pill("connected", Fx.Ok, Fx.Surface2, Fx.Line)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row {
                        LiveRate(Tabler.ArrowDown, "Download", state.stats.downlink, Fx.Ok, Modifier.weight(1f))
                        Spacer(Modifier.width(12.dp))
                        LiveRate(Tabler.ArrowUp, "Upload", state.stats.uplink, Fx.AccentSoft, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Session total ${Format.bytes(state.stats.uplinkTotal + state.stats.downlinkTotal)}",
                        style = FxType.Dim
                    )
                }
            }
        } else {
            Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
                Column(Modifier.padding(16.dp)) {
                    Text("Live throughput", style = FxType.Caps)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Connect to see what the tunnel is carrying right now.",
                        style = FxType.Dim
                    )
                }
            }
        }
    }
}

private fun peakLabel(state: UiState): String {
    val peak = state.chart.maxOfOrNull { it.second } ?: 0
    return if (peak <= 0) "no data" else "peak ${Format.bytes(peak)}"
}

@Composable
private fun Period(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(Fx.RSm))
            .background(Fx.Inset)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Text(label, style = FxType.Dim.copy(fontSize = 10.sp))
        Spacer(Modifier.height(2.dp))
        Text(value, style = FxType.Body.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium))
    }
}

@Composable
private fun LiveRate(icon: String, label: String, rate: Long, tint: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TablerIcon(icon, size = 13.dp, tint = tint)
            Spacer(Modifier.width(6.dp))
            Text(label, style = FxType.Dim.copy(fontSize = 10.sp))
        }
        Spacer(Modifier.height(3.dp))
        Text(
            Format.rate(rate),
            style = FxType.Mono.copy(fontSize = 16.sp, color = Fx.Text, fontWeight = FontWeight.Medium)
        )
    }
}

/** Two-week bars. Empty days are drawn as a hairline so the axis never collapses. */
@Composable
private fun Histogram(series: List<Pair<String, Long>>) {
    val peak = max(1L, series.maxOfOrNull { it.second } ?: 1L)
    Column {
        Canvas(Modifier.fillMaxWidth().height(96.dp)) {
            if (series.isEmpty()) return@Canvas
            val gap = 4.dp.toPx()
            val slot = (size.width - gap * (series.size - 1)) / series.size
            val baseY = size.height
            series.forEachIndexed { index, (_, value) ->
                val fraction = (value.toFloat() / peak.toFloat()).coerceIn(0f, 1f)
                val barHeight = max(2.dp.toPx(), size.height * fraction)
                val x = index * (slot + gap)
                val topColor = if (value <= 0) Fx.LineSoft else Fx.AccentDeep
                drawRoundRect(
                    color = topColor,
                    topLeft = Offset(x, baseY - barHeight),
                    size = androidx.compose.ui.geometry.Size(slot, barHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(slot / 3f)
                )
                if (value > 0) {
                    drawRoundRect(
                        color = Fx.Accent,
                        topLeft = Offset(x, baseY - barHeight),
                        size = androidx.compose.ui.geometry.Size(slot, barHeight / 3f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(slot / 3f)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            for ((label, _) in series) {
                Text(
                    label,
                    style = FxType.Dim.copy(fontSize = 9.sp),
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

/** A small sparkline used by Diagnostics for the last few pings. */
@Composable
fun Sparkline(values: List<Long>, modifier: Modifier = Modifier, tint: Color = Fx.Accent) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val maxValue = max(1L, values.max())
        val step = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { index, value ->
            val x = index * step
            val y = size.height - (value.toFloat() / maxValue.toFloat()) * size.height
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, tint, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun StatRow(label: String, value: String, tone: Color = Fx.Text) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = FxType.Dim.copy(fontSize = 12.sp))
        Spacer(Modifier.weight(1f))
        Text(value, style = FxType.Mono.copy(fontSize = 12.sp, color = tone))
    }
}
