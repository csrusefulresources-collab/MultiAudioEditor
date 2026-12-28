package com.multiaudio.editor.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

class CrystallizeStyle(
    val name: String, val description: String,
    val bassDb: Float, val midDb: Float, val trebleDb: Float,
    val compression: Float, val saturation: Float, val exciter: Float, val bassHarm: Float
)

object CrystallizeStyles {
    val LIST = listOf(
        CrystallizeStyle("Natural", "Smooth, mellow, classic", 1.5f, 0f, -1f, 0.15f, 0.05f, 0.05f, 0f),
        CrystallizeStyle("Thump", "Versatile EDM", 6f, -2f, 3f, 0.45f, 0.20f, 0.25f, 0.30f),
        CrystallizeStyle("Amped", "Exaggerated rock", 3f, 4f, 4f, 0.55f, 0.55f, 0.30f, 0.10f),
        CrystallizeStyle("Lyric", "Vocal forward", -2f, 4f, 2f, 0.35f, 0.10f, 0.20f, 0f),
        CrystallizeStyle("Deep", "Powerful bass", 8f, -1f, -2f, 0.35f, 0.25f, 0.05f, 0.45f)
    )
}

internal class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, a0: Double, private val a1n: Double, private val a2n: Double) {
    private val a1 = a1n / a0
    private val a2 = a2n / a0
    private val nb0 = b0 / a0
    private val nb1 = b1 / a0
    private val nb2 = b2 / a0
    private var z1 = 0.0
    private var z2 = 0.0
    fun process(x: Double): Double {
        val y = nb0 * x + z1
        z1 = nb1 * x - a1 * y + z2
        z2 = nb2 * x - a2 * y
        return y
    }

    companion object {
        fun lowShelf(sr: Int, f: Double, gDb: Double): Biquad {
            val a = 10.0.pow(gDb / 40); val w = 2 * PI * f / sr; val cs = cos(w); val al = sin(w) / 2 * sqrt(2.0)
            val s = 2 * sqrt(a) * al
            return Biquad(a * ((a + 1) - (a - 1) * cs + s), 2 * a * ((a - 1) - (a + 1) * cs), a * ((a + 1) - (a - 1) * cs - s),
                (a + 1) + (a - 1) * cs + s, -2 * ((a - 1) + (a + 1) * cs), (a + 1) + (a - 1) * cs - s)
        }
        fun highShelf(sr: Int, f: Double, gDb: Double): Biquad {
            val a = 10.0.pow(gDb / 40); val w = 2 * PI * f / sr; val cs = cos(w); val al = sin(w) / 2 * sqrt(2.0)
            val s = 2 * sqrt(a) * al
            return Biquad(a * ((a + 1) + (a - 1) * cs + s), -2 * a * ((a - 1) + (a + 1) * cs), a * ((a + 1) + (a - 1) * cs - s),
                (a + 1) - (a - 1) * cs + s, 2 * ((a - 1) - (a + 1) * cs), (a + 1) - (a - 1) * cs - s)
        }
        fun peaking(sr: Int, f: Double, gDb: Double, q: Double): Biquad {
            val a = 10.0.pow(gDb / 40); val w = 2 * PI * f / sr; val al = sin(w) / (2 * q)
            return Biquad(1 + al * a, -2 * cos(w), 1 - al * a, 1 + al / a, -2 * cos(w), 1 - al / a)
        }
        fun highpass(sr: Int, f: Double, q: Double = 0.7071): Biquad {
            val w = 2 * PI * f / sr; val cs = cos(w); val al = sin(w) / (2 * q)
            return Biquad((1 + cs) / 2, -(1 + cs), (1 + cs) / 2, 1 + al, -2 * cs, 1 - al)
        }
        fun lowpass(sr: Int, f: Double, q: Double = 0.7071): Biquad {
            val w = 2 * PI * f / sr; val cs = cos(w); val al = sin(w) / (2 * q)
            return Biquad((1 - cs) / 2, 1 - cs, (1 - cs) / 2, 1 + al, -2 * cs, 1 - al)
        }
    }
}

/**
 * Crystallize Audio: noise removal (spectral subtraction) -> de-esser -> Bass/Mid/Treble EQ -> style character
 * (bass harmonics, saturation, exciter, compression) -> level match -> soft limit.
 * Returns stereo audio with the same length as the input.
 */
object CrystallizeEffect {

    fun process(
        src: PcmAudio, bassDb: Float, midDb: Float, trebleDb: Float, intensityPct: Float,
        noisePct: Float, sibilancePct: Float, style: CrystallizeStyle
    ): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val k = (intensityPct / 100f).coerceIn(0f, 1.5f)
        var ch = Array(2) { c -> FloatArray(n) { a.samples[it * 2 + c] / 32768f } }
        val inRms = rms(ch)

        if (noisePct > 0.5f) for (c in 0..1) ch[c] = denoise(ch[c], sr, noisePct / 100f)
        if (sibilancePct > 0.5f) for (c in 0..1) ch[c] = deEss(ch[c], sr, sibilancePct / 100f)

        // EQ
        for (c in 0..1) {
            val f = ch[c]
            val filters = ArrayList<Biquad>()
            if (bassDb != 0f) filters.add(Biquad.lowShelf(sr, 110.0, bassDb.toDouble()))
            if (midDb != 0f) filters.add(Biquad.peaking(sr, 1500.0, midDb.toDouble(), 0.7))
            if (trebleDb != 0f) filters.add(Biquad.highShelf(sr, 6000.0, trebleDb.toDouble()))
            if (filters.isNotEmpty()) for (i in 0 until n) {
                var x = f[i].toDouble()
                for (b in filters) x = b.process(x)
                f[i] = x.toFloat()
            }
        }

        // Character
        val bh = style.bassHarm * k
        val ex = style.exciter * k
        val sat = style.saturation * k
        if (bh > 0.01f || ex > 0.01f || sat > 0.01f) {
            for (c in 0..1) {
                val f = ch[c]
                val lp = Biquad.lowpass(sr, 140.0)
                val hp = Biquad.highpass(sr, 3500.0)
                val drive = 1f + 3f * sat
                for (i in 0 until n) {
                    val x = f[i]
                    var y = x
                    if (bh > 0.01f) {
                        val lo = lp.process(x.toDouble()).toFloat()
                        y += bh * 0.5f * (tanh(lo * 4f) - lo)   // adds harmonics so bass is audible on small speakers
                    }
                    if (ex > 0.01f) {
                        val hi = hp.process(x.toDouble()).toFloat()
                        y += ex * 0.6f * (tanh(hi * 3f))
                    }
                    if (sat > 0.01f) y = (tanh(y * drive) / tanh(drive)).toFloat() * (1f - 0.2f * sat) + y * 0.2f * sat
                    f[i] = y
                }
            }
        }
        val comp = (style.compression * k).coerceIn(0f, 1f)
        if (comp > 0.01f) compress(ch, sr, comp)

        // level match
        val outRms = rms(ch)
        var gain = if (outRms > 1e-6f && inRms > 1e-6f) inRms / outRms else 1f
        gain = gain.coerceIn(0.25f, 4f)
        val o = ShortArray(n * 2)
        for (i in 0 until n) {
            o[i * 2] = ReverbEffect.softLimit(ch[0][i] * gain * 32768f)
            o[i * 2 + 1] = ReverbEffect.softLimit(ch[1][i] * gain * 32768f)
        }
        return PcmAudio(sr, 2, o)
    }

    private fun rms(ch: Array<FloatArray>): Float {
        var s = 0.0
        var cnt = 0L
        for (c in ch) { for (v in c) s += (v * v).toDouble(); cnt += c.size }
        return if (cnt == 0L) 0f else sqrt(s / cnt).toFloat()
    }

    private fun compress(ch: Array<FloatArray>, sr: Int, amount: Float) {
        val n = ch[0].size
        val thr = 10f.pow(-(10f + 14f * amount) / 20f)
        val ratio = 1f + 5f * amount
        val att = exp(-1.0 / (0.005 * sr)).toFloat()
        val rel = exp(-1.0 / (0.12 * sr)).toFloat()
        var env = 0f
        var g = 1f
        for (i in 0 until n) {
            val p = max(abs(ch[0][i]), abs(ch[1][i]))
            env = if (p > env) att * env + (1 - att) * p else rel * env + (1 - rel) * p
            val target = if (env > thr) (thr * (env / thr).pow(1f / ratio)) / env else 1f
            g = if (target < g) att * g + (1 - att) * target else rel * g + (1 - rel) * target
            ch[0][i] *= g
            ch[1][i] *= g
        }
    }

    /** Sharp 's' / 'c' reduction: when the 4.5 kHz+ band is much louder than the whole signal, only that band is turned down. */
    private fun deEss(x: FloatArray, sr: Int, amount: Float): FloatArray {
        val n = x.size
        val hp1 = Biquad.highpass(sr, 4500.0)
        val hp2 = Biquad.highpass(sr, 4500.0)
        val maxRed = 3f + 15f * amount
        val minGain = 10f.pow(-maxRed / 20f)
        val att = exp(-1.0 / (0.001 * sr)).toFloat()
        val rel = exp(-1.0 / (0.03 * sr)).toFloat()
        val lowEnv = Biquad.lowpass(sr, 4000.0)
        var eh = 0f
        var el = 1e-4f
        var g = 1f
        val out = FloatArray(n)
        val thrRatio = 0.9f - 0.5f * amount
        for (i in 0 until n) {
            val v = x[i]
            val hi = hp1.process(v.toDouble()).toFloat()
            val lo = lowEnv.process(v.toDouble()).toFloat()
            val ah = abs(hi)
            eh = if (ah > eh) att * eh + (1 - att) * ah else rel * eh + (1 - rel) * ah
            val al = abs(lo)
            el = 0.999f * el + 0.001f * al + 1e-7f
            val ratio = eh / (el + 1e-4f)
            val target = if (ratio > thrRatio && eh > 0.005f) max(minGain, thrRatio / ratio) else 1f
            g = if (target < g) 0.5f * g + 0.5f * target else 0.995f * g + 0.005f * target
            val hi2 = hp2.process(v.toDouble()).toFloat()
            out[i] = v - hi2 * (1f - g)
        }
        return out
    }

    /** Spectral-subtraction noise removal. noise profile = quietest ~15 % of frames. */
    private fun denoise(x: FloatArray, sr: Int, amount: Float): FloatArray {
        val n = x.size
        val size = 2048
        val hop = 512
        if (n < size) return x
        val half = size / 2 + 1
        val win = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / size)).toFloat() }
        val frames = (n - size) / hop + 1
        val total = (frames - 1) * hop + size
        val mags = Array(frames) { FloatArray(half) }
        val re = DoubleArray(size)
        val im = DoubleArray(size)
        val phRe = Array(frames) { FloatArray(half) }
        val phIm = Array(frames) { FloatArray(half) }
        val energy = FloatArray(frames)
        for (f in 0 until frames) {
            val o = f * hop
            for (i in 0 until size) { re[i] = (x[o + i] * win[i]).toDouble(); im[i] = 0.0 }
            fft(re, im, false)
            var e = 0.0
            for (b in 0 until half) {
                val m = sqrt(re[b] * re[b] + im[b] * im[b])
                mags[f][b] = m.toFloat()
                if (m > 1e-12) { phRe[f][b] = (re[b] / m).toFloat(); phIm[f][b] = (im[b] / m).toFloat() } else { phRe[f][b] = 1f }
                e += m * m
            }
            energy[f] = e.toFloat()
        }
        val order = energy.indices.sortedBy { energy[it] }
        val cnt = max(3, (frames * 0.15f).toInt()).coerceAtMost(frames)
        val noise = FloatArray(half)
        for (j in 0 until cnt) { val f = order[j]; for (b in 0 until half) noise[b] += mags[f][b] / cnt }
        val alpha = 1f + 3f * amount
        val gMin = 10f.pow(-(8f + 22f * amount) / 20f)
        val prevG = FloatArray(half) { 1f }
        val outBuf = FloatArray(total + size)
        val norm = FloatArray(total + size)
        for (f in 0 until frames) {
            for (b in 0 until half) {
                val m = mags[f][b]
                var g = if (m > 1e-9f) max(gMin, (m - alpha * noise[b]) / m) else gMin
                g = if (g < prevG[b]) 0.4f * prevG[b] + 0.6f * g else 0.85f * prevG[b] + 0.15f * g
                prevG[b] = g
                val mm = m * g
                re[b] = (mm * phRe[f][b]).toDouble(); im[b] = (mm * phIm[f][b]).toDouble()
                if (b in 1 until size / 2) { re[size - b] = re[b]; im[size - b] = -im[b] }
            }
            im[0] = 0.0; im[size / 2] = 0.0
            fft(re, im, true)
            val o = f * hop
            for (i in 0 until size) { outBuf[o + i] += (re[i] * win[i]).toFloat(); norm[o + i] += win[i] * win[i] }
        }
        val out = FloatArray(n)
        for (i in 0 until n) {
            val d = norm[i]
            out[i] = if (i < total && d > 1e-3f) outBuf[i] / d else x[i]
        }
        return out
    }

    private fun fft(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * (if (inverse) 1 else -1)
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}
