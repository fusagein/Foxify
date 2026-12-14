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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.foxify.android.data.Format
import io.foxify.android.data.LocationRow

/**
 * The location list.
 *
 * Recommended first, then countries alphabetically, each with a measured round trip to
 * its first edge and a star to keep it at hand. Picking a row does two things: it stores
 * the choice, and if a tunnel is already up it reconnects through the new edge — the
 * switch is real, not a label change.
 */
@Composable
fun LocationsScreen(
    state: UiState,
    onSelect: (LocationRow) -> Unit,
    onQuery: (String) -> Unit,
    onFavouritesOnly: (Boolean) -> Unit,
    onToggleFavourite: (String) -> Unit,
    onReload: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Fx.Page),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SearchField(state.query, onQuery, Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(Fx.RSm))
                    .background(if (state.favouritesOnly) Fx.AccentTint else Fx.Surface2)
                    .border(
                        1.dp,
                        if (state.favouritesOnly) Fx.AccentDeep else Fx.Line,
                        RoundedCornerShape(Fx.RSm)
                    )
                    .clickable { onFavouritesOnly(!state.favouritesOnly) },
                contentAlignment = Alignment.Center
            ) {
                TablerIcon(
                    Tabler.Star,
                    size = 16.dp,
                    tint = if (state.favouritesOnly) Fx.Accent else Fx.Text3
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(Fx.RSm))
                    .background(Fx.Surface2)
                    .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
                    .clickable(enabled = !state.directoryLoading) { onReload() },
                contentAlignment = Alignment.Center
            ) {
                TablerIcon(Tabler.Refresh, size = 16.dp, tint = if (state.directoryLoading) Fx.Text3 else Fx.Text2)
            }
        }

        Spacer(Modifier.height(10.dp))

        if (state.directoryError.isNotEmpty()) {
            Box(Modifier.padding(horizontal = Fx.Page)) {
                NoticeCard(Tabler.AlertTriangle, "Server list", state.directoryError, Fx.Warn)
            }
            Spacer(Modifier.height(8.dp))
        }

        val rows = state.filteredRows
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (state.directoryLoading) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Loading Mozilla's server list…", style = FxType.Dim)
                    }
                } else {
                    EmptyState(
                        Tabler.Search,
                        if (state.favouritesOnly) "No favourites yet" else "Nothing matches",
                        if (state.favouritesOnly)
                            "Star a country to keep it here."
                        else "Try a different name, or clear the search."
                    )
                }
            }
            return@Column
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = Fx.Page, end = Fx.Page, top = 2.dp, bottom = 18.dp
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(rows, key = { it.id }) { row ->
                LocationItem(
                    row = row,
                    selected = row.countryCode == state.settings.countryCode &&
                        row.cityCode == state.settings.cityCode,
                    ping = state.pings[row.countryCode] ?: -1,
                    onSelect = { onSelect(row) },
                    onFavourite = { onToggleFavourite(row.countryCode) }
                )
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .height(38.dp)
            .clip(RoundedCornerShape(Fx.RSm))
            .background(Fx.Inset)
            .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TablerIcon(Tabler.Search, size = 15.dp, tint = Fx.Text3)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text("Search countries and cities", style = FxType.Dim)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = FxType.Body.copy(fontSize = 13.sp),
                cursorBrush = SolidColor(Fx.Accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Box(Modifier.clickable { onChange("") }) {
                TablerIcon(Tabler.X, size = 14.dp, tint = Fx.Text3)
            }
        }
    }
}

@Composable
private fun LocationItem(
    row: LocationRow,
    selected: Boolean,
    ping: Long,
    onSelect: () -> Unit,
    onFavourite: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Fx.RSm))
            .background(if (selected) Fx.AccentTint else Fx.Surface)
            .border(
                1.dp,
                if (selected) Fx.AccentDeep.copy(alpha = 0.6f) else Fx.LineSoft,
                RoundedCornerShape(Fx.RSm)
            )
            .clickable(interactionSource = interaction, indication = ripple(color = Fx.Text), onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (row.isAuto) {
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Fx.AccentTint),
                contentAlignment = Alignment.Center
            ) {
                TablerIcon(Tabler.Bolt, size = 14.dp, tint = Fx.Accent)
            }
        } else {
            Text(row.flag, style = TextStyle(fontSize = 18.sp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                row.title,
                style = FxType.Body.copy(
                    fontSize = if (row.isCity) 13.sp else 14.sp,
                    fontWeight = if (row.isCity) FontWeight.Normal else FontWeight.Medium,
                    color = if (selected) Fx.Text else Fx.Text
                )
            )
            Spacer(Modifier.height(2.dp))
            Text(
                if (row.isAuto) "Measured every time you connect" else row.subtitle,
                style = FxType.Dim
            )
        }
        if (!row.isAuto) {
            Text(
                Format.latency(ping),
                style = FxType.Mono.copy(
                    fontSize = 11.sp,
                    color = when {
                        ping <= 0 -> Fx.Text3
                        ping < 90 -> Fx.Ok
                        ping < 180 -> Fx.Warn
                        else -> Fx.Err
                    }
                )
            )
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .size(24.dp)
                    .clickable { onFavourite() },
                contentAlignment = Alignment.Center
            ) {
                TablerIcon(
                    Tabler.Star,
                    size = 15.dp,
                    tint = if (row.favourite) Fx.Accent else Fx.Text3
                )
            }
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            TablerIcon(Tabler.Check, size = 15.dp, tint = Fx.AccentSoft)
        }
    }
}
