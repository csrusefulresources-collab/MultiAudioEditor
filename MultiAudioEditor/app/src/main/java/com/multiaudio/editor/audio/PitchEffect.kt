package com.multiaudio.editor.audio

import kotlin.math.floor
import kotlin.math.pow

/**
 * Pitch Control: changes only the pitch, not the speed. The audio is resampled by the pitch ratio (pitch and
 * speed change together), then time-stretched back to the original length with WSOLA ([SpeedEffect]).
 */
object PitchEffect {
    const val MIN_SEMITONES = -12f
    const val MAX_SEMITONES = 12f

    fun process(region: PcmAudio, semitones: Float): PcmAudio {
        val n = region.frames
        if (n == 0 || kotlin.math.abs(semitones) < 0.01f) return region
        val ratio = 2.0.pow(semitones.coerceIn(MIN_SEMITONES, MAX_SEMITONES) / 12.0)
        val ch = region.channels
        val outFrames = kotlin.math.max(1, (n / ratio).toInt())
        val src = region.samples
        val tmp = ShortArray(outFrames * ch)
        for (i in 0 until outFrames) {
            val pos = i * ratio
            val i0 = floor(pos).toInt()
            val f = (pos - i0).toFloat()
            val i1 = kotlin.math.min(i0 + 1, n - 1)
            val a = kotlin.math.min(i0, n - 1)
            for (c in 0 until ch) {
                val x0 = src[a * ch + c].toFloat()
                val x1 = src[i1 * ch + c].toFloat()
                tmp[i * ch + c] = (x0 + (x1 - x0) * f).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        val shifted = PcmAudio(region.sampleRate, ch, tmp)
        // the stretch restores the original length: speed = 1 / ratio (0.5 .. 2.0 for +-12 semitones)
        val stretched = SpeedEffect.process(shifted, (1.0 / ratio).toFloat())
        // exactly the original length (the stretch can be a few frames off)
        val out = ShortArray(n * ch)
        System.arraycopy(stretched.samples, 0, out, 0, kotlin.math.min(out.size, stretched.samples.size))
        return PcmAudio(region.sampleRate, ch, out)
    }
}
