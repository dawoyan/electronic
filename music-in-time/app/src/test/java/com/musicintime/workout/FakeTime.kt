package com.musicintime.workout

/** Fake monotonic clock + scheduler. [jitterMs] delivers every callback late, like a busy/sleepy device. */
class FakeTime(var jitterMs: Long = 0) : TimerScheduler {
    var now = 1_000_000L
    private data class Job(val at: Long, val block: () -> Unit, var cancelled: Boolean = false)
    private val jobs = mutableListOf<Job>()

    val activeJobs: Int get() = jobs.count { !it.cancelled }

    override fun schedule(delayMs: Long, block: () -> Unit): Cancellable {
        require(delayMs > 0) { "non-positive delay $delayMs" }
        val j = Job(now + delayMs + jitterMs, block)
        jobs += j
        return Cancellable { j.cancelled = true }
    }

    /** Runs every due callback in time order up to [t]. */
    fun advanceTo(t: Long) {
        while (true) {
            val next = jobs.filter { !it.cancelled && it.at <= t }.minByOrNull { it.at } ?: break
            jobs.remove(next)
            now = maxOf(now, next.at)
            next.block()
        }
        jobs.removeAll { it.cancelled }
        now = t
    }

    fun advanceBy(ms: Long) = advanceTo(now + ms)

    /** The device slept / process was frozen: time passes, nothing runs, then pending callbacks fire late. */
    fun freezeFor(ms: Long) { now += ms }
}

class RecordingBells(private val time: FakeTime) : BellSink {
    data class Rung(val bell: Bell, val at: Long, val durationMs: Long, val volume: Float)
    /** Start/finish bells. */
    val rung = mutableListOf<Rung>()
    /** Countdown beeps, kept apart so the bell tests read simply. */
    val beeps = mutableListOf<Rung>()
    /** Reset confirmations. */
    val dings = mutableListOf<Rung>()
    var stops = 0
    override fun ring(bell: Bell, durationMs: Long, volume: Float) {
        val r = Rung(bell, time.now, durationMs, volume)
        when (bell) {
            Bell.BEEP -> beeps += r
            Bell.DING -> dings += r
            else -> rung += r
        }
    }
    override fun stop() { stops++ }
}

class Rig(settings: WorkoutSettings, jitterMs: Long = 0) {
    val time = FakeTime(jitterMs)
    val bells = RecordingBells(time)
    var settings = settings.copy(preparationSec = 0)
    val running = mutableListOf<Boolean>()
    val timer = WorkoutTimerController(
        clock = { time.now },
        scheduler = time,
        bells = bells,
        settings = { this.settings },
        onRunningChanged = { running += it },
    )
    val t0 get() = start
    var start = 0L

    fun enable(): Boolean { start = time.now; return timer.enable() }

    /** Bell times relative to the first enable, in seconds (exact ms / 1000.0). */
    fun bellLog() = bells.rung.map { it.bell to (it.at - start) / 1000.0 }
}
