package com.musicintime.workout

/** The music, as the volume keys see it (PlaybackService's player). Return false when nothing changed. */
interface MusicKeys {
    fun pauseForKeys(): Boolean
    fun resumeForKeys(): Boolean
}

/**
 * Hardware volume keys → workout timer and music. Up switches the timer on, or
 * resumes it if paused, or — while resting — skips to the countdown (never restarts
 * a running timer), and plays the music. Down
 * pauses both (nothing more once paused; the ON/OFF button / notification turn the
 * timer off). With the setting off, nothing is consumed and the keys keep changing
 * the volume.
 */
object VolumeKeyControl {
    // Same values as android.view.KeyEvent, kept local so this stays plain-JVM testable.
    const val KEYCODE_VOLUME_UP = 24
    const val KEYCODE_VOLUME_DOWN = 25
    const val ACTION_DOWN = 0

    enum class Key { UP, DOWN }

    /** One logical press. Returns true if the timer or the music changed. */
    fun press(key: Key, timer: TimerSwitch, music: MusicKeys? = null): Boolean = when (key) {
        Key.UP -> {
            // Off → on; paused → resume; resting → skip to the countdown; else nothing.
            val t = timer.enable() || timer.resume() || timer.skipRest()
            val m = music?.resumeForKeys() ?: false
            t || m
        }
        Key.DOWN -> {
            val m = music?.pauseForKeys() ?: false
            val t = timer.pause()
            t || m
        }
    }

    /**
     * A raw key event from an activity. Returns true if consumed (the volume must not
     * change). Auto-repeat from holding the key is consumed but ignored.
     */
    fun onKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        controlEnabled: Boolean,
        timer: TimerSwitch,
        music: MusicKeys? = null,
    ): Boolean {
        if (!controlEnabled) return false
        val key = when (keyCode) {
            KEYCODE_VOLUME_UP -> Key.UP
            KEYCODE_VOLUME_DOWN -> Key.DOWN
            else -> return false
        }
        if (action == ACTION_DOWN && repeatCount == 0) press(key, timer, music)
        return true
    }
}
