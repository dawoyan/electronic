package com.musicintime.service

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.musicintime.workout.MusicKeys
import com.musicintime.workout.VolumeKeyControl
import com.musicintime.workout.WorkoutTimer
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The player PlaybackService hands to its MediaSession. Normally a plain pass-through.
 *
 * With "Volume Button Control" on it reports *remote* playback with an absolute volume
 * (mirroring the music volume). Android then routes the hardware volume keys of the
 * active media session to the app — including from the lock screen and from other
 * apps — instead of changing the volume itself:
 * - key Up → timer on/resume + music plays; key Down → timer + music pause;
 * - dragging the system volume slider still sets the real music volume.
 * Audio still plays locally. Off → local again, keys behave normally.
 *
 * **Key hold.** Android only sends volume keys to a session that is *active*
 * (playing). A plain pause after Volume Down would hand the keys back to the system,
 * so Volume Up on the lock screen could never resume. So a Volume-Down pause is a
 * "hold": the audio really pauses (position kept, audio focus released), but the
 * session keeps reporting "play when ready" — at speed 0, so the position doesn't
 * run on — and stays the one that gets the keys. Any real play/pause, a Bluetooth
 * disconnect, the setting going off or [HOLD_MAX_MS] ends the hold.
 */
@OptIn(UnstableApi::class)
class VolumeKeyPlayer(private val inner: Player, context: Context) : ForwardingPlayer(inner), MusicKeys {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private val listeners = CopyOnWriteArrayList<Player.Listener>()
    private val main = Handler(Looper.getMainLooper())
    private val holdTimeout = Runnable { endHold() }

    /** Paused by a volume key, still reported as active so the keys keep coming. */
    var keyHold = false
        private set

    init {
        inner.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Something played the real player (app, notification, service) → no longer held.
                if (playWhenReady && keyHold) { keyHold = false; main.removeCallbacks(holdTimeout) }
            }
        })
    }

    var interceptKeys = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) endHold()
            val info = deviceInfo
            val cmds = availableCommands
            val vol = deviceVolume
            listeners.forEach { l ->
                l.onAvailableCommandsChanged(cmds)
                l.onDeviceInfoChanged(info)
                l.onDeviceVolumeChanged(vol, false)
            }
        }

    // Listeners go straight to the wrapped player (all events unchanged); they're also
    // kept here so the device info/volume switch and hold changes can be announced. The
    // wrapped ExoPlayer never reports device info/volume itself (device volume control
    // is off by default), so nothing flips the session back to local behind our back.
    override fun addListener(listener: Player.Listener) {
        listeners.addIfAbsent(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)
        super.removeListener(listener)
    }

    // --- volume keys → music ------------------------------------------------

    override fun pauseForKeys(): Boolean {
        if (!inner.playWhenReady || inner.mediaItemCount == 0) return false
        val hold = interceptKeys && inner.playbackState != Player.STATE_IDLE && inner.playbackState != Player.STATE_ENDED
        inner.pause()
        if (hold) {
            keyHold = true
            main.removeCallbacks(holdTimeout)
            main.postDelayed(holdTimeout, HOLD_MAX_MS)
            // The session re-reads us on the pause event; make sure it shows "still active".
            listeners.forEach { it.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
        }
        return true
    }

    override fun resumeForKeys(): Boolean {
        if (inner.mediaItemCount == 0) return false
        if (inner.playWhenReady && !keyHold) return false
        keyHold = false
        main.removeCallbacks(holdTimeout)
        if (inner.playbackState == Player.STATE_IDLE) inner.prepare()
        inner.play()
        return true
    }

    /** Ends a hold, reporting the real paused state (Android then gives the keys back to the system). */
    fun endHold() {
        main.removeCallbacks(holdTimeout)
        if (!keyHold) return
        keyHold = false
        listeners.forEach {
            it.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            it.onIsPlayingChanged(false)
        }
    }

    override fun getPlayWhenReady(): Boolean = keyHold || super.getPlayWhenReady()

    override fun play() {
        keyHold = false
        main.removeCallbacks(holdTimeout)
        super.play()
    }

    override fun pause() {
        // While held the lock-screen/notification widget shows ⏸ (we report "playing"),
        // so a tap on it means "I want the music back" — play, don't stay paused.
        if (keyHold) { play(); return }
        super.pause()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) play() else pause()
    }

    // --- remote volume (key interception) ----------------------------------

    override fun getDeviceInfo(): DeviceInfo =
        if (interceptKeys) {
            DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE)
                .setMinVolume(0)
                .setMaxVolume(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                .build()
        } else {
            super.getDeviceInfo()
        }

    override fun getDeviceVolume(): Int =
        if (interceptKeys) audio.getStreamVolume(AudioManager.STREAM_MUSIC) else super.getDeviceVolume()

    override fun isDeviceMuted(): Boolean = if (interceptKeys) false else super.isDeviceMuted()

    override fun getAvailableCommands(): Player.Commands {
        val base = super.getAvailableCommands()
        if (!interceptKeys) return base
        return base.buildUpon().addAll(
            Player.COMMAND_GET_DEVICE_VOLUME,
            Player.COMMAND_SET_DEVICE_VOLUME,
            Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
            Player.COMMAND_ADJUST_DEVICE_VOLUME,
            Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
        ).build()
    }

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    @Deprecated("Deprecated in Java")
    override fun increaseDeviceVolume() = increaseDeviceVolume(0)
    override fun increaseDeviceVolume(flags: Int) {
        if (interceptKeys) VolumeKeyControl.press(VolumeKeyControl.Key.UP, WorkoutTimer, this) else super.increaseDeviceVolume(flags)
    }

    @Deprecated("Deprecated in Java")
    override fun decreaseDeviceVolume() = decreaseDeviceVolume(0)
    override fun decreaseDeviceVolume(flags: Int) {
        if (interceptKeys) VolumeKeyControl.press(VolumeKeyControl.Key.DOWN, WorkoutTimer, this) else super.decreaseDeviceVolume(flags)
    }

    @Deprecated("Deprecated in Java")
    override fun setDeviceVolume(volume: Int) = setDeviceVolume(volume, 0)
    override fun setDeviceVolume(volume: Int, flags: Int) {
        if (!interceptKeys) return super.setDeviceVolume(volume, flags)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
        val v = deviceVolume
        listeners.forEach { l -> l.onDeviceVolumeChanged(v, false) }
    }

    @Deprecated("Deprecated in Java")
    override fun setDeviceMuted(muted: Boolean) = setDeviceMuted(muted, 0)
    override fun setDeviceMuted(muted: Boolean, flags: Int) {
        if (!interceptKeys) return super.setDeviceMuted(muted, flags)
        audio.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
            0,
        )
    }

    companion object {
        /** A forgotten hold ends after this; the session then reads as paused. */
        const val HOLD_MAX_MS = 60 * 60 * 1000L
    }
}
