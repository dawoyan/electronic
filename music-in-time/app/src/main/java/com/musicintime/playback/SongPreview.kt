package com.musicintime.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper

/**
 * Plays a short sample of a song so you can tell which track a row actually is
 * without leaving the list — used by the song lists where you set a genre or add
 * to a collection.
 *
 * Deliberately a plain [MediaPlayer], **not** the service's ExoPlayer/MediaSession:
 * a preview must never disturb the real queue, its saved position, or the media
 * notification. It takes *transient* audio focus instead, so whatever is genuinely
 * playing ducks or pauses and then resumes by itself once the preview ends (the
 * service's player has `handleAudioFocus = true`).
 */
object SongPreview {
    const val PREVIEW_MS = 10_000L

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private var audioManager: AudioManager? = null

    /** File path of the song currently previewing, or null when nothing is. */
    var currentPath: String? = null
        private set

    /** Notified when a preview starts or stops (including the automatic stop), so a list can redraw its row. */
    var onStateChange: ((String?) -> Unit)? = null

    fun isPreviewing(path: String) = currentPath == path

    /** Tapping the row that's already previewing stops it; any other row switches to it. */
    fun toggle(context: Context, path: String) {
        if (currentPath == path) stop() else start(context, path)
    }

    private fun start(context: Context, path: String) {
        stop()
        val app = context.applicationContext
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop()
            }
            .build()
        if (am.requestAudioFocus(req) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return

        val mp = MediaPlayer()
        val prepared = runCatching {
            mp.setAudioAttributes(attrs)
            mp.setDataSource(app, MediaUri.resolve(app, path))
            mp.setOnPreparedListener {
                it.start()
                handler.postDelayed({ stop() }, PREVIEW_MS)
            }
            // A track shorter than the preview window ends on its own.
            mp.setOnCompletionListener { stop() }
            mp.setOnErrorListener { _, _, _ -> stop(); true }
            mp.prepareAsync()
        }.isSuccess
        if (!prepared) {
            runCatching { mp.release() }
            am.abandonAudioFocusRequest(req)
            return
        }

        player = mp
        audioManager = am
        focusRequest = req
        currentPath = path
        onStateChange?.invoke(path)
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        player?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        player = null
        focusRequest?.let { req -> audioManager?.abandonAudioFocusRequest(req) }
        focusRequest = null
        audioManager = null
        if (currentPath != null) {
            currentPath = null
            onStateChange?.invoke(null)
        }
    }
}
