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

/**
 * Tabler outline icons, drawn as paths on a 24-unit grid.
 *
 * Same geometry the Windows client uses. No icon font, no image assets, no library: one
 * Canvas and a path per glyph, so they stay crisp at any density and take any colour.
 */
object Tabler {

    const val ShieldCheck = "M12 3a12 12 0 0 0 8.5 3a12 12 0 0 1 -8.5 15a12 12 0 0 1 -8.5 -15a12 12 0 0 0 8.5 -3 M9 12l2 2l4 -4"
    const val World = "M3 12a9 9 0 1 0 18 0a9 9 0 0 0 -18 0 M3.6 9h16.8 M3.6 15h16.8 M11.5 3a17 17 0 0 0 0 18 M12.5 3a17 17 0 0 1 0 18"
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
        val geometry = TablerPaths.get(path)
        val scale = this.size.minDimension / 24f
        // strokeWidth is in dp; the geometry is scaled from the 24-unit grid above.
        val stroke = Stroke(
            width = strokeWidth.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        for (segment: TablerPaths.Polyline in geometry) {
            val scaled = Path().apply {
                moveTo(segment.start.x * scale, segment.start.y * scale)
                for (point in segment.points) lineTo(point.x * scale, point.y * scale)
            }
            if (filled) drawPath(scaled, tint)
            else drawPath(scaled, tint, style = stroke)
        }
    }
}

/**
 * Minimal SVG-subset path parser: Tabler geometry is lines, arcs and move commands only,
 * and every glyph here is reduced to polylines by [TablerPaths].
 */
object TablerPaths {

    data class Polyline(val start: Offset, val points: List<Offset>)

    private val cache = HashMap<String, List<Polyline>>()

    fun get(path: String): List<Polyline> = cache.getOrPut(path) { parse(path) }

    private fun parse(path: String): List<Polyline> {
        val tokens = Regex("[a-zA-Z]|-?\\d*\\.?\\d+").findAll(path).map { it.value }.toList()
        val out = mutableListOf<Polyline>()
        var cursor = Offset.Zero
        var start = Offset.Zero
        var currentPoints = mutableListOf<Offset>()
        var i = 0

        fun flush() {
            if (currentPoints.size > 1) out += Polyline(currentPoints.first(), currentPoints.drop(1))
            currentPoints = mutableListOf()
        }

        while (i < tokens.size) {
            when (val token = tokens[i]) {
                "M", "m" -> {
                    flush()
                    val x = tokens[++i].toFloat()
                    val y = tokens[++i].toFloat()
                    cursor = if (token == "m") Offset(cursor.x + x, cursor.y + y) else Offset(x, y)
                    start = cursor
                    currentPoints = mutableListOf(cursor)
                }
                "L", "l" -> {
                    val x = tokens[++i].toFloat()
                    val y = tokens[++i].toFloat()
                    cursor = if (token == "l") Offset(cursor.x + x, cursor.y + y) else Offset(x, y)
                    currentPoints += cursor
                }
                "H", "h" -> {
                    val x = tokens[++i].toFloat()
                    cursor = Offset(if (token == "h") cursor.x + x else x, cursor.y)
                    currentPoints += cursor
                }
                "V", "v" -> {
                    val y = tokens[++i].toFloat()
                    cursor = Offset(cursor.x, if (token == "v") cursor.y + y else y)
                    currentPoints += cursor
                }
                "C", "c" -> {
                    val c1 = Offset(tokens[i + 1].toFloat(), tokens[i + 2].toFloat())
                    val c2 = Offset(tokens[i + 3].toFloat(), tokens[i + 4].toFloat())
                    val end = Offset(tokens[i + 5].toFloat(), tokens[i + 6].toFloat())
                    i += 6
                    val from = cursor
                    for (step in 1..8) {
                        val t = step / 8f
                        currentPoints += bezier(from, c1, c2, end, t)
                    }
                    cursor = end
                }
                "S", "s" -> {
                    val c2 = Offset(tokens[i + 1].toFloat(), tokens[i + 2].toFloat())
                    val end = Offset(tokens[i + 3].toFloat(), tokens[i + 4].toFloat())
                    i += 4
                    val from = cursor
                    for (step in 1..8) {
                        val t = step / 8f
                        currentPoints += bezier(from, from, c2, end, t)
                    }
                    cursor = end
                }
                "A", "a" -> {
                    // Arcs are approximated by sampling the ellipse between the endpoints.
                    val rx = tokens[i + 1].toFloat()
                    val ry = tokens[i + 2].toFloat()
                    val large = tokens[i + 4].toFloat() != 0f
                    val sweep = tokens[i + 5].toFloat() != 0f
                    val end = Offset(tokens[i + 6].toFloat(), tokens[i + 7].toFloat())
                    i += 7
                    currentPoints += arc(cursor, end, rx, ry, large, sweep)
                    cursor = end
                }
                "Z", "z" -> {
                    currentPoints += start
                    flush()
                    cursor = start
                }
                else -> i++
            }
            i++
        }
        flush()
        return out
    }

    private fun bezier(p0: Offset, p1: Offset, p2: Offset, p3: Offset, t: Float): Offset {
        val u = 1 - t
        val x = u * u * u * p0.x + 3 * u * u * t * p1.x + 3 * u * t * t * p2.x + t * t * t * p3.x
        val y = u * u * u * p0.y + 3 * u * u * t * p1.y + 3 * u * t * t * p2.y + t * t * t * p3.y
        return Offset(x, y)
    }

    /**
     * Endpoint-to-centre conversion from the SVG implementation notes (F.6.5), then the
     * arc is sampled. Tabler draws circles this way ("a9 9 0 1 0 18 0"), and the same
     * command draws the rounded corners on the shield, so it has to be exact.
     */
    private fun arc(
        from: Offset,
        to: Offset,
        rxIn: Float,
        ryIn: Float,
        large: Boolean,
        sweep: Boolean
    ): List<Offset> {
        var rx = kotlin.math.abs(rxIn)
        var ry = kotlin.math.abs(ryIn)
        if (rx == 0f || ry == 0f) return listOf(to)

        val dx = (from.x - to.x) / 2f
        val dy = (from.y - to.y) / 2f
        val lambda = (dx * dx) / (rx * rx) + (dy * dy) / (ry * ry)
        if (lambda > 1f) {
            val k = kotlin.math.sqrt(lambda)
            rx *= k
            ry *= k
        }
        val sign = if (large != sweep) 1f else -1f
        val numerator = rx * rx * ry * ry - rx * rx * dy * dy - ry * ry * dx * dx
        val denominator = rx * rx * dy * dy + ry * ry * dx * dx
        val factor = if (denominator == 0f) 0f else sign * kotlin.math.sqrt(kotlin.math.max(0f, numerator / denominator))
        val cx = factor * (rx * dy / ry) + (from.x + to.x) / 2f
        val cy = factor * (-ry * dx / rx) + (from.y + to.y) / 2f

        fun angle(ux: Float, uy: Float, vx: Float, vy: Float): Float {
            val dot = ux * vx + uy * vy
            val len = kotlin.math.sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy))
            if (len == 0f) return 0f
            val raw = kotlin.math.acos((dot / len).coerceIn(-1f, 1f))
            return if (ux * vy - uy * vx < 0) -raw else raw
        }

        val ux = (dx - factor * (rx * dy / ry)) / rx
        val uy = (dy + factor * (ry * dx / rx)) / ry
        val vx = (-dx - factor * (rx * dy / ry)) / rx
        val vy = (-dy + factor * (ry * dx / rx)) / ry
        val startAngle = angle(1f, 0f, ux, uy)
        var delta = angle(ux, uy, vx, vy)
        if (!sweep && delta > 0) delta -= (2 * Math.PI).toFloat()
        if (sweep && delta < 0) delta += (2 * Math.PI).toFloat()

        val steps = kotlin.math.max(8, (kotlin.math.abs(delta) * 8).toInt())
        return (1..steps).map { step ->
            val theta = startAngle + delta * step / steps
            Offset(cx + rx * kotlin.math.cos(theta), cy + ry * kotlin.math.sin(theta))
        }
    }
}
