package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PauseTest {

    @Test
    fun pauseFreezesCountdown_resumeContinues_gridShiftsExactly() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.enable()
        r.time.advanceBy(20_000)
        assertTrue(r.timer.pause())
        assertEquals(0, r.time.activeJobs)
        r.time.advanceBy(90_000) // paused for 90 s: no bells, countdown frozen
        assertEquals(Phase.WORKOUT, r.timer.state.value.phase)
        assertEquals("00:10", formatRemaining(r.timer.state.value.remainingMs))
        assertEquals(1, r.bells.rung.size)
        assertTrue(r.timer.resume())
        r.time.advanceTo(r.t0 + 90_000 + 300_000 + 30_000)
        // Every bell shifted by exactly the 90 s pause.
        assertEquals(
            listOf(Bell.START to 0.0, Bell.FINISH to 120.0, Bell.START to 240.0, Bell.FINISH to 270.0, Bell.START to 390.0, Bell.FINISH to 420.0),
            r.bellLog(),
        )
    }

    @Test
    fun pauseCutsTheRingingBellAndCountdown() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(116_500) // two countdown beeps so far
        r.timer.pause()
        assertEquals(1, r.bells.stops)
        r.time.advanceBy(60_000)
        assertEquals(2, r.bells.beeps.size)
        r.timer.resume()
        r.time.advanceBy(3_500)
        assertEquals(listOf(117.0 + 60, 118.0 + 60, 119.0 + 60), r.bells.beeps.drop(2).map { (it.at - r.t0) / 1000.0 })
        assertEquals(Bell.START to 180.0, r.bellLog().last())
    }

    @Test
    fun repeatedPauseResume_noDuplicateCallbacks_noDrift() {
        // Paused during the workout part: resume carries on from the same second.
        val r = Rig(WorkoutSettings(intervalSec = 60, workoutSec = 60))
        r.enable()
        var pausedTotal = 0L
        repeat(40) {
            r.time.advanceBy(700)
            r.timer.pause(); r.timer.pause()
            assertEquals(0, r.time.activeJobs)
            r.time.advanceBy(300); pausedTotal += 300
            r.timer.resume(); r.timer.resume()
            assertEquals(1, r.time.activeJobs)
        }
        // 28 s of workout so far; finish bell after 32 more seconds of running.
        r.time.advanceBy(32_000)
        assertEquals(Bell.FINISH to r.t0 + 60_000 + pausedTotal, r.bells.rung.last().let { it.bell to it.at })
    }

    @Test
    fun musicPauseAndPlay_pauseAndResumeTheTimer() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(30_000)
        assertTrue(r.timer.onMusicPlaying(false))
        assertTrue(r.timer.state.value.paused)
        r.time.advanceBy(45_000)
        assertTrue(r.timer.onMusicPlaying(true))
        // Paused in the wait → playing again goes to the countdown, not the 90 s left.
        assertEquals("00:05", formatRemaining(r.timer.state.value.remainingMs))
    }

    @Test
    fun musicNeverSwitchesTheTimerOnOrOff() {
        val r = Rig(WorkoutSettings())
        assertFalse(r.timer.onMusicPlaying(true))
        assertFalse(r.timer.onMusicPlaying(false))
        assertFalse(r.timer.isEnabled)
        r.enable()
        r.timer.onMusicPlaying(true) // already running: nothing
        assertFalse(r.timer.isPaused)
        assertEquals(listOf(true), r.running)
    }

    @Test
    fun disableWhilePaused_thenEnable_startsFresh() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(50_000)
        r.timer.pause()
        assertTrue(r.timer.disable())
        assertFalse(r.timer.state.value.paused)
        r.time.advanceBy(5_000)
        assertTrue(r.timer.enable())
        assertFalse(r.timer.isPaused)
        assertEquals("02:00", formatRemaining(r.timer.state.value.remainingMs))
        assertFalse(r.timer.resume())
    }
}
