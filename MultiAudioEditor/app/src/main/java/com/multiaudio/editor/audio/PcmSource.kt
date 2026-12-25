package com.multiaudio.editor.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/** Read-only 16-bit interleaved PCM: in memory ([PcmAudio]) or on disk ([DiskPcm]) for audios too long for the memory. */
interface PcmSource {
    val sampleRate: Int
    val channels: Int
    /** number of frames (a frame = one sample per channel) */
    val frames: Int
    /** One interleaved sample (index = frame * channels + channel). */
    fun sampleAt(index: Int): Short
    /** Copies [count] interleaved samples starting at sample index [start] into [dst] (from offset 0). */
    fun readSamples(start: Int, dst: ShortArray, count: Int)
}

/**
 * Raw 16-bit little-endian PCM in a file (the temporary file written while a long audio is decoded).
 * Several threads may read at the same time (every thread has its own small read window).
 */
class DiskPcm(val file: File, override val sampleRate: Int, override val channels: Int) : PcmSource {

    override val frames: Int get() = (file.length() / 2 / channels).toInt()
    val totalSamples: Long get() = file.length() / 2

    private class Window { var start = -1; var len = 0; val data = ShortArray(WINDOW) }

    private val windows = ThreadLocal<Window>()
    private val raf = RandomAccessFile(file, "r")
    private val chan = raf.channel

    override fun sampleAt(index: Int): Short {
        var w = windows.get()
        if (w == null) { w = Window(); windows.set(w) }
        if (index < w.start || index >= w.start + w.len) {
            val s = index - index % WINDOW
            w.len = fill(s, w.data, WINDOW)
            w.start = s
            if (index >= w.start + w.len) return 0
        }
        return w.data[index - w.start]
    }

    override fun readSamples(start: Int, dst: ShortArray, count: Int) {
        val got = fill(start, dst, count)
        for (i in got until count) dst[i] = 0
    }

    /** Reads up to [count] samples from sample [start]; returns how many were read. */
    private fun fill(start: Int, dst: ShortArray, count: Int): Int {
        val bb = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
        var pos = start.toLong() * 2
        while (bb.hasRemaining()) {
            val k = chan.read(bb, pos)
            if (k <= 0) break
            pos += k
        }
        bb.flip()
        val n = bb.remaining() / 2
        bb.asShortBuffer().get(dst, 0, n)
        return n
    }

    fun close() { runCatching { raf.close() } }

    companion object {
        const val WINDOW = 1 shl 15

        /** Reads [frameCount] frames starting at [startFrame] of a raw PCM file as an in-memory audio. */
        fun readPcm(file: File, rate: Int, ch: Int, startFrame: Long, frameCount: Int): PcmAudio {
            RandomAccessFile(file, "r").use { r ->
                r.seek(startFrame * ch * 2)
                val bytes = ByteArray(frameCount * ch * 2)
                r.readFully(bytes)
                val out = ShortArray(frameCount * ch)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out)
                return PcmAudio(rate, ch, out)
            }
        }

        /** Writes [pcm] over the raw PCM file at frame [startFrame]. */
        fun writePcm(file: File, startFrame: Long, pcm: PcmAudio) {
            RandomAccessFile(file, "rw").use { r ->
                r.seek(startFrame * pcm.channels * 2)
                val bb = ByteBuffer.allocate(pcm.samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                bb.asShortBuffer().put(pcm.samples)
                r.write(bb.array())
            }
        }
    }
}

internal fun minInt(a: Int, b: Int) = min(a, b)
