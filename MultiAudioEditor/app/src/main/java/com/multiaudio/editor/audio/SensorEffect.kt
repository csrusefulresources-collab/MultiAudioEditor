package com.multiaudio.editor.audio

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class SensorType(val label: String) {
    BEEP("Beep"),
    TONE("Tone (beep)"),
    STATIC("Static"),
    CLIPBOARD("Clipboard"),
    OVERWRITE("Overwrite with clipboard"),
    GIBBERISH("Gibberish"),
    QUIET_BUZZ("Quiet buzz"),
    SIREN("Siren"),
    MUTE("Mute")
}

/**
 * Sensor (censor): hides the selected part behind a beep, a tone, static, the clipboard or scrambled audio.
 *  - effectDb   : volume of the replacement sound
 *  - originalDb : volume of the original audio inside the part (-80 = removed)
 *  - crossfadeMs: the replacement fades in / out at the edges of the part
 * Output has the same length as the input (stereo).
 */
object SensorEffect {

    fun process(
        region: PcmAudio, type: SensorType, clip: PcmAudio?, freqHz: Float, effectDb: Float, originalDb: Float, crossfadeMs: Int
    ): PcmAudio {
        val a = region.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val src = a.samples
        val fx = FloatArray(n * 2)    // replacement sound, -1..1

        when (type) {
            SensorType.BEEP, SensorType.TONE -> {
                val f = freqHz.toDouble()   // Beep: Low 500 / Medium 1000 / High 2000 Hz (chosen in the screen)
                val w = 2.0 * PI * f / sr
                for (i in 0 until n) { val v = sin(w * i).toFloat() * 0.8f; fx[i * 2] = v; fx[i * 2 + 1] = v }
            }
            SensorType.STATIC -> {
                val rnd = java.util.Random(12345)
                for (i in 0 until n) {
                    val v = (rnd.nextFloat() * 2f - 1f) * 0.7f
                    fx[i * 2] = v
                    fx[i * 2 + 1] = (rnd.nextFloat() * 2f - 1f) * 0.7f
                }
            }
            SensorType.CLIPBOARD, SensorType.OVERWRITE -> {
                val c = (clip ?: throw IllegalStateException("The clipboard is empty. Copy or cut audio first."))
                    .convertTo(sr, 2)
                if (c.frames == 0) throw IllegalStateException("The clipboard is empty. Copy or cut audio first.")
                for (i in 0 until n) {
                    val j = if (type == SensorType.CLIPBOARD) i % c.frames else i
                    if (j < c.frames) {
                        fx[i * 2] = c.samples[j * 2] / 32768f
                        fx[i * 2 + 1] = c.samples[j * 2 + 1] / 32768f
                    }
                }
            }
            SensorType.QUIET_BUZZ -> {
                // soft low hum: base tone with two harmonics and a slow wobble
                val f = freqHz.toDouble()
                for (i in 0 until n) {
                    val t = i.toDouble() / sr
                    val wob = 1.0 + 0.15 * sin(2.0 * PI * 5.0 * t)
                    val v = ((sin(2.0 * PI * f * t) + 0.5 * sin(2.0 * PI * 2 * f * t) + 0.25 * sin(2.0 * PI * 3 * f * t)) * wob * 0.35).toFloat()
                    fx[i * 2] = v; fx[i * 2 + 1] = v
                }
            }
            SensorType.SIREN -> {
                // the pitch sweeps up and down around the chosen frequency (about 1.2 sweeps per second)
                var ph = 0.0
                for (i in 0 until n) {
                    val t = i.toDouble() / sr
                    val f = freqHz * (1.0 + 0.5 * sin(2.0 * PI * 1.2 * t))
                    ph += 2.0 * PI * f / sr
                    val v = (sin(ph) * 0.7).toFloat()
                    fx[i * 2] = v; fx[i * 2 + 1] = v
                }
            }
            SensorType.MUTE -> { /* silence: fx stays 0 */ }
            SensorType.GIBBERISH -> {
                // chunks of about 70 ms: order shuffled, every second chunk played backwards
                val chunk = max(64, sr * 70 / 1000)
                val count = (n + chunk - 1) / chunk
                val order = (0 until count).toMutableList()
                java.util.Collections.shuffle(order, java.util.Random(777))
                for (k in 0 until count) {
                    val from = order[k] * chunk
                    val len = min(chunk, n - from)
                    val to = k * chunk
                    for (i in 0 until len) {
                        if (to + i >= n) break
                        val sIdx = if (k % 2 == 1) from + (len - 1 - i) else from + i
                        fx[(to + i) * 2] = src[sIdx * 2] / 32768f
                        fx[(to + i) * 2 + 1] = src[sIdx * 2 + 1] / 32768f
                    }
                }
            }
        }

        val fxGain = if (effectDb <= -79f) 0f else Math.pow(10.0, effectDb / 20.0).toFloat()
        val origGain = if (originalDb <= -79f) 0f else Math.pow(10.0, originalDb / 20.0).toFloat()
        // Overwrite replaces the original only where the clipboard has audio
        val cf = max(1, min(sr * crossfadeMs / 1000, n / 2))
        val out = ShortArray(n * 2)
        for (i in 0 until n) {
            val w = min(1f, min((i + 1).toFloat() / cf, (n - i).toFloat() / cf))
            val og = (1f - w) + w * origGain
            for (c in 0 until 2) {
                val v = src[i * 2 + c] * og + fx[i * 2 + c] * 32768f * fxGain * w
                out[i * 2 + c] = ReverbEffect.softLimit(v)
            }
        }
        return PcmAudio(sr, 2, out)
    }
}
