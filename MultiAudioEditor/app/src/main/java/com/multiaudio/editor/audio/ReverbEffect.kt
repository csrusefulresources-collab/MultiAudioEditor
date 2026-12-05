package com.multiaudio.editor.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * size     : scales the delay lines (bigger space = longer delays)
 * rt60     : decay time in seconds (time for the tail to drop by 60 dB)
 * damping  : high-frequency absorption 0..1 (bigger = darker / more muffled)
 * early    : level of the early reflections (the "room" character)
 * taps     : discrete echoes (delayMs to gain) used for mountain / cave
 * tapDamp  : how muffled those distant echoes are 0..1
 */
data class ReverbParams(
    val size: Float,
    val rt60: Float,
    val damping: Float,
    val preDelayMs: Int,
    val mix: Float,
    val early: Float = 0f,
    val taps: List<Pair<Int, Float>> = emptyList(),
    val tapDamp: Float = 0f
)

object ReverbPresets {
    val SHORT_STEREO = ReverbParams(0.5f, 0.30f, 0.45f, 3, 0.25f, early = 0.5f)
    val STEREO = ReverbParams(1.0f, 1.2f, 0.30f, 12, 0.30f, early = 0.3f)

    val ROOM_SIZES = listOf(5, 10, 15, 20, 30, 40, 50, 75, 100)

    /** Bigger rooms get a larger, longer, darker-to-brighter and less "boxy" reverb. */
    fun room(meters: Int): ReverbParams {
        val size = (0.4f + meters / 40f).coerceAtMost(3f)
        val rt60 = 0.2f + 0.014f * meters
        val damping = (0.5f - meters / 300f).coerceAtLeast(0.15f)
        val pre = (meters / 4).coerceAtMost(30)
        val early = (0.7f - meters / 200f).coerceAtLeast(0.15f)
        val mix = (0.22f + meters / 400f).coerceAtMost(0.40f)
        return ReverbParams(size, rt60, damping, pre, mix, early = early)
    }

    val HALLS = listOf("Small Hall", "Medium Hall", "Large Hall", "Grand Hall")
    fun hall(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(1.8f, 1.8f, 0.20f, 25, 0.30f, early = 0.35f)
        1 -> ReverbParams(2.3f, 2.4f, 0.18f, 35, 0.33f, early = 0.30f)
        2 -> ReverbParams(2.9f, 3.2f, 0.15f, 45, 0.36f, early = 0.25f)
        else -> ReverbParams(3.5f, 4.2f, 0.12f, 60, 0.40f, early = 0.20f)
    }

    val MOUNTAINS = listOf("Top of the Hill", "Medium", "Stand on the Path of Mountain")
    /** Open space: almost no room tail, but distant, muffled echoes bouncing back from far away. */
    fun mountain(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(2.0f, 0.5f, 0.70f, 10, 0.28f, early = 0f,
            taps = listOf(900 to 0.45f, 1800 to 0.28f, 2900 to 0.16f), tapDamp = 0.80f)
        1 -> ReverbParams(2.0f, 0.7f, 0.65f, 10, 0.28f, early = 0f,
            taps = listOf(520 to 0.50f, 1100 to 0.32f, 1750 to 0.20f), tapDamp = 0.70f)
        else -> ReverbParams(2.0f, 0.9f, 0.55f, 8, 0.30f, early = 0.20f,
            taps = listOf(240 to 0.60f, 520 to 0.42f, 860 to 0.28f, 1300 to 0.16f), tapDamp = 0.55f)
    }

    val CAVES = listOf("Hidden Cave", "Big Cave", "Small Cave")
    /** Enclosed space: dark, dense, long tail plus strong stone-wall echoes. */
    fun cave(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(2.6f, 5.0f, 0.80f, 30, 0.45f, early = 0.25f,
            taps = listOf(210 to 0.30f, 430 to 0.22f, 700 to 0.14f), tapDamp = 0.75f)
        1 -> ReverbParams(3.2f, 4.2f, 0.70f, 45, 0.45f, early = 0.20f,
            taps = listOf(350 to 0.35f, 700 to 0.25f, 1100 to 0.16f), tapDamp = 0.70f)
        else -> ReverbParams(1.4f, 1.6f, 0.60f, 8, 0.42f, early = 0.40f,
            taps = listOf(80 to 0.40f, 165 to 0.28f, 260 to 0.18f), tapDamp = 0.60f)
    }
}

/**
 * Stereo reverb (Freeverb-style combs and allpasses driven by a real decay time).
 * Input = the selected region only; output has the same length (the effect stays inside the selection).
 */
object ReverbEffect {
    private val COMBS = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val ALLPASS = intArrayOf(556, 441, 341, 225)
    private val EARLY = arrayOf(
        5.0f to 0.80f, 9.5f to 0.70f, 14.0f to 0.60f, 19.5f to 0.55f,
        27.0f to 0.45f, 36.0f to 0.38f, 47.0f to 0.30f
    )

    fun process(src: PcmAudio, p: ReverbParams): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val rate = sr / 44100f
        val pre = p.preDelayMs * sr / 1000
        val fadeN = max(1, min((sr * 0.03f).toInt(), n / 4))
        val rt60 = max(0.05f, p.rt60)
        val out = a.samples.copyOf()

        for (ch in 0..1) {
            val x = FloatArray(n) { a.samples[it * 2 + ch] / 32768f }
            val wet = FloatArray(n)
            val spread = if (ch == 1) (23 * rate).toInt() else 0

            // early reflections: the character of the room itself
            if (p.early > 0f) {
                for ((ms, g) in EARLY) {
                    val d = (ms * p.size.coerceAtLeast(0.5f) * sr / 1000f * (if (ch == 1) 1.13f else 1f)).toInt() + pre
                    for (i in d until n) wet[i] += x[i - d] * g * p.early
                }
            }

            // late tail: every comb gets the feedback that gives exactly the requested decay time
            for (c in COMBS) {
                val d = max(8, (c * rate * p.size).toInt() + spread)
                val g = 10.0.pow(-3.0 * d / (rt60 * sr)).toFloat().coerceIn(0f, 0.985f)
                val norm = sqrt(1f - g * g) / sqrt(COMBS.size.toFloat())
                val buf = FloatArray(d)
                var idx = 0
                var store = 0f
                for (i in 0 until n) {
                    val o = buf[idx]
                    store = o * (1f - p.damping) + store * p.damping
                    val input = if (i >= pre) x[i - pre] else 0f
                    buf[idx] = input + store * g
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

            // distant echoes (mountain / cave), progressively muffled
            if (p.taps.isNotEmpty()) {
                val tapSig = FloatArray(n)
                for ((ms, g) in p.taps) {
                    val d = (ms * sr / 1000f * (if (ch == 1) 1.07f else 1f)).toInt()
                    for (i in d until n) tapSig[i] += x[i - d] * g
                }
                val a1 = p.tapDamp.coerceIn(0f, 0.95f)
                var y = 0f
                for (i in 0 until n) {
                    y = (1f - a1) * tapSig[i] + a1 * y
                    wet[i] += y
                }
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
