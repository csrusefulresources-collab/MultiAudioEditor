package com.multiaudio.editor.audio

import java.io.OutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * MP3 (MPEG Layer III) encoder written in Kotlin. Constant bit rate, long blocks, left/right stereo.
 * Supports 8000 - 48000 Hz (MPEG-1, MPEG-2 and MPEG-2.5), mono and stereo.
 * The output was verified by decoding it with an independent decoder.
 */
class Mp3Encoder(private val sampleRate: Int, private val channels: Int, requestedKbps: Int) {

    private val version: Int      // 3 = MPEG-1, 2 = MPEG-2, 0 = MPEG-2.5
    private val granules: Int     // granules per frame
    private val rateIdx: Int
    val bitrateKbps: Int
    private val bitrateIdx: Int

    init {
        when (sampleRate) {
            44100 -> { version = 3; granules = 2; rateIdx = 0 }
            48000 -> { version = 3; granules = 2; rateIdx = 1 }
            32000 -> { version = 3; granules = 2; rateIdx = 2 }
            22050 -> { version = 2; granules = 1; rateIdx = 0 }
            24000 -> { version = 2; granules = 1; rateIdx = 1 }
            16000 -> { version = 2; granules = 1; rateIdx = 2 }
            11025 -> { version = 0; granules = 1; rateIdx = 0 }
            12000 -> { version = 0; granules = 1; rateIdx = 1 }
            8000 -> { version = 0; granules = 1; rateIdx = 2 }
            else -> throw IllegalArgumentException("Unsupported MP3 sample rate: $sampleRate")
        }
        val table = if (version == 3) BR1 else BR2
        val chosen = table.filter { it <= requestedKbps }.maxOrNull() ?: table.first()
        bitrateKbps = chosen
        bitrateIdx = table.indexOf(chosen) + 1
    }

    private class Plan {
        var big = 0
        var q = 0
        var tsel = 0
        var c1t = 0
        var bits = 0
    }

    private class BitOut(cap: Int) {
        private var buf = ByteArray(max(cap, 16))
        private var len = 0
        private var acc = 0L
        private var nbits = 0

        val bitCount: Int get() = len * 8 + nbits

        private fun put(b: Int) {
            if (len == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[len++] = b.toByte()
        }

        fun write(value: Int, n: Int) {
            if (n == 0) return
            acc = (acc shl n) or (value.toLong() and ((1L shl n) - 1))
            nbits += n
            while (nbits >= 8) {
                nbits -= 8
                put(((acc shr nbits) and 0xFF).toInt())
            }
            acc = acc and ((1L shl nbits) - 1)
        }

        /** Returns exactly [size] bytes (a partial last byte is padded with zero bits). */
        fun toBytes(size: Int): ByteArray {
            val r = ByteArray(size)
            System.arraycopy(buf, 0, r, 0, min(len, size))
            if (nbits > 0 && len < size) r[len] = ((acc shl (8 - nbits)) and 0xFF).toByte()
            return r
        }
    }

    // ---- work arrays ----
    private val ix = IntArray(576)
    private val pw = FloatArray(576)
    private val neg = BooleanArray(576)
    private val plan = Plan()

    fun encode(pcm: PcmSource, out: OutputStream, onProgress: (Float) -> Unit) {
        require(pcm.sampleRate == sampleRate && pcm.channels == channels) { "Format mismatch" }
        val spf = 576 * granules
        val nframes = (pcm.frames + 1105 + spf - 1) / spf
        val threads = if (nframes < 600) 1 else min(Runtime.getRuntime().availableProcessors(), 4)
        if (threads <= 1) {
            encodeRange(pcm, 0, nframes, nframes, out) { done -> onProgress(done.toFloat() / nframes) }
            out.flush()
            return
        }
        // Every frame is independent (constant bit rate, no bit reservoir), so the audio is cut into parts that are
        // encoded at the same time on all cores. Each part first "warms up" the filter bank on the audio before it.
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        try {
            // rounds of about 5 minutes keep the finished parts small, so even a very long audio needs little memory
            var r0 = 0
            while (r0 < nframes) {
            val r1 = min(nframes, r0 + ROUND_FRAMES)
            val per = (r1 - r0 + threads - 1) / threads
            val futures = ArrayList<java.util.concurrent.Future<ByteArray>>()
            var f0 = r0
            while (f0 < r1) {
                val a0 = f0
                val a1 = min(r1, f0 + per)
                futures += pool.submit<ByteArray> {
                    val bos = java.io.ByteArrayOutputStream((a1 - a0) * 420)
                    var last = 0
                    Mp3Encoder(sampleRate, channels, bitrateKbps).encodeRange(pcm, a0, a1, nframes, bos) { c ->
                        done.addAndGet(c - last)
                        last = c
                    }
                    bos.toByteArray()
                }
                f0 = a1
            }
            for (fu in futures) {
                while (true) {
                    try {
                        val bytes = fu.get(200, java.util.concurrent.TimeUnit.MILLISECONDS)
                        out.write(bytes)
                        break
                    } catch (_: java.util.concurrent.TimeoutException) {
                        onProgress(done.get().toFloat() / nframes)
                    } catch (e: java.util.concurrent.ExecutionException) {
                        throw (e.cause ?: e)
                    }
                }
                onProgress(min(1f, done.get().toFloat() / nframes))
            }
            r0 = r1
            }
        } finally {
            pool.shutdownNow()
        }
        out.flush()
    }

    private fun encodeRange(
        pcm: PcmSource, f0: Int, f1: Int, nframes: Int, out: OutputStream, tick: (Int) -> Unit
    ) {
        val nch = channels
        val n = pcm.frames
        val spf = 576 * granules
        val sideBytes = if (version == 3) (if (nch == 2) 32 else 17) else (if (nch == 2) 17 else 9)
        val avg = (if (version == 3) 144000.0 else 72000.0) * bitrateKbps / sampleRate
        var frac = 0.0
        // padding state at the first frame of this part
        for (f in 0 until f0) {
            val fl = floor(avg).toInt()
            frac += avg - fl
            if (frac >= 1.0) frac -= 1.0
        }

        val xbuf = Array(nch) { FloatArray(512) }
        val prev = Array(nch) { FloatArray(32 * 18) }
        val xr = Array(nch) { FloatArray(576) }
        val sb = FloatArray(18 * 32)
        val y = FloatArray(64)
        var pos = f0 * spf

        // warm-up: two granules before this part bring the filter bank and the MDCT overlap to the exact state
        if (f0 > 0) {
            val w = min(2, f0 * granules)
            var wp = pos - w * 576
            for (g in 0 until w) {
                for (c in 0 until nch) {
                    analyze(pcm, c, wp, n, xbuf[c], sb, y)
                    mdct(sb, prev[c], xr[c])
                }
                wp += 576
            }
        }

        for (f in f0 until f1) {
            val fl = floor(avg).toInt()
            frac += avg - fl
            var padb = 0
            if (frac >= 1.0) { padb = 1; frac -= 1.0 }
            val fsize = fl + padb
            val mainBytes = fsize - 4 - sideBytes
            val per = min((mainBytes * 8) / (granules * nch), 4095)

            val mbw = BitOut(mainBytes + 8)
            val infoLen = IntArray(granules * nch)
            val infoBig = IntArray(granules * nch)
            val infoGg = IntArray(granules * nch)
            val infoTsel = IntArray(granules * nch)
            val infoC1t = IntArray(granules * nch)

            for (g in 0 until granules) {
                for (c in 0 until nch) {
                    analyze(pcm, c, pos, n, xbuf[c], sb, y)
                    mdct(sb, prev[c], xr[c])
                }
                pos += 576
                for (c in 0 until nch) {
                    val gg = chooseGain(xr[c], per)
                    val start = mbw.bitCount
                    writeGranule(mbw)
                    val k = g * nch + c
                    infoLen[k] = mbw.bitCount - start
                    infoBig[k] = plan.big
                    infoGg[k] = gg
                    infoTsel[k] = plan.tsel
                    infoC1t[k] = plan.c1t
                }
            }

            // ---- header ----
            val hb = BitOut(4)
            hb.write(0x7FF, 11); hb.write(version, 2); hb.write(1, 2); hb.write(1, 1)
            hb.write(bitrateIdx, 4); hb.write(rateIdx, 2); hb.write(padb, 1); hb.write(0, 1)
            hb.write(if (nch == 1) 3 else 0, 2); hb.write(0, 2)
            hb.write(0, 1); hb.write(0, 1); hb.write(0, 2)

            // ---- side info ----
            val sbw = BitOut(sideBytes)
            if (version == 3) {
                sbw.write(0, 9); sbw.write(0, if (nch == 1) 5 else 3)
                for (c in 0 until nch) sbw.write(0, 4)
            } else {
                sbw.write(0, 8); sbw.write(0, if (nch == 1) 1 else 2)
            }
            for (g in 0 until granules) {
                for (c in 0 until nch) {
                    val k = g * nch + c
                    sbw.write(infoLen[k], 12)
                    sbw.write(infoBig[k], 9)
                    sbw.write(infoGg[k], 8)
                    sbw.write(0, if (version == 3) 4 else 9)   // scalefac_compress
                    sbw.write(0, 1)                             // window_switching_flag
                    sbw.write(infoTsel[k], 5); sbw.write(infoTsel[k], 5); sbw.write(infoTsel[k], 5)
                    sbw.write(0, 4); sbw.write(0, 3)            // region0/1 count (same table everywhere)
                    if (version == 3) sbw.write(0, 1)           // preflag
                    sbw.write(0, 1)                             // scalefac_scale
                    sbw.write(infoC1t[k], 1)
                }
            }

            out.write(hb.toBytes(4))
            out.write(sbw.toBytes(sideBytes))
            out.write(mbw.toBytes(mainBytes))
            tick(f - f0 + 1)
        }
        out.flush()
    }

    // ------------------------------------------------------------------
    // Polyphase analysis: 18 time slots x 32 subbands, slot-major (sb[t * 32 + k])
    // ------------------------------------------------------------------
    private fun analyze(pcm: PcmSource, c: Int, pos: Int, n: Int, x: FloatArray, sb: FloatArray, y: FloatArray) {
        val ch = channels
        for (t in 0 until 18) {
            System.arraycopy(x, 0, x, 32, 480)
            val base = pos + t * 32
            for (j in 0 until 32) {
                val idx = base + j
                x[31 - j] = if (idx < n) pcm.sampleAt(idx * ch + c) / 32768f else 0f
            }
            for (i in 0 until 64) {
                var s = 0f
                var k = i
                for (j in 0 until 8) { s += CW[k] * x[k]; k += 64 }
                y[i] = s
            }
            for (k in 0 until 32) {
                var s = 0f
                val b = k * 64
                for (i in 0 until 64) s += MM[b + i] * y[i]
                sb[t * 32 + k] = s
            }
        }
    }

    // ------------------------------------------------------------------
    // MDCT (36 -> 18, sine window), frequency inversion, alias reduction
    // ------------------------------------------------------------------
    private fun mdct(sb: FloatArray, prev: FloatArray, xr: FloatArray) {
        var t = 1
        while (t < 18) {
            var k = 1
            while (k < 32) { sb[t * 32 + k] = -sb[t * 32 + k]; k += 2 }
            t += 2
        }
        for (k in 0 until 32) {
            for (m in 0 until 18) {
                var s = 0f
                val wb = m * 36
                for (nn in 0 until 18) s += WC[wb + nn] * prev[k * 18 + nn]
                for (nn in 0 until 18) s += WC[wb + 18 + nn] * sb[nn * 32 + k]
                xr[k * 18 + m] = s
            }
        }
        for (k in 0 until 32) for (nn in 0 until 18) prev[k * 18 + nn] = sb[nn * 32 + k]
        for (s in 1 until 32) {
            for (i in 0 until 8) {
                val lo = xr[18 * s - 1 - i]
                val hi = xr[18 * s + i]
                xr[18 * s - 1 - i] = lo * CSF[i] + hi * CAF[i]
                xr[18 * s + i] = hi * CSF[i] - lo * CAF[i]
            }
        }
    }

    // ------------------------------------------------------------------
    // Quantization + rate loop (smallest global gain that fits the bit budget)
    // ------------------------------------------------------------------
    private fun chooseGain(xr: FloatArray, budget: Int): Int {
        for (i in 0 until 576) {
            neg[i] = xr[i] < 0f
            pw[i] = (abs(xr[i]) * K).toDouble().pow(0.75).toFloat()
        }
        var lo = 0
        var hi = 255
        while (lo < hi) {
            val mid = (lo + hi) / 2
            quantize(mid)
            makePlan()
            if (plan.bits <= budget) hi = mid else lo = mid + 1
        }
        quantize(lo)
        makePlan()
        return lo
    }

    private fun quantize(gg: Int) {
        val inv = 2.0.pow(-0.75 * (gg - 210) / 4.0).toFloat()
        for (i in 0 until 576) {
            var q = (pw[i] * inv + 0.4054f).toInt()
            if (q > 8206) q = 8206
            ix[i] = q
        }
    }

    private fun tmax(t: Int): Int {
        val lb = Mp3Tables.linbits[t]
        return if (lb > 0) (1 shl lb) - 1 + 15 else Mp3Tables.tables[t]!!.xlen - 1
    }

    private fun costBig(n2: Int, t: Int): Int {
        val tab = Mp3Tables.tables[t]!!
        val ylen = tab.ylen
        val lens = tab.lens
        val lb = Mp3Tables.linbits[t]
        var bits = 0
        var i = 0
        while (i < n2) {
            val x = ix[i]
            val yv = ix[i + 1]
            if (lb > 0) {
                val xc = min(x, 15)
                val yc = min(yv, 15)
                bits += lens[xc * ylen + yc]
                if (x >= 15) bits += lb
                if (yv >= 15) bits += lb
            } else {
                bits += lens[x * ylen + yv]
            }
            if (x != 0) bits++
            if (yv != 0) bits++
            i += 2
        }
        return bits
    }

    private fun costCount1(start: Int, end: Int, table: Int): Int {
        val lens = Mp3Tables.tables[32 + table]!!.lens
        var bits = 0
        var i = start
        while (i < end) {
            val v = ix[i]; val w = ix[i + 1]; val x = ix[i + 2]; val yv = ix[i + 3]
            bits += lens[v * 8 + w * 4 + x * 2 + yv]
            if (v != 0) bits++
            if (w != 0) bits++
            if (x != 0) bits++
            if (yv != 0) bits++
            i += 4
        }
        return bits
    }

    private fun makePlan() {
        var i = 576
        while (i >= 2 && ix[i - 1] == 0 && ix[i - 2] == 0) i -= 2
        val last = i
        while (i >= 4 && ix[i - 1] <= 1 && ix[i - 2] <= 1 && ix[i - 3] <= 1 && ix[i - 4] <= 1) i -= 4
        val n2 = i
        val q = (last - n2) / 4

        var tsel = 0
        var cb = 0
        if (n2 > 0) {
            var mx = 0
            for (k in 0 until n2) if (ix[k] > mx) mx = ix[k]
            var best = Int.MAX_VALUE
            var fam16 = false
            var fam24 = false
            for (t in BIG_TABLES) {
                if (tmax(t) < mx) continue
                if (t in 16..23) { if (fam16) continue; fam16 = true }
                if (t in 24..31) { if (fam24) continue; fam24 = true }
                val c = costBig(n2, t)
                if (c < best) { best = c; tsel = t }
            }
            cb = best
        }
        val ca = costCount1(n2, n2 + 4 * q, 0)
        val cbb = costCount1(n2, n2 + 4 * q, 1)
        plan.big = n2 / 2
        plan.q = q
        plan.tsel = tsel
        plan.c1t = if (ca <= cbb) 0 else 1
        plan.bits = cb + min(ca, cbb)
    }

    private fun writeGranule(bw: BitOut) {
        val n2 = plan.big * 2
        if (n2 > 0) {
            val tab = Mp3Tables.tables[plan.tsel]!!
            val ylen = tab.ylen
            val lb = Mp3Tables.linbits[plan.tsel]
            var i = 0
            while (i < n2) {
                val x = ix[i]
                val yv = ix[i + 1]
                val xc = if (lb > 0) min(x, 15) else x
                val yc = if (lb > 0) min(yv, 15) else yv
                val idx = xc * ylen + yc
                bw.write(tab.codes[idx], tab.lens[idx])
                if (lb > 0 && x >= 15) bw.write(x - 15, lb)
                if (x != 0) bw.write(if (neg[i]) 1 else 0, 1)
                if (lb > 0 && yv >= 15) bw.write(yv - 15, lb)
                if (yv != 0) bw.write(if (neg[i + 1]) 1 else 0, 1)
                i += 2
            }
        }
        val c1 = Mp3Tables.tables[32 + plan.c1t]!!
        var i = n2
        val end = n2 + 4 * plan.q
        while (i < end) {
            val idx = ix[i] * 8 + ix[i + 1] * 4 + ix[i + 2] * 2 + ix[i + 3]
            bw.write(c1.codes[idx], c1.lens[idx])
            for (k in 0 until 4) if (ix[i + k] != 0) bw.write(if (neg[i + k]) 1 else 0, 1)
            i += 4
        }
    }

    companion object {
        private const val ROUND_FRAMES = 12000
        private val BR1 = intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        private val BR2 = intArrayOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        private val BIG_TABLES = intArrayOf(1, 2, 3, 5, 6, 7, 8, 9, 10, 11, 12, 13, 15) + IntArray(16) { 16 + it }

        /** Scale between our MDCT output and the decoder's dequantized values (1/9). */
        private const val K = 1f / 9f

        private val CW: FloatArray = FloatArray(512) { Mp3Tables.window[it] / 32f }

        private val MM: FloatArray = FloatArray(32 * 64) {
            val k = it / 64
            val i = it % 64
            cos((2 * k + 1) * (i - 16) * PI / 64).toFloat()
        }

        /** cos(pi/72 (2n+1+18)(2m+1)) * sin(pi (n+0.5)/36), stored [m * 36 + n]. */
        private val WC: FloatArray = FloatArray(18 * 36) {
            val m = it / 36
            val nn = it % 36
            (cos(PI / 72 * (2 * nn + 1 + 18) * (2 * m + 1)) * sin(PI * (nn + 0.5) / 36)).toFloat()
        }

        private val CI = doubleArrayOf(-0.6, -0.535, -0.33, -0.185, -0.095, -0.041, -0.0142, -0.0037)
        private val CSF = FloatArray(8) { (1.0 / sqrt(1.0 + CI[it] * CI[it])).toFloat() }
        private val CAF = FloatArray(8) { (CI[it] / sqrt(1.0 + CI[it] * CI[it])).toFloat() }
    }
}
