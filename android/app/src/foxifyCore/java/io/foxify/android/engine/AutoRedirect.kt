package io.foxify.android.engine

import io.nekohasekai.libbox.AutoRedirectSession
import io.nekohasekai.libbox.Platform

/**
 * The Foxify core asks its host whether it can take over routing with an auto-redirect
 * session (that is how sing-box steers traffic on Windows and Linux without a TUN
 * device).
 *
 * On Android there is nothing to take over: the app owns a VpnService, the routing table
 * is inside the descriptor this process established, and the core's own outbound sockets
 * are protected. So the answer is no, and it is a real answer — the core falls back to
 * the TUN it was given instead of believing it has a redirect session it does not have.
 */
class Platform(
    context: android.content.Context,
    tunProvider: () -> Int
) : io.foxify.android.engine.Platform(context, tunProvider) {

    override fun usePlatformAutoRedirect(): Boolean = false

    /**
     * Never reached while [usePlatformAutoRedirect] is false. It throws rather than
     * returning a session that pretends to exist, because a fake session would silently
     * swallow every flow the core handed to it.
     */
    override fun createAutoRedirect(
        options: String,
        handler: io.nekohasekai.libbox.AutoRedirectHandler
    ): AutoRedirectSession =
        throw UnsupportedOperationException(
            "Auto-redirect is not available on Android; the VpnService tunnel owns routing."
        )
}
