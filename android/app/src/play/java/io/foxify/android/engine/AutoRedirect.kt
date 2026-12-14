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

/**
 * libbox 1.14.2 (the `play` core) has no auto-redirect in its PlatformInterface at all,
 * so there is nothing to override and nothing to answer. This class exists so that both
 * flavours construct the same type.
 */
class Platform(
    context: Context,
    tunProvider: () -> Int
) : PlatformBase(context, tunProvider)
