package com.multiaudio.editor.audio

import kotlin.math.max

/**
 * Stereo Converter: turns mono (or a narrow stereo) into stereo. The middle signal is kept and a delayed copy is added
 * with opposite signs to the left and right channel (L = mid + a*d, R = mid - a*d), so the stereo width grows with
 * [level] while the sum L + R stays the original mono sound.
 *  level 0.0 = mono, ~0.3 Low (mostly centered), ~0.6 Medium (balanced), 1.0 High (full left / right).
 */
object StereoEffect {
    val PRESETS = listOf("Low" to 0.3f, "Medium" to 0.6f, "High" to 1.0f)

    fun process(region: PcmAudio, level: Float): PcmAudio {
        val a = region.toStereo()
        val n = a.frames
        val src = a.samples
        val w = level.coerceIn(0f, 1f)
        val dly = max(1, (a.sampleRate * 0.017f).toInt())
        val k = 0.9f * w
        val norm = 1f / (1f + k)
        val out = ShortArray(n * 2)
        for (i in 0 until n) {
            val mid = (src[i * 2] + src[i * 2 + 1]) * 0.5f
            val j = i - dly
            val d = if (j >= 0) (src[j * 2] + src[j * 2 + 1]) * 0.5f else 0f
            out[i * 2] = ReverbEffect.softLimit((mid + k * d) * norm)
            out[i * 2 + 1] = ReverbEffect.softLimit((mid - k * d) * norm)
        }
        return PcmAudio(a.sampleRate, 2, out)
    }
}
