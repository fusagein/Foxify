package io.foxify.android.engine

import android.content.Context

/**
 * libbox 1.14.2 (the `play` core) has no auto-redirect in its PlatformInterface at all,
 * so there is nothing to override and nothing to answer. This class exists so that both
 * flavours construct the same type.
 */
class Platform(
    context: Context,
    tunProvider: () -> Int
) : PlatformBase(context, tunProvider)
