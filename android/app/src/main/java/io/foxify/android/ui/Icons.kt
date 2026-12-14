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
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Tabler outline icons, drawn as paths on a 24-unit grid.
 *
 * Same geometry the Windows client uses. No icon font, no image assets, no library: one
 * Canvas and a path per glyph, so they stay crisp at any density and take any colour.
 */
object Tabler {

    const val ShieldCheck = "M12 3a12 12 0 0 0 8.5 3a12 12 0 0 1 -8.5 15a12 12 0 0 1 -8.5 -15a12 12 0 0 0 8.5 -3 M9 12l2 2l4 -4"
    const val World = "M3 12a9 9 0 1 0 18 0a9 9 0 0 0 -18 0 M3.6 9h16.8 M3.6 15h16.8 M11.5 3a17 17 0 0 0 0 18 M12.5 3a17 17 0 0 1 0 18"
    /** Tabler "eye": show a hidden value. */
    const val Eye = "M10 12a2 2 0 1 0 4 0a2 2 0 0 0 -4 0 M21 12c-2.4 4 -5.4 6 -9 6c-3.6 0 -6.6 -2 -9 -6c2.4 -4 5.4 -6 9 -6c3.6 0 6.6 2 9 6"

    /** Tabler "eye-off": hide it again. */
    const val EyeOff = "M10 12a2 2 0 1 0 4 0a2 2 0 0 0 -4 0 M21 12c-2.4 4 -5.4 6 -9 6c-3.6 0 -6.6 -2 -9 -6c2.4 -4 5.4 -6 9 -6c3.6 0 6.6 2 9 6 M3 3l18 18"

    const val Activity = "M3 12h4l3 8l4 -16l3 8h4"
    const val Settings = "M4 10a2 2 0 1 0 4 0a2 2 0 0 0 -4 0 M6 4v4 M6 12v8 M10 16a2 2 0 1 0 4 0a2 2 0 0 0 -4 0 M12 4v10 M12 18v2 M16 7a2 2 0 1 0 4 0a2 2 0 0 0 -4 0 M18 4v1 M18 9v11"
    const val User = "M12 7a4 4 0 1 0 0 8a4 4 0 0 0 0 -8 M6 21v-2a4 4 0 0 1 4 -4h4a4 4 0 0 1 4 4v2"
    const val Power = "M7 6a7.75 7.75 0 1 0 10 0 M12 4l0 8"
    const val Search = "M10 10m-7 0a7 7 0 1 0 14 0a7 7 0 0 0 -14 0 M21 21l-6 -6"
    const val Refresh = "M20 11a8.1 8.1 0 0 0 -15.5 -2m-.5 -4v4h4 M4 13a8.1 8.1 0 0 0 15.5 2m.5 4v-4h-4"
    const val ChevronRight = "M9 6l6 6l-6 6"
    const val ChevronDown = "M6 9l6 6l6 -6"
    const val X = "M18 6l-12 12 M6 6l12 12"
    const val Check = "M5 12l5 5l10 -10"
    const val ArrowUp = "M12 5l0 14 M16 9l-4 -4l-4 4"
    const val ArrowDown = "M12 5l0 14 M16 15l-4 4l-4 -4"
    const val Bolt = "M13 3l0 7l6 0l-8 11l0 -7l-6 0z"
    const val Clock = "M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0 M12 7v5l3 3"
    const val Wifi = "M12 18l.01 0 M9.172 15.172a4 4 0 0 1 5.656 0 M6.343 12.343a8 8 0 0 1 11.314 0 M3.515 9.515c4.686 -4.687 12.284 -4.687 17 0"
    const val Server = "M3 4h18v6h-18z M3 14h18v6h-18z M7 7h.01 M7 17h.01"
    const val Logout = "M14 8v-2a2 2 0 0 0 -2 -2h-7a2 2 0 0 0 -2 2v12a2 2 0 0 0 2 2h7a2 2 0 0 0 2 -2v-2 M9 12h12l-3 -3 M18 15l3 -3"
    const val Globe = World
    const val Star = "M12 17.75l-6.172 3.245l1.179 -6.873l-5 -4.867l6.9 -1l3.086 -6.253l3.086 6.253l6.9 1l-5 4.867l1.179 6.873z"
    const val AlertTriangle = "M12 9v4 M10.363 3.591l-8.106 13.534a1.914 1.914 0 0 0 1.636 2.871h16.214a1.914 1.914 0 0 0 1.636 -2.87l-8.106 -13.536a1.914 1.914 0 0 0 -3.274 0z M12 16h.01"
    const val Info = "M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0 M12 9h.01 M11 12h1v4h1"
    const val Mail = "M3 7a2 2 0 0 1 2 -2h14a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2z M3 7l9 6l9 -6"
    const val Lock = "M5 13a2 2 0 0 1 2 -2h10a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2h-10a2 2 0 0 1 -2 -2z M11 16a1 1 0 1 0 2 0a1 1 0 0 0 -2 0 M8 11v-4a4 4 0 1 1 8 0v4"
    const val ChartLine = "M4 19l16 0 M4 15l4 -6l4 2l4 -5l4 4"
    const val Key = "M10 13a5 5 0 1 1 -4 -7a5 5 0 0 1 4 7 M9.5 12.5l9.5 9.5 M15 18l2 -2 M18 21l2 -2"
}

@Composable
fun TablerIcon(
    path: String,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    tint: Color = Fx.Text2,
    strokeWidth: Float = 1.7f,
    filled: Boolean = false
) {
    Canvas(modifier = modifier.size(size)) {
        // Geometry is authored on a 24-unit grid; scale it to whatever we were given.
        val scale = this.size.minDimension / 24f
        val stroke = Stroke(
            width = strokeWidth.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        for (polyline in TablerPaths.polylines(path)) {
            // A one-point "polyline" is a dot ("M7 7h.01"); it still has to be drawn.
            if (polyline.size == 1) {
                drawCircle(tint, radius = stroke.width / 2f, center = polyline[0] * scale)
                continue
            }
            val drawn = Path().apply {
                moveTo(polyline[0].x * scale, polyline[0].y * scale)
                for (point in polyline.drop(1)) lineTo(point.x * scale, point.y * scale)
            }
            if (filled) drawPath(drawn, tint) else drawPath(drawn, tint, style = stroke)
        }
    }
}

/**
 * A small, exact parser for the SVG path subset Tabler uses.
 *
 * `M/L/H/V/C/S/A/Z` in both cases, with the lower-case forms relative to the current
 * point — Mozilla's own icons mix both freely, and treating a relative command as
 * absolute turns a circle into a tangle of straight lines.
 *
 * Curves and arcs are flattened to polylines here; Compose draws them at whatever size
 * the caller asked for, so there is no quality loss to speak of at icon sizes.
 */
object TablerPaths {

    private val cache = HashMap<String, List<List<Offset>>>()
    private val token = Regex("[a-zA-Z]|-?\\d*\\.?\\d+(?:[eE][-+]?\\d+)?")

    fun polylines(path: String): List<List<Offset>> = cache.getOrPut(path) { parse(path) }

    private fun parse(path: String): List<List<Offset>> {
        val tokens = token.findAll(path).map { it.value }.toList()
        val out = mutableListOf<List<Offset>>()
        var current = Offset.Zero
        var start = Offset.Zero
        var points = mutableListOf<Offset>()
        var index = 0

        fun number(offset: Int): Float = tokens[index + offset].toFloat()

        fun flush() {
            if (points.size > 1) out += points.toList()
            points = mutableListOf()
        }

        while (index < tokens.size) {
            val command = tokens[index]
            when (command) {
                "M", "m" -> {
                    flush()
                    val x = number(1)
                    val y = number(2)
                    current = if (command == "m") Offset(current.x + x, current.y + y) else Offset(x, y)
                    start = current
                    points.add(current)
                    index += 3
                }
                "L", "l" -> {
                    val x = number(1)
                    val y = number(2)
                    current = if (command == "l") Offset(current.x + x, current.y + y) else Offset(x, y)
                    points.add(current)
                    index += 3
                }
                "H", "h" -> {
                    val x = number(1)
                    current = Offset(if (command == "h") current.x + x else x, current.y)
                    points.add(current)
                    index += 2
                }
                "V", "v" -> {
                    val y = number(1)
                    current = Offset(current.x, if (command == "v") current.y + y else y)
                    points.add(current)
                    index += 2
                }
                "C", "c" -> {
                    val from = current
                    var c1 = Offset(number(1), number(2))
                    var c2 = Offset(number(3), number(4))
                    var end = Offset(number(5), number(6))
                    index += 7
                    if (command == "c") {
                        c1 = Offset(from.x + c1.x, from.y + c1.y)
                        c2 = Offset(from.x + c2.x, from.y + c2.y)
                        end = Offset(from.x + end.x, from.y + end.y)
                    }
                    for (step in 1..CURVE_STEPS) {
                        points.add(cubic(from, c1, c2, end, step.toFloat() / CURVE_STEPS))
                    }
                    current = end
                }
                "S", "s" -> {
                    val from = current
                    val previous = points.getOrNull(points.size - 2) ?: from
                    var c2 = Offset(number(1), number(2))
                    var end = Offset(number(3), number(4))
                    index += 5
                    if (command == "s") {
                        c2 = Offset(from.x + c2.x, from.y + c2.y)
                        end = Offset(from.x + end.x, from.y + end.y)
                    }
                    // The first control point mirrors the previous curve's second one.
                    val c1 = if (points.size < 2) from
                    else Offset(2 * from.x - previous.x, 2 * from.y - previous.y)
                    for (step in 1..CURVE_STEPS) {
                        points.add(cubic(from, c1, c2, end, step.toFloat() / CURVE_STEPS))
                    }
                    current = end
                }
                "A", "a" -> {
                    val from = current
                    val rx = number(1)
                    val ry = number(2)
                    val large = tokens[index + 4].toFloat() != 0f
                    val sweep = tokens[index + 5].toFloat() != 0f
                    var end = Offset(number(6), number(7))
                    index += 8
                    if (command == "a") end = Offset(from.x + end.x, from.y + end.y)
                    points.addAll(arc(from, end, rx, ry, large, sweep))
                    current = end
                }
                "Z", "z" -> {
                    points.add(start)
                    flush()
                    current = start
                    index += 1
                }
                else -> index += 1
            }
        }
        flush()
        return out
    }

    private fun cubic(p0: Offset, p1: Offset, p2: Offset, p3: Offset, t: Float): Offset {
        val u = 1 - t
        val x = u * u * u * p0.x + 3 * u * u * t * p1.x + 3 * u * t * t * p2.x + t * t * t * p3.x
        val y = u * u * u * p0.y + 3 * u * u * t * p1.y + 3 * u * t * t * p2.y + t * t * t * p3.y
        return Offset(x, y)
    }

    /**
     * Endpoint-to-centre conversion from the SVG implementation notes (F.6.5), then the
     * arc is sampled. Tabler draws circles this way ("a9 9 0 1 0 18 0"), and the same
     * command rounds the corners on the shield, so it has to be exact.
     */
    private fun arc(
        from: Offset,
        to: Offset,
        rxIn: Float,
        ryIn: Float,
        large: Boolean,
        sweep: Boolean
    ): List<Offset> {
        var rx = abs(rxIn)
        var ry = abs(ryIn)
        if (rx == 0f || ry == 0f) return listOf(to)

        val dx = (from.x - to.x) / 2f
        val dy = (from.y - to.y) / 2f
        val lambda = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
        if (lambda > 1f) {
            val k = sqrt(lambda)
            rx *= k
            ry *= k
        }
        val sign = if (large != sweep) 1f else -1f
        val numerator = rx * rx * ry * ry - rx * rx * dy * dy - ry * ry * dx * dx
        val denominator = rx * rx * dy * dy + ry * ry * dx * dx
        val factor = if (denominator == 0f) 0f
        else sign * sqrt(max(0f, numerator / denominator))
        val cx = factor * (rx * dy / ry) + (from.x + to.x) / 2f
        val cy = factor * (-ry * dx / rx) + (from.y + to.y) / 2f

        fun angle(ux: Float, uy: Float, vx: Float, vy: Float): Float {
            val dot = ux * vx + uy * vy
            val length = sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy))
            if (length == 0f) return 0f
            val raw = acos((dot / length).coerceIn(-1f, 1f))
            return if (ux * vy - uy * vx < 0) -raw else raw
        }

        val ux = (dx - factor * (rx * dy / ry)) / rx
        val uy = (dy + factor * (ry * dx / rx)) / ry
        val vx = (-dx - factor * (rx * dy / ry)) / rx
        val vy = (-dy + factor * (ry * dx / rx)) / ry
        val startAngle = angle(1f, 0f, ux, uy)
        var delta = angle(ux, uy, vx, vy)
        if (!sweep && delta > 0) delta -= TWO_PI
        if (sweep && delta < 0) delta += TWO_PI

        val steps = max(8, (abs(delta) * 8).toInt())
        return (1..steps).map { step ->
            val theta = startAngle + delta * step / steps
            Offset(cx + rx * cos(theta), cy + ry * sin(theta))
        }
    }

    private const val CURVE_STEPS = 10
    private val TWO_PI = (2 * Math.PI).toFloat()
}
