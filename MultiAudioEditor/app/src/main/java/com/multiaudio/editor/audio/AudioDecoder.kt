package com.multiaudio.editor.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Decodes any Android-supported audio file (mp3, aac, m4a, wav, ogg, flac...) to 16-bit PCM.
 *
 * Very long audios (30 minutes ... hours) would not fit in memory at full quality, so the decoder first
 * plans the output size from the file's duration. If it does not fit [maxBytes], the audio is imported
 * as mono and, if still needed, at a lower sample rate. Decoding is streamed straight into one array
 * of the final size, so there is no extra copy that could run out of memory.
 */
object AudioDecoder {

    /** Streaming converter: downmix + linear-interpolation resampler writing into one growing array. */
    private class Converter(
        private val outCh: Int, private val outRate: Int, capacityFrames: Int,
        /** when set, the converted audio is written here as raw 16-bit little-endian PCM (nothing is kept in memory) */
        private val sink: java.io.OutputStream? = null
    ) {
        var data = ShortArray(max(1, capacityFrames) * outCh)
        var frames = 0
        var totalFrames = 0L
        private var bytes = ByteArray(0)

        fun flush() {
            val o = sink ?: return
            if (frames == 0) return
            val n = frames * outCh
            if (bytes.size < n * 2) bytes = ByteArray(n * 2)
            for (i in 0 until n) {
                val v = data[i].toInt()
                bytes[i * 2] = (v and 0xFF).toByte()
                bytes[i * 2 + 1] = (v shr 8).toByte()
            }
            o.write(bytes, 0, n * 2)
            totalFrames += frames
            frames = 0
        }

        private var inRate = outRate
        private var inCh = outCh
        private var step = 1.0
        private var smooth = false
        private var nextPos = 0.0
        private var k = 0L
        private var havePrev = false
        private val prev = FloatArray(outCh)
        private val cur = FloatArray(outCh)
        private val lastRaw = FloatArray(outCh)
        private val tmpOut = FloatArray(outCh)

        fun setFormat(rate: Int, ch: Int) {
            inRate = rate
            inCh = max(1, ch)
            step = rate.toDouble() / outRate
            smooth = step >= 1.5      // a short average before down-sampling to soften aliasing
        }

        private fun write(v: FloatArray) {
            if ((frames + 1) * outCh > data.size) {
                val grown = data.size + data.size / 8 + outCh * 4096
                data = data.copyOf(grown - grown % outCh)
            }
            val base = frames * outCh
            for (c in 0 until outCh) data[base + c] = v[c].toInt().coerceIn(-32768, 32767).toShort()
            frames++
        }

        fun feed(sb: ShortBuffer) {
            val n = sb.remaining() / inCh
            val start = sb.position()
            if (step == 1.0 && inCh == outCh) {
                // same rate and channels: one bulk copy (much faster than sample by sample)
                if ((frames + n) * outCh > data.size) {
                    val need = (frames + n) * outCh
                    data = data.copyOf(need + need / 8 + outCh * 4096)
                }
                sb.get(data, frames * outCh, n * outCh)
                frames += n
                flush()
                return
            }
            for (f in 0 until n) {
                val b = start + f * inCh
                if (inCh == outCh) {
                    for (c in 0 until outCh) cur[c] = sb.get(b + c).toFloat()
                } else if (outCh == 1) {
                    var s = 0f
                    for (c in 0 until inCh) s += sb.get(b + c)
                    cur[0] = s / inCh
                } else {
                    val l = sb.get(b).toFloat()
                    val r = if (inCh > 1) sb.get(b + 1).toFloat() else l
                    cur[0] = l; cur[1] = r
                }
                if (step == 1.0) { write(cur); continue }

                if (smooth) {
                    for (c in 0 until outCh) {
                        val raw = cur[c]
                        cur[c] = if (havePrev) (raw + lastRaw[c]) * 0.5f else raw
                        lastRaw[c] = raw
                    }
                }
                if (!havePrev) {
                    for (c in 0 until outCh) prev[c] = cur[c]
                    havePrev = true
                }
                while (nextPos <= k) {
                    val t = (nextPos - (k - 1)).toFloat().coerceIn(0f, 1f)
                    for (c in 0 until outCh) tmpOut[c] = prev[c] + (cur[c] - prev[c]) * t
                    write(tmpOut)
                    nextPos += step
                }
                for (c in 0 until outCh) prev[c] = cur[c]
                k++
            }
            sb.position(start + n * inCh)
            flush()
        }

        fun finish(): ShortArray =
            if (data.size == frames * outCh) data else data.copyOf(frames * outCh)
    }

    class Probe(val durationUs: Long, val sampleRate: Int, val channels: Int)

    /** Reads only the header of an audio file: duration, sample rate and channels (null when it cannot be read). */
    fun probe(context: Context, uri: Uri): Probe? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("audio/")) continue
                val rate = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
                val ch = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
                return Probe(durationUs(context, uri, f), rate, ch)
            }
        } catch (_: Exception) {
        } finally {
            ex.release()
        }
        return null
    }

    private fun durationUs(context: Context, uri: Uri, format: MediaFormat): Long {
        if (format.containsKey(MediaFormat.KEY_DURATION)) {
            val d = format.getLong(MediaFormat.KEY_DURATION)
            if (d > 0) return d
        }
        return try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000L
            } finally {
                r.release()
            }
        } catch (_: Exception) {
            0L
        }
    }

    fun decode(
        context: Context,
        uri: Uri,
        maxBytes: Long = Long.MAX_VALUE,
        onNote: (String) -> Unit = {},
        /** > 0: decode straight to this sample rate (used by Convert); nothing is lowered to fit, it fails instead */
        targetRate: Int = 0,
        onProgress: (Float) -> Unit = {}
    ): PcmAudio = decodeInternal(context, uri, maxBytes, onNote, targetRate, onProgress, null, 0, null)

    /**
     * For audios too long for the memory: decodes straight to [outRate] / [outCh] and writes raw 16-bit PCM to [sink]
     * while decoding. Returns the number of frames written. Memory use is tiny whatever the length.
     */
    fun decodeToStream(
        context: Context, uri: Uri, sink: java.io.OutputStream, outRate: Int, outCh: Int,
        onProgress: (Float) -> Unit = {}
    ): Long {
        val count = LongArray(1)
        decodeInternal(context, uri, Long.MAX_VALUE, {}, outRate, onProgress, sink, outCh, count)
        return count[0]
    }

    private fun decodeInternal(
        context: Context, uri: Uri, maxBytes: Long, onNote: (String) -> Unit, targetRate: Int,
        onProgress: (Float) -> Unit, sink: java.io.OutputStream?, forceCh: Int, framesOut: LongArray?
    ): PcmAudio {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)

        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                trackIndex = i
                format = f
                break
            }
        }
        if (trackIndex < 0 || format == null) {
            extractor.release()
            throw IllegalStateException("No audio track found")
        }
        extractor.selectTrack(trackIndex)

        val declaredRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val declaredCh = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
        val durUs = durationUs(context, uri, format)
        val durSec = durUs / 1_000_000.0

        // ---- plan the output so that it fits into memory ----
        var outCh = if (forceCh > 0) forceCh else min(2, max(1, declaredCh))
        var outRate = if (targetRate > 0) targetRate else declaredRate
        if (durSec > 0 && targetRate > 0 && durSec * outRate * outCh * 2 > maxBytes) {
            extractor.release()
            val allowed = (maxBytes / (outRate.toDouble() * outCh * 2) / 60).toInt()
            throw IllegalStateException(
                "This audio is too long to convert at $outRate Hz with the memory of this phone " +
                    "(about $allowed minutes fit). Choose a lower sample rate."
            )
        }
        if (durSec > 0 && targetRate <= 0) {
            while (durSec * outRate * outCh * 2 > maxBytes) {
                if (outCh > 1) {
                    outCh = 1
                } else if (outRate > 8000) {
                    outRate = if (outRate / 2 >= 8000) outRate / 2 else 8000
                } else {
                    extractor.release()
                    throw IllegalStateException(
                        "This audio is too long for the memory of this device. Please split it into shorter parts."
                    )
                }
            }
            if (outCh != min(2, max(1, declaredCh)) || outRate != declaredRate) {
                val minutes = (durSec / 60).toInt()
                onNote(
                    "This audio is very long ($minutes min), so it was imported as " +
                        (if (outCh == 1) "mono" else "stereo") + " $outRate Hz to fit in memory."
                )
            }
        }
        val capacity = if (sink != null) 65536 else if (durSec > 0) (durSec * outRate * 1.004).toInt() + 4096 else outRate * 60
        val conv = Converter(outCh, outRate, capacity, sink)
        conv.setFormat(declaredRate, declaredCh)

        val mimeType = format.getString(MediaFormat.KEY_MIME)!!
        var lastPct = -1
        val codec = MediaCodec.createDecoderByType(mimeType)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val st = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, size, st, 0)
                            if (durUs > 0 && st >= 0) {
                                val pct = ((st * 100) / durUs).toInt().coerceIn(0, 99)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct / 100f)
                                }
                            }
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, if (inputDone) 10_000L else 0L)
                if (outIdx >= 0) {
                    val buf = codec.getOutputBuffer(outIdx)!!
                    if (info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        conv.feed(buf.order(ByteOrder.nativeOrder()).asShortBuffer())
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = codec.outputFormat
                    val r = if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                        nf.getInteger(MediaFormat.KEY_SAMPLE_RATE) else declaredRate
                    val c = if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                        nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else declaredCh
                    conv.setFormat(r, c)
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
            extractor.release()
        }

        if (sink != null) {
            conv.flush()
            if (conv.totalFrames <= 0) throw IllegalStateException("The audio is empty")
            framesOut?.set(0, conv.totalFrames)
            return PcmAudio(outRate, outCh, ShortArray(0))
        }
        if (conv.frames <= 0) throw IllegalStateException("The audio is empty")
        return PcmAudio(outRate, outCh, conv.finish())
    }
}
