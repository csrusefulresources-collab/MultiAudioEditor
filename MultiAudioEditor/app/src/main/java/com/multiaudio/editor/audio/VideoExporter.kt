package com.multiaudio.editor.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.max

/**
 * Video Mode save: the picture of the original video is copied without re-encoding (from [startMs] to [endMs]) and
 * the edited sound ([pcm], already cut to that part) is encoded as AAC and put under it in a new MP4 file.
 */
object VideoExporter {

    fun videoDurationMs(ctx: Context, src: Uri): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, src)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    /**
     * Returns a note for the user when the picture could not follow the edits (the edited audio has a different
     * length than the video: cut, speed, inserted silence...), otherwise null.
     */
    fun export(
        ctx: Context, src: Uri, pcm: PcmAudio, startMs: Long, endMs: Long, fullAudioMs: Long, out: Uri,
        isCancelled: () -> Boolean, onProgress: (Float) -> Unit
    ): String? {
        val (aFormat, aFrames) = SlideshowEngine.encodeAudio(pcm, isCancelled) { onProgress(it * 0.3f) }
        val pfd = ctx.contentResolver.openFileDescriptor(out, "rw") ?: throw IOException("The output file could not be opened")
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            ex.setDataSource(ctx, src, null)
            var vIdx = -1
            for (i in 0 until ex.trackCount) {
                if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { vIdx = i; break }
            }
            if (vIdx < 0) throw IllegalStateException("This file has no video picture.")
            val vFormat = ex.getTrackFormat(vIdx)
            ex.selectTrack(vIdx)
            val startUs = startMs * 1000L
            val endUs = endMs * 1000L
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (vFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                try { muxer.setOrientationHint(vFormat.getInteger(MediaFormat.KEY_ROTATION)) } catch (_: Exception) {}
            }
            val vt = muxer.addTrack(vFormat)
            val at = muxer.addTrack(aFormat)
            muxer.start()
            started = true

            val cap = max(8 shl 20, if (vFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0)
            val buf = ByteBuffer.allocate(cap)
            val info = MediaCodec.BufferInfo()
            val span = max(1L, endUs - startUs)
            while (true) {
                if (isCancelled()) throw CancellationException("Saving cancelled")
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val t = ex.sampleTime
                if (t > endUs) break
                // frames before the start (from the previous key frame) are kept at time 0 so the picture decodes
                val pts = max(0L, t - startUs)
                info.set(0, n, pts, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(vt, buf, info)
                ex.advance()
                onProgress(0.3f + 0.6f * ((t - startUs).coerceIn(0L, span).toFloat() / span))
            }
            for (f in aFrames) {
                if (isCancelled()) throw CancellationException("Saving cancelled")
                info.set(0, f.data.size, f.ptsUs, f.flags)
                muxer.writeSampleData(at, ByteBuffer.wrap(f.data), info)
            }
            onProgress(1f)
        } finally {
            try { if (started) muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            ex.release()
            try { pfd.close() } catch (_: Exception) {}
        }
        val video = videoDurationMs(ctx, src)
        return if (video > 0 && abs(fullAudioMs - video) > max(600L, video / 40)) {
            "Note: the sound was edited to a different length (cut, speed, silence...). The picture of the video cannot follow " +
                "these edits: it is kept from the start of the chosen part. Use selection / trim, volume, pitch and effects " +
                "for a video that stays in sync."
        } else null
    }
}
