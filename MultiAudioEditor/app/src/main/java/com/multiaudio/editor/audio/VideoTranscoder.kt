package com.multiaudio.editor.audio

import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Output formats of the video converter (video to video). */
enum class VideoFormat(val label: String, val ext: String, val mime: String, val codec: String, val muxer: Int) {
    MP4_H264("MP4 (H.264)", "mp4", "video/mp4", MediaFormat.MIMETYPE_VIDEO_AVC, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4),
    MP4_H265("MP4 (H.265 / HEVC)", "mp4", "video/mp4", MediaFormat.MIMETYPE_VIDEO_HEVC, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4),
    GP3_H264("3GP (H.264)", "3gp", "video/3gpp", MediaFormat.MIMETYPE_VIDEO_AVC, MediaMuxer.OutputFormat.MUXER_OUTPUT_3GPP);
}

/** [heightP] = size of the short side (0 = as the original), [fps] 0 = as the original, [bitrateKbps] 0 = automatic. */
class VideoConvSettings(val format: VideoFormat, val heightP: Int, val fps: Int, val bitrateKbps: Int)

/**
 * Video to video: every frame is decoded, scaled (resolution) and written again at the chosen frame rate with the chosen
 * codec / container. The sound is copied as it is (AAC) or converted to AAC. Only Android framework classes are used.
 * This is done by the processor (no GPU), so long or HD videos take a while.
 */
object VideoTranscoder {
    val HEIGHTS = listOf(0, 144, 240, 360, 480, 720, 1080, 1440)
    val FPS = listOf(0, 10, 12, 15, 24, 25, 30, 48, 50, 60)
    val BITRATES = listOf(0, 250, 500, 1000, 1500, 2000, 3000, 4000, 6000, 8000, 12000, 16000)

    fun availableFormats(): List<VideoFormat> {
        val have = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }.flatMap { it.supportedTypes.toList() }.toSet()
        } catch (_: Throwable) {
            setOf(MediaFormat.MIMETYPE_VIDEO_AVC)
        }
        return VideoFormat.values().filter { it.codec in have }.ifEmpty { listOf(VideoFormat.MP4_H264) }
    }

    fun heightLabel(h: Int) = if (h == 0) "Original resolution" else "${h}p"
    fun fpsLabel(f: Int) = if (f == 0) "Original frame rate" else "$f fps"
    fun bitrateLabel(b: Int) = if (b == 0) "Automatic" else if (b >= 1000) "${b / 1000.0} Mbps".replace(".0 ", " ") else "$b kbps"

    private fun even(x: Int) = max(2, (x + 1) / 2 * 2)
    private fun sixteen(x: Int) = max(16, x / 16 * 16)

    fun transcode(
        ctx: Context, src: Uri, out: ParcelFileDescriptor, s: VideoConvSettings,
        isCancelled: () -> Boolean, onProgress: (Float) -> Unit
    ) {
        val ex = MediaExtractor()
        val exA = MediaExtractor()
        var dec: MediaCodec? = null
        var enc: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxStarted = false
        try {
            ex.setDataSource(ctx, src, null)
            var vIdx = -1
            var aIdx = -1
            for (i in 0 until ex.trackCount) {
                val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (vIdx < 0 && m.startsWith("video/")) vIdx = i
                if (aIdx < 0 && m.startsWith("audio/")) aIdx = i
            }
            if (vIdx < 0) throw IllegalStateException("This file has no video picture.")
            val vf = ex.getTrackFormat(vIdx)
            ex.selectTrack(vIdx)
            val inW = vf.getInteger(MediaFormat.KEY_WIDTH)
            val inH = vf.getInteger(MediaFormat.KEY_HEIGHT)
            val rot = if (vf.containsKey(MediaFormat.KEY_ROTATION)) vf.getInteger(MediaFormat.KEY_ROTATION) else 0
            val srcFps = if (vf.containsKey(MediaFormat.KEY_FRAME_RATE)) vf.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(1, 120) else 30
            val durUs = if (vf.containsKey(MediaFormat.KEY_DURATION)) vf.getLong(MediaFormat.KEY_DURATION) else 0L

            var outW = inW
            var outH = inH
            if (s.heightP > 0) {
                val short = min(inW, inH)
                val target = min(s.heightP, short) // never enlarged
                val k = target.toDouble() / short
                outW = even((inW * k).roundToInt())
                outH = even((inH * k).roundToInt())
            } else {
                outW = even(inW); outH = even(inH)
            }
            val outFps = if (s.fps > 0) s.fps else srcFps
            val bits = if (s.bitrateKbps > 0) s.bitrateKbps * 1000
            else (outW.toLong() * outH * outFps * (if (s.format == VideoFormat.MP4_H265) 0.06 else 0.09)).toLong().coerceIn(300_000L, 24_000_000L).toInt()

            // ---- encoder (a second try with sizes that are a multiple of 16 when the first size is refused)
            fun makeEncoder(w: Int, h: Int): MediaCodec {
                val f = MediaFormat.createVideoFormat(s.format.codec, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    setInteger(MediaFormat.KEY_BIT_RATE, bits)
                    setInteger(MediaFormat.KEY_FRAME_RATE, outFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                val c = MediaCodec.createEncoderByType(s.format.codec)
                try {
                    c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                } catch (t: Throwable) {
                    c.release(); throw t
                }
                return c
            }
            val encoder: MediaCodec = try {
                makeEncoder(outW, outH)
            } catch (t: Throwable) {
                outW = sixteen(outW); outH = sixteen(outH)
                try { makeEncoder(outW, outH) } catch (t2: Throwable) {
                    throw IllegalStateException("This phone cannot write ${s.format.label} at ${outW}x$outH.")
                }
            }
            enc = encoder
            encoder.start()

            // ---- decoder (frames as YUV in memory)
            val dMime = vf.getString(MediaFormat.KEY_MIME)!!
            vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val decoder = MediaCodec.createDecoderByType(dMime)
            dec = decoder
            decoder.configure(vf, null, null, 0)
            decoder.start()

            // ---- sound: copied when AAC, else converted to AAC first
            var audioFormat: MediaFormat? = null
            var audioFrames: List<SlideshowEngine.Frame>? = null
            if (aIdx >= 0) {
                val af = ex.getTrackFormat(aIdx)
                if (af.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC) {
                    exA.setDataSource(ctx, src, null)
                    exA.selectTrack(aIdx)
                    audioFormat = af
                } else {
                    try {
                        val pcm = AudioDecoder.decode(ctx, src, 200L * 1024 * 1024, {}) { }
                        val (fmt, frames) = SlideshowEngine.encodeAudio(pcm, isCancelled) { }
                        audioFormat = fmt; audioFrames = frames
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        audioFormat = null // the sound could not be read: the video is saved without it
                    }
                }
            }

            val info = MediaCodec.BufferInfo()
            var track = -1
            var audioTrack = -1
            fun drain(wait: Boolean): Boolean {
                var eos = false
                while (true) {
                    val oi = encoder.dequeueOutputBuffer(info, if (wait) 10_000L else 0L)
                    when {
                        oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val m = MediaMuxer(out.fileDescriptor, s.format.muxer)
                            muxer = m
                            try { m.setOrientationHint(rot) } catch (_: Exception) {}
                            track = m.addTrack(encoder.outputFormat)
                            audioFormat?.let { audioTrack = m.addTrack(it) }
                            m.start()
                            muxStarted = true
                        }
                        oi >= 0 -> {
                            val b = encoder.getOutputBuffer(oi)
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                            if (info.size > 0 && muxStarted && b != null) {
                                b.position(info.offset); b.limit(info.offset + info.size)
                                muxer!!.writeSampleData(track, b, info)
                            }
                            encoder.releaseOutputBuffer(oi, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { eos = true; break }
                        }
                        else -> break
                    }
                }
                return eos
            }

            val yArr = ByteArray(outW * outH)
            val uArr = ByteArray(outW * outH / 4)
            val vArr = ByteArray(outW * outH / 4)
            fun feed(ts: Long) {
                while (true) {
                    if (isCancelled()) throw CancellationException("Cancelled")
                    drain(false)
                    val ii = encoder.dequeueInputBuffer(10_000L)
                    if (ii >= 0) {
                        val img = encoder.getInputImage(ii) ?: throw IOException("The video encoder gave no input image")
                        putPlane(img.planes[0], yArr, outW, outH)
                        putPlane(img.planes[1], uArr, outW / 2, outH / 2)
                        putPlane(img.planes[2], vArr, outW / 2, outH / 2)
                        encoder.queueInputBuffer(ii, 0, outW * outH * 3 / 2, ts, 0)
                        return
                    }
                }
            }

            val stepUs = 1_000_000.0 / outFps
            var t0 = -1L
            var emitted = 0L
            var inputDone = false
            var outputDone = false
            var lastPts = 0L
            val dInfo = MediaCodec.BufferInfo()
            while (!outputDone) {
                if (isCancelled()) throw CancellationException("Cancelled")
                if (!inputDone) {
                    val ii = decoder.dequeueInputBuffer(5_000L)
                    if (ii >= 0) {
                        val b = decoder.getInputBuffer(ii)!!
                        val n = ex.readSampleData(b, 0)
                        if (n < 0) {
                            decoder.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                        } else {
                            decoder.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance()
                        }
                    }
                }
                val oi = decoder.dequeueOutputBuffer(dInfo, 5_000L)
                if (oi >= 0) {
                    val eos = dInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    if (dInfo.size > 0) {
                        val pts = dInfo.presentationTimeUs
                        if (t0 < 0) t0 = pts
                        var tick = t0 + (emitted * stepUs).toLong()
                        // this frame is used when it is the nearest one to the next output time
                        if (pts >= tick - (stepUs / 2).toLong()) {
                            val img = decoder.getOutputImage(oi)
                            if (img != null) {
                                try { scaleInto(img, outW, outH, yArr, uArr, vArr) } finally { img.close() }
                                do {
                                    feed(tick)
                                    emitted++
                                    tick = t0 + (emitted * stepUs).toLong()
                                } while (pts >= tick + (stepUs / 2).toLong() && emitted < 10_000_000L)
                            }
                        }
                        lastPts = pts
                        if (durUs > 0) onProgress((0.95f * pts / durUs).coerceIn(0f, 0.95f))
                    }
                    decoder.releaseOutputBuffer(oi, false)
                    if (eos) outputDone = true
                }
            }
            // end of the picture
            while (true) {
                val ii = encoder.dequeueInputBuffer(10_000L)
                if (ii >= 0) {
                    encoder.queueInputBuffer(ii, 0, 0, lastPts + 1, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
                drain(false)
            }
            var guard = 0
            while (!drain(true)) {
                if (isCancelled()) throw CancellationException("Cancelled")
                if (++guard > 3000) throw IOException("The video encoder did not finish")
            }
            if (!muxStarted) throw IOException("No video picture was made")

            // ---- the sound
            val m = muxer!!
            val binfo = MediaCodec.BufferInfo()
            if (audioFormat != null && audioTrack >= 0) {
                if (audioFrames != null) {
                    for (f in audioFrames) {
                        m.writeSampleData(audioTrack, ByteBuffer.wrap(f.data), binfo.also { it.set(0, f.data.size, f.ptsUs, f.flags) })
                    }
                } else {
                    val buf = ByteBuffer.allocate(1 shl 20)
                    while (true) {
                        if (isCancelled()) throw CancellationException("Cancelled")
                        buf.clear()
                        val n = exA.readSampleData(buf, 0)
                        if (n < 0) break
                        binfo.set(0, n, exA.sampleTime, if (exA.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        m.writeSampleData(audioTrack, buf, binfo)
                        exA.advance()
                    }
                }
            }
            onProgress(1f)
        } finally {
            try { dec?.stop() } catch (_: Exception) {}
            try { dec?.release() } catch (_: Exception) {}
            try { enc?.stop() } catch (_: Exception) {}
            try { enc?.release() } catch (_: Exception) {}
            try { if (muxStarted) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            ex.release()
            exA.release()
        }
    }

    /** Scales the decoded [img] to outW x outH and stores it as three planes (nearest pixel). */
    private fun scaleInto(img: Image, outW: Int, outH: Int, y: ByteArray, u: ByteArray, v: ByteArray) {
        val crop = img.cropRect
        val cw = max(2, crop.width())
        val ch = max(2, crop.height())
        val p = img.planes
        val py = bytesOf(p[0]); val pu = bytesOf(p[1]); val pv = bytesOf(p[2])
        val rsY = p[0].rowStride; val psY = p[0].pixelStride
        val rsU = p[1].rowStride; val psU = p[1].pixelStride
        val rsV = p[2].rowStride; val psV = p[2].pixelStride
        val xs = IntArray(outW) { crop.left + (it.toLong() * cw / outW).toInt() }
        val ys = IntArray(outH) { crop.top + (it.toLong() * ch / outH).toInt() }
        for (j in 0 until outH) {
            val base = ys[j] * rsY
            val ob = j * outW
            for (i in 0 until outW) y[ob + i] = py[base + xs[i] * psY]
        }
        val cw2 = outW / 2
        for (j in 0 until outH / 2) {
            val sy = ys[j * 2] / 2
            val ob = j * cw2
            for (i in 0 until cw2) {
                val sx = xs[i * 2] / 2
                u[ob + i] = pu[sy * rsU + sx * psU]
                v[ob + i] = pv[sy * rsV + sx * psV]
            }
        }
    }

    private fun bytesOf(p: Image.Plane): ByteArray {
        val b = p.buffer.duplicate()
        b.rewind()
        val a = ByteArray(b.remaining())
        b.get(a)
        return a
    }

    private fun putPlane(p: Image.Plane, src: ByteArray, w: Int, h: Int) {
        val buf = p.buffer
        val rs = p.rowStride
        val ps = p.pixelStride
        if (ps == 1 && rs == w) {
            buf.position(0)
            buf.put(src, 0, w * h)
            return
        }
        for (j in 0 until h) {
            val base = j * rs
            if (ps == 1) {
                buf.position(base)
                buf.put(src, j * w, w)
            } else {
                for (i in 0 until w) {
                    val pos = base + i * ps
                    if (pos < buf.limit()) buf.put(pos, src[j * w + i])
                }
            }
        }
    }
}
