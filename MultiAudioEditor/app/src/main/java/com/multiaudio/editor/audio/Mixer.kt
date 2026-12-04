package com.multiaudio.editor.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Ducking preset. attack = how early / fast the music goes down when the voice starts,
 * hold = how long it stays down after the last speech, release = how slowly the music fades back in.
 * amount = default percentage the music is lowered by while the voice is speaking.
 */
data class DuckPreset(val name: String, val attackMs: Int, val releaseMs: Int, val holdMs: Int, val amount: Int)

object DuckPresets {
    val ALL = listOf(
        DuckPreset("Fast", 30, 250, 150, 70),
        DuckPreset("Slow", 300, 1200, 400, 70),
        DuckPreset("Half Second Fade", 500, 500, 300, 70),
        DuckPreset("Fast Fading", 100, 800, 200, 75),
        DuckPreset("Voice Over (Balanced)", 150, 700, 300, 65),
        DuckPreset("Podcast (Gentle)", 200, 1000, 500, 50),
        DuckPreset("Strong Dip", 40, 400, 200, 85),
        DuckPreset("Long Smooth Fade", 800, 2000, 600, 70)
    )
}

class DuckParams(val gain: Float, val attackMs: Int, val releaseMs: Int, val holdMs: Int)

/** Volume sliders: -50 = mute, 0 = balanced default, +100 = about +10 dB. Same curve for audio and music. */
object VolumeCurve {
    const val MUSIC_BASE = 0.30f   // music is light at 0
    const val AUDIO_BASE = 1.00f

    fun gain(v: Int, base: Float): Float {
        if (v <= -50) return 0f
        val db = if (v <= 0) v * 0.6f else v * 0.10f
        val g = base * Math.pow(10.0, db / 20.0).toFloat()
        // short ramp from silence so the slider is smooth near the mute end
        return if (v < -45) g * ((v + 50) / 5f) else g
    }
}

/** Voice-activity driven ducking envelope: the music goes down while the voice speaks and fades back in on silence. */
object Ducking {
    const val BLOCK = 64

    fun envelope(voice: PcmAudio, voiceStartFrame: Int, totalFrames: Int, d: DuckParams): FloatArray {
        val sr = voice.sampleRate
        val ch = voice.channels
        val nb = (totalFrames + BLOCK - 1) / BLOCK + 2
        val level = FloatArray(nb)
        var peak = 0f
        for (b in 0 until nb) {
            val s = max(b * BLOCK - voiceStartFrame, 0)
            val e = min(b * BLOCK - voiceStartFrame + BLOCK, voice.frames)
            var m = 0
            var i = s
            while (i < e) {
                for (c in 0 until ch) {
                    val v = abs(voice.samples[i * ch + c].toInt())
                    if (v > m) m = v
                }
                i++
            }
            level[b] = m / 32768f
            if (level[b] > peak) peak = level[b]
        }
        val thr = max(peak * 0.03f, 0.002f)
        val holdB = max(1, d.holdMs * sr / 1000 / BLOCK)
        val atkB = max(1, d.attackMs * sr / 1000 / BLOCK)
        val relB = max(1, d.releaseMs * sr / 1000 / BLOCK)

        val target = BooleanArray(nb)
        var cnt = 0
        for (b in 0 until nb) {
            val active = level[b] > thr
            if (active) cnt = holdB else if (cnt > 0) cnt--
            target[b] = active || cnt > 0
        }
        var ahead = 0   // look-ahead: start lowering the music before the voice begins
        for (b in nb - 1 downTo 0) {
            if (target[b]) ahead = atkB
            else if (ahead > 0) { target[b] = true; ahead-- }
        }
        val depth = 1f - d.gain
        val env = FloatArray(nb)
        var cur = 1f
        for (b in 0 until nb) {
            cur = if (target[b]) max(d.gain, cur - depth / atkB) else min(1f, cur + depth / relB)
            env[b] = cur
        }
        return env
    }
}

/**
 * Mixes music and a main audio.
 *  - markerFrame : output frame where the main audio starts
 *  - musicOffset : frame of the music that plays at output frame 0
 *  - loop        : repeat the music (from musicOffset) when it ends
 *  - duckEnv     : optional music gain envelope (one value per Ducking.BLOCK output frames)
 */
class MixSource(
    val main: PcmAudio,
    val music: PcmAudio,
    val markerFrame: Int,
    val loop: Boolean,
    private val duckEnv: FloatArray?,
    private val musicOffset: Int,
    val totalFrames: Int,
    private val edgeFadeFrames: Int,
    val leadFrames: Int
) {
    val channels = main.channels
    val sampleRate = main.sampleRate

    /** Writes [n] mixed frames starting at [startFrame] into [dst]. Gains are passed per call (live volume). */
    fun fill(startFrame: Int, n: Int, dst: ShortArray, musicGain: Float, audioGain: Float, dstOffset: Int = 0) {
        val ch = channels
        val mf = music.frames
        val af = main.frames
        val segLen = mf - musicOffset
        for (k in 0 until n) {
            val i = startFrame + k
            val mi = when {
                segLen <= 0 -> -1
                i < segLen -> musicOffset + i
                loop -> musicOffset + i % segLen
                else -> -1
            }
            val ai = i - markerFrame
            var mg = musicGain
            if (duckEnv != null) mg *= duckEnv[i / Ducking.BLOCK]
            if (edgeFadeFrames > 0) {
                val f1 = (i + 1).toFloat() / edgeFadeFrames
                val f2 = (totalFrames - i).toFloat() / edgeFadeFrames
                mg *= min(1f, min(f1, f2))
            }
            for (c in 0 until ch) {
                var v = 0f
                if (mi >= 0) v += music.samples[mi * ch + c] * mg
                if (ai in 0 until af) v += main.samples[ai * ch + c] * audioGain
                dst[dstOffset + k * ch + c] = softClip(v)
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

    private fun softClip(v: Float): Short {
        val a = abs(v)
        if (a <= 29491f) return v.toInt().toShort()
        val t = (a - 29491f) / 3276f
        val o = 29491f + 3276f * (t / (1f + t))
        return (if (v < 0) -o else o).toInt().toShort()
    }
}
