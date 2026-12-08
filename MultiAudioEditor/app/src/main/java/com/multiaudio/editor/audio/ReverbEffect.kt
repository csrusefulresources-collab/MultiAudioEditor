package com.multiaudio.editor.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * size        : room size (scales the delay lines; bigger space = longer delays)
 * rt60        : reverberance = decay time in seconds (time for the tail to fall by 60 dB)
 * damping     : high-frequency absorption 0..1 (bigger = darker / more muffled)
 * preDelayMs  : gap between the dry sound and the start of the reverb
 * mix / dry   : wet level and original (dry) level
 * spread      : stereo spread 0..1 (how different the left and right reverb are)
 * early       : level of the early reflections (the "walls" of the room)
 * loop*       : long repeating echo with feedback and a muffled tone (mountain / cave)
 */
data class ReverbParams(
    val size: Float,
    val rt60: Float,
    val damping: Float,
    val preDelayMs: Int,
    val mix: Float,
    val dry: Float = 1f,
    val spread: Float = 0.5f,
    val early: Float = 0f,
    val loopDelayMs: Int = 0,
    val loopFeedback: Float = 0f,
    val loopLevel: Float = 0f,
    val loopDamp: Float = 0.5f
)

object ReverbPresets {
    val SHORT_STEREO = ReverbParams(0.5f, 0.30f, 0.45f, 3, 0.25f, spread = 0.6f, early = 0.5f)
    val STEREO = ReverbParams(1.0f, 1.2f, 0.30f, 12, 0.30f, spread = 0.8f, early = 0.3f)

    val ROOM_SIZES = listOf(5, 10, 15, 20, 30, 40, 50, 75, 100)

    /** A room: strong early reflections from the walls, short to medium tail that grows with the size. */
    fun room(meters: Int): ReverbParams {
        val size = (0.4f + meters / 40f).coerceAtMost(3f)
        val rt60 = 0.2f + 0.014f * meters
        val damping = (0.5f - meters / 300f).coerceAtLeast(0.15f)
        val pre = (meters / 4).coerceAtMost(30)
        val early = (0.7f - meters / 200f).coerceAtLeast(0.15f)
        val mix = (0.22f + meters / 400f).coerceAtMost(0.40f)
        return ReverbParams(size, rt60, damping, pre, mix, spread = 0.4f, early = early)
    }

    val HALLS = listOf("Small Hall", "Medium Hall", "Large Hall", "Grand Hall")
    /** A concert hall: long, smooth and bright tail, noticeable pre-delay, wide stereo. */
    fun hall(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(1.8f, 1.8f, 0.20f, 25, 0.30f, spread = 0.9f, early = 0.30f)
        1 -> ReverbParams(2.3f, 2.4f, 0.18f, 35, 0.33f, spread = 0.9f, early = 0.25f)
        2 -> ReverbParams(2.9f, 3.2f, 0.15f, 45, 0.36f, spread = 0.95f, early = 0.20f)
        else -> ReverbParams(3.5f, 4.2f, 0.12f, 60, 0.40f, spread = 1.0f, early = 0.15f)
    }

    val MOUNTAINS = listOf("Top of the Hill", "Medium", "Stand on the Path of Mountain")
    /**
     * Open air: almost no room tail. The sound travels far and comes back as long, repeating,
     * muffled echoes from the valley and the slopes. The higher you are, the farther and slower the echo.
     */
    fun mountain(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(2.4f, 0.5f, 0.70f, 10, 0.10f, spread = 0.8f, early = 0f,
            loopDelayMs = 1500, loopFeedback = 0.55f, loopLevel = 0.65f, loopDamp = 0.70f)
        1 -> ReverbParams(2.2f, 0.6f, 0.65f, 10, 0.12f, spread = 0.7f, early = 0f,
            loopDelayMs = 950, loopFeedback = 0.52f, loopLevel = 0.70f, loopDamp = 0.60f)
        else -> ReverbParams(2.0f, 0.8f, 0.55f, 8, 0.16f, spread = 0.6f, early = 0.15f,
            loopDelayMs = 480, loopFeedback = 0.48f, loopLevel = 0.75f, loopDamp = 0.45f)
    }

    val CAVES = listOf("Hidden Cave", "Big Cave", "Small Cave")
    /** Enclosed stone: very dark, dense and long tail, with close echoes off the walls. */
    fun cave(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(2.6f, 5.0f, 0.80f, 30, 0.45f, spread = 0.8f, early = 0.25f,
            loopDelayMs = 260, loopFeedback = 0.45f, loopLevel = 0.30f, loopDamp = 0.75f)
        1 -> ReverbParams(3.2f, 4.2f, 0.70f, 45, 0.45f, spread = 0.9f, early = 0.20f,
            loopDelayMs = 380, loopFeedback = 0.45f, loopLevel = 0.30f, loopDamp = 0.70f)
        else -> ReverbParams(1.4f, 1.6f, 0.60f, 8, 0.42f, spread = 0.6f, early = 0.40f,
            loopDelayMs = 110, loopFeedback = 0.40f, loopLevel = 0.25f, loopDamp = 0.60f)
    }
}

/**
 * Stereo reverb (Freeverb-style combs and allpasses driven by a real decay time, plus early reflections
 * and an optional long echo loop). Input = the selected region only; output has the same length.
 */
object ReverbEffect {
    private val COMBS = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val ALLPASS = intArrayOf(556, 441, 341, 225)
    private val EARLY = arrayOf(
        5.0f to 0.80f, 9.5f to 0.70f, 14.0f to 0.60f, 19.5f to 0.55f,
        27.0f to 0.45f, 36.0f to 0.38f, 47.0f to 0.30f
    )

    private fun allpassInPlace(x: FloatArray, d: Int, g: Float) {
        val buf = FloatArray(d)
        var idx = 0
        for (i in x.indices) {
            val b = buf[idx]
            val inp = x[i]
            x[i] = -g * inp + b
            buf[idx] = inp + g * b
            idx++
            if (idx >= d) idx = 0
        }
    }

    /** Smooth limiter: linear up to 90 % of full scale, then a gentle curve instead of harsh clipping. */
    internal fun softLimit(v: Float): Short {
        val a = kotlin.math.abs(v)
        if (a <= 29491f) return v.toInt().toShort()
        val t = (a - 29491f) / 3276f
        val o = 29491f + 3276f * (t / (1f + t))
        return (if (v < 0) -o else o).toInt().toShort()
    }

    fun process(src: PcmAudio, p: ReverbParams): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val rate = sr / 44100f
        val pre = p.preDelayMs * sr / 1000
        val fadeN = max(1, min((sr * 0.03f).toInt(), n / 4))
        val rt60 = max(0.05f, p.rt60)
        val spread = p.spread.coerceIn(0f, 1f)
        val out = a.samples.copyOf()

        for (ch in 0..1) {
            val x = FloatArray(n) { a.samples[it * 2 + ch] / 32768f }
            val wet = FloatArray(n)
            val spreadSamples = if (ch == 1) ((23f + 80f * spread) * rate).toInt() else 0

            // early reflections: the character of the room itself
            if (p.early > 0f) {
                for ((ms, g) in EARLY) {
                    val d = (ms * p.size.coerceAtLeast(0.5f) * sr / 1000f *
                        (if (ch == 1) 1f + 0.3f * spread else 1f)).toInt() + pre
                    for (i in d until n) wet[i] += x[i - d] * g * p.early
                }
            }

            // the late tail is fed with a diffused copy of the input: denser and smoother, less metallic
            val tailIn = FloatArray(n) { x[it] }
            allpassInPlace(tailIn, max(4, (142 * rate).toInt() + spreadSamples), 0.7f)
            allpassInPlace(tailIn, max(4, (107 * rate).toInt() + spreadSamples), 0.7f)

            // late tail: every comb gets exactly the feedback that gives the requested decay time
            for ((ci, c) in COMBS.withIndex()) {
                val sign = if (ci % 2 == 0) 1f else -1f
                val d = max(8, (c * rate * p.size).toInt() + spreadSamples)
                val g = 10.0.pow(-3.0 * d / (rt60 * sr)).toFloat().coerceIn(0f, 0.985f)
                val norm = sqrt(1f - g * g) / sqrt(COMBS.size.toFloat())
                val buf = FloatArray(d)
                var idx = 0
                var store = 0f
                for (i in 0 until n) {
                    val o = buf[idx]
                    store = o * (1f - p.damping) + store * p.damping
                    val input = if (i >= pre) tailIn[i - pre] else 0f
                    buf[idx] = input + store * g
                    wet[i] += o * norm * sign
                    idx++
                    if (idx >= d) idx = 0
                }
            }
            for (ap in ALLPASS) {
                val d = max(4, (ap * rate).toInt() + spreadSamples)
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

            // clarity: cut the muddy low end (~120 Hz) and the harsh top (~13 kHz) of the reverb
            run {
                val hp = 1f / (1f + (2.0 * Math.PI * 120.0 / sr).toFloat())
                val lpc = (1.0 - Math.exp(-2.0 * Math.PI * 13000.0 / sr)).toFloat()
                var px = 0f
                var py = 0f
                var lz = 0f
                for (i in 0 until n) {
                    val cur = wet[i]
                    py = hp * (py + cur - px)
                    px = cur
                    lz += lpc * (py - lz)
                    wet[i] = lz
                }
            }

            // long repeating echo with feedback; every repeat is more muffled than the one before
            var loopSig: FloatArray? = null
            if (p.loopDelayMs > 0 && p.loopLevel > 0f) {
                val d = max(1, (p.loopDelayMs * sr / 1000f * (if (ch == 1) 1f + 0.12f * spread else 1f)).toInt())
                val damp = p.loopDamp.coerceIn(0f, 0.95f)
                val fb = p.loopFeedback.coerceIn(0f, 0.9f)
                val y = FloatArray(n)
                val lp = FloatArray(n)
                for (i in 0 until n) {
                    val xi = if (i >= d) x[i - d] else 0f
                    val fv = if (i >= d) lp[i - d] else 0f
                    y[i] = xi + fb * fv
                    lp[i] = (1f - damp) * y[i] + damp * (if (i > 0) lp[i - 1] else 0f)
                }
                loopSig = lp
            }

            for (i in 0 until n) {
                val fade = if (i >= n - fadeN) (n - i).toFloat() / fadeN else 1f
                val idx = i * 2 + ch
                var w = wet[i] * p.mix
                if (loopSig != null) w += loopSig[i] * p.loopLevel
                out[idx] = softLimit(a.samples[idx] * p.dry + w * fade * 32768f)
            }
        }
        return PcmAudio(sr, 2, out)
    }
}
