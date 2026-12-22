package com.multiaudio.editor.audio

import java.io.BufferedOutputStream
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.min

/** Lossless FLAC encoder: 16-bit, fixed predictors (order 0-4) with Rice coding. */
object FlacWriter {
    private const val BLOCK = 4096

    private val crc8 = IntArray(256) {
        var c = it
        repeat(8) { c = if ((c and 0x80) != 0) (c shl 1) xor 0x07 else c shl 1 }
        c and 0xFF
    }
    private val crc16 = IntArray(256) {
        var c = it shl 8
        repeat(8) { c = if ((c and 0x8000) != 0) (c shl 1) xor 0x8005 else c shl 1 }
        c and 0xFFFF
    }

    private class BitWriter(cap: Int) {
        var buf = ByteArray(cap)
        var len = 0
        private var acc = 0L
        private var nbits = 0

        private fun put(b: Int) {
            if (len == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[len++] = b.toByte()
        }

        fun write(value: Long, n: Int) {
            if (n == 0) return
            acc = (acc shl n) or (value and ((1L shl n) - 1))
            nbits += n
            while (nbits >= 8) {
                nbits -= 8
                put(((acc shr nbits) and 0xFF).toInt())
            }
            acc = acc and ((1L shl nbits) - 1)
        }

        fun writeUnary(q: Int) {
            var rem = q
            while (rem >= 32) { write(0, 32); rem -= 32 }
            write(1L, rem + 1)
        }

        fun alignZero() {
            if (nbits > 0) write(0, 8 - nbits)
        }
    }

    private fun srCode(sr: Int): Int = when (sr) {
        88200 -> 1; 176400 -> 2; 192000 -> 3; 8000 -> 4; 16000 -> 5; 22050 -> 6
        24000 -> 7; 32000 -> 8; 44100 -> 9; 48000 -> 10; 96000 -> 11
        else -> 0 // taken from STREAMINFO
    }

    private fun writeUtf8(w: BitWriter, v: Int) {
        if (v < 0x80) { w.write(v.toLong(), 8); return }
        val n = when {
            v < 0x800 -> 1
            v < 0x10000 -> 2
            v < 0x200000 -> 3
            else -> 4
        }
        val firstMask = (0xFF00 shr (n + 1)) and 0xFF
        w.write((firstMask or (v shr (6 * n))).toLong(), 8)
        for (i in n - 1 downTo 0) w.write((0x80 or ((v shr (6 * i)) and 0x3F)).toLong(), 8)
    }

    private fun residual(x: IntArray, i: Int, order: Int): Int = when (order) {
        0 -> x[i]
        1 -> x[i] - x[i - 1]
        2 -> x[i] - 2 * x[i - 1] + x[i - 2]
        3 -> x[i] - 3 * x[i - 1] + 3 * x[i - 2] - x[i - 3]
        else -> x[i] - 4 * x[i - 1] + 6 * x[i - 2] - 4 * x[i - 3] + x[i - 4]
    }

    private fun encodeSubframe(w: BitWriter, x: IntArray, n: Int, res: IntArray) {
        var bestOrder = 0
        var bestCost = Long.MAX_VALUE
        val maxOrder = min(4, n - 1)
        for (o in 0..maxOrder) {
            var s = 0L
            for (i in o until n) s += abs(residual(x, i, o).toLong())
            if (s < bestCost) { bestCost = s; bestOrder = o }
        }
        for (i in bestOrder until n) res[i] = residual(x, i, bestOrder)

        var bestK = 0
        var bestBits = Long.MAX_VALUE
        for (k in 0..14) {
            var bits = 0L
            for (i in bestOrder until n) {
                val r = res[i]
                val u = (r shl 1) xor (r shr 31)
                bits += (u ushr k) + 1 + k
            }
            if (bits < bestBits) { bestBits = bits; bestK = k }
        }
        val fixedBits = bestOrder * 16L + 10 + bestBits
        val verbatimBits = n * 16L

        if (fixedBits >= verbatimBits) {
            w.write(0, 1); w.write(1, 6); w.write(0, 1)
            for (i in 0 until n) w.write(x[i].toLong() and 0xFFFF, 16)
            return
        }
        w.write(0, 1); w.write((8 + bestOrder).toLong(), 6); w.write(0, 1)
        for (i in 0 until bestOrder) w.write(x[i].toLong() and 0xFFFF, 16)
        w.write(0, 2)          // Rice coding method 0 (4-bit parameter)
        w.write(0, 4)          // partition order 0
        w.write(bestK.toLong(), 4)
        for (i in bestOrder until n) {
            val r = res[i]
            val u = (r shl 1) xor (r shr 31)
            w.writeUnary(u ushr bestK)
            if (bestK > 0) w.write((u and ((1 shl bestK) - 1)).toLong(), bestK)
        }
    }

    fun write(raw: OutputStream, pcm: PcmSource, onProgress: (Float) -> Unit) {
        val out = BufferedOutputStream(raw, 1 shl 16)
        val ch = pcm.channels
        val total = pcm.frames
        val sr = pcm.sampleRate
        require(total > 0) { "Audio is empty" }

        out.write("fLaC".toByteArray())
        val si = BitWriter(64)
        si.write(0x80, 8)                       // last metadata block, type STREAMINFO
        si.write(34, 24)
        si.write(min(BLOCK, total).toLong(), 16)
        si.write(BLOCK.toLong(), 16)
        si.write(0, 24); si.write(0, 24)        // frame sizes unknown
        si.write(sr.toLong(), 20)
        si.write((ch - 1).toLong(), 3)
        si.write(15, 5)                         // 16 bits per sample
        si.write(total.toLong(), 36)
        repeat(4) { si.write(0, 32) }           // MD5 not computed
        out.write(si.buf, 0, si.len)

        val data = Array(ch) { IntArray(BLOCK) }
        val res = IntArray(BLOCK)
        var pos = 0
        var frameNo = 0
        while (pos < total) {
            val n = min(BLOCK, total - pos)
            for (c in 0 until ch) {
                val a = data[c]
                for (i in 0 until n) a[i] = pcm.sampleAt((pos + i) * ch + c).toInt()
            }
            val w = BitWriter(n * ch * 3 + 64)
            w.write(0x3FFE, 14); w.write(0, 1); w.write(0, 1)
            val bsCode = if (n == BLOCK) 12 else 7
            w.write(bsCode.toLong(), 4)
            w.write(srCode(sr).toLong(), 4)
            w.write((ch - 1).toLong(), 4)
            w.write(4, 3)                       // 16 bits
            w.write(0, 1)
            writeUtf8(w, frameNo)
            if (bsCode == 7) w.write((n - 1).toLong(), 16)
            var c8 = 0
            for (i in 0 until w.len) c8 = crc8[c8 xor (w.buf[i].toInt() and 0xFF)]
            w.write(c8.toLong(), 8)

            for (c in 0 until ch) encodeSubframe(w, data[c], n, res)
            w.alignZero()
            var c16 = 0
            for (i in 0 until w.len) {
                c16 = ((c16 shl 8) and 0xFFFF) xor crc16[((c16 shr 8) xor (w.buf[i].toInt() and 0xFF)) and 0xFF]
            }
            w.write(c16.toLong(), 16)
            out.write(w.buf, 0, w.len)

            pos += n
            frameNo++
            onProgress(pos.toFloat() / total)
        }
        out.flush()
    }
}
