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

object EchoPresets {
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
            out[i * 2] = (out[i * 2] + yL[i] * g).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (out[i * 2 + 1] + yR[i] * g).toInt().coerceIn(-32768, 32767).toShort()
        }
        return PcmAudio(sr, 2, out)
    }
}
