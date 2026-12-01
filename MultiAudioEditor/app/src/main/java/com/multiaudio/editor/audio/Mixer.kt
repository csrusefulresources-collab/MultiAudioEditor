package com.multiaudio.editor.audio

import kotlin.math.max
import kotlin.math.min

data class DuckPreset(val name: String, val attackMs: Int, val releaseMs: Int)

/** attack = how long the music takes to go down before the voice, release = how long to come back. */
object DuckPresets {
    val ALL = listOf(
        DuckPreset("Fast", 100, 200),
        DuckPreset("Slow", 1000, 2000),
        DuckPreset("Half Second Fade", 500, 500),
        DuckPreset("Fast Fading", 150, 800)
    )
}

class DuckParams(val gain: Float, val attackMs: Int, val releaseMs: Int)

/**
 * The MUSIC is the full-length bed (it plays normally from its very beginning).
 * The MAIN audio starts playing on top of it at [markerFrame] (a point on the music timeline).
 * Marker = 0 means both start together, i.e. the mix covers the whole main audio.
 * When [duck] is set, the music volume dips while the main audio is playing.
 */
class MixSource(
    val main: PcmAudio,
    val music: PcmAudio,
    val markerFrame: Int,
    val loop: Boolean,
    val duck: DuckParams?
) {
    val channels = main.channels
    val sampleRate = main.sampleRate
    val totalFrames = max(music.frames, markerFrame + main.frames)
    val attackFrames = if (duck == null) 0 else max(1, duck.attackMs * sampleRate / 1000)
    private val releaseFrames = if (duck == null) 0 else max(1, duck.releaseMs * sampleRate / 1000)

    private fun duckEnv(i: Int): Float {
        val d = duck ?: return 1f
        val vs = markerFrame
        val ve = markerFrame + main.frames
        return when {
            i >= vs && i < ve -> d.gain
            i < vs ->
                if (i >= vs - attackFrames)
                    1f - (1f - d.gain) * ((i - (vs - attackFrames)).toFloat() / attackFrames)
                else 1f
            else ->
                if (i < ve + releaseFrames)
                    d.gain + (1f - d.gain) * ((i - ve).toFloat() / releaseFrames)
                else 1f
        }
    }

    /** Writes [n] mixed frames starting at [startFrame] into [dst] (gains are read per call = live volume). */
    fun fill(startFrame: Int, n: Int, dst: ShortArray, musicGain: Float, audioGain: Float, dstOffset: Int = 0) {
        val ch = channels
        val mf = music.frames
        val af = main.frames
        for (k in 0 until n) {
            val i = startFrame + k
            val mi = when {
                mf == 0 -> -1
                i < mf -> i
                loop -> i % mf
                else -> -1
            }
            val ai = i - markerFrame
            val env = if (duck == null) 1f else duckEnv(i)
            for (c in 0 until ch) {
                var v = 0f
                if (mi >= 0) v += music.samples[mi * ch + c] * musicGain * env
                if (ai >= 0 && ai < af) v += main.samples[ai * ch + c] * audioGain
                dst[dstOffset + k * ch + c] = v.toInt().coerceIn(-32768, 32767).toShort()
            }
        }
    }

    fun render(musicGain: Float, audioGain: Float): PcmAudio {
        val out = ShortArray(totalFrames * channels)
        var f = 0
        while (f < totalFrames) {
            val n = min(65536, totalFrames - f)
            fill(f, n, out, musicGain, audioGain, f * channels)
            f += n
        }
        return PcmAudio(sampleRate, channels, out)
    }
}
