package com.multiaudio.editor.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import java.io.BufferedOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

enum class ExportFormat(val label: String, val ext: String, val mime: String) {
    MP3("MP3", "mp3", "audio/mpeg"),
    M4A("M4A", "m4a", "audio/mp4"),
    FLAC("FLAC", "flac", "audio/flac"),
    AAC("AAC", "aac", "audio/aac"),
    OGG("OGG", "ogg", "audio/ogg"),
    OPUS("Opus", "opus", "audio/opus"),
    WAV("WAV", "wav", "audio/wav")
}

object ExportOptions {
    val BITRATES = listOf(48, 64, 96, 128, 192, 256, 320)
    val SAMPLE_RATES = listOf(8000, 11025, 16000, 22050, 32000, 44100, 48000)
}

data class ExportSettings(
    val format: ExportFormat,
    val bitrateKbps: Int,
    val sampleRate: Int,
    val channels: Int // 1 = Mono, 2 = Stereo
)

object AudioExporter {

    /** Converts to the chosen sample rate / channels and writes the file. Blocking. */
    fun export(ctx: Context, pcm: PcmSource, uri: Uri, s: ExportSettings, onProgress: (Float) -> Unit) {
        val rate = when (s.format) {
            ExportFormat.OPUS, ExportFormat.OGG -> opusRate(s.sampleRate)
            else -> s.sampleRate
        }
        if ((s.format == ExportFormat.OPUS || s.format == ExportFormat.OGG) && Build.VERSION.SDK_INT < 29) {
            throw IllegalStateException("OGG and Opus export need Android 10 or newer.")
        }
        // a PcmAudio is converted here; audio kept on disk (very long audios) is already written in the final format
        val data: PcmSource = if (pcm is PcmAudio) pcm.convertTo(rate, s.channels) else {
            check(pcm.sampleRate == rate && pcm.channels == s.channels) { "Audio format mismatch" }
            pcm
        }
        onProgress(0f)

        when (s.format) {
            ExportFormat.WAV -> openOut(ctx, uri) { WavWriter.write(it, data, onProgress) }
            ExportFormat.FLAC -> openOut(ctx, uri) { FlacWriter.write(it, data, onProgress) }
            ExportFormat.AAC -> openOut(ctx, uri) { os ->
                val bos = BufferedOutputStream(os, 1 shl 16)
                runEncoder(data, "audio/mp4a-latm", s.bitrateKbps, true, onProgress,
                    onFormat = {},
                    onData = { buf, info -> writeAdts(bos, buf, info, data.sampleRate, data.channels) })
                bos.flush()
            }
            ExportFormat.M4A -> muxerEncode(ctx, uri, data, "audio/mp4a-latm", s.bitrateKbps,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, true, onProgress)
            ExportFormat.OGG, ExportFormat.OPUS -> muxerEncode(ctx, uri, data, "audio/opus", s.bitrateKbps,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG, false, onProgress)
            ExportFormat.MP3 -> openOut(ctx, uri) { os ->
                val bos = BufferedOutputStream(os, 1 shl 16)
                Mp3Encoder(data.sampleRate, data.channels, s.bitrateKbps).encode(data, bos, onProgress)
                bos.flush()
            }
        }
    }

    /** The sample rate that is really written for [format] (Opus / OGG only support 8, 12, 16, 24 and 48 kHz). */
    fun effectiveRate(format: ExportFormat, sr: Int): Int =
        if (format == ExportFormat.OPUS || format == ExportFormat.OGG) opusRate(sr) else sr

    /** Opus only supports 8, 12, 16, 24 and 48 kHz. */
    private fun opusRate(sr: Int): Int = when {
        sr <= 8000 -> 8000
        sr <= 12000 -> 12000
        sr <= 16000 -> 16000
        sr <= 24000 -> 24000
        else -> 48000
    }

    private fun openOut(ctx: Context, uri: Uri, block: (java.io.OutputStream) -> Unit) {
        val os = ctx.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Cannot open the output file")
        os.use(block)
    }

    private fun muxerEncode(
        ctx: Context, uri: Uri, data: PcmSource, mime: String, kbps: Int,
        container: Int, aac: Boolean, onProgress: (Float) -> Unit
    ) {
        val pfd = ctx.contentResolver.openFileDescriptor(uri, "rwt")
            ?: throw IOException("Cannot open the output file")
        pfd.use {
            val muxer = MediaMuxer(it.fileDescriptor, container)
            var track = -1
            var started = false
            try {
                runEncoder(data, mime, kbps, aac, onProgress,
                    onFormat = { f -> track = muxer.addTrack(f); muxer.start(); started = true },
                    onData = { buf, info -> if (started) muxer.writeSampleData(track, buf, info) })
            } finally {
                try { if (started) muxer.stop() } catch (_: Exception) {}
                muxer.release()
            }
        }
    }

    private fun runEncoder(
        pcm: PcmSource, mime: String, kbps: Int, aac: Boolean,
        onProgress: (Float) -> Unit,
        onFormat: (MediaFormat) -> Unit,
        onData: (ByteBuffer, MediaCodec.BufferInfo) -> Unit
    ) {
        val sr = pcm.sampleRate
        val ch = pcm.channels
        val fmt = MediaFormat.createAudioFormat(mime, sr, ch)
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
        if (aac) fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)

        val codec = MediaCodec.createEncoderByType(mime)
        try {
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val total = pcm.frames * ch
            val rd = ShortArray(65536)
            var pos = 0
            var inputDone = false
            var outDone = false

            while (!outDone) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        buf.clear()
                        val maxShorts = min(rd.size / ch * ch, (buf.capacity() / 2 / ch) * ch)
                        val n = min(maxShorts, total - pos)
                        val pts = (pos / ch) * 1_000_000L / sr
                        if (n <= 0) {
                            codec.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            pcm.readSamples(pos, rd, n)
                            buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(rd, 0, n)
                            codec.queueInputBuffer(ii, 0, n * 2, pts, 0)
                            pos += n
                            onProgress(pos.toFloat() / total)
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    onFormat(codec.outputFormat)
                } else if (oi >= 0) {
                    val ob = codec.getOutputBuffer(oi)!!
                    if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        onData(ob, info)
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
        }
    }

    private val ADTS_RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    private fun writeAdts(os: java.io.OutputStream, buf: ByteBuffer, info: MediaCodec.BufferInfo, sr: Int, ch: Int) {
        val idx = ADTS_RATES.indexOf(sr).let { if (it < 0) 4 else it }
        val len = info.size + 7
        val h = ByteArray(7)
        h[0] = 0xFF.toByte()
        h[1] = 0xF1.toByte()
        h[2] = ((1 shl 6) or (idx shl 2) or (ch shr 2)).toByte()
        h[3] = (((ch and 3) shl 6) or (len shr 11)).toByte()
        h[4] = ((len shr 3) and 0xFF).toByte()
        h[5] = (((len and 7) shl 5) or 0x1F).toByte()
        h[6] = 0xFC.toByte()
        os.write(h)
        val bytes = ByteArray(info.size)
        buf.get(bytes)
        os.write(bytes)
    }
}
