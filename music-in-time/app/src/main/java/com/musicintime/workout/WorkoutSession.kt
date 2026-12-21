package com.musicintime.workout

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * One gym timer session, from switching it on to switching it off.
 * [activeMs] leaves out the time it sat paused; [sets] counts every set finished,
 * including ones cleared with ↺ Reset during the session.
 */
data class WorkoutSession(
    val startMs: Long,
    val endMs: Long,
    val activeMs: Long,
    val sets: Int,
    val workoutSec: Int,
    val intervalSec: Int,
) {
    /** Worth keeping: a set was done, or the timer ran at least a minute. */
    val worthLogging: Boolean get() = sets > 0 || activeMs >= MIN_ACTIVE_MS

    companion object {
        const val MIN_ACTIVE_MS = 60_000L
    }
}

data class WorkoutTotals(val sessions: Int, val sets: Int, val activeMs: Long)

/** Pure summaries over the log, for the log screen (and tests). */
object WorkoutStats {
    fun day(s: WorkoutSession, zone: ZoneId): LocalDate = Instant.ofEpochMilli(s.startMs).atZone(zone).toLocalDate()

    fun totals(list: List<WorkoutSession>) =
        WorkoutTotals(list.size, list.sumOf { it.sets }, list.sumOf { it.activeMs })

    /** Sessions started in the week (Monday first) that holds [today]. */
    fun thisWeek(list: List<WorkoutSession>, today: LocalDate, zone: ZoneId): WorkoutTotals {
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return totals(list.filter { day(it, zone) in monday..today })
    }

    fun thisMonth(list: List<WorkoutSession>, today: LocalDate, zone: ZoneId): WorkoutTotals =
        totals(list.filter { day(it, zone).let { d -> d.year == today.year && d.month == today.month } })

    /**
     * Days in a row with a workout, ending today — or yesterday, so the streak isn't
     * lost before today's workout.
     */
    fun streakDays(list: List<WorkoutSession>, today: LocalDate, zone: ZoneId): Int {
        val days = list.mapTo(HashSet()) { day(it, zone) }
        var d = if (today in days) today else today.minusDays(1)
        var n = 0
        while (d in days) { n++; d = d.minusDays(1) }
        return n
    }

    /** Newest day first; sessions within a day newest first. */
    fun byDay(list: List<WorkoutSession>, zone: ZoneId): List<Pair<LocalDate, List<WorkoutSession>>> =
        list.sortedByDescending { it.startMs }.groupBy { day(it, zone) }.toList()

    fun csv(list: List<WorkoutSession>, zone: ZoneId): String = buildString {
        append("date,start,end,active_min,sets,workout_sec,interval_sec\n")
        for (s in list.sortedBy { it.startMs }) {
            val a = Instant.ofEpochMilli(s.startMs).atZone(zone)
            val b = Instant.ofEpochMilli(s.endMs).atZone(zone)
            append(
                "${a.toLocalDate()},${hm(a.hour, a.minute)},${hm(b.hour, b.minute)}," +
                    "${"%.1f".format(java.util.Locale.US, s.activeMs / 60_000.0)},${s.sets},${s.workoutSec},${s.intervalSec}\n",
            )
        }
    }

    private fun hm(h: Int, m: Int) = "%02d:%02d".format(java.util.Locale.US, h, m)

    /** "1 h 05 min", "12 min", "40 s". */
    fun duration(ms: Long): String {
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        return when {
            h > 0 -> "$h h %02d min".format(java.util.Locale.US, m)
            m > 0 -> "$m min"
            else -> "$totalSec s"
        }
    }
}
