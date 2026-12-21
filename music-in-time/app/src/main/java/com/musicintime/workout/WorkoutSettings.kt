package com.musicintime.workout

/**
 * Gym Workout Timer settings. Pure data + validation (no Android), so the rules
 * are unit-tested; [WorkoutSettingsStore] persists them.
 *
 * - [intervalSec]: Scenario 1 (workout 0) — seconds from one start bell to the next.
 *   Scenario 2 (workout > 0) — rest seconds after the finish bell before the next start bell.
 * - [workoutSec]: 0 = plain gym sets (no finish bell); > 0 = interval training, a
 *   distinct finish bell rings this many seconds after each start bell.
 */
data class WorkoutSettings(
    val intervalSec: Int = DEFAULT_INTERVAL,
    val workoutSec: Int = DEFAULT_WORKOUT,
    val preparationSec: Int = DEFAULT_PREPARATION,
    val startBellSec: Int = DEFAULT_BELL,
    val finishBellSec: Int = DEFAULT_BELL,
    val bellVolumePct: Int = DEFAULT_VOLUME,
    val volumeButtons: Boolean = false,
    /** Short beeps, one per second, in the last N seconds before each start bell (0 = none). */
    val countdownBeeps: Int = DEFAULT_COUNTDOWN,
    /** Pausing the song pauses the timer; playing again resumes it. */
    val pauseWithMusic: Boolean = true,
    /** Turn the screen on (over the lock screen) for the countdown, then let it sleep. */
    val wakeForCountdown: Boolean = true,
    /** While the timer is on: keep the screen on, with the big high-contrast timer screen. */
    val keepScreenOn: Boolean = true,
    /** Music volume (% of the player's normal level) during WORKOUT — and NEXT SET, which has no rest part. */
    val workoutMusicPct: Int = 100,
    /** Music volume during REST. */
    val restMusicPct: Int = 50,
) {
    val hasWorkoutPhase: Boolean get() = workoutSec > 0
    val cycleSec: Int get() = intervalSec + workoutSec

    /** Same values pulled into their valid ranges (anything read from storage goes through this). */
    fun validated() = copy(
        intervalSec = intervalSec.coerceIn(INTERVAL_RANGE),
        workoutSec = workoutSec.coerceIn(WORKOUT_RANGE),
        preparationSec = preparationSec.coerceIn(PREPARATION_RANGE),
        startBellSec = startBellSec.coerceIn(BELL_RANGE),
        finishBellSec = finishBellSec.coerceIn(BELL_RANGE),
        bellVolumePct = bellVolumePct.coerceIn(VOLUME_RANGE),
        countdownBeeps = countdownBeeps.coerceIn(COUNTDOWN_RANGE),
        workoutMusicPct = workoutMusicPct.coerceIn(VOLUME_RANGE),
        restMusicPct = restMusicPct.coerceIn(VOLUME_RANGE),
    )

    /** Start bell never runs into the finish bell (or the next start bell). */
    val startBellMs: Long
        get() = minOf(startBellSec, if (hasWorkoutPhase) workoutSec else intervalSec) * 1000L

    /** Finish bell never runs into the next start bell. */
    val finishBellMs: Long get() = minOf(finishBellSec, intervalSec) * 1000L

    /**
     * Countdown beeps actually used: they only start once the bell before them
     * (finish bell, or the start bell when there's no workout part) has finished.
     */
    val effectiveBeeps: Int
        get() {
            val before = if (hasWorkoutPhase) finishBellMs else startBellMs
            return minOf(countdownBeeps.toLong(), (intervalSec * 1000L - before) / 1000).toInt().coerceAtLeast(0)
        }

    companion object {
        const val DEFAULT_INTERVAL = 120
        const val DEFAULT_WORKOUT = 0
        const val DEFAULT_PREPARATION = 20
        const val DEFAULT_BELL = 5
        const val DEFAULT_VOLUME = 80
        const val DEFAULT_COUNTDOWN = 5
        const val BEEP_MS = 150L

        val INTERVAL_RANGE = 5..3600
        val WORKOUT_RANGE = 0..3600
        val PREPARATION_RANGE = 0..300
        val BELL_RANGE = 1..30
        val VOLUME_RANGE = 0..100
        val COUNTDOWN_RANGE = 0..10

        /** Parses a whole number of seconds typed by the user; null if empty, not a number or out of [range]. */
        fun parse(text: CharSequence?, range: IntRange): Int? =
            text?.toString()?.trim()?.toIntOrNull()?.takeIf { it in range }
    }
}

/**
 * Music volume (0..1, the player's own volume — never the phone's volume) for the
 * timer's state: workout level while working and during the countdown before the
 * start bell, rest level while resting, normal
 * (1.0) when the timer is off or paused.
 */
fun musicVolumeFor(st: TimerState, s: WorkoutSettings): Float = when {
    !st.enabled || st.paused -> 1f
    st.phase == Phase.REST && !st.inCountdown -> s.restMusicPct / 100f // up again for the countdown
    else -> s.workoutMusicPct / 100f
}

/** "MM:SS" from milliseconds left; a partial second counts as a whole one (02:00 at the bell, 00:01 just before the next). */
fun formatRemaining(ms: Long): String {
    val total = ((ms.coerceAtLeast(0) + 999) / 1000)
    return "%02d:%02d".format(total / 60, total % 60)
}
