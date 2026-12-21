package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipRestTest {
    private fun up(r: Rig) = VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer)

    @Test
    fun volumeUpDuringRest_beepsNow_startBellAfterCountdown_gridMoves() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.enable()
        r.time.advanceBy(50_000) // 20 s into the 120 s rest
        assertEquals(Phase.REST, r.timer.state.value.phase)
        val pressedAt = r.time.now
        assertTrue(up(r))
        assertEquals("first prepare beep at once", pressedAt, r.bells.beeps.single().at)
        assertTrue(r.timer.state.value.inCountdown)
        assertEquals("00:05", formatRemaining(r.timer.state.value.remainingMs))
        r.time.advanceBy(5_000)
        assertEquals(Bell.START to pressedAt + 5_000, r.bells.rung.last().let { it.bell to it.at })
        assertEquals(5, r.bells.beeps.size)
        assertEquals(Phase.WORKOUT, r.timer.state.value.phase)
        // Next cycle runs from the new start bell: finish 30 s later.
        r.time.advanceBy(30_000)
        assertEquals(Bell.FINISH to pressedAt + 35_000, r.bells.rung.last().let { it.bell to it.at })
    }

    @Test
    fun gymSets_volumeUpDuringNextSetWait_alsoSkips() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(40_000)
        assertTrue(up(r))
        r.time.advanceBy(5_000)
        assertEquals(listOf(Bell.START to 0.0, Bell.START to 45.0), r.bellLog())
        assertEquals(1, r.timer.state.value.setsDone)
    }

    @Test
    fun repeatedUpDuringCountdown_noEffect_upDuringWorkout_noEffect() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.enable()
        assertFalse("workout: nothing to skip", up(r))
        r.time.advanceBy(60_000)
        assertTrue(up(r))
        r.time.advanceBy(2_000)
        val remaining = r.timer.state.value.remainingMs
        repeat(3) { assertFalse(up(r)) }
        assertEquals(remaining, r.timer.state.value.remainingMs)
        assertEquals(3, r.bells.beeps.size)
    }

    @Test
    fun pausedDuringRest_upResumesIntoTheCountdown() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.enable()
        r.time.advanceBy(60_000)
        r.timer.pause()
        assertTrue(up(r))
        assertFalse(r.timer.isPaused)
        assertEquals("00:05", formatRemaining(r.timer.state.value.remainingMs))
        assertFalse(up(r))
    }

    @Test
    fun noSkipWithin10sOfTheBellThatStartedTheRest() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.enable()
        r.time.advanceBy(30_000 + 9_000) // 9 s after the finish bell
        assertFalse(up(r))
        r.time.advanceBy(1_000)
        assertTrue(up(r))
    }

    @Test
    fun noBeepsConfigured_upRingsTheStartBellRightAway() {
        val r = Rig(WorkoutSettings(intervalSec = 120, countdownBeeps = 0))
        r.enable()
        r.time.advanceBy(30_000)
        assertTrue(up(r))
        assertEquals(Bell.START to 30.0, r.bellLog().last())
    }

    @Test
    fun musicComesUpForTheCountdown() {
        val s = WorkoutSettings(intervalSec = 120, workoutSec = 30, restMusicPct = 40)
        val r = Rig(s)
        r.enable()
        r.time.advanceBy(40_000)
        assertEquals(0.4f, musicVolumeFor(r.timer.state.value, s))
        up(r)
        assertEquals(1f, musicVolumeFor(r.timer.state.value, s))
        // Same in a normal countdown, without the key.
        val q = Rig(s)
        q.enable()
        q.time.advanceBy(30_000 + 115_000)
        assertEquals(1f, musicVolumeFor(q.timer.state.value, s))
    }

    @Test
    fun resetDings_runningOrOff() {
        val r = Rig(WorkoutSettings(intervalSec = 60))
        r.enable()
        r.time.advanceBy(130_000)
        r.timer.resetSets()
        assertEquals(r.time.now, r.bells.dings.single().at)
        assertEquals(0, r.timer.state.value.setsDone)
        r.timer.disable()
        r.timer.resetSets()
        assertEquals(2, r.bells.dings.size)
    }

    @Test
    fun dingSoundIsOneStrike() {
        val d = BellSounds.pcm(Bell.DING, 1_500)
        assertEquals(BellSounds.SAMPLE_RATE * 3 / 2, d.size)
        assertTrue(d.any { it != 0.toShort() })
    }
}
