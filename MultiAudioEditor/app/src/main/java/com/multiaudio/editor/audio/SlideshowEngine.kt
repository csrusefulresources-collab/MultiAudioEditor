package com.multiaudio.editor.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Slideshow video: the chosen audio is the sound track and sets the length of the video; the chosen images are shown
 * one after the other (each [secondsPerImage] long, or the audio length divided by the number of images when that is
 * 0). When the images run out before the audio ends they start again from the first one (one image = it stays).
 * Only Android framework classes are used: H.264 video + AAC audio in an MP4 file.
 */
object SlideshowEngine {
    const val WIDTH = 1280
    const val HEIGHT = 720
    private const val TIMEOUT_US = 10_000L

    class Frame(val data: ByteArray, val ptsUs: Long, val flags: Int)

    /** seconds each image is shown for the given audio length */
    fun secondsFor(audioMs: Long, images: Int, manual: Float): Float =
        if (manual > 0f) manual else if (images > 0) (audioMs / 1000f) / images else 0f

    fun render(
        ctx: Context, audio: PcmAudio, images: List<Uri>, secondsPerImage: Float, out: Uri,
        isCancelled: () -> Boolean, onProgress: (Float) -> Unit
    ) {
        if (images.isEmpty()) throw IllegalStateException("Choose at least one image.")
        val totalUs = audio.frames * 1_000_000L / audio.sampleRate
        if (totalUs <= 0) throw IllegalStateException("The chosen audio is empty.")
        val per = max(0.05f, secondsFor(totalUs / 1000, images.size, secondsPerImage))
        val tmpVideo = File(ctx.cacheDir, "slideshow_video.mp4")
        try {
            val vTrackFormat = encodeVideo(ctx, images, per, totalUs, tmpVideo, isCancelled) { onProgress(it * 0.7f) }
            val (aFormat, aFrames) = encodeAudio(audio, isCancelled) { onProgress(0.7f + it * 0.2f) }
            mux(ctx, tmpVideo, aFormat, aFrames, out, isCancelled) { onProgress(0.9f + it * 0.1f) }
            if (vTrackFormat == null) throw IOException("No video track was made")
        } finally {
            tmpVideo.delete()
        }
    }

    // ---------------------------------------------------------------- video

    private fun loadImage(ctx: Context, uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= WIDTH && bounds.outHeight / (sample * 2) >= HEIGHT) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IOException("The image could not be read")
        // letterboxed into 1280x720 (nothing is cut off)
        val canvasBmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvasBmp)
        c.drawColor(Color.BLACK)
        val scale = min(WIDTH.toFloat() / bmp.width, HEIGHT.toFloat() / bmp.height)
        val w = (bmp.width * scale).toInt()
        val h = (bmp.height * scale).toInt()
        val l = (WIDTH - w) / 2
        val t = (HEIGHT - h) / 2
        c.drawBitmap(bmp, null, Rect(l, t, l + w, t + h), Paint(Paint.FILTER_BITMAP_FLAG))
        bmp.recycle()
        return canvasBmp
    }

    /** I420 planes of a bitmap: Y (w*h), U and V (w/2*h/2 each) */
    private class Yuv(val y: ByteArray, val u: ByteArray, val v: ByteArray)

    private fun toYuv(b: Bitmap): Yuv {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        val y = ByteArray(w * h)
        val u = ByteArray(w * h / 4)
        val v = ByteArray(w * h / 4)
        for (j in 0 until h) {
            for (i in 0 until w) {
                val p = px[j * w + i]
                val r = (p shr 16) and 0xff
                val g = (p shr 8) and 0xff
                val bl = p and 0xff
                y[j * w + i] = (((66 * r + 129 * g + 25 * bl + 128) shr 8) + 16).coerceIn(0, 255).toByte()
                if (j % 2 == 0 && i % 2 == 0) {
                    val k = (j / 2) * (w / 2) + i / 2
                    u[k] = (((-38 * r - 74 * g + 112 * bl + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                    v[k] = (((112 * r - 94 * g - 18 * bl + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                }
            }
        }
        return Yuv(y, u, v)
    }

    private fun encodeVideo(
        ctx: Context, images: List<Uri>, perImageSec: Float, totalUs: Long, outFile: File,
        isCancelled: () -> Boolean, onProgress: (Float) -> Unit
    ): MediaFormat? {
        // enough frames per second to change images on time (at least 4, at most 30)
        val fps = ceil(2f / perImageSec).toInt().coerceIn(4, 30)
        val frameUs = 1_000_000L / fps
        val frameCount = max(1L, totalUs / frameUs)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var muxer: MediaMuxer? = null
        var track = -1
        var outFormat: MediaFormat? = null
        var started = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val info = MediaCodec.BufferInfo()
            var cachedIndex = -1
            var cached: Yuv? = null
            var sent = 0L
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (isCancelled()) throw CancellationException("Saving cancelled")
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (ii >= 0) {
                        if (sent >= frameCount) {
                            codec.queueInputBuffer(ii, 0, 0, sent * frameUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val ts = sent * frameUs
                            val idx = ((ts / 1_000_000.0) / perImageSec).toLong().let { (it % images.size).toInt() }
                            if (idx != cachedIndex) {
                                cached = null
                                val bmp = loadImage(ctx, images[idx])
                                cached = toYuv(bmp)
                                bmp.recycle()
                                cachedIndex = idx
                            }
                            val img = codec.getInputImage(ii) ?: throw IOException("The video encoder gave no input image")
                            fill(img, cached!!)
                            codec.queueInputBuffer(ii, 0, WIDTH * HEIGHT * 3 / 2, ts, 0)
                            sent++
                            if (sent % 5 == 0L) onProgress(sent.toFloat() / frameCount)
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        outFormat = codec.outputFormat
                        track = muxer.addTrack(outFormat)
                        muxer.start()
                        started = true
                    }
                    oi >= 0 -> {
                        val buf = codec.getOutputBuffer(oi)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && started && buf != null) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
            try { if (started) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
        return outFormat
    }

    private fun fill(img: android.media.Image, yuv: Yuv) {
        val planes = img.planes
        copyPlane(planes[0], yuv.y, WIDTH, HEIGHT)
        copyPlane(planes[1], yuv.u, WIDTH / 2, HEIGHT / 2)
        copyPlane(planes[2], yuv.v, WIDTH / 2, HEIGHT / 2)
    }

    private fun copyPlane(p: android.media.Image.Plane, src: ByteArray, w: Int, h: Int) {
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

    // ---------------------------------------------------------------- audio

    internal fun encodeAudio(audio: PcmAudio, isCancelled: () -> Boolean, onProgress: (Float) -> Unit): Pair<MediaFormat, List<Frame>> {
        val src = if (audio.channels <= 2) audio else audio.toStereo()
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, src.sampleRate, src.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val frames = ArrayList<Frame>()
        var outFormat: MediaFormat? = null
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val samples = src.samples
            var pos = 0 // in shorts
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (isCancelled()) throw CancellationException("Saving cancelled")
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        buf.clear()
                        val n = min(buf.capacity() / 2, samples.size - pos)
                        val ptsUs = (pos / src.channels).toLong() * 1_000_000L / src.sampleRate
                        if (n <= 0) {
                            codec.queueInputBuffer(ii, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val bb = buf.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            bb.put(samples, pos, n)
                            codec.queueInputBuffer(ii, 0, n * 2, ptsUs, 0)
                            pos += n
                            if ((pos / 4096) % 16 == 0) onProgress(pos.toFloat() / samples.size)
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outFormat = codec.outputFormat
                    oi >= 0 -> {
                        val buf = codec.getOutputBuffer(oi)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && buf != null) {
                            val bytes = ByteArray(info.size)
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            buf.get(bytes)
                            frames.add(Frame(bytes, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME))
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
        }
        return Pair(outFormat ?: format, frames)
    }

    // ---------------------------------------------------------------- final file

    private fun mux(
        ctx: Context, videoFile: File, aFormat: MediaFormat, aFrames: List<Frame>, out: Uri,
        isCancelled: () -> Boolean, onProgress: (Float) -> Unit
    ) {
        val pfd = ctx.contentResolver.openFileDescriptor(out, "rw") ?: throw IOException("The output file could not be opened")
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            ex.setDataSource(videoFile.absolutePath)
            var vIdx = -1
            for (i in 0 until ex.trackCount) if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) vIdx = i
            if (vIdx < 0) throw IOException("The video track is missing")
            ex.selectTrack(vIdx)
            muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val vt = muxer.addTrack(ex.getTrackFormat(vIdx))
            val at = muxer.addTrack(aFormat)
            muxer.start()
            started = true
            val buf = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            var count = 0
            while (true) {
                if (isCancelled()) throw CancellationException("Saving cancelled")
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                info.set(0, n, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(vt, buf, info)
                ex.advance()
                if (++count % 50 == 0) onProgress(0.5f)
            }
            for ((k, f) in aFrames.withIndex()) {
                if (isCancelled()) throw CancellationException("Saving cancelled")
                val bb = ByteBuffer.wrap(f.data)
                info.set(0, f.data.size, f.ptsUs, f.flags)
                muxer.writeSampleData(at, bb, info)
                if (k % 200 == 0) onProgress(0.5f + 0.5f * k / max(1, aFrames.size))
            }
        } finally {
            try { if (started) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            ex.release()
            try { pfd.close() } catch (_: Exception) {}
        }
    }
}
