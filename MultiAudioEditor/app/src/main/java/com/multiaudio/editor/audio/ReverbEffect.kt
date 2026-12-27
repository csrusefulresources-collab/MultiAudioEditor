package com.multiaudio.editor.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** One distant echo (mountain slopes, cave walls): delay, strength and how muffled it is. */
data class ReverbEcho(val delayMs: Int, val gain: Float, val damp: Float)

/**
 * size       : room size (scales the delay lines; bigger space = longer delays)
 * rt60       : reverberance = decay time in seconds (time for the tail to fall by 60 dB)
 * damping    : high-frequency absorption 0..1 (bigger = darker / more muffled)
 * preDelayMs : gap between the dry sound and the start of the reverb
 * mix        : level of the diffuse late tail,   early : level of the early reflections (the "walls")
 * dry        : level of the original sound,      spread : stereo spread 0..1
 * echoes     : distinct, muffled echoes (mountain / cave) scaled by echoScale (distance) and echoLevel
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
    val echoes: List<ReverbEcho> = emptyList(),
    val echoScale: Float = 1f,
    val echoLevel: Float = 1f
)

/**
 * Reverb presets, calibrated from room-acoustics reference values:
 *  - rooms 0.3-1.4 s, concert halls 1.4-3.4 s, caves 2-6+ s and very dark (stone absorbs highs)
 *  - small spaces: strong early reflections, tiny pre-delay; large spaces: bigger pre-delay, wide stereo
 *  - open air (mountain): no enclosing walls, so no dense tail at all, only a few distant, muffled echoes
 *    that come back after 0.3 - 5 s (sound travels ~340 m/s, a slope 500 m away returns after ~3 s)
 *  - wet levels are kept moderate (late tail roughly -12 to -19 dB below the voice) so the voice stays clear
 */
object ReverbPresets {
    val SHORT_STEREO = ReverbParams(0.5f, 0.35f, 0.50f, 3, 0.12f, spread = 0.6f, early = 0.20f)
    val STEREO = ReverbParams(1.0f, 1.4f, 0.35f, 12, 0.17f, spread = 0.8f, early = 0.14f)

    val ROOM_SIZES = listOf(5, 10, 15, 20, 30, 40, 50, 75, 100)

    fun room(meters: Int): ReverbParams {
        val r = sqrt(meters / 100f)
        return ReverbParams(
            size = (0.4f + meters / 40f).coerceAtMost(3f),
            rt60 = 0.25f + 0.011f * meters,
            damping = (0.5f - meters / 300f).coerceAtLeast(0.15f),
            preDelayMs = (meters / 6).coerceAtMost(15),
            mix = 0.09f + 0.11f * r,
            spread = 0.4f,
            early = 0.24f - 0.10f * r
        )
    }

    val HALLS = listOf("Small Hall", "Medium Hall", "Large Hall", "Grand Hall")
    fun hall(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(1.8f, 1.4f, 0.25f, 20, 0.20f, spread = 0.9f, early = 0.12f)
        1 -> ReverbParams(2.3f, 1.9f, 0.22f, 28, 0.22f, spread = 0.9f, early = 0.10f)
        2 -> ReverbParams(2.9f, 2.5f, 0.20f, 38, 0.24f, spread = 0.95f, early = 0.09f)
        else -> ReverbParams(3.5f, 3.4f, 0.18f, 50, 0.26f, spread = 1.0f, early = 0.08f)
    }

    val MOUNTAINS = listOf("Top of the Hill", "Medium", "Stand on the Path of Mountain")
    fun mountain(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(3.0f, 0.7f, 0.80f, 10, 0.04f, spread = 0.8f,
            echoes = listOf(ReverbEcho(1800, 0.40f, 0.85f), ReverbEcho(3100, 0.28f, 0.90f), ReverbEcho(4600, 0.18f, 0.93f)))
        1 -> ReverbParams(3.0f, 0.7f, 0.80f, 10, 0.04f, spread = 0.7f,
            echoes = listOf(ReverbEcho(1000, 0.45f, 0.80f), ReverbEcho(1900, 0.30f, 0.86f), ReverbEcho(2900, 0.18f, 0.90f)))
        else -> ReverbParams(3.0f, 0.8f, 0.75f, 8, 0.05f, spread = 0.6f, early = 0.08f,
            echoes = listOf(ReverbEcho(320, 0.50f, 0.55f), ReverbEcho(700, 0.40f, 0.65f),
                ReverbEcho(1250, 0.28f, 0.75f), ReverbEcho(1900, 0.16f, 0.82f)))
    }

    /** Real-world spaces (RT60 values from typical measured ranges; small = short and bright, big = long and dark). */
    val SPECIAL = listOf(
        "Vocal Booth", "Small Studio", "Bathroom", "Chamber", "Plate", "Church", "Cathedral", "Tunnel", "Stadium"
    )
    fun special(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(0.4f, 0.22f, 0.65f, 1, 0.07f, spread = 0.3f, early = 0.16f)
        1 -> ReverbParams(0.8f, 0.45f, 0.45f, 4, 0.11f, spread = 0.5f, early = 0.20f)
        2 -> ReverbParams(0.7f, 1.1f, 0.12f, 2, 0.20f, spread = 0.4f, early = 0.28f)           // hard tiles: bright, ringing
        3 -> ReverbParams(1.4f, 1.3f, 0.35f, 15, 0.17f, spread = 0.7f, early = 0.15f)
        4 -> ReverbParams(1.2f, 1.8f, 0.10f, 0, 0.22f, spread = 0.9f, early = 0.02f)           // plate: dense, bright, no pre-delay
        5 -> ReverbParams(2.6f, 2.8f, 0.40f, 35, 0.24f, spread = 0.9f, early = 0.08f)
        6 -> ReverbParams(3.8f, 5.0f, 0.50f, 60, 0.28f, spread = 1.0f, early = 0.06f)
        7 -> ReverbParams(2.2f, 3.2f, 0.45f, 25, 0.26f, spread = 0.5f, early = 0.14f,
            echoes = listOf(ReverbEcho(180, 0.22f, 0.60f), ReverbEcho(380, 0.15f, 0.68f)))
        else -> ReverbParams(4.0f, 3.8f, 0.45f, 90, 0.26f, spread = 1.0f, early = 0.05f,
            echoes = listOf(ReverbEcho(450, 0.22f, 0.70f), ReverbEcho(950, 0.14f, 0.78f)))
    }

    /** Professional studio reverb types (algorithmic approximations), alphabetical. */
    val PRO: List<Pair<String, ReverbParams>> = listOf(
        "Ambience (Subtle Room)" to ReverbParams(0.45f, 0.30f, 0.55f, 2, 0.08f, spread = 0.5f, early = 0.22f),
        "Chamber (Echo Chamber)" to ReverbParams(1.4f, 1.3f, 0.35f, 15, 0.17f, spread = 0.7f, early = 0.15f),
        "Drum Room (Live Room)" to ReverbParams(1.0f, 0.70f, 0.40f, 6, 0.16f, spread = 0.8f, early = 0.26f),
        "Gated Reverb (Short, Dense)" to ReverbParams(0.7f, 0.40f, 0.20f, 0, 0.34f, spread = 0.9f, early = 0.10f),
        "Plate (EMT Style, Bright)" to ReverbParams(1.2f, 1.8f, 0.10f, 0, 0.22f, spread = 0.9f, early = 0.02f),
        "Plate (Vocal, Long)" to ReverbParams(1.3f, 2.6f, 0.15f, 8, 0.24f, spread = 1.0f, early = 0.03f),
        "Spring (Guitar Amp Style)" to ReverbParams(0.5f, 1.6f, 0.05f, 0, 0.22f, spread = 0.4f, early = 0.04f),
        "Vocal Booth (Dry, Tight)" to ReverbParams(0.4f, 0.22f, 0.65f, 1, 0.07f, spread = 0.3f, early = 0.16f),
        "Vocal Hall (Smooth, Wide)" to ReverbParams(2.4f, 2.2f, 0.25f, 30, 0.22f, spread = 1.0f, early = 0.08f)
    ).sortedBy { it.first.lowercase() }

    /** Reverb library: real-world venues and spaces, alphabetical. */
    val LIBRARY: List<Pair<String, ReverbParams>> = listOf(
        "Arena (Indoor)" to ReverbParams(4.0f, 3.4f, 0.40f, 70, 0.26f, spread = 1.0f, early = 0.05f,
            echoes = listOf(ReverbEcho(380, 0.18f, 0.70f))),
        "Auditorium" to ReverbParams(2.8f, 1.8f, 0.30f, 32, 0.22f, spread = 0.95f, early = 0.10f),
        "Bunker (Concrete)" to ReverbParams(1.6f, 2.4f, 0.25f, 12, 0.26f, spread = 0.5f, early = 0.22f),
        "Canyon" to ReverbParams(3.0f, 0.8f, 0.80f, 12, 0.05f, spread = 0.8f,
            echoes = listOf(ReverbEcho(900, 0.42f, 0.78f), ReverbEcho(1800, 0.30f, 0.84f), ReverbEcho(3000, 0.18f, 0.90f))),
        "Elevator (Metal Box)" to ReverbParams(0.35f, 0.55f, 0.10f, 0, 0.18f, spread = 0.2f, early = 0.30f),
        "Garage (Parking)" to ReverbParams(2.0f, 2.2f, 0.20f, 18, 0.24f, spread = 0.7f, early = 0.20f),
        "Large Church Hall" to ReverbParams(3.2f, 3.6f, 0.40f, 45, 0.26f, spread = 0.95f, early = 0.07f),
        "Library (Soft, Quiet)" to ReverbParams(1.2f, 0.60f, 0.70f, 8, 0.10f, spread = 0.6f, early = 0.16f),
        "Living Room" to ReverbParams(0.8f, 0.45f, 0.50f, 4, 0.11f, spread = 0.5f, early = 0.20f),
        "Subway Station" to ReverbParams(2.6f, 3.0f, 0.30f, 20, 0.26f, spread = 0.8f, early = 0.14f,
            echoes = listOf(ReverbEcho(200, 0.18f, 0.60f))),
        "Swimming Pool (Hall)" to ReverbParams(1.9f, 2.4f, 0.12f, 14, 0.26f, spread = 0.9f, early = 0.20f),
        "Theatre (Small)" to ReverbParams(1.9f, 1.2f, 0.35f, 22, 0.18f, spread = 0.9f, early = 0.12f),
        "Warehouse (Empty)" to ReverbParams(3.4f, 3.2f, 0.28f, 40, 0.26f, spread = 0.9f, early = 0.10f,
            echoes = listOf(ReverbEcho(300, 0.20f, 0.65f), ReverbEcho(640, 0.12f, 0.75f)))
    ).sortedBy { it.first.lowercase() }

    val CAVES = listOf("Hidden Cave", "Big Cave", "Small Cave")
    fun cave(i: Int): ReverbParams = when (i) {
        0 -> ReverbParams(2.6f, 6.5f, 0.85f, 35, 0.32f, spread = 0.8f, early = 0.18f,
            echoes = listOf(ReverbEcho(140, 0.30f, 0.80f), ReverbEcho(290, 0.22f, 0.85f),
                ReverbEcho(450, 0.15f, 0.88f), ReverbEcho(640, 0.10f, 0.90f)))
        1 -> ReverbParams(3.2f, 5.2f, 0.75f, 50, 0.34f, spread = 0.9f, early = 0.18f,
            echoes = listOf(ReverbEcho(260, 0.30f, 0.70f), ReverbEcho(540, 0.22f, 0.78f), ReverbEcho(860, 0.15f, 0.85f)))
        else -> ReverbParams(1.4f, 2.0f, 0.65f, 8, 0.28f, spread = 0.6f, early = 0.25f,
            echoes = listOf(ReverbEcho(60, 0.28f, 0.60f), ReverbEcho(125, 0.20f, 0.65f), ReverbEcho(190, 0.14f, 0.70f)))
    }

    /** All reverbs offered for Live Recording, alphabetical. */
    val LIVE: List<Pair<String, ReverbParams>> by lazy {
        val l = ArrayList<Pair<String, ReverbParams>>()
        for (m in listOf(5, 10, 20, 50, 100)) l += "Room $m m" to room(m)
        for ((i, n) in HALLS.withIndex()) l += "Hall: $n" to hall(i)
        for ((i, n) in SPECIAL.withIndex()) l += "Space: $n" to special(i)
        for ((i, n) in CAVES.withIndex()) l += "Cave: $n" to cave(i)
        for ((i, n) in MOUNTAINS.withIndex()) l += "Mountain: $n" to mountain(i)
        for (p in PRO) l += "Professional: ${p.first}" to p.second
        for (p in LIBRARY) l += "Library: ${p.first}" to p.second
        l.sortedBy { it.first.lowercase() }
    }
}

/**
 * Stereo reverb: early reflections + a dense tail (diffused input, combs with the exact feedback for the requested
 * decay time, allpasses) + optional distinct echoes. Input = the selected region only; same length as output.
 * The result is protected against clipping, so loud material does not distort.
 */
object ReverbEffect {
    private val COMBS = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val ALLPASS = intArrayOf(556, 441, 341, 225)
    private val EARLY = arrayOf(
        5.0f to 0.80f, 9.5f to 0.70f, 14.0f to 0.60f, 19.5f to 0.55f,
        27.0f to 0.45f, 36.0f to 0.38f, 47.0f to 0.30f
    )
    private val EARLY_NORM = 1f / sqrt(EARLY.sumOf { (it.second * it.second).toDouble() }).toFloat()

    /** The measured decay of the comb network is ~30 % shorter than the nominal value (damping). */
    private const val RT_COMP = 1.3f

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
    fun softLimitPublic(v: Float): Short = softLimit(v)

    internal fun softLimit(v: Float): Short {
        val a = abs(v)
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
        val rt60 = max(0.05f, p.rt60) * RT_COMP
        val spread = p.spread.coerceIn(0f, 1f)
        val size = p.size.coerceAtLeast(0.3f)

        val result = arrayOfNulls<FloatArray>(2)
        var peak = 0f

        for (ch in 0..1) {
            val x = FloatArray(n) { a.samples[it * 2 + ch] / 32768f }
            val wet = FloatArray(n)
            val spreadSamples = if (ch == 1) ((23f + 80f * spread) * rate).toInt() else 0

            // early reflections (energy normalised, so "early" is the level relative to the voice)
            if (p.early > 0f) {
                for ((ms, g) in EARLY) {
                    val d = (ms * max(size, 0.5f) * sr / 1000f * (if (ch == 1) 1f + 0.3f * spread else 1f)).toInt() + pre
                    for (i in d until n) wet[i] += x[i - d] * g * p.early * EARLY_NORM
                }
            }

            // late tail: diffused input -> combs (decay time) -> allpasses
            if (p.mix > 0f) {
                val tailIn = FloatArray(n) { x[it] }
                allpassInPlace(tailIn, max(4, (142 * rate).toInt() + spreadSamples), 0.7f)
                allpassInPlace(tailIn, max(4, (107 * rate).toInt() + spreadSamples), 0.7f)
                val tail = FloatArray(n)
                for ((ci, c) in COMBS.withIndex()) {
                    val sign = if (ci % 2 == 0) 1f else -1f
                    val d = max(8, (c * rate * size).toInt() + spreadSamples)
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
                        tail[i] += o * norm * sign
                        idx++
                        if (idx >= d) idx = 0
                    }
                }
                for (ap in ALLPASS) allpassInPlace(tail, max(4, (ap * rate).toInt() + spreadSamples), 0.5f)
                for (i in 0 until n) wet[i] += tail[i] * p.mix
            }

            // clarity: cut the muddy low end (~140 Hz); the darker the space, the lower the top end
            run {
                val hp = 1f / (1f + (2.0 * Math.PI * 140.0 / sr).toFloat())
                val fc = min(14000.0 - p.damping * 9000.0, sr * 0.45)
                val lpc = (1.0 - exp(-2.0 * Math.PI * fc / sr)).toFloat()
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

            // distinct, progressively muffled echoes (distance and walls)
            if (p.echoes.isNotEmpty() && p.echoLevel > 0f) {
                for (e in p.echoes) {
                    val d = (e.delayMs * p.echoScale * sr / 1000f * (if (ch == 1) 1f + 0.08f * spread else 1f)).toInt()
                    if (d <= 0 || d >= n) continue
                    val fc = min(max(800.0, 9000.0 * (1.0 - e.damp) + 800.0), sr * 0.45)
                    val lpc = (1.0 - exp(-2.0 * Math.PI * fc / sr)).toFloat()
                    val g = e.gain * p.echoLevel
                    var y = 0f
                    for (i in d until n) {
                        y += lpc * (x[i - d] * g - y)
                        wet[i] += y
                    }
                }
            }

            // final mix of this channel (fade the effect out at the end of the region)
            for (i in 0 until n) {
                val fade = if (i >= n - fadeN) (n - i).toFloat() / fadeN else 1f
                val v = a.samples[i * 2 + ch] * p.dry + wet[i] * fade * 32768f
                wet[i] = v
                val av = abs(v)
                if (av > peak) peak = av
            }
            result[ch] = wet
        }

        // loud material: lower the region a little instead of distorting it
        val limit = 31500f
        val s = if (peak > limit) limit / peak else 1f
        val ramp = max(1, min((sr * 0.03f).toInt(), n / 4))
        val out = ShortArray(n * 2)
        for (ch in 0..1) {
            val r = result[ch]!!
            for (i in 0 until n) {
                val gk = if (s < 1f) 1f - (1f - s) * min(1f, min((i + 1f) / ramp, (n - i).toFloat() / ramp)) else 1f
                out[i * 2 + ch] = softLimit(r[i] * gk)
            }
        }
        return PcmAudio(sr, 2, out)
    }
}
