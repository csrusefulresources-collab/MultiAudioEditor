package com.multiaudio.editor.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * size    : scales the delay lines (bigger = bigger space)
 * decay   : feedback 0..0.95 (bigger = longer tail)
 * damping : high-frequency absorption 0..1 (bigger = darker)
 * taps    : discrete echoes (delayMs to gain) for mountain / cave
 */
data class ReverbParams(
    val size: Float,
    val decay: Float,
    val damping: Float,
    val preDelayMs: Int,
    val mix: Float,
    val taps: List<Pair<Int, Float>> = emptyList()
)

object ReverbPresets {
    val SHORT_STEREO = ReverbParams(0.5f, 0.74f, 0.40f, 5, 0.30f)
    val STEREO = ReverbParams(1.0f, 0.84f, 0.30f, 15, 0.35f)

    val ROOM_SIZES = listOf(5, 10, 15, 20, 30, 40, 50, 75, 100)

    /** The reverb grows automatically with the room size (meters). */
    fun room(meters: Int): ReverbParams {
        val size = (0.35f + meters / 25f).coerceAtMost(4f)
        val decay = (0.72f + meters / 450f).coerceAtMost(0.95f)
        val damping = (0.35f - meters / 400f).coerceAtLeast(0.10f)
        val mix = (0.25f + meters / 250f).coerceAtMost(0.55f)
        return ReverbParams(size, decay, damping, (meters / 2).coerceAtMost(40), mix)
    }

    val HALLS = listOf("Small Hall", "Medium Hall", "Large Hall", "Grand Hall")
    fun hall(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(1.6f, 0.88f, 0.25f, 20, 0.40f)
        1 -> ReverbParams(2.2f, 0.90f, 0.22f, 30, 0.42f)
        2 -> ReverbParams(3.0f, 0.92f, 0.20f, 40, 0.45f)
        else -> ReverbParams(3.8f, 0.94f, 0.18f, 55, 0.48f)
    }

    val MOUNTAINS = listOf("Top of the Hill", "Medium", "Stand on the Path of Mountain")
    fun mountain(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(2.5f, 0.75f, 0.50f, 30, 0.20f, listOf(700 to 0.50f, 1400 to 0.30f, 2200 to 0.18f))
        1 -> ReverbParams(2.0f, 0.78f, 0.45f, 20, 0.22f, listOf(450 to 0.55f, 950 to 0.35f, 1500 to 0.20f))
        else -> ReverbParams(1.5f, 0.80f, 0.40f, 10, 0.25f, listOf(220 to 0.60f, 480 to 0.40f, 800 to 0.28f, 1200 to 0.15f))
    }

    val CAVES = listOf("Hidden Cave", "Big Cave", "Small Cave")
    fun cave(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(2.0f, 0.90f, 0.60f, 25, 0.50f, listOf(160 to 0.35f, 340 to 0.20f))
        1 -> ReverbParams(3.6f, 0.95f, 0.50f, 45, 0.55f, listOf(300 to 0.40f, 620 to 0.28f, 950 to 0.18f))
        else -> ReverbParams(1.3f, 0.86f, 0.55f, 8, 0.50f, listOf(90 to 0.40f, 180 to 0.25f))
    }
}

/**
 * Freeverb-style reverb. Always STEREO (left/right use slightly different delay lines).
 * Input = the selected region only; output has the same length (effect stays inside the selection).
 */
object ReverbEffect {
    private val COMBS = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val ALLPASS = intArrayOf(556, 441, 341, 225)

    fun process(src: PcmAudio, p: ReverbParams): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val rate = sr / 44100f
        val pre = p.preDelayMs * sr / 1000
        val fadeN = max(1, min((sr * 0.03f).toInt(), n / 4))
        val norm = sqrt(1f - p.decay * p.decay) / sqrt(COMBS.size.toFloat())
        val out = a.samples.copyOf()

        for (ch in 0..1) {
            val x = FloatArray(n) { a.samples[it * 2 + ch] / 32768f }
            val wet = FloatArray(n)
            val spread = if (ch == 1) (23 * rate).toInt() else 0

            for (c in COMBS) {
                val d = max(8, (c * rate * p.size).toInt() + spread)
                val buf = FloatArray(d)
                var idx = 0
                var store = 0f
                for (i in 0 until n) {
                    val o = buf[idx]
                    store = o * (1f - p.damping) + store * p.damping
                    val input = if (i >= pre) x[i - pre] else 0f
                    buf[idx] = input + store * p.decay
                    wet[i] += o * norm
                    idx++
                    if (idx >= d) idx = 0
                }
            }
            for (ap in ALLPASS) {
                val d = max(4, (ap * rate).toInt() + spread)
                val buf = FloatArray(d)
                var idx = 0
                for (i in 0 until n) {
                    val b = buf[idx]
                    val inp = wet[i]
                    wet[i] = -inp + b
                    buf[idx] = inp + b * 0.5f
                    idx++
                    if (idx >= d) idx = 0
                }
            }
            for ((ms, g) in p.taps) {
                val d = (ms * sr / 1000f * (if (ch == 1) 1.07f else 1f)).toInt()
                for (i in d until n) wet[i] += x[i - d] * g
            }
            for (i in 0 until n) {
                val fade = if (i >= n - fadeN) (n - i).toFloat() / fadeN else 1f
                val idx = i * 2 + ch
                out[idx] = (out[idx] + wet[i] * fade * p.mix * 32768f).toInt()
                    .coerceIn(-32768, 32767).toShort()
            }
        }
        return PcmAudio(sr, 2, out)
    }
}
