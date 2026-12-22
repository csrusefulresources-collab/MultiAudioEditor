package com.multiaudio.editor.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Ducking preset (auto-ducking of the music under the voice).
 *  attack  : how long the music takes to go down (it starts early, so it is already down when the voice begins)
 *  hold    : how long a pause must last before the music starts coming back
 *  release : how smoothly the music fades back up on silence
 *  amount  : default percentage the music is lowered by while the voice speaks
 *  silence : default Silence Level (0-100, higher = even very soft pauses count as silence)
 */
data class DuckPreset(
    val name: String, val attackMs: Int, val releaseMs: Int, val holdMs: Int, val amount: Int, val silence: Int,
    /** Fade volume: level of the music while the voice speaks (dB) */
    val fadeDb: Float = 20f * Math.log10(1.0 - amount / 100.0).toFloat(),
    /** Voice volume (dB) applied to the main audio */
    val voiceDb: Float = 0f,
    /** Silence level (dB): the voice is silent below this level */
    val silenceDb: Float = -34f
)

object DuckPresets {
    // Values follow common practice (Audacity Auto Duck: -12 dB, 0.5 s fades; broadcast / podcast ducking:
    // attack 10-50 ms, release 300-800 ms, 10-15 dB reduction). amount 75 = -12 dB, 60 = -8 dB, 90 = -20 dB.
    val ALL = listOf(
        DuckPreset("Fast Fading", 100, 100, 0, 88, 50, fadeDb = -18.06f, voiceDb = -1.16f, silenceDb = -34f), // Fade out/in 0.10 s, silence allowed 0 s
        DuckPreset("Slow", 700, 1500, 400, 70, 50),                 // gentle, long transitions
        DuckPreset("Half Second Fade", 500, 500, 250, 75, 50),      // 0.5 s fade both ways, -12 dB (Audacity default)
        DuckPreset("Fast", 30, 300, 120, 80, 50),                   // dips almost instantly, returns quickly
        DuckPreset("Voice Over (Balanced)", 50, 600, 300, 75, 50),  // broadcast style: -12 dB, fast attack, 0.6 s release
        DuckPreset("Podcast (Gentle)", 250, 800, 400, 60, 50),      // -8 dB, soft transitions
        DuckPreset("Strong Dip", 40, 500, 200, 92, 50),             // almost silent under the voice (-22 dB)
        DuckPreset("Long Smooth Fade", 1000, 2000, 500, 70, 50)     // very slow in and out
    )
}

class DuckParams(
    val gain: Float, val attackMs: Int, val releaseMs: Int, val holdMs: Int, val silenceLevel: Int,
    /** absolute silence level in dB (NaN = use silenceLevel) */
    val silenceDb: Float = Float.NaN
)

/**
 * Volume sliders (-50..100). Same curve for audio and music:
 *  -50 = mute, rising smoothly to the balanced default at 50, then up to about +6 dB at 100.
 */
object VolumeCurve {
    const val DEFAULT = 50
    const val MUSIC_BASE = 0.40f   // music is a light bed under the voice at the default
    const val AUDIO_BASE = 1.00f

    fun gain(v: Int, base: Float): Float {
        if (v <= -50) return 0f
        val db = if (v <= DEFAULT) -40f * (DEFAULT - v) / 100f else (v - DEFAULT) * 0.12f
        var g = base * Math.pow(10.0, db / 20.0).toFloat()
        if (v < -45) g *= (v + 50) / 5f      // short ramp so the mute end is smooth
        return g
    }
}

/**
 * Speech-activity ducking envelope (side-chain style).
 *  1. loudness of the voice (RMS over ~6 ms)
 *  2. peak follower with a ~180 ms release, so the tiny gaps between syllables are not mistaken for silence
 *  3. on / off decision with hysteresis and a hold time (Silence Level sets how soft a pause may be)
 *  4. look-ahead so the music is already down when the voice begins
 *  5. smooth attack / release curves, applied in dB so the fades sound even
 */
object Ducking {
    const val BLOCK = 64
    const val FOLLOW_RELEASE_S = 0.18f
    const val MIN_HOLD_MS = 250

    fun envelope(voice: PcmAudio, voiceStartFrame: Int, totalFrames: Int, d: DuckParams): FloatArray {
        val sr = voice.sampleRate
        val ch = voice.channels
        val nb = (totalFrames + BLOCK - 1) / BLOCK + 2

        val ss = FloatArray(nb)
        for (b in 0 until nb) {
            val s = max(b * BLOCK - voiceStartFrame, 0)
            val e = min(b * BLOCK - voiceStartFrame + BLOCK, voice.frames)
            var sum = 0f
            var i = s
            while (i < e) {
                for (c in 0 until ch) {
                    val v = voice.samples[i * ch + c] / 32768f
                    sum += v * v
                }
                i++
            }
            ss[b] = sum / ch
        }
        val level = FloatArray(nb)
        for (b in 0 until nb) {
            var sum = 0f
            for (k in b - 1..b + 2) if (k in 0 until nb) sum += ss[k]
            level[b] = sqrt(sum / (4 * BLOCK))
        }

        // follower: instant attack, ~180 ms release, so dips inside a sentence never look like silence
        val follow = FloatArray(nb)
        val decay = exp(-BLOCK / (FOLLOW_RELEASE_S * sr))
        var f = 0f
        for (b in 0 until nb) {
            f = max(level[b], f * decay)
            follow[b] = f
        }

        // reference = loud speech level (90th percentile of the non-silent blocks)
        val sorted = follow.copyOf()
        sorted.sort()
        var first = 0
        while (first < nb && sorted[first] <= 1e-5f) first++
        val ref = if (first >= nb) 0f else sorted[min(nb - 1, first + ((nb - first) * 0.9f).toInt())]
        // Silence Level 0..100 -> speech counts from 34 dB (0) to 14 dB (100) below the loud speech level, but never
        // closer than 6 dB to the background noise floor (otherwise noise would keep the music down forever) and
        // never higher than 6 dB below the speech level (otherwise soft speech would not duck at all).
        val lv = level.copyOf()
        lv.sort()
        val floorLin = max(lv[(nb * 0.1f).toInt().coerceIn(0, nb - 1)], 1e-5f)
        val relDb = 34f - 0.2f * d.silenceLevel.coerceIn(0, 100)
        var thrOn = if (d.silenceDb.isNaN()) ref * Math.pow(10.0, -relDb / 20.0).toFloat()
        else Math.pow(10.0, d.silenceDb / 20.0).toFloat()
        thrOn = max(thrOn, floorLin * 1.5f)
        thrOn = min(thrOn, ref * 0.4f)
        thrOn = max(thrOn, 1e-4f)
        val thrOff = thrOn * 0.5f   // wide hysteresis: the music only comes back when the voice is clearly gone

        // GoldWave: "Silence allowed" is ADDED to the fade times. A real pause must last at least MIN_HOLD_MS
        // (plus the allowed silence) before the music fades in, so the music never pumps while someone talks.
        val holdB = max(0, (max(d.holdMs, 0) + MIN_HOLD_MS) * sr / 1000 / BLOCK)
        val atkB = max(1, d.attackMs * sr / 1000 / BLOCK)
        val relB = max(1, d.releaseMs * sr / 1000 / BLOCK)

        val target = BooleanArray(nb)
        var on = false
        var cnt = 0
        for (b in 0 until nb) {
            val v = follow[b]
            if (on) {
                if (v < thrOff) { on = false; cnt = holdB }
            } else if (v > thrOn) {
                on = true; cnt = 0
            } else if (cnt > 0) {
                cnt--
            }
            target[b] = on || cnt > 0
        }
        // pauses shorter than a full fade (down + up) are not worth following: fill them, no pumping
        val minGap = max(holdB, (atkB + relB) / 2)
        var b0 = 0
        while (b0 < nb) {
            if (!target[b0]) {
                var b1 = b0
                while (b1 < nb && !target[b1]) b1++
                if (b0 > 0 && b1 < nb && b1 - b0 < minGap) for (k in b0 until b1) target[k] = true
                b0 = b1
            } else b0++
        }
        var ahead = 0   // look-ahead: the fade-down finishes exactly when the voice starts
        for (b in nb - 1 downTo 0) {
            if (target[b]) ahead = atkB
            else if (ahead > 0) { target[b] = true; ahead-- }
        }

        val duck = d.gain.coerceIn(0.05f, 1f).toDouble()
        val env = FloatArray(nb)
        var p = 0f
        for (b in 0 until nb) {
            p = if (target[b]) min(1f, p + 1f / atkB) else max(0f, p - 1f / relB)
            val s = p * p * (3f - 2f * p)                 // smooth start and end of every fade
            env[b] = Math.pow(duck, s.toDouble()).toFloat()   // dB-linear fade
        }
        return env
    }
}

/**
 * Mixes music and a main audio.
 *  - markerFrame : output frame where the main audio starts
 *  - musicOffset : frame of the music that plays at output frame 0
 *  - loop        : repeat the music (from musicOffset) when it ends
 *  - duckEnv     : music gain envelope for Audio Ducking. null = plain mixing with NO ducking.
 */
class MixSource(
    val main: PcmAudio,
    val music: PcmAudio,
    val markerFrame: Int,
    val loop: Boolean,
    @Volatile var duckEnv: FloatArray?,
    private val musicOffset: Int,
    val totalFrames: Int,
    private val edgeFadeFrames: Int,
    val leadFrames: Int
) {
    val channels = main.channels
    val sampleRate = main.sampleRate

    private var lastMusicGain = Float.NaN
    private var lastAudioGain = Float.NaN

    /**
     * Writes [n] mixed frames starting at [startFrame] into [dst].
     * The gains are read for every chunk (live volume) and ramped inside the chunk, so slider moves are
     * heard immediately and without clicks.
     */
    fun fill(startFrame: Int, n: Int, dst: ShortArray, musicGain: Float, audioGain: Float, dstOffset: Int = 0) {
        val ch = channels
        val mf = music.frames
        val af = main.frames
        val segLen = mf - musicOffset
        val env = duckEnv
        if (lastMusicGain.isNaN()) { lastMusicGain = musicGain; lastAudioGain = audioGain }
        val m0 = lastMusicGain
        val a0 = lastAudioGain
        for (k in 0 until n) {
            val i = startFrame + k
            val mi = when {
                segLen <= 0 -> -1
                i < segLen -> musicOffset + i
                loop -> musicOffset + i % segLen
                else -> -1
            }
            val ai = i - markerFrame
            val t = (k + 1).toFloat() / n
            var mg = m0 + (musicGain - m0) * t
            val ag = a0 + (audioGain - a0) * t
            if (env != null) mg *= env[min(i / Ducking.BLOCK, env.size - 1)]
            if (edgeFadeFrames > 0) {
                val f1 = (i + 1).toFloat() / edgeFadeFrames
                val f2 = (totalFrames - i).toFloat() / edgeFadeFrames
                mg *= min(1f, min(f1, f2))
            }
            for (c in 0 until ch) {
                var v = 0f
                if (mi >= 0) v += music.samples[mi * ch + c] * mg
                if (ai in 0 until af) v += main.samples[ai * ch + c] * ag
                dst[dstOffset + k * ch + c] = softClip(v)
            }
        }
        lastMusicGain = musicGain
        lastAudioGain = audioGain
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
