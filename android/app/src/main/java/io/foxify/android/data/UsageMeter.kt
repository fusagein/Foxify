package io.foxify.android.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Turns the core's cumulative byte counters into the numbers the Activity page shows.
 *
 * The core reports monotonic totals for the life of the process; this class keeps the
 * per-day history, so "Today", "This week" and the 14-day chart survive restarts. It
 * never invents a number: if the core has not reported yet, everything stays zero.
 */
class UsageMeter(private val store: Store) {

    private var lastUp = 0L
    private var lastDown = 0L
    private var sessionUp = 0L
    private var sessionDown = 0L

    fun resetSession() {
        lastUp = 0
        lastDown = 0
        sessionUp = 0
        sessionDown = 0
    }

    val sessionUpBytes: Long get() = sessionUp
    val sessionDownBytes: Long get() = sessionDown
    val sessionTotal: Long get() = sessionUp + sessionDown

    /** Feeds one status message from the core and persists incrementally. */
    fun observe(upTotal: Long, downTotal: Long) {
        if (upTotal < 0 || downTotal < 0) return
        val deltaUp = if (upTotal > lastUp) upTotal - lastUp else 0
        val deltaDown = if (downTotal > lastDown) downTotal - lastDown else 0
        lastUp = maxOf(lastUp, upTotal)
        lastDown = maxOf(lastDown, downTotal)
        sessionUp += deltaUp
        sessionDown += deltaDown
        val delta = deltaUp + deltaDown
        if (delta <= 0) return

        val usage = store.usage
        val today = LocalDate.now().toEpochDay()
        val history = usage.history.toMutableMap()
        history[today] = (history[today] ?: 0) + delta
        store.usage = usage.copy(
            dayEpoch = today,
            today = usage.today + delta,
            week = usage.week + delta,
            month = usage.month + delta,
            total = usage.total + delta,
            history = history
        )
    }

    /** Rolls the stored periods forward when the clock crosses midnight. */
    fun normalise() {
        val usage = store.usage
        val today = LocalDate.now()
        val todayEpoch = today.toEpochDay()
        if (usage.dayEpoch == todayEpoch) return

        val history = usage.history
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toEpochDay()
        val firstOfMonth = today.withDayOfMonth(1).toEpochDay()
        store.usage = usage.copy(
            dayEpoch = todayEpoch,
            today = history[todayEpoch] ?: 0,
            week = history.filterKeys { it in monday..todayEpoch }.values.sum(),
            month = history.filterKeys { it in firstOfMonth..todayEpoch }.values.sum()
        )
    }

    /** The last [days] days as (label, bytes), oldest first, for the Activity chart. */
    fun series(days: Int = 14): List<Pair<String, Long>> {
        val history = store.usage.history
        val today = LocalDate.now()
        return (days - 1 downTo 0).map { offset ->
            val date = today.minusDays(offset.toLong())
            val label = date.dayOfWeek.name.take(2)
            label to (history[date.toEpochDay()] ?: 0)
        }
    }
}
