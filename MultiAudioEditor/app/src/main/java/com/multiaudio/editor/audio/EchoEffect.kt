package com.multiaudio.editor.audio

import kotlin.math.max
import kotlin.math.min

data class EchoParams(
    val delayLeftMs: Int,
    val delayRightMs: Int,
    val feedback: Float,
    val mix: Float,
    val pingPong: Boolean = false
)

class EchoPreset(
    val name: String, val echoes: Int, val delay: Float, val volumeDb: Float, val feedbackDb: Float, val stereo: Boolean
)

object EchoPresets {
    /** The presets of Effects > Echo; Live Recording uses the very same list. */
    val LIST = listOf(
        EchoPreset("Stereo echoes", 6, 0.5f, -6f, -60f, true),
        EchoPreset("Short stereo echoes", 8, 0.1f, -3f, -60f, true),
        EchoPreset("Short echo", 3, 0.1f, -6f, -14f, false),
        EchoPreset("Medium echo", 4, 0.35f, -4.4f, -7f, false),
        EchoPreset("Custom echo", 4, 0.3f, -8f, -20f, false)
    )

    /** Crisp slap-back: one short delay (100 ms) on both sides, few quiet repeats. */
    val SHORT = EchoParams(100, 100, 0.20f, 0.50f)
    /** Unchanged. */
    val MEDIUM = EchoParams(350, 385, 0.45f, 0.60f)
    /** Clean ping-pong: echoes alternate left, right, left ... with the same spacing and a clear separation. */
    val STEREO = EchoParams(280, 280, 0.50f, 0.60f, pingPong = true)
}

/**
 * Echo on a region. The input is the region only; the output has the SAME length, so the
 * effect never leaks outside the selected part. Always rendered in stereo.
 */
object EchoEffect {

    fun process(src: PcmAudio, p: EchoParams): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val s = a.samples
        val dL = max(1, p.delayLeftMs * sr / 1000)
        val dR = max(1, p.delayRightMs * sr / 1000)
        val fb = p.feedback
        val yL = FloatArray(n)
        val yR = FloatArray(n)

        for (i in 0 until n) {
            val j = i - dL
            val k = i - dR
            if (p.pingPong) {
                val xl = if (j >= 0) (s[j * 2] + s[j * 2 + 1]) * 0.5f / 32768f else 0f
                val fl = if (j >= 0) yR[j] else 0f
                val fr = if (k >= 0) yL[k] else 0f
                yL[i] = xl + fb * fl
                yR[i] = fb * fr
            } else {
                val xl = if (j >= 0) s[j * 2] / 32768f else 0f
                val xr = if (k >= 0) s[k * 2 + 1] / 32768f else 0f
                val fl = if (j >= 0) yL[j] else 0f
                val fr = if (k >= 0) yR[k] else 0f
                yL[i] = xl + fb * fl
                yR[i] = xr + fb * fr
            }
        }

        val out = s.copyOf()
        val fadeN = max(1, min((sr * 0.03f).toInt(), n / 4))
        for (i in 0 until n) {
            val fade = if (i >= n - fadeN) (n - i).toFloat() / fadeN else 1f
            val g = fade * p.mix * 32768f
            out[i * 2] = ReverbEffect.softLimit(out[i * 2] + yL[i] * g)
            out[i * 2 + 1] = ReverbEffect.softLimit(out[i * 2 + 1] + yR[i] * g)
        }
        return PcmAudio(sr, 2, out)
    }

    /**
     * GoldWave style echo: [echoes] repeats, [delaySec] apart, every repeat [volumeDb] quieter than the one before,
     * plus a feedback loop at [feedbackDb]. With [stereo] the repeats alternate between left and right.
     * Output length = input length.
     */
    fun processMulti(src: PcmAudio, echoes: Int, delaySec: Float, volumeDb: Float, feedbackDb: Float, stereo: Boolean): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val s = a.samples
        val d = max(1, (delaySec * sr).toInt())
        val vol = Math.pow(10.0, volumeDb / 20.0).toFloat()
        val fb = Math.pow(10.0, feedbackDb / 20.0).toFloat()
        val yL = FloatArray(n)
        val yR = FloatArray(n)
        var g = 1f
        for (k in 1..max(1, echoes)) {
            g *= vol
            val off = k * d
            if (off >= n) break
            val oddK = k % 2 == 1
            for (i in off until n) {
                val j = i - off
                val l = s[j * 2] / 32768f
                val r = s[j * 2 + 1] / 32768f
                if (stereo) {
                    val m = (l + r) * 0.5f
                    if (oddK) { yL[i] += m * g; yR[i] += m * g * 0.3f }
                    else { yR[i] += m * g; yL[i] += m * g * 0.3f }
                } else {
                    yL[i] += l * g
                    yR[i] += r * g
                }
            }
        }
        if (fb > 0.002f) {
            for (i in d until n) { yL[i] += fb * yL[i - d]; yR[i] += fb * yR[i - d] }
        }
        val out = s.copyOf()
        val fadeN = max(1, min((sr * 0.03f).toInt(), n / 4))
        for (i in 0 until n) {
            val fade = if (i >= n - fadeN) (n - i).toFloat() / fadeN else 1f
            out[i * 2] = ReverbEffect.softLimit(out[i * 2] + yL[i] * 32768f * fade)
            out[i * 2 + 1] = ReverbEffect.softLimit(out[i * 2 + 1] + yR[i] * 32768f * fade)
        }
        return PcmAudio(sr, 2, out)
    }
}
