package com.multiaudio.editor.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class FlangerPreset(
    val name: String, val rateHz: Float, val delayMs: Float, val depthMs: Float,
    val feedbackPct: Float, val mixPct: Float, val stereo: Boolean
)

object FlangerPresets {
    val LIST = listOf(
        FlangerPreset("Classic flanger", 0.25f, 1.0f, 2.0f, 55f, 50f, true),
        FlangerPreset("Jet sweep", 0.1f, 0.5f, 4.0f, 80f, 60f, true),
        FlangerPreset("Slow sweep", 0.07f, 1.0f, 3.0f, 45f, 50f, true),
        FlangerPreset("Metallic", 1.5f, 0.3f, 0.8f, 85f, 55f, false),
        FlangerPreset("Subtle", 0.4f, 1.5f, 1.0f, 25f, 35f, true),
        FlangerPreset("Custom flanger", 0.5f, 1.0f, 2.0f, 50f, 50f, true)
    )
}

/**
 * Flanger: a very short delay (0.1 - 10 ms) that is swept by a slow LFO and mixed with the original, with feedback.
 * Output length = input length (the effect never goes beyond the selected part). Always stereo.
 */
object FlangerEffect {
    fun process(
        src: PcmAudio, rateHz: Float, delayMs: Float, depthMs: Float, feedbackPct: Float, mixPct: Float, stereo: Boolean
    ): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val s = a.samples
        val fb = (feedbackPct / 100f).coerceIn(-0.95f, 0.95f)
        val mix = (mixPct / 100f).coerceIn(0f, 1f)
        val maxD = ((delayMs + depthMs) * sr / 1000f).toInt() + 4
        val len = maxD + 2
        val buf = Array(2) { FloatArray(len) }
        var w = 0
        val out = ShortArray(s.size)
        val twoPiR = (2.0 * PI * rateHz / sr)
        val norm = 1f / (1f + 0.6f * mix)
        for (i in 0 until n) {
            for (c in 0..1) {
                val x = s[i * 2 + c] / 32768f
                val ph = twoPiR * i + (if (c == 1 && stereo) PI / 2 else 0.0)
                val d = ((delayMs + depthMs * 0.5f * (1.0 + sin(ph))) * sr / 1000.0).toFloat().coerceIn(1f, (len - 3).toFloat())
                val di = d.toInt()
                val fr = d - di
                val b = buf[c]
                var i0 = w - di; if (i0 < 0) i0 += len
                var i1 = i0 - 1; if (i1 < 0) i1 += len
                val del = b[i0] * (1f - fr) + b[i1] * fr
                var wr = x + fb * del
                if (wr > 4f) wr = 4f else if (wr < -4f) wr = -4f
                b[w] = wr
                out[i * 2 + c] = ReverbEffect.softLimit((x + mix * 0.8f * del) * norm * 32768f)
            }
            w++; if (w >= len) w = 0
        }
        return PcmAudio(sr, 2, out)
    }
}

class ChorusPreset(
    val name: String, val voices: Int, val delayMs: Float, val depthMs: Float,
    val rateHz: Float, val mixPct: Float, val spread: Boolean
)

object ChorusPresets {
    val LIST = listOf(
        ChorusPreset("Classic chorus", 3, 20f, 3f, 0.8f, 50f, true),
        ChorusPreset("Lush wide chorus", 5, 26f, 5f, 0.5f, 60f, true),
        ChorusPreset("Subtle chorus", 2, 16f, 1.5f, 0.6f, 30f, true),
        ChorusPreset("Ensemble", 6, 30f, 6f, 0.35f, 65f, true),
        ChorusPreset("Vibrato", 1, 10f, 4f, 5f, 100f, false),
        ChorusPreset("Custom chorus", 3, 20f, 3f, 1f, 50f, true)
    )
}

/**
 * Chorus: several slightly detuned copies (each with its own slowly moving short delay) mixed with the original.
 * With [spread] the voices are placed from left to right. Output length = input length, always stereo.
 */
object ChorusEffect {
    fun process(
        src: PcmAudio, voices: Int, delayMs: Float, depthMs: Float, rateHz: Float, mixPct: Float, spread: Boolean
    ): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val s = a.samples
        val v = voices.coerceIn(1, 8)
        val mix = (mixPct / 100f).coerceIn(0f, 1f)
        val maxD = ((delayMs * 1.2f + depthMs) * sr / 1000f).toInt() + 8
        val len = maxD + 2
        val buf = Array(2) { FloatArray(len) }
        val phase = DoubleArray(v) { 2.0 * PI * it / v }
        val rate = DoubleArray(v) { rateHz * (0.85 + 0.3 * (if (v == 1) 0.5 else it.toDouble() / (v - 1))) }
        val baseDelay = FloatArray(v) { delayMs * (0.85f + 0.3f * (if (v == 1) 0.5f else it.toFloat() / (v - 1))) }
        val gl = FloatArray(v)
        val gr = FloatArray(v)
        for (k in 0 until v) {
            val p = if (spread && v > 1) k.toDouble() / (v - 1) else 0.5
            gl[k] = (cos(p * PI / 2) * sqrt(2.0)).toFloat()
            gr[k] = (sin(p * PI / 2) * sqrt(2.0)).toFloat()
        }
        val wetGain = mix / sqrt(v.toFloat())
        val out = ShortArray(s.size)
        var w = 0
        for (i in 0 until n) {
            val xl = s[i * 2] / 32768f
            val xr = s[i * 2 + 1] / 32768f
            buf[0][w] = xl
            buf[1][w] = xr
            var wl = 0f
            var wr = 0f
            for (k in 0 until v) {
                val d = (baseDelay[k] + depthMs * sin(2.0 * PI * rate[k] * i / sr + phase[k]).toFloat()) * sr / 1000f
                val dd = d.coerceIn(1f, (len - 3).toFloat())
                val di = dd.toInt()
                val fr = dd - di
                var i0 = w - di; if (i0 < 0) i0 += len
                var i1 = i0 - 1; if (i1 < 0) i1 += len
                val vl = buf[0][i0] * (1f - fr) + buf[0][i1] * fr
                val vr = buf[1][i0] * (1f - fr) + buf[1][i1] * fr
                wl += vl * gl[k]
                wr += vr * gr[k]
            }
            val norm = 1f / (1f + 0.5f * mix)
            out[i * 2] = ReverbEffect.softLimit((xl + wl * wetGain) * norm * 32768f)
            out[i * 2 + 1] = ReverbEffect.softLimit((xr + wr * wetGain) * norm * 32768f)
            w++; if (w >= len) w = 0
        }
        return PcmAudio(sr, 2, out)
    }
}
