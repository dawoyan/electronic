package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SetsAndCountdownWindowTest {

    @Test
    fun scenario1_setCountedAtEachNextStartBell() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        assertEquals(0, r.timer.state.value.setsDone)
        r.time.advanceBy(119_000)
        assertEquals(0, r.timer.state.value.setsDone)
        r.time.advanceBy(1_000)
        assertEquals(1, r.timer.state.value.setsDone)
        r.time.advanceBy(240_000)
        assertEquals(3, r.timer.state.value.setsDone)
    }

    @Test
    fun scenario2_setCountedAtFinishBell() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.enable()
        r.time.advanceBy(29_000)
        assertEquals(0, r.timer.state.value.setsDone)
        r.time.advanceBy(1_000) // finish bell
        assertEquals(1, r.timer.state.value.setsDone)
        r.time.advanceBy(150_000) // next finish bell
        assertEquals(2, r.timer.state.value.setsDone)
    }

    @Test
    fun pauseKeepsCount_offShowsLastTotal_onStartsAtZero() {
        val r = Rig(WorkoutSettings(intervalSec = 60))
        r.enable()
        r.time.advanceBy(130_000)
        r.timer.pause()
        r.time.advanceBy(500_000)
        assertEquals(2, r.timer.state.value.setsDone)
        r.timer.disable()
        assertEquals(2, r.timer.state.value.setsDone)
        assertFalse(r.timer.state.value.enabled)
        r.timer.enable()
        assertEquals(0, r.timer.state.value.setsDone)
    }

    @Test
    fun countdownWindowIsTheLastBeepSeconds() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(114_900)
        assertFalse(r.timer.state.value.inCountdown)
        r.time.advanceBy(100) // 5 s left: first beep, screen wakes
        assertTrue(r.timer.state.value.inCountdown)
        r.time.advanceBy(4_999)
        assertTrue(r.timer.state.value.inCountdown)
        r.time.advanceBy(1) // start bell
        assertFalse(r.timer.state.value.inCountdown)
    }

    @Test
    fun noCountdownWindowDuringWorkout_orWhenPaused_orWithoutBeeps() {
        val r = Rig(WorkoutSettings(intervalSec = 60, workoutSec = 10))
        r.enable()
        r.time.advanceBy(6_000) // 4 s left of the workout: not a countdown
        assertFalse(r.timer.state.value.inCountdown)
        r.time.advanceBy(60_000 - 6_000 + 10_000 - 3_000) // 3 s before next start
        assertTrue(r.timer.state.value.inCountdown)
        r.timer.pause()
        assertFalse(r.timer.state.value.inCountdown)

        val q = Rig(WorkoutSettings(intervalSec = 60, countdownBeeps = 0))
        q.enable()
        q.time.advanceBy(58_000)
        assertFalse(q.timer.state.value.inCountdown)
    }
}
