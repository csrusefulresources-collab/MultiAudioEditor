package com.multiaudio.editor.audio

import java.io.BufferedOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

object WavWriter {
    fun write(raw: OutputStream, pcm: PcmSource, onProgress: (Float) -> Unit) {
        val os = BufferedOutputStream(raw, 1 shl 16)
        val ch = pcm.channels
        val sr = pcm.sampleRate
        val totalSamples = pcm.frames.toLong() * ch
        val dataSize = (totalSamples * 2).toInt()
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + dataSize)
        h.put("WAVE".toByteArray()); h.put("fmt ".toByteArray()); h.putInt(16)
        h.putShort(1); h.putShort(ch.toShort()); h.putInt(sr)
        h.putInt(sr * ch * 2); h.putShort((ch * 2).toShort()); h.putShort(16)
        h.put("data".toByteArray()); h.putInt(dataSize)
        os.write(h.array())

        val buf = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        val tmp = ShortArray(buf.capacity() / 2)
        var i = 0
        while (i < totalSamples) {
            buf.clear()
            val n = min(tmp.size.toLong(), totalSamples - i).toInt()
            pcm.readSamples(i, tmp, n)
            for (k in 0 until n) buf.putShort(tmp[k])
            os.write(buf.array(), 0, n * 2)
            i += n
            onProgress(i.toFloat() / totalSamples)
        }
        os.flush()
    }
}
