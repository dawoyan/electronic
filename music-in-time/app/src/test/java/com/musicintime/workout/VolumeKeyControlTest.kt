package com.musicintime.workout

import com.musicintime.workout.VolumeKeyControl.ACTION_DOWN
import com.musicintime.workout.VolumeKeyControl.KEYCODE_VOLUME_DOWN
import com.musicintime.workout.VolumeKeyControl.KEYCODE_VOLUME_UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeKeyControlTest {
    private val ACTION_UP = 1
    private val r = Rig(WorkoutSettings(intervalSec = 120))

    private fun key(code: Int, enabled: Boolean = true, repeat: Int = 0): Boolean {
        val down = VolumeKeyControl.onKeyEvent(code, ACTION_DOWN, repeat, enabled, r.timer)
        val up = VolumeKeyControl.onKeyEvent(code, ACTION_UP, 0, enabled, r.timer)
        assertEquals("down and up consumed alike", down, up)
        return down
    }

    @Test
    fun volumeUpEnables_repeatedUpDoesNotRestart() {
        assertTrue(key(KEYCODE_VOLUME_UP))
        assertTrue(r.timer.isEnabled)
        val started = r.bells.rung.single().at
        r.time.advanceBy(5_000)
        repeat(5) { key(KEYCODE_VOLUME_UP) } // within 10 s of the start bell: nothing
        assertEquals(1, r.bells.rung.size)
        assertEquals(started, r.bells.rung.single().at)
        assertEquals("01:55", formatRemaining(r.timer.state.value.remainingMs))
        // Later in the wait, Up = "ready": skip to the countdown — still no restart.
        r.time.advanceBy(25_000)
        repeat(3) { key(KEYCODE_VOLUME_UP) }
        assertEquals("00:05", formatRemaining(r.timer.state.value.remainingMs))
        assertEquals(1, r.bells.rung.size)
    }

    @Test
    fun volumeDownPauses_repeatedDownNoEffect_upResumes() {
        key(KEYCODE_VOLUME_UP)
        r.time.advanceBy(40_000)
        assertTrue(key(KEYCODE_VOLUME_DOWN))
        assertTrue(r.timer.isEnabled)
        assertTrue(r.timer.state.value.paused)
        assertEquals(1, r.bells.stops)
        r.time.advanceBy(300_000)
        repeat(5) { assertTrue(key(KEYCODE_VOLUME_DOWN)) }
        assertEquals("01:20", formatRemaining(r.timer.state.value.remainingMs))
        assertEquals(1, r.bells.rung.size)
        assertEquals(1, r.bells.stops)
        assertEquals(listOf(true), r.running) // paused, not switched off

        key(KEYCODE_VOLUME_UP)
        assertTrue(!r.timer.state.value.paused)
        assertEquals("resumed into the countdown", "00:05", formatRemaining(r.timer.state.value.remainingMs))
        assertEquals("resume rings no bell", 1, r.bells.rung.size)
        repeat(3) { key(KEYCODE_VOLUME_UP) } // already in the countdown: nothing more
        assertEquals("00:05", formatRemaining(r.timer.state.value.remainingMs))
        assertEquals(1, r.bells.rung.size)
    }

    @Test
    fun volumeDownWhenOff_noEffect() {
        repeat(3) { assertTrue(key(KEYCODE_VOLUME_DOWN)) }
        assertFalse(r.timer.isEnabled)
        assertTrue(r.running.isEmpty())
    }

    @Test
    fun settingOff_keysPassThroughToNormalVolume() {
        assertFalse(key(KEYCODE_VOLUME_UP, enabled = false))
        assertFalse(key(KEYCODE_VOLUME_DOWN, enabled = false))
        assertFalse(r.timer.isEnabled)
    }

    @Test
    fun otherKeysIgnored() {
        assertFalse(VolumeKeyControl.onKeyEvent(66, ACTION_DOWN, 0, true, r.timer))
        assertFalse(r.timer.isEnabled)
    }

    @Test
    fun holdingAKeyActsOnce() {
        VolumeKeyControl.onKeyEvent(KEYCODE_VOLUME_UP, ACTION_DOWN, 0, true, r.timer)
        r.time.advanceBy(500)
        r.timer.pause()
        // Auto-repeat while still held must not resume it.
        assertTrue(VolumeKeyControl.onKeyEvent(KEYCODE_VOLUME_UP, ACTION_DOWN, 3, true, r.timer))
        assertTrue(r.timer.isPaused)
    }

    @Test
    fun mediaSessionPresses_sameRules() {
        // What the lock-screen / background path (VolumeKeyPlayer) calls per key press.
        assertTrue(VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer))   // on
        assertFalse(VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer))  // already running
        assertTrue(VolumeKeyControl.press(VolumeKeyControl.Key.DOWN, r.timer)) // pause
        assertFalse(VolumeKeyControl.press(VolumeKeyControl.Key.DOWN, r.timer))
        assertTrue(VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer))   // resume
        assertFalse(VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer))
    }
}
