package com.multiaudio.editor.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class FlangerPreset(
    val name: String, val rateHz: Float, val delayMs: Float, val depthMs: Float,
    val feedbackPct: Float, val mixPct: Float, val stereo: Boolean
)

object FlangerPresets {
    // a flanger is a short comb filter with feedback: a metallic "jet" sweep (clearly different from a chorus)
    val LIST = listOf(
        FlangerPreset("Classic flanger", 0.3f, 0.8f, 4.0f, 70f, 60f, true),
        FlangerPreset("Jet sweep", 0.1f, 0.3f, 6.0f, 85f, 65f, true),
        FlangerPreset("Slow whoosh", 0.05f, 0.5f, 5.0f, 60f, 60f, true),
        FlangerPreset("Metallic ring", 2.0f, 0.2f, 1.5f, 88f, 60f, false),
        FlangerPreset("Inverted (hollow)", 0.25f, 0.8f, 3.5f, -70f, 60f, true),
        FlangerPreset("Fast wobble", 4.0f, 0.5f, 1.2f, 50f, 55f, true),
        FlangerPreset("Subtle flanger", 0.4f, 1.0f, 2.0f, 35f, 40f, true),
        FlangerPreset("Custom flanger", 0.5f, 1.0f, 3.0f, 60f, 55f, true)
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
    // a chorus has NO feedback and longer delays: several thick, detuned copies of the voice
    val LIST = listOf(
        ChorusPreset("Classic chorus", 3, 22f, 4f, 0.8f, 50f, true),
        ChorusPreset("Lush wide chorus", 5, 28f, 6f, 0.5f, 60f, true),
        ChorusPreset("Subtle chorus", 2, 18f, 2f, 0.6f, 35f, true),
        ChorusPreset("Ensemble (choir)", 6, 32f, 7f, 0.35f, 70f, true),
        ChorusPreset("Vocal doubler", 2, 30f, 2.5f, 0.3f, 50f, true),
        ChorusPreset("80s wide", 4, 24f, 6f, 0.6f, 70f, true),
        ChorusPreset("Dreamy slow", 4, 38f, 9f, 0.15f, 65f, true),
        ChorusPreset("Shimmer", 6, 20f, 3.5f, 2.5f, 55f, true),
        ChorusPreset("Tape wobble", 1, 14f, 3f, 1.8f, 100f, false),
        ChorusPreset("Vibrato", 1, 10f, 4f, 5f, 100f, false),
        ChorusPreset("Custom chorus", 3, 22f, 4f, 1f, 50f, true)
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
        // every voice is a separately DETUNED copy (a real pitch shifter made of two cross-faded moving delay taps) plus its
        // own slow delay modulation, so 2 - 8 voices really sound like 2 - 8 singers and not like one voice
        val winMs = 28f
        val win = winMs * sr / 1000f
        val maxD = ((delayMs * 1.2f + depthMs) * sr / 1000f + win).toInt() + 8
        val len = maxD + 2
        val buf = Array(2) { FloatArray(len) }
        val phase = DoubleArray(v) { 2.0 * PI * it / v }
        val rate = DoubleArray(v) { rateHz * (0.8 + 0.4 * (if (v == 1) 0.5 else it.toDouble() / (v - 1))) }
        val baseDelay = FloatArray(v) { delayMs * (0.6f + 0.8f * (if (v == 1) 0.5f else it.toFloat() / (v - 1))) }
        val stepCents = (5f + depthMs * 1.2f).coerceAtMost(24f)
        val ratio = DoubleArray(v) { Math.pow(2.0, ((it - (v - 1) / 2.0) * stepCents) / 1200.0) }
        val sp = DoubleArray(v) { (it * 0.37) % 1.0 }          // saw phase of the pitch shifter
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
        val maxRead = (len - 3).toFloat()
        for (i in 0 until n) {
            val xl = s[i * 2] / 32768f
            val xr = s[i * 2 + 1] / 32768f
            buf[0][w] = xl
            buf[1][w] = xr
            var wl = 0f
            var wr = 0f
            for (k in 0 until v) {
                val lfo = 0.65 * sin(2.0 * PI * rate[k] * i / sr + phase[k]) + 0.35 * sin(2.0 * PI * rate[k] * 1.37 * i / sr + phase[k] * 2.1)
                val baseD = (baseDelay[k] + depthMs * 0.5f * lfo.toFloat()) * sr / 1000f
                var p = sp[k] + (1.0 - ratio[k]) / win
                p -= Math.floor(p)
                sp[k] = p
                val pb = (p + 0.5) % 1.0
                val wA = (1.0 - abs(2.0 * p - 1.0)).toFloat()
                val wB = (1.0 - abs(2.0 * pb - 1.0)).toFloat()
                var tl = 0f
                var tr = 0f
                for (tap in 0..1) {
                    val ph = if (tap == 0) p else pb
                    val wt = if (tap == 0) wA else wB
                    val dd = (baseD + (ph * win).toFloat()).coerceIn(1f, maxRead)
                    val di = dd.toInt()
                    val fr = dd - di
                    var i0 = w - di; if (i0 < 0) i0 += len
                    var i1 = i0 - 1; if (i1 < 0) i1 += len
                    tl += (buf[0][i0] * (1f - fr) + buf[0][i1] * fr) * wt
                    tr += (buf[1][i0] * (1f - fr) + buf[1][i1] * fr) * wt
                }
                wl += tl * gl[k]
                wr += tr * gr[k]
            }
            val norm = 1f / (1f + 0.5f * mix)
            out[i * 2] = ReverbEffect.softLimit((xl + wl * wetGain) * norm * 32768f)
            out[i * 2 + 1] = ReverbEffect.softLimit((xr + wr * wetGain) * norm * 32768f)
            w++; if (w >= len) w = 0
        }
        return PcmAudio(sr, 2, out)
    }
}
