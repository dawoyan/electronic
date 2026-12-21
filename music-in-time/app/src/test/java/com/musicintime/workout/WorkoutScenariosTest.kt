package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutScenariosTest {

    @Test
    fun scenario1_regularSets_startBellEvery120s_forever() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 0))
        assertTrue(r.enable())
        // Start bell rings immediately for 5 s.
        assertEquals(RecordingBells.Rung(Bell.START, r.t0, 5_000, 0.8f), r.bells.rung.single())
        assertEquals(Phase.NEXT_SET, r.timer.state.value.phase)
        assertEquals("02:00", formatRemaining(r.timer.state.value.remainingMs))

        r.time.advanceBy(60_000)
        assertEquals("01:00", formatRemaining(r.timer.state.value.remainingMs))
        assertEquals(Phase.NEXT_SET, r.timer.state.value.phase)

        r.time.advanceTo(r.t0 + 10 * 120_000L)
        val log = r.bellLog()
        assertEquals((0..10).map { Bell.START to it * 120.0 }, log)
        assertTrue("no finish bell when workout = 0", log.none { it.first == Bell.FINISH })
    }

    @Test
    fun scenario2_intervalTraining_finishAfter30_startAfter120Rest() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.enable()
        assertEquals(Phase.WORKOUT, r.timer.state.value.phase)
        assertEquals("00:30", formatRemaining(r.timer.state.value.remainingMs))

        r.time.advanceBy(29_000)
        assertEquals(Phase.WORKOUT, r.timer.state.value.phase)
        assertEquals("00:01", formatRemaining(r.timer.state.value.remainingMs))
        r.time.advanceBy(1_000)
        assertEquals(Phase.REST, r.timer.state.value.phase)
        assertEquals("02:00", formatRemaining(r.timer.state.value.remainingMs))

        r.time.advanceTo(r.t0 + 3 * 150_000L + 30_000)
        assertEquals(
            listOf(
                Bell.START to 0.0, Bell.FINISH to 30.0,
                Bell.START to 150.0, Bell.FINISH to 180.0,
                Bell.START to 300.0, Bell.FINISH to 330.0,
                Bell.START to 450.0, Bell.FINISH to 480.0,
            ),
            r.bellLog(),
        )
    }

    @Test
    fun startAndFinishBellsAreDistinctSounds() {
        val start = BellSounds.pcm(Bell.START, 5_000)
        val finish = BellSounds.pcm(Bell.FINISH, 5_000)
        assertEquals(5 * BellSounds.SAMPLE_RATE, start.size)
        assertEquals(5 * BellSounds.SAMPLE_RATE, finish.size)
        // Start is a high bright bell, finish a lower chime: very different zero-crossing rates.
        fun crossings(a: ShortArray) = (1 until a.size).count { (a[it - 1] < 0) != (a[it] < 0) }
        assertTrue(crossings(start) > 2 * crossings(finish))
        assertTrue(start.any { it != 0.toShort() } && finish.any { it != 0.toShort() })
        assertTrue("faded tail, no click", kotlin.math.abs(start.last().toInt()) < 200)
    }

    @Test
    fun bellDurationsAreClampedSoBellsNeverOverlap() {
        val r = Rig(WorkoutSettings(intervalSec = 10, workoutSec = 3, startBellSec = 5, finishBellSec = 30))
        r.enable()
        r.time.advanceBy(13_000)
        assertEquals(3_000L, r.bells.rung[0].durationMs) // start bell cut to the 3 s workout
        assertEquals(10_000L, r.bells.rung[1].durationMs) // finish bell cut to the 10 s rest
    }

    @Test
    fun settingsChangeAppliesFromNextStartBell() {
        val r = Rig(WorkoutSettings(intervalSec = 60))
        r.enable()
        r.time.advanceBy(10_000)
        r.settings = r.settings.copy(intervalSec = 20, workoutSec = 10)
        r.timer.onSettingsChanged()
        r.time.advanceTo(r.t0 + 60_000 + 30_000 + 30_000)
        assertEquals(
            listOf(Bell.START to 0.0, Bell.START to 60.0, Bell.FINISH to 70.0, Bell.START to 90.0, Bell.FINISH to 100.0, Bell.START to 120.0),
            r.bellLog(),
        )
        assertFalse(r.bellLog().isEmpty())
    }
}
