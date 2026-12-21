package com.musicintime.workout

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Synthesised sounds (no audio assets), clearly different from each other:
 * - START: a boxing-ring bell — a big brass bell hit three times fast, "DING-DING-DING",
 *   repeated for the bell's duration.
 * - FINISH: a lower, soft three-note falling chime repeated — "dah-dee-dum".
 * - BEEP: a short, clean electronic pip for the countdown before a start bell.
 */
object BellSounds {
    const val SAMPLE_RATE = 44_100

    fun pcm(bell: Bell, durationMs: Long): ShortArray = when (bell) {
        Bell.START -> boxingBell(durationMs)
        Bell.FINISH -> finishBell(durationMs)
        Bell.BEEP -> beep(durationMs)
        Bell.DING -> ding(durationMs)
    }

    /** A single strike of the boxing bell — "done, it took". */
    private fun ding(durationMs: Long): ShortArray {
        val out = DoubleArray(samples(durationMs))
        val s = strike
        for (j in 0 until min(s.size, out.size)) out[j] = s[j]
        return finish(out)
    }

    // Partials of a large struck brass bell: (ratio to the strike note, amplitude, decay per second).
    // Hum below, minor-third "tierce", fifth, octave nominal and inharmonic upper partials give the clang.
    private val BRASS_PARTIALS = arrayOf(
        doubleArrayOf(0.50, 0.30, 1.0),
        doubleArrayOf(1.00, 1.00, 1.4),
        doubleArrayOf(1.0025, 0.45, 1.4), // slightly detuned twin → the shimmering beat of a real bell
        doubleArrayOf(1.19, 0.50, 1.9),
        doubleArrayOf(1.50, 0.30, 2.4),
        doubleArrayOf(2.00, 0.60, 2.8),
        doubleArrayOf(2.52, 0.40, 3.8),
        doubleArrayOf(3.01, 0.28, 5.0),
        doubleArrayOf(4.07, 0.22, 7.0),
        doubleArrayOf(5.24, 0.14, 9.0),
        doubleArrayOf(6.80, 0.08, 12.0),
    )

    /** One clapper strike on the ring bell, ~2.4 s of ring-out. */
    private val strike: DoubleArray by lazy {
        val base = 780.0
        val n = (2.4 * SAMPLE_RATE).toInt()
        val rnd = java.util.Random(7)
        DoubleArray(n) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            var v = 0.0
            for (p in BRASS_PARTIALS) v += p[1] * exp(-p[2] * t) * sin(2 * PI * base * p[0] * t)
            // Metallic "tink" of the hammer hitting the rim: a burst of noise dying in a few ms.
            v += 0.5 * exp(-90.0 * t) * (rnd.nextDouble() * 2 - 1)
            v * min(1.0, t / 0.0015) // 1.5 ms attack, no click
        }
    }

    private fun boxingBell(durationMs: Long): ShortArray {
        val out = DoubleArray(samples(durationMs))
        val hitGap = (0.26 * SAMPLE_RATE).toInt()   // DING-DING-DING
        val groupGap = (1.7 * SAMPLE_RATE).toInt()  // then again
        val s = strike
        var group = 0
        while (group < out.size) {
            for (h in 0 until 3) {
                val at = group + h * hitGap
                if (at >= out.size) break
                val gain = if (h == 0) 1.0 else 0.9
                for (j in 0 until min(s.size, out.size - at)) out[at + j] += gain * s[j]
            }
            group += groupGap
        }
        return finish(out)
    }

    private fun beep(durationMs: Long): ShortArray {
        val out = DoubleArray(samples(durationMs))
        val f = 1_000.0
        val attack = 0.004 * SAMPLE_RATE
        for (i in out.indices) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = min(1.0, min(i / attack, (out.size - i) / attack))
            out[i] = env * (sin(2 * PI * f * t) + 0.15 * sin(6 * PI * f * t))
        }
        return finish(out, fadeMs = 0)
    }

    private fun finishBell(durationMs: Long): ShortArray {
        val out = DoubleArray(samples(durationMs))
        val notes = doubleArrayOf(523.25, 415.30, 311.13) // C5, G#4, D#4 — falling
        val noteLen = (0.32 * SAMPLE_RATE).toInt()
        val pattern = (1.25 * SAMPLE_RATE).toInt()
        var at = 0
        while (at < out.size) {
            notes.forEachIndexed { n, f ->
                val s0 = at + n * noteLen
                for (i in s0 until min(out.size, s0 + (0.9 * SAMPLE_RATE).toInt())) {
                    val t = (i - s0).toDouble() / SAMPLE_RATE
                    val env = min(1.0, t / 0.01) * exp(-4.0 * t)
                    out[i] += env * (sin(2 * PI * f * t) + 0.25 * sin(4 * PI * f * t))
                }
            }
            at += pattern
        }
        return finish(out)
    }

    private fun samples(durationMs: Long) = (durationMs.coerceAtLeast(1) * SAMPLE_RATE / 1000).toInt()

    /** Normalises to 0.8 of full scale and fades the last [fadeMs] so a cut-off bell doesn't click. */
    private fun finish(buf: DoubleArray, fadeMs: Int = 150): ShortArray {
        val peak = buf.maxOfOrNull { kotlin.math.abs(it) }?.takeIf { it > 0 } ?: 1.0
        val fade = min(buf.size, fadeMs * SAMPLE_RATE / 1000).coerceAtLeast(1)
        return ShortArray(buf.size) { i ->
            val tail = buf.size - i
            val g = if (tail < fade) tail.toDouble() / fade else 1.0
            (buf[i] / peak * 0.8 * g * Short.MAX_VALUE).toInt().toShort()
        }
    }
}
