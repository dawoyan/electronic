package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutTogglingTest {

    @Test
    fun enableTwice_doesNotRestart() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        assertTrue(r.enable())
        r.time.advanceBy(50_000)
        assertFalse(r.timer.enable())
        assertEquals(1, r.bells.rung.size)
        assertEquals("01:10", formatRemaining(r.timer.state.value.remainingMs))
        assertEquals(listOf(true), r.running)
    }

    @Test
    fun disable_cancelsBellsAndResetsCountdown() {
        val r = Rig(WorkoutSettings(intervalSec = 120, workoutSec = 30))
        r.enable()
        r.time.advanceBy(10_000)
        assertTrue(r.timer.disable())
        assertEquals(0, r.time.activeJobs)
        assertEquals(1, r.bells.stops) // a ringing bell is cut
        val st = r.timer.state.value
        assertFalse(st.enabled)
        assertNull(st.phase)
        assertEquals("00:30", formatRemaining(st.idleMs))
        r.time.advanceBy(1_000_000)
        assertEquals(1, r.bells.rung.size)
    }

    @Test
    fun disableTwice_noExtraEffect() {
        val r = Rig(WorkoutSettings())
        assertFalse(r.timer.disable())
        r.enable()
        assertTrue(r.timer.disable())
        assertFalse(r.timer.disable())
        assertEquals(1, r.bells.stops)
        assertEquals(listOf(true, false), r.running)
    }

    @Test
    fun reEnable_startsNewCycleImmediately() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        r.enable()
        r.time.advanceBy(45_000)
        r.timer.disable()
        r.time.advanceBy(7_000)
        val again = r.time.now
        assertTrue(r.timer.enable())
        assertEquals(again, r.bells.rung.last().at)
        assertEquals("02:00", formatRemaining(r.timer.state.value.remainingMs))
        r.time.advanceTo(again + 120_000)
        assertEquals(again + 120_000, r.bells.rung.last().at)
    }

    @Test
    fun rapidToggling_neverLeavesDuplicateTimers() {
        val r = Rig(WorkoutSettings(intervalSec = 20))
        repeat(50) {
            r.timer.toggle()
            r.time.advanceBy(300)
            assertTrue(r.time.activeJobs <= 1)
        }
        // 50 toggles → off again; then on: exactly one stream of bells.
        assertFalse(r.timer.isEnabled)
        val from = r.bells.rung.size
        r.timer.enable()
        r.time.advanceBy(100_000)
        assertEquals(1 + 5, r.bells.rung.size - from) // the start bell + one every 20 s
    }

    @Test
    fun startsOffAfterRestart() {
        // A new controller (= new process) is off whatever the settings say.
        val r = Rig(WorkoutSettings(volumeButtons = true))
        assertFalse(r.timer.state.value.enabled)
        assertEquals(0, r.time.activeJobs)
        assertTrue(r.bells.rung.isEmpty())
    }
}
