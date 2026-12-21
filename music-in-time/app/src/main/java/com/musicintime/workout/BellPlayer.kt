package com.musicintime.workout

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import com.musicintime.service.DebugLog
import java.util.concurrent.atomic.AtomicInteger

/**
 * Plays bells over whatever music is playing (this app's or another app's).
 *
 * - Audio focus `GAIN_TRANSIENT_MAY_DUCK`: Android lowers the music while the bell
 *   rings and restores it by itself when focus is given back — music is never paused.
 * - Media usage: the bell follows the music's route (Bluetooth headphones/speaker,
 *   wired, phone speaker) instead of blaring from the phone's speaker like an alarm.
 * - One serial thread and a generation counter: a new bell (or [stop]) cuts the
 *   current one first, so two bells can never overlap.
 */
class BellPlayer(context: Context) : BellSink {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val thread = HandlerThread("workout-bell").apply { start() }
    private val handler = Handler(thread.looper)
    private val generation = AtomicInteger(0)
    private val cache = HashMap<Pair<Bell, Long>, ShortArray>()

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    override fun ring(bell: Bell, durationMs: Long, volume: Float) {
        val gen = generation.incrementAndGet()
        handler.post { play(gen, bell, durationMs, volume.coerceIn(0f, 1f)) }
    }

    override fun stop() {
        generation.incrementAndGet()
    }

    private fun play(gen: Int, bell: Bell, durationMs: Long, volume: Float) {
        if (gen != generation.get() || volume <= 0f) return
        val pcm = cache.getOrPut(bell to durationMs) { BellSounds.pcm(bell, durationMs) }
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener({ }, handler)
            .build()
        // A 150 ms countdown pip plays over the music as is — ducking for it every
        // second would make the music pump up and down.
        val duck = bell != Bell.BEEP
        if (duck && audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {
            DebugLog.log(app, "Workout bell $bell skipped: audio focus refused (phone call?)")
            return
        }
        var track: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                BellSounds.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(BellSounds.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minBuf, BellSounds.SAMPLE_RATE / 5 * 2))
                .build()
            track.setVolume(volume)
            track.play()
            // Lead-in silence so a Bluetooth link waking up doesn't swallow a short pip.
            val lead = if (bell == Bell.BEEP) track.write(ShortArray(BellSounds.SAMPLE_RATE / 20), 0, BellSounds.SAMPLE_RATE / 20).coerceAtLeast(0) else 0
            val chunk = BellSounds.SAMPLE_RATE / 20 // 50 ms: how quickly a newer bell/stop cuts in
            var off = 0
            while (off < pcm.size && gen == generation.get()) {
                val n = track.write(pcm, off, minOf(chunk, pcm.size - off))
                if (n <= 0) break
                off += n
            }
            // Let the buffered tail play out (unless cut), then hand focus back so the music comes up again.
            while (gen == generation.get() && track.playbackHeadPosition < off + lead) Thread.sleep(20)
        } catch (t: Throwable) {
            DebugLog.log(app, "Workout bell failed: ${t.message}")
        } finally {
            runCatching { track?.pause(); track?.flush(); track?.release() }
            if (duck) audio.abandonAudioFocusRequest(focus)
        }
    }
}
