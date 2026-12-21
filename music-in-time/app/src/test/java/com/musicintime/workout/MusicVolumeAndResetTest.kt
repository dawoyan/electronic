package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicVolumeAndResetTest {

    @Test
    fun preparationCountdownAppliesAtStartAndDuringWorkout() {
        val r = Rig(WorkoutSettings(intervalSec = 60, workoutSec = 30))
        r.settings = r.settings.copy(preparationSec = 10, countdownBeeps = 3)
        r.enable()
        assertEquals(10_000L, r.timer.state.value.remainingMs)
        assertTrue(r.bells.rung.isEmpty())
        r.time.advanceBy(9_999)
        assertEquals(3, r.bells.beeps.size)
        assertTrue(r.bells.rung.isEmpty())
        r.time.advanceBy(1)
        assertEquals(Bell.START, r.bells.rung.last().bell)
        assertEquals(Phase.WORKOUT, r.timer.state.value.phase)
        assertEquals(0, r.timer.state.value.setsDone)
        r.time.advanceBy(5_000)
        r.timer.resetSets()
        assertEquals(10_000L, r.timer.state.value.remainingMs)
        r.time.advanceBy(10_000)
        assertEquals(Bell.START, r.bells.rung.last().bell)
        assertEquals(Phase.WORKOUT, r.timer.state.value.phase)
        assertEquals(0, r.timer.state.value.setsDone)
    }

    @Test
    fun musicLouderInWorkout_quieterInRest_normalWhenOffOrPaused() {
        val s = WorkoutSettings(intervalSec = 120, workoutSec = 30, workoutMusicPct = 100, restMusicPct = 40)
        val r = Rig(s)
        assertEquals(1f, musicVolumeFor(r.timer.state.value, s))
        r.enable()
        assertEquals(1f, musicVolumeFor(r.timer.state.value, s))
        r.time.advanceBy(30_000) // finish bell → rest
        assertEquals(0.4f, musicVolumeFor(r.timer.state.value, s))
        r.timer.pause()
        assertEquals(1f, musicVolumeFor(r.timer.state.value, s))
        r.timer.resume() // paused in the rest → straight to the countdown, music comes up
        assertEquals(1f, musicVolumeFor(r.timer.state.value, s))
        r.time.advanceBy(5_000) // start bell → workout
        assertEquals(1f, musicVolumeFor(r.timer.state.value, s))
        r.timer.disable()
        assertEquals(1f, musicVolumeFor(r.timer.state.value, s))
    }

    @Test
    fun gymSetsWithoutWorkoutPart_useWorkoutLevel() {
        val s = WorkoutSettings(intervalSec = 120, workoutMusicPct = 80, restMusicPct = 30)
        val r = Rig(s)
        r.enable()
        r.time.advanceBy(60_000)
        assertEquals(Phase.NEXT_SET, r.timer.state.value.phase)
        assertEquals(0.8f, musicVolumeFor(r.timer.state.value, s))
    }

    @Test
    fun resetSetsWhileRunning_countsFromZero_startsAfter20Seconds_undo() {
        val r = Rig(WorkoutSettings(intervalSec = 60))
        r.enable()
        r.time.advanceBy(130_000)
        assertEquals(2, r.timer.state.value.setsDone)
        r.settings = r.settings.copy(preparationSec = 20)
        assertEquals(2, r.timer.resetSets())
        assertEquals(0, r.timer.state.value.setsDone)
        assertEquals(20_000L, r.timer.state.value.remainingMs)
        assertEquals(3, r.bells.rung.size)
        r.time.advanceBy(19_999)
        assertEquals(0, r.timer.state.value.setsDone)
        r.time.advanceBy(1)
        assertEquals(1, r.timer.state.value.setsDone)
        assertTrue(r.timer.undoResetSets())
        assertEquals(3, r.timer.state.value.setsDone)
        assertFalse(r.timer.undoResetSets())
    }

    @Test
    fun resetWhileOff_clearsLastTotal_offAfterResetKeepsNewCount() {
        val r = Rig(WorkoutSettings(intervalSec = 60))
        r.enable()
        r.time.advanceBy(130_000)
        r.settings = r.settings.copy(preparationSec = 20)
        r.timer.resetSets()
        r.time.advanceBy(20_000)
        r.timer.disable()
        assertEquals(1, r.timer.state.value.setsDone)
        r.timer.resetSets()
        assertEquals(0, r.timer.state.value.setsDone)
        r.timer.undoResetSets()
        assertEquals(1, r.timer.state.value.setsDone)
    }
}
