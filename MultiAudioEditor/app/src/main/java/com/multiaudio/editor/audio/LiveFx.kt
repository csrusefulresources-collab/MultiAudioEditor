package com.multiaudio.editor.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Real-time (block by block) voice effects for Live Recording. They keep their state between blocks, so the echo
 * tail and the reverb tail continue smoothly across block borders. Every parameter can be changed while recording.
 */
class LiveFx(private val sr: Int) {

    // ---------------- Echo (same parameters as Effects > Echo) ----------------
    @Volatile var echoOn = false
    @Volatile var echoCount = 6
    @Volatile var echoDelaySec = 0.5f
    @Volatile var echoVolDb = -6f
    @Volatile var echoFbDb = -60f
    @Volatile var echoStereo = true

    private val echoMax = sr * 30
    private val inL = FloatArray(echoMax)
    private val inR = FloatArray(echoMax)
    private var ePos = 0
    private val wetL = FloatArray(sr * 10 + 8)
    private val wetR = FloatArray(sr * 10 + 8)
    private var wPos = 0

    // ---------------- Reverb ----------------
    @Volatile var reverbOn = false
    @Volatile var reverb: ReverbParams = ReverbPresets.room(20)
        set(v) { field = v; reverbDirty = true }
    @Volatile private var reverbDirty = true

    private class Comb(val d: Int, var g: Float) {
        val buf = FloatArray(d); var idx = 0; var store = 0f
    }
    private class Allpass(val d: Int) { val buf = FloatArray(d); var idx = 0 }
    private val combBase = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val apBase = intArrayOf(556, 441, 341, 225)
    private var combL: List<Comb> = emptyList()
    private var combR: List<Comb> = emptyList()
    private var apL: List<Allpass> = emptyList()
    private var apR: List<Allpass> = emptyList()
    private var rvDamp = 0.3f
    private var rvMix = 0.2f
    private var rvNorm = 0.1f
    private var rvPre = FloatArray(1)
    private var rvPreLen = 1
    private var rvPrePos = 0

    private fun buildReverb(p: ReverbParams) {
        val rate = sr / 44100f
        val rt60 = max(0.05f, p.rt60) * 1.3f
        val size = p.size.coerceAtLeast(0.3f)
        val spread = (23f + 80f * p.spread.coerceIn(0f, 1f)).toInt()
        fun combs(extra: Int) = combBase.map {
            val d = max(8, (it * rate * min(size, 2.2f)).toInt() + extra)
            Comb(d, 10.0.pow(-3.0 * d / (rt60 * sr)).toFloat().coerceIn(0f, 0.985f))
        }
        combL = combs(0)
        combR = combs((spread * rate).toInt())
        apL = apBase.map { Allpass(max(4, (it * rate).toInt())) }
        apR = apBase.map { Allpass(max(4, (it * rate).toInt() + (spread * rate).toInt() / 4)) }
        rvDamp = p.damping.coerceIn(0f, 0.95f)
        rvMix = p.mix + p.early * 0.5f
        rvNorm = 1f / sqrt(combBase.size.toFloat())
        rvPreLen = max(1, p.preDelayMs * sr / 1000 + 1)
        rvPre = FloatArray(rvPreLen)
        rvPrePos = 0
        reverbDirty = false
    }

    // ---------------- Telephonic ----------------
    @Volatile var phoneOn = false
    @Volatile var phone: PhoneParams = PhonePresets.preset(1)
        set(v) { field = v; phoneDirty = true }
    @Volatile private var phoneDirty = true

    private class Bq(val b0: Float, val b1: Float, val b2: Float, val a1: Float, val a2: Float) {
        var z1 = 0f; var z2 = 0f
        fun p(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }
    private fun lp(f: Float, q: Float = 0.707f): Bq {
        val w = 2.0 * PI * min(f.toDouble(), sr * 0.45) / sr
        val c = cos(w); val al = sin(w) / (2 * q); val a0 = 1 + al
        return Bq(((1 - c) / 2 / a0).toFloat(), ((1 - c) / a0).toFloat(), ((1 - c) / 2 / a0).toFloat(), (-2 * c / a0).toFloat(), ((1 - al) / a0).toFloat())
    }
    private fun hp(f: Float, q: Float = 0.707f): Bq {
        val w = 2.0 * PI * f / sr
        val c = cos(w); val al = sin(w) / (2 * q); val a0 = 1 + al
        return Bq(((1 + c) / 2 / a0).toFloat(), (-(1 + c) / a0).toFloat(), ((1 + c) / 2 / a0).toFloat(), (-2 * c / a0).toFloat(), ((1 - al) / a0).toFloat())
    }
    private fun peak(f: Float, db: Float): Bq {
        val a = 10.0.pow(db / 40.0); val w = 2.0 * PI * f / sr
        val c = cos(w); val al = sin(w) / (2 * 1.2); val a0 = 1 + al / a
        return Bq(((1 + al * a) / a0).toFloat(), (-2 * c / a0).toFloat(), ((1 - al * a) / a0).toFloat(), (-2 * c / a0).toFloat(), ((1 - al / a) / a0).toFloat())
    }
    private var ph: List<Bq> = emptyList()
    private var phRes: Bq? = null
    private var phDrive = 0f
    private var phGain = 1f

    private fun buildPhone(p: PhoneParams) {
        ph = listOf(hp(p.lowCutHz), hp(p.lowCutHz), lp(p.highCutHz), lp(p.highCutHz))
        phRes = if (p.resonanceDb != 0f) peak(p.resonanceHz, p.resonanceDb) else null
        phDrive = p.drive
        phGain = 10f.pow(p.volumeDb / 20f)
        phoneDirty = false
    }

    private var lastReverb = false

    /**
     * Applies the active effects in place to a stereo block (l/r as float samples in short range).
     * Order: Telephonic (band-limits the voice) -> Echo or Reverb.
     */
    fun process(l: FloatArray, r: FloatArray, n: Int) {
        if (phoneOn) {
            if (phoneDirty) buildPhone(phone)
            for (i in 0 until n) {
                var v = (l[i] + r[i]) * 0.5f / 32768f
                for (f in ph) v = f.p(v)
                phRes?.let { v = it.p(v) }
                if (phDrive > 0f) {
                    val g = 1f + phDrive * 7f
                    v = tanh(v * g) / max(tanh(g), 1e-3f) * 0.9f
                }
                v *= phGain * 32768f
                l[i] = v; r[i] = v
            }
        }
        if (echoOn) {
            val d = max(1, (echoDelaySec.coerceIn(0.01f, 10f) * sr).toInt())
            val cnt = min(max(1, echoCount), (echoMax - 1) / d).coerceAtLeast(1)
            val vol = 10f.pow(echoVolDb / 20f)
            val fb = 10f.pow(echoFbDb / 20f)
            val st = echoStereo
            val wl = wetL.size
            for (i in 0 until n) {
                val xl = l[i]
                val xr = r[i]
                inL[ePos] = xl
                inR[ePos] = xr
                var yl = 0f
                var yr = 0f
                var g = 1f
                for (k in 1..cnt) {
                    g *= vol
                    val q = (ePos - k * d) % echoMax
                    val idx = if (q < 0) q + echoMax else q
                    val sl = inL[idx]
                    val sr2 = inR[idx]
                    if (st) {
                        val m = (sl + sr2) * 0.5f
                        if (k % 2 == 1) { yl += m * g; yr += m * g * 0.3f } else { yr += m * g; yl += m * g * 0.3f }
                    } else { yl += sl * g; yr += sr2 * g }
                }
                if (fb > 0.002f && d < wl) {
                    val q = (wPos - d + wl) % wl
                    yl += fb * wetL[q]
                    yr += fb * wetR[q]
                }
                wetL[wPos] = yl
                wetR[wPos] = yr
                wPos++; if (wPos >= wl) wPos = 0
                l[i] = xl + yl
                r[i] = xr + yr
                ePos++; if (ePos >= echoMax) ePos = 0
            }
        } else if (ePos != 0 || wPos != 0) {
            java.util.Arrays.fill(inL, 0f); java.util.Arrays.fill(inR, 0f)
            java.util.Arrays.fill(wetL, 0f); java.util.Arrays.fill(wetR, 0f)
            ePos = 0; wPos = 0
        }
        if (reverbOn) {
            if (reverbDirty || !lastReverb) buildReverb(reverb)
            val mix = rvMix
            val damp = rvDamp
            for (i in 0 until n) {
                val inp = (l[i] + r[i]) * 0.5f * 0.03f
                // pre-delay
                val pd = rvPre[rvPrePos]
                rvPre[rvPrePos] = inp
                rvPrePos++
                if (rvPrePos >= rvPreLen) rvPrePos = 0
                val x = pd
                var wl = 0f
                var wr = 0f
                for (c in combL) {
                    val o = c.buf[c.idx]
                    c.store = o * (1f - damp) + c.store * damp
                    c.buf[c.idx] = x + c.store * c.g
                    wl += o
                    c.idx++; if (c.idx >= c.d) c.idx = 0
                }
                for (c in combR) {
                    val o = c.buf[c.idx]
                    c.store = o * (1f - damp) + c.store * damp
                    c.buf[c.idx] = x + c.store * c.g
                    wr += o
                    c.idx++; if (c.idx >= c.d) c.idx = 0
                }
                for (a in apL) {
                    val b = a.buf[a.idx]; val v = -0.5f * wl + b
                    a.buf[a.idx] = wl + 0.5f * b; wl = v
                    a.idx++; if (a.idx >= a.d) a.idx = 0
                }
                for (a in apR) {
                    val b = a.buf[a.idx]; val v = -0.5f * wr + b
                    a.buf[a.idx] = wr + 0.5f * b; wr = v
                    a.idx++; if (a.idx >= a.d) a.idx = 0
                }
                // the comb network is fed at a low gain; bring the wet signal back up
                l[i] += wl * rvNorm * mix * 12f
                r[i] += wr * rvNorm * mix * 12f
            }
        }
        lastReverb = reverbOn
    }
}
