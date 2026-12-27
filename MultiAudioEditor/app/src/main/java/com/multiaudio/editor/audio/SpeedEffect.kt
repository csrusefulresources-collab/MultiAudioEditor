package com.multiaudio.editor.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Playback speed 0.5x to 4.0x without changing the pitch (WSOLA time stretching: overlapping Hann windows whose
 * positions are aligned by cross-correlation, so the voice keeps its tone and only gets faster or slower).
 */
object SpeedEffect {

    const val MIN = 0.5f
    const val MAX = 4.0f

    fun process(region: PcmAudio, speedIn: Float, onProgress: (Float) -> Unit = {}): PcmAudio {
        val speed = speedIn.coerceIn(MIN, MAX)
        val ch = region.channels
        val sr = region.sampleRate
        val n = region.frames
        if (n == 0) return region
        if (kotlin.math.abs(speed - 1f) < 0.001f) return region

        val outFrames = max(1, (n / speed).toInt())
        if (outFrames.toLong() * ch > 300_000_000L) throw IllegalStateException("The selected part is too long for this speed.")
        val win = max(256, (sr * 0.046).toInt()) and 1.inv()
        val hs = win / 2
        if (n < win * 2) {
            // tiny part: plain resampling (the pitch changes a little, the part is too short to stretch)
            return resample(region, outFrames)
        }
        val tol = max(16, (sr * 0.010).toInt())
        val src = region.samples

        val guide = FloatArray(n)
        for (i in 0 until n) {
            var s = 0
            for (c in 0 until ch) s += src[i * ch + c]
            guide[i] = s.toFloat() / ch
        }
        val hann = FloatArray(win) { (0.5 - 0.5 * cos(2.0 * PI * it / win)).toFloat() }

        val out = ShortArray(outFrames * ch)
        val acc = FloatArray(win * ch)
        var prevStart = 0
        var t = 0
        var outPos = 0
        val frames = outFrames / hs + 2
        while (outPos < outFrames) {
            val nominal = (t.toLong() * hs * speed).toInt()
            var start = nominal
            if (t > 0) {
                // best position near the nominal one: it must continue the previous frame smoothly
                val ref = prevStart + hs
                var best = -Float.MAX_VALUE
                var bestS = nominal.coerceIn(0, max(0, n - hs - 1))
                val lo = max(0, nominal - tol)
                val hi = min(n - hs - 1, nominal + tol)
                var cand = lo
                while (cand <= hi) {
                    var dot = 0f
                    var e = 1e-3f
                    var i = 0
                    while (i < hs) {
                        val a = guide[cand + i]
                        val b = if (ref + i < n) guide[ref + i] else 0f
                        dot += a * b
                        e += a * a
                        i += 8
                    }
                    val score = dot / sqrt(e)
                    if (score > best) { best = score; bestS = cand }
                    cand += 4
                }
                start = bestS
            }
            for (i in 0 until win) {
                val si = start + i
                if (si >= n) break
                val w = hann[i]
                for (c in 0 until ch) acc[i * ch + c] += src[si * ch + c] * w
            }
            prevStart = start
            // the first half is final now: write it out
            val cnt = min(hs, outFrames - outPos)
            for (i in 0 until cnt) for (c in 0 until ch) out[(outPos + i) * ch + c] = ReverbEffect.softLimit(acc[i * ch + c])
            outPos += cnt
            System.arraycopy(acc, hs * ch, acc, 0, hs * ch)
            java.util.Arrays.fill(acc, hs * ch, win * ch, 0f)
            t++
            if (t % 64 == 0) onProgress(min(1f, t.toFloat() / frames))
        }
        return PcmAudio(sr, ch, out)
    }

    private fun resample(a: PcmAudio, outFrames: Int): PcmAudio {
        val ch = a.channels
        val out = ShortArray(outFrames * ch)
        val ratio = a.frames.toDouble() / outFrames
        for (i in 0 until outFrames) {
            val p = i * ratio
            val i0 = p.toInt().coerceIn(0, a.frames - 1)
            val i1 = min(a.frames - 1, i0 + 1)
            val f = (p - i0).toFloat()
            for (c in 0 until ch) out[i * ch + c] = (a.samples[i0 * ch + c] * (1 - f) + a.samples[i1 * ch + c] * f).toInt().toShort()
        }
        return PcmAudio(a.sampleRate, ch, out)
    }
}
