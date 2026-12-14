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

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp

/** A panel: the one surface shape the whole app uses. */
@Composable
fun Surface(
    modifier: Modifier = Modifier,
    color: Color = Fx.Surface,
    radius: Dp = Fx.RMd,
    border: Color = Fx.LineSoft,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier
            .clip(RoundedCornerShape(radius))
            .background(color)
            .border(1.dp, border, RoundedCornerShape(radius))
    ) { content() }
}

@Composable
fun SectionLabel(text: String, trailing: String = "", modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text.uppercase(), style = FxType.Caps)
        Spacer(Modifier.weight(1f))
        if (trailing.isNotEmpty()) Text(trailing, style = FxType.Dim)
    }
}

@Composable
fun Divider(color: Color = Fx.LineSoft, inset: Dp = 0.dp) {
    Box(Modifier.fillMaxWidth().padding(start = inset).height(1.dp).background(color))
}

/** A settings switch drawn as a real track and thumb, tinted with the accent. */
@Composable
fun Toggle(value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val track by animateColorAsState(
        if (value) Fx.AccentDeep else Fx.Surface3, label = "track"
    )
    val thumb by animateColorAsState(
        if (value) Fx.AccentSoft else Fx.Text3, label = "thumb"
    )
    Box(
        Modifier
            .size(width = 38.dp, height = 22.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(track)
            .clickable(enabled = enabled) { onChange(!value) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            Modifier
                .padding(start = if (value) 19.dp else 3.dp)
                .size(16.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(thumb)
        )
    }
}

@Composable
fun SettingRow(
    title: String,
    subtitle: String = "",
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = FxType.Body)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = FxType.Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

/**
 * The ripple every Foxify control uses.
 *
 * `indication = null` made buttons silent: nothing moved under the finger, which reads
 * as "this is not clickable" — the opposite of what a button must say. The tint comes
 * from the surface the control sits on, so the ripple stays visible on the accent fill
 * and on the near-black background alike.
 */
fun ripple(color: Color): IndicationNodeFactory = androidx.compose.material3.ripple(
    bounded = true,
    color = color.copy(alpha = 0.22f)
)

@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: Color = Fx.Text,
    enabled: Boolean = true
) {
    val ink by animateColorAsState(if (enabled) tone else Fx.Text3, label = "ink")
    Box(
        modifier
            .clip(RoundedCornerShape(Fx.RSm))
            .background(Fx.Surface2)
            .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = tone)
            ) { onClick() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = FxType.Body.copy(color = ink))
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Box(
        modifier
            .clip(RoundedCornerShape(Fx.RSm))
            .background(
                if (enabled) Brush.linearGradient(listOf(Fx.Accent, Fx.AccentDeep))
                else Brush.linearGradient(listOf(Fx.Surface3, Fx.Surface3))
            )
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = Fx.AccentInk)
            ) { onClick() }
            .padding(horizontal = 18.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = FxType.Body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = if (enabled) Fx.AccentInk else Fx.Text3)
    }
}

@Composable
fun Pill(
    text: String,
    color: Color = Fx.Text2,
    background: Color = Fx.Surface2,
    border: Color = Fx.Line
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text, style = FxType.Dim.copy(color = color, fontSize = 10.sp, letterSpacing = 0.3.sp))
    }
}

@Composable
fun IconTile(icon: String, tint: Color, background: Color, size: Dp = 32.dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(Fx.RSm))
            .background(background),
        contentAlignment = Alignment.Center
    ) {
        TablerIcon(icon, size = size * 0.55f, tint = tint, strokeWidth = 1.8f)
    }
}

@Composable
fun EmptyState(icon: String, title: String, detail: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TablerIcon(icon, size = 26.dp, tint = Fx.Text3)
        Text(title, style = FxType.H2)
        Text(detail, style = FxType.Dim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        action?.invoke()
    }
}

