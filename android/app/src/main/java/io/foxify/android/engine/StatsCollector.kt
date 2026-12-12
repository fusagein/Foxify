package io.foxify.android.engine

import io.foxify.android.data.UsageMeter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Reads the core's own byte counters.
 *
 * sing-box publishes a status message once a second on its command channel. The service
 * owns that channel, so this collector is fed by it and only does two things: keep the
 * per-day history, and publish the two rates the Connection page draws.
 *
 * Nothing here estimates traffic. If the core has not reported, the numbers stay at the
 * last value it did report.
 */
class StatsCollector(
    private val usage: UsageMeter,
    private val scope: CoroutineScope
) {

    private var job: Job? = null

    fun start() = Unit
    fun stop() { job?.cancel(); job = null }

    /** Called from the service for every StatusMessage the core pushes. */
    fun onStatus(uplink: Long, downlink: Long, uplinkTotal: Long, downlinkTotal: Long) {
        usage.observe(uplinkTotal, downlinkTotal)
        CoreController.updateStats(
            CoreController.Stats(
                uplink = uplink,
                downlink = downlink,
                uplinkTotal = uplinkTotal,
                downlinkTotal = downlinkTotal
            )
        )
    }
}
