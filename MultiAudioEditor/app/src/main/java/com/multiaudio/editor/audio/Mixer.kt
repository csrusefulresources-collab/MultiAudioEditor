package com.multiaudio.editor.audio

import kotlin.math.max
import kotlin.math.min

/**
 * musicStartMs : the point INSIDE the music file where the music starts playing
 * loop         : repeat the music (from musicStartMs) until the region ends
 * musicGain / audioGain : 1 + percent/100  (percent range -40..100)
 */
data class MixParams(
    val musicStartMs: Long,
    val loop: Boolean,
    val musicGain: Float,
    val audioGain: Float
)

object Mixer {

    /** [target] is the selected region only. Output has the same length/format. */
    fun process(target: PcmAudio, musicSrc: PcmAudio, p: MixParams): PcmAudio {
        val ch = target.channels
        val n = target.frames
        val music = musicSrc.convertTo(target.sampleRate, ch)
        val startFrame = music.msToFrame(p.musicStartMs)
        val segLen = music.frames - startFrame
        val fadeN = max(1, min((target.sampleRate * 0.02f).toInt(), n / 4))
        val out = ShortArray(target.samples.size)

        for (i in 0 until n) {
            val mi = when {
                segLen <= 0 -> -1
                i < segLen -> startFrame + i
                p.loop -> startFrame + (i % segLen)
                else -> -1
            }
            val fade = when {
                i < fadeN -> (i + 1).toFloat() / fadeN
                i >= n - fadeN -> (n - i).toFloat() / fadeN
                else -> 1f
            }
            for (c in 0 until ch) {
                val t = target.samples[i * ch + c] * p.audioGain
                val m = if (mi >= 0) music.samples[mi * ch + c] * p.musicGain * fade else 0f
                out[i * ch + c] = (t + m).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return PcmAudio(target.sampleRate, ch, out)
    }
}
