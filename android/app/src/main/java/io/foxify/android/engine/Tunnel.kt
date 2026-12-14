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
import io.foxify.android.data.ServerDirectory
import io.foxify.android.data.ServerRef
import io.foxify.android.data.Settings
import io.foxify.android.data.Store
import io.foxify.android.net.FxAccounts
import io.foxify.android.net.Guardian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Puts the pieces together: pick an edge, get a pass, build the document, hand it to the
 * service, and report failures as sentences a person can act on.
 *
 * Selection is measured, not guessed: every candidate for the chosen location takes a
 * real TCP handshake to the edge and the fastest one wins, so "Recommended" is a fact
 * about the network at that moment rather than a hard-coded favourite.
 */
class Tunnel(
    private val context: Context,
    private val store: Store,
    private val directory: ServerDirectory,
    private val accounts: FxAccounts,
    private val guardian: Guardian
) {

    sealed interface Outcome {
        data class Started(val label: String) : Outcome
        data class NeedsPermission(val intent: android.content.Intent) : Outcome
        data class Failed(val message: String) : Outcome
        data object NeedsSignIn : Outcome
    }


    /** The location the user asked for, resolved to a concrete edge and its label. */
    data class Target(val edge: ServerRef, val label: String)

    /**
     * Picks the edge for a location and measures it, without touching VPN permission.
     *
     * Lifted out of [connect] so Settings can reload a live tunnel onto a new location
     * using exactly the same selection logic the first connection used.
     */
    suspend fun resolve(countryCode: String, cityCode: String): Result<Target> {
        if (directory.count == 0) {
            directory.refresh().onFailure {
                return Result.failure(IllegalStateException("Could not load Mozilla's server list: ${it.message}"))
            }
        }
        val candidates = directory.candidates(countryCode, cityCode)
            .ifEmpty { if (countryCode != "REC") directory.candidates("REC", "") else emptyList() }
        if (candidates.isEmpty()) return Result.failure(IllegalStateException("No usable server for that location."))
        val edge = rank(candidates).first()
        return Result.success(Target(edge, label(edge)))
    }

    /**
     * A ready-to-run sing-box document for an already resolved target.
     *
     * The pass goes into the document's headers because that is the only place this core
     * accepts it. When the pass rotates the tunnel is reloaded with a fresh document
     * rather than patching a file the core never reads.
     */
    suspend fun configFor(target: Target): String {
        val pass = guardian.fetchPass().token
        val settings = store.settings
        // The interface MTU and the MTU the core is told must be the same number: the
        // service builds the TUN with one and the document describes the other.
        // Resolve the edge here, before the tunnel exists, so the core never has to look
        // up its own server through a resolver that may point back into the tunnel. The
        // IPv4 answer is used; a failed lookup falls back to the name, as before.
        val edgeIp = withContext(Dispatchers.IO) {
            runCatching {
                java.net.InetAddress.getAllByName(target.edge.host)
                    .firstOrNull { it is java.net.Inet4Address }?.hostAddress
            }.getOrNull()
        }
        return CoreConfig.build(settings, target.edge, pass, settings.mtu, edgeIp)
    }

    private fun label(edge: ServerRef): String {
        val place = edge.cityName.ifEmpty { edge.countryName }
        val flag = io.foxify.android.data.CountryFlags.emoji(edge.countryCode)
        return if (flag.isEmpty()) place else "$place  $flag"
    }

    suspend fun connect(): Outcome {
        val settings = store.settings
        if (!store.account.signedIn) return Outcome.NeedsSignIn

        val target = resolve(settings.countryCode, settings.cityCode).getOrElse { failure ->
            return Outcome.Failed(failure.message ?: "No usable server for that location.")
        }

        val config = try {
            configFor(target)
        } catch (ex: Guardian.Refused) {
            return Outcome.Failed(ex.message ?: "Mozilla refused the connection.")
        } catch (ex: Exception) {
            return Outcome.Failed(ex.message ?: "Could not reach Mozilla's VPN service.")
        }

        // Validate before asking for VPN permission: a bad document should fail with a
        // readable reason, not with an empty system dialog.
        runCatching { SingBox.check(config) }.onFailure {
            return Outcome.Failed("The tunnel configuration was rejected: ${it.message}")
        }

        CoreController.setLabel(target.label)
        val permission = CoreController.start(context, config, target.label, settings)
        return if (permission != null) Outcome.NeedsPermission(permission)
        else Outcome.Started(target.label)
    }

    /** Re-runs the prepared document after the user approved VPN access. */
    fun continueAfterConsent() {
        CoreController.connectAfterConsent(context)
    }

    /**
     * Orders candidates by measured latency, keeping directory order as the tie-break so
     * a location the user chose stays first when latencies are equal.
     */
    private suspend fun rank(candidates: List<ServerRef>): List<ServerRef> {
        val sample = candidates.take(8)
        val timings = Latency.measure(sample.map { it.host to it.port })
        return sample.zip(timings)
            .sortedWith(compareBy({ if (it.second < 0) Long.MAX_VALUE else it.second }))
            .map { it.first }
    }
}
