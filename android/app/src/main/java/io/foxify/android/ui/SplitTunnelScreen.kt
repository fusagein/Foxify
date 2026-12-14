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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.foxify.android.data.InstalledApps

/**
 * Split tunnelling: apps that skip the tunnel.
 *
 * The list comes from the package manager, and the choice is enforced by the VpnService
 * builder (`addDisallowedApplication`), so a checked app really does bypass the tunnel
 * once you reconnect.
 */
@Composable
fun SplitTunnelScreen(
    state: UiState,
    onToggle: (String) -> Unit,
    onReload: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val apps = remember(state.installed, query) {
        if (query.isBlank()) state.installed
        else state.installed.filter { it.label.lowercase().contains(query.trim().lowercase()) }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = Fx.Page)) {
            Text(
                "Traffic from the apps you pick here leaves the phone directly, without going through Mozilla's edge.",
                style = FxType.Dim.copy(lineHeight = 17.sp)
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(Fx.RSm))
                        .background(Fx.Inset)
                        .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) Text("Search installed apps", style = FxType.Dim)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = FxType.Body.copy(fontSize = 13.sp),
                        cursorBrush = SolidColor(Fx.Accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(8.dp))
                Pill(
                    "${state.blockedPackages.size} bypass",
                    if (state.blockedPackages.isEmpty()) Fx.Text3 else Fx.AccentSoft,
                    Fx.Surface2,
                    Fx.Line
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        if (apps.isEmpty()) {
            EmptyState(
                Tabler.Server,
                if (state.installed.isEmpty()) "Reading installed apps…" else "No app matches",
                if (state.installed.isEmpty()) "This only takes a moment."
                else "Try a different name.",
                action = {
                    GhostButton("Refresh", onReload)
                }
            )
            return@Column
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = Fx.Page, end = Fx.Page, bottom = 20.dp
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(apps, key = { it.packageName }) { app ->
                AppRow(
                    app = app,
                    blocked = state.blockedPackages.contains(app.packageName),
                    onToggle = { onToggle(app.packageName) }
                )
            }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApps.Entry, blocked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Fx.RSm))
            .background(if (blocked) Fx.AccentTint else Fx.Surface)
            .border(
                1.dp,
                if (blocked) Fx.AccentDeep.copy(alpha = 0.5f) else Fx.LineSoft,
                RoundedCornerShape(Fx.RSm)
            )
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Fx.Surface2),
            contentAlignment = Alignment.Center
        ) {
            Text(
                app.label.replaceFirstChar { it.uppercase() }.take(1),
                style = FxType.Body.copy(fontSize = 12.sp, color = Fx.Text2)
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                app.label,
                style = FxType.Body.copy(fontSize = 13.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                app.packageName + if (app.system) " · system" else "",
                style = FxType.Dim.copy(fontSize = 9.5.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Toggle(blocked) { onToggle() }
    }
}
