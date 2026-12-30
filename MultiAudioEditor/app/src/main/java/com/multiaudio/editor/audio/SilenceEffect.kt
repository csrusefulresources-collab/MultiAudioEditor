package com.multiaudio.editor.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Silence tools: remove silent parts (RMS or peak detection) and add silence. Both return stereo audio. */
object SilenceEffect {

    /**
     * Removes every silent run that is at least [minSilenceMs] long. [mode] = 0: a 10 ms window is silent when its
     * RMS level (average loudness) is under [thresholdDb]; 1: when its highest peak is under it; 2: both rules together (removes the most).
     * [keepMs] of silence is left in every removed run (half at each side) so the speech does not sound chopped.
     * If everything is silent the audio is returned unchanged.
     */
    fun remove(src: PcmAudio, mode: Int, thresholdDb: Float, minSilenceMs: Int, keepMs: Int): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val win = max(1, sr / 100)
        val windows = (n + win - 1) / win
        val thr = Math.pow(10.0, thresholdDb / 20.0)
        val silent = BooleanArray(windows)
        val s = a.samples
        for (w in 0 until windows) {
            val from = w * win
            val to = minOf(n, from + win)
            var acc = 0.0
            var pk = 0.0
            for (i in from until to) {
                for (c in 0..1) {
                    val v = s[i * 2 + c] / 32768.0
                    acc += v * v
                    val av = abs(v)
                    if (av > pk) pk = av
                }
            }
            val rms = sqrt(acc / ((to - from) * 2))
            silent[w] = when (mode) {
                0 -> rms < thr                  // RMS
                1 -> pk < thr                   // peak
                // both together (deepest): quiet by RMS, or a low peak up to 8 dB above the level (breath, room noise, hum)
                else -> rms < thr || pk < thr * 2.5
            }
        }
        val minWin = max(1, minSilenceMs / 10)
        val keepFrames = keepMs * sr / 1000
        val keepOut = BooleanArray(n)           // frames that stay
        java.util.Arrays.fill(keepOut, true)
        var w = 0
        var removedAny = false
        while (w < windows) {
            if (!silent[w]) { w++; continue }
            var e = w
            while (e < windows && silent[e]) e++
            if (e - w >= minWin) {
                val f0 = w * win
                val f1 = minOf(n, e * win)
                val len = f1 - f0
                val keepEach = minOf(keepFrames / 2, len / 2)
                val rs = f0 + keepEach
                val re = f1 - keepEach
                if (re > rs) { for (i in rs until re) keepOut[i] = false; removedAny = true }
            }
            w = e
        }
        if (!removedAny) return a
        var kept = 0
        for (b in keepOut) if (b) kept++
        if (kept == 0) return a
        val out = ShortArray(kept * 2)
        var o = 0
        for (i in 0 until n) if (keepOut[i]) { out[o++] = s[i * 2]; out[o++] = s[i * 2 + 1] }
        return PcmAudio(sr, 2, out)
    }

    /** [silenceMs] of silence is put before or after the audio (a fade of 2 ms keeps the join clean). */
    fun add(src: PcmAudio, silenceMs: Long, atEnd: Boolean): PcmAudio {
        val a = src.toStereo()
        val extra = (silenceMs * a.sampleRate / 1000L).toInt().coerceAtLeast(0)
        if (extra == 0) return a
        val out = ShortArray(a.samples.size + extra * 2)
        if (atEnd) System.arraycopy(a.samples, 0, out, 0, a.samples.size)
        else System.arraycopy(a.samples, 0, out, extra * 2, a.samples.size)
        return PcmAudio(a.sampleRate, 2, out)
    }

    fun db(v: Double): Double = 20.0 * log10(max(v, 1e-9))
}
