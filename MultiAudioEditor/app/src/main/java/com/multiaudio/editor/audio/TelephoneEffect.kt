package com.multiaudio.editor.audio

import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * lowCutHz / highCutHz : the narrow "telephone band" (steep filters)
 * resonanceDb / resonanceHz : the nasal mid peak of the handset (old phones)
 * drive    : soft distortion 0..1 (carbon microphone, overdriven radio)
 * noise    : line hiss, hum and crackle 0..1
 * crushHz  : digital sample-rate reduction (mobile codec), 0 = off
 * compress : amount of compression 0..1 (phones even out the volume)
 * volumeDb : output level compared with the original
 */
data class PhoneParams(
    val lowCutHz: Float,
    val highCutHz: Float,
    val resonanceDb: Float = 0f,
    val resonanceHz: Float = 1200f,
    val drive: Float = 0f,
    val noise: Float = 0f,
    val crushHz: Int = 0,
    val compress: Float = 0.5f,
    val volumeDb: Float = 0f
)

object PhonePresets {
    val NAMES = listOf("Old Telephone", "Modern Telephone", "HD Voice Call", "Mobile Call", "Walkie-Talkie")

    fun preset(i: Int): PhoneParams = when (i) {
        // carbon microphone landline: narrow, nasal, a little distorted, hiss + hum + crackle
        0 -> PhoneParams(400f, 2800f, resonanceDb = 6f, resonanceHz = 1100f, drive = 0.45f, noise = 0.35f, compress = 0.6f)
        // digital landline / VoIP narrowband: clean 300 - 3400 Hz
        1 -> PhoneParams(300f, 3400f, drive = 0.05f, noise = 0.05f, compress = 0.4f)
        // wideband HD voice: fuller and clear
        2 -> PhoneParams(150f, 7000f, drive = 0.0f, noise = 0.02f, compress = 0.3f)
        // GSM style mobile call: 300 - 3400 Hz with low sample rate "digital" character
        3 -> PhoneParams(300f, 3400f, drive = 0.10f, noise = 0.08f, crushHz = 8000, compress = 0.5f)
        // radio: very narrow, hard, static
        else -> PhoneParams(450f, 2600f, resonanceDb = 5f, resonanceHz = 1500f, drive = 0.85f, noise = 0.45f, compress = 0.9f)
    }
}

/** Makes the selected part sound like it is heard through a telephone. Mono result (a phone is mono). */
object TelephoneEffect {

    private class Biquad(private val b0: Float, private val b1: Float, private val b2: Float,
                         private val a1: Float, private val a2: Float) {
        private var z1 = 0f
        private var z2 = 0f
        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    private fun highpass(f: Float, sr: Int, q: Float = 0.707f): Biquad {
        val w = 2.0 * Math.PI * min(f.toDouble(), sr * 0.45) / sr
        val al = sin(w) / (2 * q)
        val c = cos(w)
        val a0 = 1 + al
        return Biquad(((1 + c) / 2 / a0).toFloat(), (-(1 + c) / a0).toFloat(), ((1 + c) / 2 / a0).toFloat(),
            (-2 * c / a0).toFloat(), ((1 - al) / a0).toFloat())
    }

    private fun lowpass(f: Float, sr: Int, q: Float = 0.707f): Biquad {
        val w = 2.0 * Math.PI * min(f.toDouble(), sr * 0.45) / sr
        val al = sin(w) / (2 * q)
        val c = cos(w)
        val a0 = 1 + al
        return Biquad(((1 - c) / 2 / a0).toFloat(), ((1 - c) / a0).toFloat(), ((1 - c) / 2 / a0).toFloat(),
            (-2 * c / a0).toFloat(), ((1 - al) / a0).toFloat())
    }

    private fun peaking(f: Float, db: Float, sr: Int, q: Float = 1.2f): Biquad {
        val w = 2.0 * Math.PI * min(f.toDouble(), sr * 0.45) / sr
        val a = 10.0.pow(db / 40.0)
        val al = sin(w) / (2 * q)
        val c = cos(w)
        val a0 = 1 + al / a
        return Biquad(((1 + al * a) / a0).toFloat(), (-2 * c / a0).toFloat(), ((1 - al * a) / a0).toFloat(),
            (-2 * c / a0).toFloat(), ((1 - al / a) / a0).toFloat())
    }

    fun process(src: PcmAudio, p: PhoneParams): PcmAudio {
        val a = src.toStereo()
        val n = a.frames
        if (n == 0) return a
        val sr = a.sampleRate
        val inp = FloatArray(n) { (a.samples[it * 2] + a.samples[it * 2 + 1]) * 0.5f / 32768f }

        // 1) the telephone band: steep (4th order) high-pass and low-pass
        val hp1 = highpass(p.lowCutHz, sr); val hp2 = highpass(p.lowCutHz, sr)
        val lp1 = lowpass(p.highCutHz, sr); val lp2 = lowpass(p.highCutHz, sr)
        val res = if (p.resonanceDb != 0f) peaking(p.resonanceHz, p.resonanceDb, sr) else null
        val y = FloatArray(n)
        for (i in 0 until n) {
            var v = lp2.process(lp1.process(hp2.process(hp1.process(inp[i]))))
            if (res != null) v = res.process(v)
            y[i] = v
        }

        // 2) digital sample-rate reduction (mobile codec character)
        if (p.crushHz in 1 until sr) {
            val k = max(1, Math.round(sr.toFloat() / p.crushHz))
            val smooth = lowpass(min(p.highCutHz, p.crushHz * 0.45f), sr)
            var held = 0f
            for (i in 0 until n) {
                if (i % k == 0) held = y[i]
                y[i] = smooth.process(held)
            }
        }

        // 3) compression: phones even out the volume
        if (p.compress > 0f) {
            val ratio = 1f + 5f * p.compress
            val thr = 0.25f - 0.15f * p.compress
            val att = 1f - kotlin.math.exp(-1.0 / (0.005 * sr)).toFloat()
            val rel = 1f - kotlin.math.exp(-1.0 / (0.090 * sr)).toFloat()
            var env = 0f
            for (i in 0 until n) {
                val ax = abs(y[i])
                env += (if (ax > env) att else rel) * (ax - env)
                if (env > thr) y[i] *= (thr + (env - thr) / ratio) / env
            }
        }

        // 4) soft distortion
        if (p.drive > 0f) {
            val g = 1f + p.drive * 7f
            val norm = max(tanh(g), 1e-3f)
            for (i in 0 until n) y[i] = tanh(g * y[i]) / norm
        }

        // 5) match the loudness of the original (band limiting makes it quieter), plus the volume setting
        var eIn = 0.0
        var eOut = 0.0
        for (i in 0 until n) { eIn += inp[i] * inp[i]; eOut += y[i] * y[i] }
        val rmsIn = sqrt(eIn / n)
        val rmsOut = sqrt(eOut / n)
        var gain = if (rmsOut > 1e-9) (rmsIn / rmsOut).toFloat() else 1f
        gain = min(gain, 8f) * 10f.pow(p.volumeDb / 20f)

        // 6) line noise: hiss, 50 Hz hum and crackle (fixed seed, so Preview and Save sound the same)
        val out = ShortArray(n * 2)
        val rnd = Random(12345)
        var hiss = 0f
        var crack = 0f
        val noiseLevel = p.noise
        val rmsRef = max(rmsIn.toFloat(), 0.02f)
        val fade = max(1, min((sr * 0.03f).toInt(), n / 4))
        for (i in 0 until n) {
            var v = y[i] * gain
            if (noiseLevel > 0f) {
                hiss += 0.35f * ((rnd.nextFloat() * 2f - 1f) - hiss)
                val hum = sin(2.0 * Math.PI * 50.0 * i / sr).toFloat() * 0.5f +
                    sin(2.0 * Math.PI * 150.0 * i / sr).toFloat() * 0.25f
                if (rnd.nextInt(sr * 2) == 0) crack = (rnd.nextFloat() * 2f - 1f) * 3f
                crack *= 0.92f
                v += noiseLevel * rmsRef * (0.25f * hiss + 0.10f * hum + 0.35f * crack)
            }
            val f = min(1f, min((i + 1f) / fade, (n - i).toFloat() / fade))
            val s = ReverbEffect.softLimit(v * f * 32768f + a.samples[i * 2] * (1f - f) * 0.5f +
                a.samples[i * 2 + 1] * (1f - f) * 0.5f)
            out[i * 2] = s
            out[i * 2 + 1] = s
        }
        return PcmAudio(sr, 2, out)
    }
}
