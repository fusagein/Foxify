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

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The Foxify palette, carried over from the Windows client so the two clients look like
 * one product: near-black surfaces, warm greys, a single orange accent, and nothing else.
 */
object Fx {
    val Bg = Color(0xFF090807)
    val Panel = Color(0xFF0E0C0A)
    val Surface = Color(0xFF131110)
    val Surface2 = Color(0xFF191513)
    val Surface3 = Color(0xFF211B17)
    val Inset = Color(0xFF0B0A09)

    val Line = Color(0xFF26201C)
    val LineSoft = Color(0xFF1B1714)
    val LineStrong = Color(0xFF35291F)

    val Text = Color(0xFFF4EFE9)
    val Text2 = Color(0xFFA89A8D)
    val Text3 = Color(0xFF6D635B)

    val Accent = Color(0xFFF97316)
    val AccentDeep = Color(0xFFC2410C)
    val AccentSoft = Color(0xFFFF9D5C)
    val AccentInk = Color(0xFF1A0D05)
    val AccentTint = Color(0xFF1E1409)

    val Ok = Color(0xFF37D399)
    val Warn = Color(0xFFEAB308)
    val Err = Color(0xFFEF4444)

    val RSm = 8.dp
    val RMd = 12.dp
    val RLg = 18.dp

    val Page = 18.dp
    val Gap = 12.dp
}

object FxType {
    /*
     * No custom typeface is bundled, so every glyph comes from the platform font. That is
     * why nothing here may rely on a glyph the device might lack: the reported screens
     * showed "0 B" as "👁 B" and "14 days" as "1👁 days", i.e. the zero and the four were
     * substituted by the platform's fallback chain.
     *
     * The rule taken from that: figures that matter are rendered in figures, not in a
     * light weight with negative tracking, and labels are plain ASCII. If a tabular
     * typeface is ever bundled, it belongs here and nowhere else.
     */
    val Title = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Fx.Text, letterSpacing = (-0.4).sp)
    val H2 = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Fx.Text)
    val Body = TextStyle(fontSize = 13.sp, color = Fx.Text)
    val Label = TextStyle(fontSize = 11.sp, color = Fx.Text2)
    val Dim = TextStyle(fontSize = 11.sp, color = Fx.Text3)
    val Caps = TextStyle(
        fontSize = 9.5.sp, color = Fx.Text3, letterSpacing = 1.1.sp, fontWeight = FontWeight.Medium
    )
    val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Fx.Text)
    // Normal weight with no negative tracking: a light 0 at 40sp is what the fallback
    // chain was mangling.
    val Big = TextStyle(fontSize = 36.sp, fontWeight = FontWeight.Normal, color = Fx.Text)
}
