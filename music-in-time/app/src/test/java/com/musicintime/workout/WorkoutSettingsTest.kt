package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class WorkoutSettingsTest {
    @Test
    fun defaults() {
        val s = WorkoutSettings()
        assertEquals(120, s.intervalSec)
        assertEquals(0, s.workoutSec)
        assertEquals(5, s.startBellSec)
        assertEquals(5, s.finishBellSec)
        assertFalse(s.volumeButtons)
        assertFalse(s.hasWorkoutPhase)
    }

    @Test
    fun parseRejectsBadInput() {
        val r = WorkoutSettings.INTERVAL_RANGE
        assertEquals(120, WorkoutSettings.parse(" 120 ", r))
        assertNull(WorkoutSettings.parse("", r))
        assertNull(WorkoutSettings.parse("abc", r))
        assertNull(WorkoutSettings.parse("-5", r))
        assertNull(WorkoutSettings.parse("4", r))
        assertNull(WorkoutSettings.parse("3601", r))
        assertNull(WorkoutSettings.parse(null, r))
        assertEquals(0, WorkoutSettings.parse("0", WorkoutSettings.WORKOUT_RANGE))
        assertNull(WorkoutSettings.parse("0", WorkoutSettings.BELL_RANGE))
    }

    @Test
    fun validatedClampsStoredGarbage() {
        val s = WorkoutSettings(intervalSec = 0, workoutSec = -3, startBellSec = 999, finishBellSec = 0, bellVolumePct = 150).validated()
        assertEquals(WorkoutSettings(intervalSec = 5, workoutSec = 0, startBellSec = 30, finishBellSec = 1, bellVolumePct = 100), s)
    }

    @Test
    fun formatMmSs() {
        assertEquals("02:00", formatRemaining(120_000))
        assertEquals("02:00", formatRemaining(119_001))
        assertEquals("01:59", formatRemaining(119_000))
        assertEquals("00:01", formatRemaining(1))
        assertEquals("00:00", formatRemaining(0))
        assertEquals("60:00", formatRemaining(3_600_000))
    }
}
