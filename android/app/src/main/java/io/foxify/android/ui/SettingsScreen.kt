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
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.foxify.android.data.Format
import io.foxify.android.data.Settings

/**
 * Settings, grouped by what they affect.
 *
 * Every control here changes behaviour: DNS decides where lookups go, MTU decides the
 * packet size on the interface, split tunnelling decides which apps skip the tunnel. A
 * switch that only changed a stored boolean would be a lie, so each one is wired to the
 * engine or the VpnService builder.
 */
@Composable
fun SettingsScreen(
    state: UiState,
    onUpdate: ((Settings) -> Settings) -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSplit: () -> Unit,
    onDiagnostics: () -> Unit,
    onAbout: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Fx.Page)
            .padding(bottom = 24.dp)
    ) {
        SectionLabel("Account")
        if (state.signedIn) {
            AccountCard(
                email = state.account.email,
                plan = when {
                    state.quotaUnlimited -> "Unlimited plan"
                    state.quotaMax > 0 -> "${Format.bytes(state.quotaLeft)} of ${Format.bytes(state.quotaMax)} left"
                    else -> "Firefox Account"
                },
                uid = state.account.uid,
                onSignOut = onSignOut
            )
        } else {
            Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
                Column(Modifier.padding(14.dp)) {
                    Text("Not signed in", style = FxType.Body)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Foxify needs a Firefox Account with an active VPN plan.",
                        style = FxType.Dim.copy(lineHeight = 16.sp)
                    )
                    Spacer(Modifier.height(12.dp))
                    PrimaryButton("Sign in", onSignIn, Modifier.fillMaxWidth())
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Connection")
        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column {
                SettingRow("Block QUIC", "Forces TCP/443 so no traffic skips the tunnel") {
                    Toggle(state.settings.blockQuic) { value ->
                        onUpdate { it.copy(blockQuic = value) }
                    }
                }
                Divider(inset = 14.dp)
                /*
                 * Fragmentation. Iranian ISPs drop a TLS ClientHello carrying an SNI they
                 * do not recognise; splitting the handshake across several TCP segments is
                 * the measured workaround (net4people/bbs#489), and sing-box implements it
                 * on the outbound TLS of the edge connection. Record fragmentation is the
                 * stronger variant for networks that reassemble TCP but inspect records.
                 */
                SettingRow("Fragment TLS handshake", "Split the ClientHello — for DPI that drops it") {
                    Toggle(state.settings.fragmentOnDpi) { value ->
                        onUpdate { it.copy(fragmentOnDpi = value) }
                    }
                }
                Divider(inset = 14.dp)
                SettingRow("Fragment TLS records", "Also split each TLS record to the edge") {
                    Toggle(state.settings.recordFragment) { value ->
                        onUpdate { it.copy(recordFragment = value) }
                    }
                }
                Divider(inset = 14.dp)
                SettingRow("IPv6", "Route IPv6 inside the tunnel instead of leaking it") {
                    Toggle(state.settings.ipv6) { value ->
                        onUpdate { it.copy(ipv6 = value) }
                    }
                }
                Divider(inset = 14.dp)
                SettingRow("Allow LAN", "Keep local devices reachable while connected") {
                    Toggle(state.settings.bypassLan) { value ->
                        onUpdate { it.copy(bypassLan = value) }
                    }
                }
                Divider(inset = 14.dp)
                SettingRow("Connect on launch", "Start the tunnel as soon as Foxify opens") {
                    Toggle(state.settings.connectOnLaunch) { value ->
                        onUpdate { it.copy(connectOnLaunch = value) }
                    }
                }
                Divider(inset = 14.dp)
                SettingRow("Metered networks", "Allow the tunnel on mobile data") {
                    Toggle(state.settings.meteredConnections) { value ->
                        onUpdate { it.copy(meteredConnections = value) }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Restricted networks")
        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column(Modifier.padding(14.dp)) {
                Text("Upstream proxy (control plane)", style = FxType.Body)
                Spacer(Modifier.height(3.dp))
                Text(
                    "http://host:port or socks5://host:port. Used only for sign-in and the proxy pass, " +
                        "never by the tunnel. Needed when Mozilla refuses your region (HTTP 451).",
                    style = FxType.Dim.copy(lineHeight = 16.sp)
                )
                Spacer(Modifier.height(10.dp))
                UpstreamProxyField(state.settings.upstreamProxy) { text ->
                    onUpdate { it.copy(upstreamProxy = text) }
                }
                if (state.settings.upstreamProxy.isNotBlank() &&
                    !io.foxify.android.data.Http.validUpstream(state.settings.upstreamProxy)
                ) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Not a valid proxy address yet — it will be ignored until it looks like host:port.",
                        style = FxType.Dim.copy(color = Fx.Warn, lineHeight = 16.sp)
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Interface")
        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column {
                MtuRow(state.settings) { value -> onUpdate { it.copy(mtu = value) } }
                MixedPortRow(state.settings) { value -> onUpdate { it.copy(mixedPort = value) } }
                Divider(inset = 14.dp)
                Column(Modifier.padding(14.dp)) {
                    Text("DNS", style = FxType.Body)
                    Spacer(Modifier.height(3.dp))
                    Text("Where names are resolved while connected", style = FxType.Dim)
                    Spacer(Modifier.height(10.dp))
                    val options = listOf(
                        "cloudflare" to "Cloudflare 1.1.1.1 (DoH, through the tunnel)",
                        "quad9" to "Quad9 9.9.9.9 (DoH, through the tunnel)",
                        "custom" to "Custom DoH endpoint (through the tunnel)",
                        "system" to "System resolver (on the physical network)"
                    )
                    for ((value, label) in options) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(Fx.RSm))
                                .clickable { onUpdate { it.copy(dnsProvider = value) } }
                                .padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioDot(selected = state.settings.dnsProvider == value)
                            Spacer(Modifier.width(9.dp))
                            Text(
                                label,
                                style = FxType.Body.copy(
                                    fontSize = 12.5.sp,
                                    color = if (state.settings.dnsProvider == value) Fx.Text else Fx.Text2
                                )
                            )
                        }
                    }
                    if (state.settings.dnsProvider == "custom") {
                        Spacer(Modifier.height(6.dp))
                        CustomDohField(state.settings.customDoh) { text ->
                            onUpdate { it.copy(customDoh = text) }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Privacy")
        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column {
                SettingRow(
                    "Split tunnelling",
                    if (state.blockedPackages.isEmpty())
                        "Choose apps that skip the tunnel"
                    else "${state.blockedPackages.size} app(s) skip the tunnel"
                ) {
                    Row(
                        Modifier.clickable(onClick = onSplit),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Manage", style = FxType.Dim.copy(color = Fx.AccentSoft))
                        TablerIcon(Tabler.ChevronRight, size = 14.dp, tint = Fx.AccentSoft)
                    }
                }
                Divider(inset = 14.dp)
                // Shown as information, not as a switch: Android cannot let an app
                // stop traffic after the interface is gone, and a toggle that only
                // stored a boolean would be a lie.
                SettingRow(
                    "Block traffic if the tunnel drops",
                    "Always on: Android routes nothing past a dead interface"
                ) {
                    Pill("built in", Fx.Ok, Fx.Surface2, Fx.Line)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Support")
        Surface(Modifier.fillMaxWidth(), color = Fx.Surface, radius = Fx.RMd) {
            Column {
                LinkRow(Tabler.Activity, "Diagnostics", "Core state, counters and logs", onDiagnostics)
                Divider(inset = 14.dp)
                LinkRow(Tabler.Info, "About Foxify", "Version and licences", onAbout)
            }
        }

        Spacer(Modifier.height(18.dp))
        Text(
            "Foxify $FOXIFY_VERSION · core ${state.coreVersion.ifEmpty { "—" }}",
            style = FxType.Dim.copy(fontSize = 10.sp)
        )
    }
}

@Composable
private fun LinkRow(icon: String, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(icon, Fx.Text2, Fx.Surface2, size = 30.dp)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = FxType.Body)
            Spacer(Modifier.height(1.dp))
            Text(subtitle, style = FxType.Dim)
        }
        TablerIcon(Tabler.ChevronRight, size = 15.dp, tint = Fx.Text3)
    }
}

@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        Modifier
            .height(15.dp)
            .width(15.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Fx.AccentTint else Fx.Inset)
            .border(1.dp, if (selected) Fx.Accent else Fx.Line, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Box(
                Modifier
                    .height(7.dp)
                    .width(7.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Fx.Accent)
            )
        }
    }
}

@Composable
private fun MtuRow(settings: Settings, onMtu: (Int) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember(settings.mtu) { mutableStateOf(settings.mtu.toString()) }

    SettingRow("MTU", "Packet size on the tunnel interface") {
        if (editing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(62.dp)
                        .height(30.dp)
                        .clip(RoundedCornerShape(Fx.RSm))
                        .background(Fx.Inset)
                        .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { text ->
                            draft = text.filter(Char::isDigit).take(5)
                        },
                        singleLine = true,
                        textStyle = FxType.Mono.copy(fontSize = 12.sp),
                        cursorBrush = SolidColor(Fx.Accent)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    "Save",
                    style = FxType.Dim.copy(color = Fx.AccentSoft),
                    modifier = Modifier.clickable {
                        val parsed = draft.toIntOrNull()
                        if (parsed != null && parsed in 1280..9000) {
                            onMtu(parsed)
                            editing = false
                        }
                    }
                )
            }
        } else {
            Row(
                Modifier.clickable { editing = true },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${settings.mtu}", style = FxType.Mono.copy(fontSize = 12.sp))
                TablerIcon(Tabler.ChevronRight, size = 14.dp, tint = Fx.Text3)
            }
        }
    }
}

/**
 * The local proxy port.
 *
 * It is not a cosmetic field: the mixed inbound listens here, an application excluded
 * from split tunnelling gets out through it, and the app's own proof drives one request
 * through it to prove the core is really carrying traffic. A port already in use is
 * caught by the core's own validation and shown as an error instead of silently binding
 * somewhere else.
 */
@Composable
private fun MixedPortRow(settings: Settings, onPort: (Int) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember(settings.mixedPort) { mutableStateOf(settings.mixedPort.toString()) }
    SettingRow("Local proxy port", "127.0.0.1, for apps you exclude from the tunnel") {
        if (editing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(62.dp)
                        .height(30.dp)
                        .clip(RoundedCornerShape(Fx.RSm))
                        .background(Fx.Inset)
                        .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { text -> draft = text.filter(Char::isDigit).take(5) },
                        singleLine = true,
                        textStyle = FxType.Mono.copy(fontSize = 12.sp),
                        cursorBrush = SolidColor(Fx.Accent)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    "Save",
                    style = FxType.Dim.copy(color = Fx.AccentSoft),
                    modifier = Modifier.clickable {
                        val parsed = draft.toIntOrNull()
                        if (parsed != null && parsed in 1024..65535) {
                            onPort(parsed)
                            editing = false
                        }
                    }
                )
            }
        } else {
            Row(
                Modifier.clickable { editing = true },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${settings.mixedPort}", style = FxType.Mono.copy(fontSize = 12.sp))
                TablerIcon(Tabler.ChevronRight, size = 14.dp, tint = Fx.Text3)
            }
        }
    }
}

@Composable
private fun UpstreamProxyField(value: String, onChange: (String) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(Fx.RSm))
            .background(Fx.Inset)
            .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text("socks5://127.0.0.1:10808", style = FxType.Dim.copy(fontSize = 12.sp))
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = FxType.Body.copy(fontSize = 12.sp),
            cursorBrush = SolidColor(Fx.Accent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun CustomDohField(value: String, onChange: (String) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(Fx.RSm))
            .background(Fx.Inset)
            .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text("https://example.com/dns-query", style = FxType.Dim.copy(fontSize = 12.sp))
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = FxType.Body.copy(fontSize = 12.sp),
            cursorBrush = SolidColor(Fx.Accent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Kept for the About screen's build line; Compose previews use the same value. */
val FOXIFY_VERSION = "4.1.0"
