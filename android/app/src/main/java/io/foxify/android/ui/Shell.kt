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

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.sp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.foxify.android.engine.CoreController

/** The four places the app can be, plus the modal-ish detail screens. */
enum class Tab(val label: String, val icon: String) {
    Home("Home", Tabler.ShieldCheck),
    Locations("Locations", Tabler.World),
    Activity("Activity", Tabler.ChartLine),
    Settings("Settings", Tabler.Settings)
}

sealed interface Route {
    data object Main : Route
    data object SignIn : Route
    data object SplitTunnel : Route
    data object Diagnostics : Route
    data object About : Route
}

/**
 * The whole app: one surface, four tabs, and a small stack for the screens that are too
 * specific to live in a tab. Dark only, because that is what this client is.
 */
@Composable
fun Shell(
    modifier: Modifier = Modifier,
    onCopyLogs: () -> Unit = {},
    onSaveLogs: () -> Unit = {},
    onClearCrash: () -> Unit = {}
) {
    val vm: FoxifyViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val consent by vm.consent.collectAsStateWithLifecycle()

    var tab by remember { mutableStateOf(Tab.Home) }
    var route by remember { mutableStateOf<Route>(Route.Main) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        vm.permissionResolved(result.resultCode == android.app.Activity.RESULT_OK)
    }

    // The service asks the system for consent; the screen is the only thing that can
    // show that dialog, so it forwards the intent as soon as one appears.
    LaunchedEffect(consent) {
        consent?.let { launcher.launch(it) }
    }

    // "Connect on launch" is a stored preference, so honour it exactly once per process.
    LaunchedEffect(Unit) {
        if (state.settings.connectOnLaunch && state.signedIn &&
            state.phase == CoreController.Phase.Idle
        ) {
            vm.toggleConnection()
        }
    }

    // Once the account exists, the sign-in screen has nothing left to do.
    LaunchedEffect(state.signedIn) {
        if (state.signedIn && route == Route.SignIn) route = Route.Main
    }

    BackHandler(enabled = route != Route.Main) { route = Route.Main }

    val statusBar = WindowInsets.statusBars.asPaddingValues()
    val navBar = WindowInsets.navigationBars.asPaddingValues()

    Column(
        modifier
            .fillMaxSize()
            .background(Fx.Bg)
            .padding(top = statusBar.calculateTopPadding())
    ) {
        TopBar(
            title = when (route) {
                Route.Main -> when (tab) {
                    Tab.Home -> "Foxify"
                    Tab.Locations -> "Locations"
                    Tab.Activity -> "Activity"
                    Tab.Settings -> "Settings"
                }
                Route.SignIn -> "Firefox Account"
                Route.SplitTunnel -> "Split tunnelling"
                Route.Diagnostics -> "Diagnostics"
                Route.About -> "About"
            },
            state = state,
            onBack = if (route == Route.Main) null else ({ route = Route.Main }),
            // The account button only belongs on the tab screens; on the sign-in,
            // split-tunnel and diagnostics pages it would duplicate the page itself.
            onAccount = if (route == Route.Main && state.signedIn) ({ route = Route.Main }) else null
        )

        Box(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = route to tab,
                transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(90)) },
                label = "screen"
            ) { (currentRoute, currentTab) ->
                when (currentRoute) {
                    Route.Main -> when (currentTab) {
                        Tab.Home -> HomeScreen(
                            state = state,
                            onToggle = vm::toggleConnection,
                            onOpenLocations = { tab = Tab.Locations },
                            onSignIn = { route = Route.SignIn },
                            onRefreshQuota = vm::refreshQuota
                        )
                        Tab.Locations -> LocationsScreen(
                            state = state,
                            onSelect = { vm.selectLocation(it); tab = Tab.Home },
                            onQuery = vm::setQuery,
                            onFavouritesOnly = vm::setFavouritesOnly,
                            onToggleFavourite = vm::toggleFavourite,
                            onReload = vm::loadDirectory
                        )
                        Tab.Activity -> ActivityScreen(state = state)
                        Tab.Settings -> SettingsScreen(
                            state = state,
                            onUpdate = vm::updateSetting,
                            onSignIn = { route = Route.SignIn },
                            onSignOut = vm::signOut,
                            onSplit = { route = Route.SplitTunnel },
                            onDiagnostics = { route = Route.Diagnostics },
                            onAbout = { route = Route.About }
                        )
                    }
                    Route.SignIn -> SignInScreen(
                        state = state,
                        onSignIn = vm::signIn,
                        onVerify = vm::verifyCode,
                        onCancelCode = vm::cancelCode
                    )
                    Route.SplitTunnel -> SplitTunnelScreen(
                        state = state,
                        onToggle = vm::toggleBlockedApp,
                        onReload = vm::loadInstalledApps
                    )
                    Route.Diagnostics -> DiagnosticsScreen(
                        state = state,
                        onRefresh = { vm.loadDirectory() },
                        onCopyLogs = onCopyLogs,
                        onSaveLogs = onSaveLogs,
                        onClearCrash = onClearCrash
                    )
                    Route.About -> AboutScreen(state = state, onCopyLogs = onCopyLogs)
                }
            }
        }

        BottomBar(
            current = tab,
            onSelect = {
                tab = it
                if (route != Route.Main) route = Route.Main
            },
            bottomInset = navBar.calculateBottomPadding()
        )
    }
}

@Composable
private fun TopBar(
    title: String,
    state: UiState,
    onBack: (() -> Unit)?,
    onAccount: (() -> Unit)?
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = Fx.Page, end = Fx.Page, top = 14.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(Fx.RSm))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                TablerIcon(Tabler.ChevronRight, size = 18.dp, tint = Fx.Text2, modifier = Modifier.rotate(180f))
            }
            Spacer(Modifier.width(6.dp))
        }
        Text(title, style = FxType.Title.copy(fontSize = if (onBack != null) 22.sp else 26.sp))
        Spacer(Modifier.weight(1f))
        // Nothing on the right when there is no account: the title keeps the full width.
        if (onAccount != null) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(Fx.RSm))
                    .background(Fx.Surface2)
                    .border(1.dp, Fx.Line, RoundedCornerShape(Fx.RSm))
                    .clickable(onClick = onAccount)
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TablerIcon(Tabler.User, size = 13.dp, tint = Fx.AccentSoft)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        state.account.email.substringBefore('@').take(14),
                        style = FxType.Dim.copy(color = Fx.Text2)
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomBar(current: Tab, onSelect: (Tab) -> Unit, bottomInset: androidx.compose.ui.unit.Dp) {
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Fx.LineSoft))
        Row(
            Modifier
                .fillMaxWidth()
                .background(Fx.Panel)
                .padding(top = 8.dp)
                .padding(bottom = 8.dp + bottomInset),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            for (tab in Tab.entries) {
                val selected = tab == current
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(Fx.RSm))
                        .clickable(
                            indication = ripple(color = Fx.Text),
                            interactionSource = remember { MutableInteractionSource() }
                        ) { onSelect(tab) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    TablerIcon(
                        tab.icon,
                        size = 19.dp,
                        tint = if (selected) Fx.AccentSoft else Fx.Text3,
                        strokeWidth = if (selected) 1.9f else 1.6f
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tab.label,
                        style = FxType.Caps.copy(
                            color = if (selected) Fx.Text else Fx.Text3,
                            letterSpacing = 0.6.sp
                        )
                    )
                }
            }
        }
    }
}
