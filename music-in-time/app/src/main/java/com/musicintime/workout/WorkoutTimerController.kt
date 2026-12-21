package com.musicintime.workout

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

fun interface Cancellable { fun cancel() }

/** Posts [block] after [delayMs]; the app uses a main-thread Handler, tests a fake clock. */
fun interface TimerScheduler { fun schedule(delayMs: Long, block: () -> Unit): Cancellable }

interface BellSink {
    fun ring(bell: Bell, durationMs: Long, volume: Float)
    fun stop()
}

/** What the player, settings, notification and volume keys all read. */
data class TimerState(
    val enabled: Boolean = false,
    /** On, but the countdown is frozen (volume Down, or the music was paused). */
    val paused: Boolean = false,
    val phase: Phase? = null,
    val remainingMs: Long = 0,
    val cycle: Int = 0,
    /** Countdown to show while off (the length of the first phase), so a reset reads e.g. 02:00. */
    val idleMs: Long = WorkoutSettings.DEFAULT_INTERVAL * 1000L,
    /** Sets finished this session; while off, the last session's total. */
    val setsDone: Int = 0,
    /** Last seconds before a start bell (countdown beeps) — the screen wakes for these. */
    val inCountdown: Boolean = false,
)

/** The timer as the volume keys and the music see it. Every call returns false when it changed nothing. */
interface TimerSwitch {
    /** Starts a new cycle; false if already on (nothing restarted). */
    fun enable(): Boolean

    /** False if already off. */
    fun disable(): Boolean

    /** Freezes the countdown; false if off or already paused. */
    fun pause(): Boolean

    /** Resting: go to the countdown now (beeps, then the start bell). False if not resting. */
    fun skipRest(): Boolean

    /** Carries on from where it paused; false if off or not paused. */
    fun resume(): Boolean
}

/**
 * The single authoritative workout timer: one [WorkoutTimerCore], at most one pending
 * scheduled callback, one published [state]. Not thread-safe by design — the app calls
 * it only on the main thread (see [WorkoutTimer]).
 */
class WorkoutTimerController(
    private val clock: () -> Long,
    private val scheduler: TimerScheduler,
    private val bells: BellSink,
    private val settings: () -> WorkoutSettings,
    private val onRunningChanged: (Boolean) -> Unit = {},
    /** Wall clock for the log's dates (the timer itself runs on [clock]). */
    private val wallClock: () -> Long = System::currentTimeMillis,
    /** Called once each time the timer is switched off, with that session's totals. */
    private val onSessionEnded: (WorkoutSession) -> Unit = {},
) : TimerSwitch {
    // The session being logged (from enable to disable).
    private var sessionStartWall = 0L
    private var sessionStart = 0L
    private var pausedSince = -1L
    private var pausedTotal = 0L
    /** Sets cleared by ↺ Reset this session, still counted in the log. */
    private var setsCleared = 0
    private var undoCleared = 0

    private val core = WorkoutTimerCore()
    private var pending: Cancellable? = null
    private var lastSetsDone = 0
    /** Sets already counted when "reset" was pressed; shown count = core count − this. */
    private var setsOffset = 0
    private var undo: Pair<Int, Int>? = null // (offset, lastSetsDone) before the last reset
    private val _state = MutableStateFlow(idleState())
    val state: StateFlow<TimerState> = _state.asStateFlow()

    val isEnabled: Boolean get() = core.enabled

    /** Count of scheduled-and-not-yet-run callbacks: always 0 or 1. */
    val pendingCallbacks: Int get() = if (pending != null) 1 else 0

    override fun enable(): Boolean {
        val s = settings().validated()
        if (!core.enable(clock(), CycleConfig.of(s))) return false
        setsOffset = 0
        undo = null
        sessionStartWall = wallClock()
        sessionStart = clock()
        pausedSince = -1L
        pausedTotal = 0L
        setsCleared = 0
        undoCleared = 0
        if (s.preparationSec > 0) {
            core.resetToCountdown(clock(), s.preparationSec * 1000L, s.countdownBeeps, initial = true)
        } else {
            bells.ring(Bell.START, s.startBellMs, s.bellVolumePct / 100f)
        }
        publish()
        scheduleNext()
        onRunningChanged(true)
        return true
    }

    override fun disable(): Boolean {
        val done = core.snapshot(clock())?.let { it.setsDone - setsOffset } ?: lastSetsDone
        if (!core.disable()) return false
        val now = clock()
        val paused = pausedTotal + if (pausedSince >= 0) now - pausedSince else 0L
        val s = settings().validated()
        val session = WorkoutSession(
            startMs = sessionStartWall,
            endMs = wallClock(),
            activeMs = (now - sessionStart - paused).coerceAtLeast(0),
            sets = setsCleared + done,
            workoutSec = s.workoutSec,
            intervalSec = s.intervalSec,
        )
        pausedSince = -1L
        setsOffset = 0
        lastSetsDone = done
        pending?.cancel()
        pending = null
        bells.stop()
        publish()
        onRunningChanged(false)
        onSessionEnded(session)
        return true
    }

    override fun pause(): Boolean {
        if (!core.pause(clock())) return false
        pausedSince = clock()
        pending?.cancel()
        pending = null
        bells.stop()
        publish()
        return true
    }

    /**
     * Carries on after a pause. Paused during the rest (or NEXT SET wait)? Then it
     * doesn't sit out the rest of it: it goes to the preparation countdown
     * (preparation time, or just the countdown beeps when that's 0). Paused during the
     * workout part: carries on from the same second.
     */
    override fun resume(): Boolean {
        if (!core.resume(clock())) return false
        if (pausedSince >= 0) pausedTotal += clock() - pausedSince
        pausedSince = -1L
        val s = settings().validated()
        val lead = if (s.preparationSec > 0) s.preparationSec * 1000L else s.countdownBeeps * 1000L
        if (lead > 0) core.shortenRest(clock(), lead)
        pending?.cancel()
        pending = null
        onTick() // a countdown beep due right now rings; publishes and schedules the next tick
        return true
    }

    val isPaused: Boolean get() = core.paused

    override fun skipRest(): Boolean {
        if (!core.skipRest(clock())) return false
        pending?.cancel()
        pending = null
        onTick() // first countdown beep right away (or the start bell with no beeps)
        return true
    }

    /** Clears the set count and waits for the configured preparation time. */
    fun resetSets(): Int {
        val shown = _state.value.setsDone
        undo = setsOffset to lastSetsDone
        val snap = core.snapshot(clock())
        if (snap != null) {
            undoCleared = shown
            setsCleared += shown
            setsOffset = snap.setsDone
            val s = settings().validated()
            // A zero preparation time starts immediately on the next scheduler tick.
            core.resetToCountdown(clock(), (s.preparationSec * 1000L).coerceAtLeast(1L), s.countdownBeeps)
            bells.stop()
            if (!core.paused) scheduleNext()
        } else lastSetsDone = 0
        // One bell strike: "reset done" — heard from the widget / notification / app alike.
        settings().validated().let { bells.ring(Bell.DING, DING_MS, it.bellVolumePct / 100f) }
        publish()
        return shown
    }

    /** Puts back the count the last [resetSets] cleared (sets finished since then included). */
    fun undoResetSets(): Boolean {
        val (offset, last) = undo ?: return false
        undo = null
        setsCleared -= undoCleared
        undoCleared = 0
        setsOffset = offset
        lastSetsDone = last
        publish()
        return true
    }

    companion object {
        const val DING_MS = 1_500L
    }

    fun toggle(): Boolean = if (core.enabled) { disable(); false } else { enable(); true }

    /**
     * The music's play/pause, when "Pause with the music" is on: a pause freezes a
     * running timer, playing again resumes a paused one. Never switches it on or off.
     */
    fun onMusicPlaying(playing: Boolean): Boolean = if (playing) resume() else pause()

    /** Settings changed: a running timer picks them up at its next start bell; an idle one shows the new countdown. */
    fun onSettingsChanged() = publish()

    private fun onTick() {
        pending = null
        if (!core.enabled) return
        val now = clock()
        when (core.tick(now) { CycleConfig.of(settings().validated()) }) {
            Bell.START -> settings().validated().let { bells.ring(Bell.START, it.startBellMs, it.bellVolumePct / 100f) }
            Bell.FINISH -> settings().validated().let { bells.ring(Bell.FINISH, it.finishBellMs, it.bellVolumePct / 100f) }
            Bell.BEEP -> settings().validated().let { bells.ring(Bell.BEEP, WorkoutSettings.BEEP_MS, it.bellVolumePct / 100f) }
            Bell.DING -> {}
            null -> {}
        }
        publish()
        scheduleNext()
    }

    /** Wakes at the next whole displayed second or bell deadline, whichever is first — never more than 1 s away. */
    private fun scheduleNext() {
        pending?.cancel()
        val now = clock()
        val snap = core.snapshot(now) ?: return
        val toSecond = ((snap.remainingMs - 1).coerceAtLeast(0) % 1000) + 1
        val toDeadline = (core.nextDeadline() - now).coerceAtLeast(1)
        val delay = minOf(toSecond, toDeadline, 1000L)
        pending = scheduler.schedule(delay) { onTick() }
    }

    private fun publish() {
        val snap = core.snapshot(clock())
        _state.value = if (snap == null) idleState() else TimerState(
            enabled = true,
            paused = core.paused,
            phase = snap.phase,
            remainingMs = snap.remainingMs,
            cycle = snap.cycle,
            idleMs = idleMs(),
            setsDone = (snap.setsDone - setsOffset).coerceAtLeast(0),
            inCountdown = snap.inCountdown && !core.paused,
        )
    }

    private fun idleMs(): Long = settings().validated().let {
        (if (it.hasWorkoutPhase) it.workoutSec else it.intervalSec) * 1000L
    }

    private fun idleState() = TimerState(enabled = false, idleMs = idleMs(), setsDone = lastSetsDone)
}
