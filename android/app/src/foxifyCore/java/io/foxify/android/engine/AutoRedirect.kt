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

package io.foxify.android.engine

import android.content.Context
import io.nekohasekai.libbox.AutoRedirectHandler
import io.nekohasekai.libbox.AutoRedirectSession

/**
 * The Foxify core asks its host whether it can take over routing with an auto-redirect
 * session (that is how sing-box steers traffic on Windows and Linux without a TUN
 * device).
 *
 * On Android there is nothing to take over: the app owns a VpnService, the routing table
 * is inside the descriptor this process established, and the core's own outbound sockets
 * are protected. So the answer is no, and it is a real answer — the core falls back to
 * the TUN it was given instead of believing it has a redirect session it does not have.
 *
 * This file exists only in the foxifyCore flavour: libbox 1.14.2 does not have these two
 * members at all, so naming them in shared code would stop that build compiling.
 */
class Platform(
    context: Context,
    tunProvider: () -> Int
) : PlatformBase(context, tunProvider) {

    override fun usePlatformAutoRedirect(): Boolean = false

    /**
     * Never reached while [usePlatformAutoRedirect] is false. It throws rather than
     * returning a session that pretends to exist, because a fake session would silently
     * swallow every flow the core handed to it. `options` is the core's own encoded
     * AutoRedirectOptions blob, which the host is expected to decode with the platform's
     * redirect helper — there is no such helper on Android.
     */
    override fun createAutoRedirect(
        options: ByteArray,
        handler: AutoRedirectHandler
    ): AutoRedirectSession =
        throw UnsupportedOperationException(
            "Auto-redirect is not available on Android; the VpnService tunnel owns routing."
        )
}
