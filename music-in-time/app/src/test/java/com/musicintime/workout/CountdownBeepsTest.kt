package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CountdownBeepsTest {
    private fun Rig.beepTimes() = bells.beeps.map { (it.at - start) / 1000.0 }

    @Test
    fun scenario1_fiveBeepsBeforeEveryStartBell() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceTo(r.t0 + 240_000)
        assertEquals(listOf(115.0, 116.0, 117.0, 118.0, 119.0, 235.0, 236.0, 237.0, 238.0, 239.0), r.beepTimes())
        assertTrue(r.bells.beeps.all { it.durationMs == WorkoutSettings.BEEP_MS })
        assertEquals(listOf(Bell.START to 0.0, Bell.START to 120.0, Bell.START to 240.0), r.bellLog())
    }

    @Test
    fun scenario2_beepsAtEndOfRestNotBeforeFirstBell() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.enable()
        r.time.advanceTo(r.t0 + 150_000)
        // None before the first start bell (it rings the moment the timer is switched on).
        assertEquals(listOf(145.0, 146.0, 147.0, 148.0, 149.0), r.beepTimes())
        assertEquals(Phase.WORKOUT, r.timer.state.value.phase)
    }

    @Test
    fun zeroBeepsSetting_noBeeps() {
        val r = Rig(WorkoutSettings(intervalSec = 60, countdownBeeps = 0))
        r.enable()
        r.time.advanceBy(300_000)
        assertTrue(r.bells.beeps.isEmpty())
        assertEquals(6, r.bells.rung.size)
    }

    @Test
    fun beepsNeverOverlapThePreviousBell() {
        // Rest 8 s with a 5 s finish bell: only 3 s left → 3 beeps, after the bell ends.
        val s = WorkoutSettings(intervalSec = 8, workoutSec = 10, finishBellSec = 5)
        assertEquals(3, s.effectiveBeeps)
        val r = Rig(s)
        r.enable()
        r.time.advanceTo(r.t0 + 18_000)
        assertEquals(listOf(15.0, 16.0, 17.0), r.beepTimes())
        // Short interval with no workout: the start bell takes the whole interval → no room.
        assertEquals(0, WorkoutSettings(intervalSec = 5, startBellSec = 5).effectiveBeeps)
    }

    @Test
    fun lateBeepsAreDropped_startBellStillRings() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(114_000)
        r.time.freezeFor(5_950) // asleep through the countdown, wake 0.05 s before the bell
        r.time.advanceBy(1)
        assertTrue("stale beeps not played", r.bells.beeps.isEmpty())
        r.time.advanceTo(r.t0 + 120_000)
        assertEquals(Bell.START to 120.0, r.bellLog().last())
    }

    @Test
    fun disableStopsCountdown() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(116_500)
        r.timer.disable()
        r.time.advanceBy(10_000)
        assertEquals(2, r.bells.beeps.size)
        assertEquals(1, r.bells.rung.size)
    }

    @Test
    fun beepSoundIsShortAndDistinct() {
        val beep = BellSounds.pcm(Bell.BEEP, WorkoutSettings.BEEP_MS)
        assertEquals((WorkoutSettings.BEEP_MS * BellSounds.SAMPLE_RATE / 1000).toInt(), beep.size)
        val ring = BellSounds.pcm(Bell.START, 3_000)
        // The boxing bell keeps ringing: loud well after the first strike.
        val late = ring.copyOfRange(BellSounds.SAMPLE_RATE, 2 * BellSounds.SAMPLE_RATE).maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue(late > Short.MAX_VALUE / 10)
    }
}
