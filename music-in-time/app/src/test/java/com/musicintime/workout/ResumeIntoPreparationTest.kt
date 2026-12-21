package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Pausing during the rest and starting again goes to the preparation countdown, not the rest left. */
class ResumeIntoPreparationTest {

    @Test
    fun pausedInRest_resumeStartsFromPreparationTime() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.settings = r.settings.copy(preparationSec = 20)
        r.enable() // preparation countdown first (other session's feature)
        r.time.advanceBy(20_000 + 30_000 + 10_000) // prep → start bell, 30 s workout, 10 s into the rest
        assertEquals(Phase.REST, r.timer.state.value.phase)
        val sets = r.timer.state.value.setsDone
        r.timer.pause()
        r.time.advanceBy(300_000)
        r.timer.resume()
        assertEquals("00:20", formatRemaining(r.timer.state.value.remainingMs))
        assertEquals("sets kept", sets, r.timer.state.value.setsDone)
        val resumedAt = r.time.now
        r.time.advanceBy(20_000)
        assertEquals(Bell.START to resumedAt + 20_000, r.bells.rung.last().let { it.bell to it.at })
        // Countdown beeps in its last 5 s.
        assertEquals((15..19).map { resumedAt + it * 1000L }, r.bells.beeps.takeLast(5).map { it.at })
    }

    @Test
    fun pausedInRestWithLessThanPreparationLeft_resumeKeepsTheShorterTime() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.settings = r.settings.copy(preparationSec = 20)
        r.enable()
        r.time.advanceBy(20_000 + 110_000) // 10 s before the next start bell
        r.timer.pause()
        r.timer.resume()
        assertEquals("00:10", formatRemaining(r.timer.state.value.remainingMs))
    }

    @Test
    fun pausedInWorkout_resumeCarriesOn() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 60))
        r.settings = r.settings.copy(preparationSec = 20)
        r.enable()
        r.time.advanceBy(20_000 + 25_000)
        assertEquals(Phase.WORKOUT, r.timer.state.value.phase)
        r.timer.pause()
        r.time.advanceBy(90_000)
        r.timer.resume()
        assertEquals(Phase.WORKOUT, r.timer.state.value.phase)
        assertEquals("00:35", formatRemaining(r.timer.state.value.remainingMs))
    }

    @Test
    fun gymSets_pausedInTheWait_resumeGoesToPreparation_byVolumeKeysToo() {
        val r = Rig(WorkoutSettings(intervalSec = 180))
        r.settings = r.settings.copy(preparationSec = 15)
        r.enable()
        r.time.advanceBy(15_000 + 40_000)
        VolumeKeyControl.press(VolumeKeyControl.Key.DOWN, r.timer)
        r.time.advanceBy(60_000)
        VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer)
        assertFalse(r.timer.isPaused)
        assertEquals("00:15", formatRemaining(r.timer.state.value.remainingMs))
    }
}
