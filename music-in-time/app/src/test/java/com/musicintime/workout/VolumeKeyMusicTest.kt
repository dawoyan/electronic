package com.musicintime.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeKeyMusicTest {
    /** Fake music; with "pause with music" it drives the timer like PlaybackService does. */
    private class FakeMusic(val timer: WorkoutTimerController?, var loaded: Boolean = true) : MusicKeys {
        var playing = true
        val log = mutableListOf<String>()
        override fun pauseForKeys(): Boolean {
            if (!loaded || !playing) return false
            playing = false; log += "pause"; timer?.onMusicPlaying(false); return true
        }
        override fun resumeForKeys(): Boolean {
            if (!loaded || playing) return false
            playing = true; log += "play"; timer?.onMusicPlaying(true); return true
        }
    }

    @Test
    fun downPausesMusicAndTimer_upResumesBoth() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        val m = FakeMusic(r.timer)
        r.enable()
        r.time.advanceBy(30_000)
        assertTrue(VolumeKeyControl.press(VolumeKeyControl.Key.DOWN, r.timer, m))
        assertFalse(m.playing)
        assertTrue(r.timer.isPaused)
        r.time.advanceBy(60_000)
        assertTrue(VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer, m))
        assertTrue(m.playing)
        assertFalse(r.timer.isPaused)
        assertEquals("00:05", formatRemaining(r.timer.state.value.remainingMs))
        assertEquals(listOf("pause", "play"), m.log)
    }

    @Test
    fun repeatedPresses_noExtraEffect() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        val m = FakeMusic(null)
        r.enable()
        VolumeKeyControl.press(VolumeKeyControl.Key.DOWN, r.timer, m)
        assertFalse(VolumeKeyControl.press(VolumeKeyControl.Key.DOWN, r.timer, m))
        VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer, m)
        assertFalse(VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer, m))
        assertEquals(listOf("pause", "play"), m.log)
        assertEquals(1, r.bells.rung.size)
    }

    @Test
    fun upWithTimerOff_startsTimerAndPlaysPausedMusic() {
        val r = Rig(WorkoutSettings(intervalSec = 120))
        val m = FakeMusic(r.timer).apply { playing = false }
        assertTrue(VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer, m))
        assertTrue(r.timer.isEnabled)
        assertFalse(r.timer.isPaused)
        assertTrue(m.playing)
    }

    @Test
    fun noMusicLoaded_keysStillControlTheTimer() {
        val r = Rig(WorkoutSettings())
        val m = FakeMusic(null, loaded = false)
        assertTrue(VolumeKeyControl.press(VolumeKeyControl.Key.UP, r.timer, m))
        assertTrue(VolumeKeyControl.press(VolumeKeyControl.Key.DOWN, r.timer, m))
        assertTrue(r.timer.isPaused)
        assertTrue(m.log.isEmpty())
    }

    @Test
    fun inAppKeyEvents_passMusicThrough() {
        val r = Rig(WorkoutSettings())
        val m = FakeMusic(null)
        assertTrue(VolumeKeyControl.onKeyEvent(VolumeKeyControl.KEYCODE_VOLUME_DOWN, VolumeKeyControl.ACTION_DOWN, 0, true, r.timer, m))
        assertFalse(m.playing)
        assertFalse(VolumeKeyControl.onKeyEvent(VolumeKeyControl.KEYCODE_VOLUME_UP, VolumeKeyControl.ACTION_DOWN, 0, false, r.timer, m))
        assertFalse("setting off: music untouched", m.playing)
    }
}
