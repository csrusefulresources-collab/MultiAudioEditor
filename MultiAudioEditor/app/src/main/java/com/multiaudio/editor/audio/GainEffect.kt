package com.multiaudio.editor.audio

import kotlin.math.pow

/** Volume change in dB for the whole audio or the selected part (+ amplifies, - lowers). */
object GainEffect {
    fun process(region: PcmAudio, db: Float): PcmAudio {
        val g = 10.0.pow(db / 20.0).toFloat()
        val s = region.samples
        val out = ShortArray(s.size)
        for (i in s.indices) out[i] = ReverbEffect.softLimit(s[i] * g)
        return PcmAudio(region.sampleRate, region.channels, out)
    }
}
