package com.musicintime.workout

enum class Phase { WORKOUT, REST, NEXT_SET }

/**
 * START = boxing bell, FINISH = falling chime, BEEP = short countdown pip before a
 * start bell, DING = one bell strike confirming a reset/restart.
 */
enum class Bell { START, FINISH, BEEP, DING }

/**
 * One cycle = optional workout part, then the interval (rest / wait for the next set),
 * with [beeps] countdown beeps in its last seconds.
 */
data class CycleConfig(val workoutMs: Long, val intervalMs: Long, val beeps: Int = 0) {
    val cycleMs: Long get() = workoutMs + intervalMs

    /** This cycle's events after its start bell, in time order; the last is the next start bell. */
    val events: List<Pair<Long, Bell>> by lazy {
        buildList {
            if (workoutMs > 0) add(workoutMs to Bell.FINISH)
            for (k in beeps downTo 1) add(cycleMs - k * 1000L to Bell.BEEP)
            add(cycleMs to Bell.START)
        }
    }

    companion object {
        fun of(s: WorkoutSettings) = CycleConfig(s.workoutSec * 1000L, s.intervalSec * 1000L, s.effectiveBeeps)
    }
}

data class Snapshot(
    val phase: Phase,
    val remainingMs: Long,
    val cycle: Int,
    val cycleStartMs: Long,
    /** Sets finished: with a workout part, one per finish bell; without, one per completed interval. */
    val setsDone: Int = 0,
    /** In the last seconds before the start bell, where the countdown beeps play. */
    val inCountdown: Boolean = false,
)

/**
 * Deadline-based timer arithmetic on a monotonic clock (elapsedRealtime in the app).
 *
 * Every deadline is an offset from the cycle's anchor, and the next anchor is the
 * previous start-bell *deadline*, never "now". However late a tick is delivered,
 * nothing accumulates: start bell N is always at exactly `start + N × cycle`.
 *
 * Pure and single-threaded; [WorkoutTimerController] owns the one instance.
 */
class WorkoutTimerCore(
    /** A bell more than this late (process frozen, device asleep) is skipped instead of ringing out of place. */
    private val maxLateMs: Long = 5_000,
    /** Countdown beeps are only meaningful on time. */
    private val maxBeepLateMs: Long = 900,
) {
    var enabled = false
        private set
    var paused = false
        private set
    private var pausedAt = 0L
    private var cycleStart = 0L
    private var cfg = CycleConfig(0, 1)
    private var next = 0
    private var cycleNo = 0
    private var resetCountdown = false
    private var initialCountdown = false

    /** Starts a new cycle at [now] (start bell). Returns false — and changes nothing — if already running. */
    fun enable(now: Long, config: CycleConfig): Boolean {
        if (enabled) return false
        require(config.intervalMs > 0 && config.workoutMs >= 0)
        enabled = true
        paused = false
        cycleStart = now
        cfg = config
        next = 0
        cycleNo = 1
        resetCountdown = false
        return true
    }

    /** Restart the wait for the next set without changing the completed-set count. */
    fun resetToCountdown(now: Long, countdownMs: Long, beeps: Int, initial: Boolean = false) {
        if (!enabled) return
        val completed = snapshot(now)?.setsDone ?: 0
        cycleNo = completed + 1
        resetCountdown = true
        initialCountdown = initial
        cycleStart = now
        if (paused) pausedAt = now
        cfg = CycleConfig(0, countdownMs, minOf(beeps, (countdownMs / 1000).toInt()))
        next = 0
    }

    /** Returns false if it was already off. */
    fun disable(): Boolean {
        if (!enabled) return false
        enabled = false
        paused = false
        return true
    }

    /** Freezes the countdown at [now]. False if off or already paused. */
    fun pause(now: Long): Boolean {
        if (!enabled || paused) return false
        paused = true
        pausedAt = now
        return true
    }

    /**
     * Carries on from where it was paused: the whole deadline grid moves by exactly
     * the paused time, so the remaining seconds are unchanged and nothing drifts.
     */
    fun resume(now: Long): Boolean {
        if (!enabled || !paused) return false
        cycleStart += (now - pausedAt).coerceAtLeast(0)
        paused = false
        return true
    }

    /**
     * Brings the timer up to [now] and returns the sound due, if any (at most one —
     * missed ones are never rung in a burst). [nextConfig] supplies the settings for
     * each new cycle, so changed settings apply from the next start bell.
     */
    fun tick(now: Long, nextConfig: () -> CycleConfig): Bell? {
        if (!enabled || paused) return null
        var due: Bell? = null
        var dueAt = 0L
        while (now >= cycleStart + cfg.events[next].first) {
            val (offset, bell) = cfg.events[next]
            due = bell
            dueAt = cycleStart + offset
            if (bell == Bell.START) {
                cycleStart += cfg.cycleMs // anchor on the deadline, not on "now"
                cfg = nextConfig()
                if (!resetCountdown || (!initialCountdown && cfg.workoutMs == 0L)) cycleNo++
                resetCountdown = false
                next = 0
            } else {
                next++
            }
        }
        val late = now - dueAt
        return due?.takeIf { late <= if (it == Bell.BEEP) maxBeepLateMs else maxLateMs }
    }

    /**
     * "Ready early": during the rest (or NEXT SET wait), cut the remaining time down to
     * the countdown — beeps start now and the start bell follows after them. False
     * when not resting, already in the countdown, or within [SKIP_GUARD_MS] of the
     * bell that started the rest (a double press right after a start bell must not
     * cut the set short).
     */
    fun skipRest(now: Long): Boolean {
        if (!enabled || paused) return false
        val e = now - cycleStart
        if (cfg.workoutMs > 0 && e < cfg.workoutMs) return false
        if (e - cfg.workoutMs < SKIP_GUARD_MS) return false
        return shortenRest(now, cfg.beeps * 1000L)
    }

    /**
     * If resting (REST or NEXT SET wait) with more than [leadMs] left, the start bell
     * moves to [leadMs] from now (sets count unchanged; the countdown beeps fall inside).
     * False during the workout part or when [leadMs] or less is left.
     */
    fun shortenRest(now: Long, leadMs: Long): Boolean {
        if (!enabled || paused) return false
        val e = now - cycleStart
        if (cfg.workoutMs > 0 && e < cfg.workoutMs) return false
        if (cfg.cycleMs - e <= leadMs) return false
        cycleStart = now + leadMs - cfg.cycleMs // whole grid moves: the next bell is leadMs away
        val elapsed = now - cycleStart
        next = cfg.events.indexOfFirst { it.first >= elapsed }
        return true
    }

    companion object {
        const val SKIP_GUARD_MS = 10_000L
    }

    /** Next moment [tick] has something to do. */
    fun nextDeadline(): Long = cycleStart + cfg.events[next].first

    fun snapshot(now: Long): Snapshot? {
        if (!enabled) return null
        val e = ((if (paused) pausedAt else now) - cycleStart).coerceAtLeast(0)
        return if (cfg.workoutMs > 0 && e < cfg.workoutMs) {
            Snapshot(Phase.WORKOUT, cfg.workoutMs - e, cycleNo, cycleStart, setsDone = cycleNo - 1)
        } else {
            val phase = if (cfg.workoutMs > 0) Phase.REST else Phase.NEXT_SET
            val remaining = (cfg.cycleMs - e).coerceAtLeast(0)
            Snapshot(
                phase, remaining, cycleNo, cycleStart,
                setsDone = if (cfg.workoutMs > 0) cycleNo else cycleNo - 1,
                inCountdown = cfg.beeps > 0 && remaining <= cfg.beeps * 1000L,
            )
        }
    }
}
