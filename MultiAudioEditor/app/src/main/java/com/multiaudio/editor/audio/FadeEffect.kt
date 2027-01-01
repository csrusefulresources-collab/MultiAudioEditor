package com.multiaudio.editor.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class FadeCurve(val label: String) {
    LOGARITHMIC("Logarithmic"),
    LINEAR("Linear")
}

/** One fade preset. [levelDb] is the final volume of a Fade Out, or the initial volume of a Fade In (-160 = silence). */
data class FadePreset(val name: String, val levelDb: Float, val curve: FadeCurve)

object FadePresets {
    const val SILENCE_DB = -160f
    /** 50 % of the full volume in dB */
    const val HALF_DB = -6.02f

    /** Fade Out presets (there is no "Default" entry). */
    val OUT = listOf(
        FadePreset("0 dB to -12 dB, logarithmic", -12f, FadeCurve.LOGARITHMIC),
        FadePreset("Full volume to 50%, linear", HALF_DB, FadeCurve.LINEAR),
        FadePreset("Full volume to silence, linear", SILENCE_DB, FadeCurve.LINEAR),
        FadePreset("Full volume to silence, logarithmic", SILENCE_DB, FadeCurve.LOGARITHMIC)
    )

    /** Fade In presets (there is no "Default" entry). */
    val IN = listOf(
        FadePreset("-12 dB to 0 dB, logarithmic", -12f, FadeCurve.LOGARITHMIC),
        FadePreset("-90 dB to 0 dB, logarithmic", -90f, FadeCurve.LOGARITHMIC),
        FadePreset("50% to full volume, linear", HALF_DB, FadeCurve.LINEAR),
        FadePreset("Silence to full volume, linear", SILENCE_DB, FadeCurve.LINEAR),
        FadePreset("Silence to full volume, logarithmic", SILENCE_DB, FadeCurve.LOGARITHMIC)
    )
}

/**
 * Fade In / Fade Out over the selected part.
 *  - Linear      : the volume (amplitude) changes in a straight line.
 *  - Logarithmic : the volume changes in a straight line in dB (it sounds even to the ear).
 */
object FadeEffect {

    private fun db(v: Float): Float = 10f.pow(v / 20f)

    /**
     * [region] is the selected part (or, for the preview, only the beginning of a Fade In / the end of a Fade Out).
     * [totalMs] is the length of the whole fade (the selected part).
     */
    fun process(region: PcmAudio, fadeOut: Boolean, levelDb: Float, curve: FadeCurve, totalMs: Long): PcmAudio {
        val ch = region.channels
        val n = region.frames
        if (n == 0) return region
        val total = max(n, (totalMs * region.sampleRate / 1000L).toInt()).coerceAtLeast(2)
        val offset = if (fadeOut) total - n else 0
        val level = levelDb.coerceIn(FadePresets.SILENCE_DB, 0f)
        val out = ShortArray(region.samples.size)
        val src = region.samples
        for (i in 0 until n) {
            val t = ((offset + i).toFloat() / (total - 1)).coerceIn(0f, 1f)
            // p = how far the fade has gone (0 = untouched volume, 1 = the chosen level)
            val p = if (fadeOut) t else 1f - t
            val g = when (curve) {
                FadeCurve.LOGARITHMIC -> db(level * p)
                FadeCurve.LINEAR -> 1f + (db(level) - 1f) * p
            }
            val gain = if (level <= FadePresets.SILENCE_DB && p >= 0.9999f) 0f else g
            for (c in 0 until ch) {
                val v = src[i * ch + c] * gain
                out[i * ch + c] = min(32767f, max(-32768f, v)).toInt().toShort()
            }
        }
        return PcmAudio(region.sampleRate, ch, out)
    }
}
