package com.multiaudio.editor.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.max
import kotlin.math.min

/** Streams PCM through AudioTrack. Callbacks run on the main thread. */
class PcmPlayer {

    private class Job(val sampleRate: Int) {
        @Volatile var active = true
        @Volatile var frame = 0
        @Volatile var track: AudioTrack? = null
        @Volatile var startFrame = 0
        @Volatile var endFrame = 0
    }

    /** Exact position right now (not the last reported chunk), or null if nothing is playing. */
    fun currentMs(): Long? {
        val j = job ?: return null
        if (!j.active) return null
        val t = j.track ?: return null
        return try {
            min(j.startFrame + t.playbackHeadPosition, j.endFrame) * 1000L / j.sampleRate
        } catch (_: Exception) {
            null
        }
    }

    private var job: Job? = null
    private val main = Handler(Looper.getMainLooper())

    /** Plays [fromMs] .. [toMs] (null = until the end of the audio). */
    fun play(
        audio: PcmAudio,
        fromMs: Long,
        toMs: Long?,
        onPosition: (Long) -> Unit,
        onFinished: () -> Unit
    ) {
        val ch = audio.channels
        val startFrame = audio.msToFrame(fromMs)
        val endFrame = if (toMs == null) audio.frames else audio.msToFrame(toMs)
        playLive(
            audio.sampleRate, ch, startFrame, endFrame, 4096,
            fill = { f, n, dst -> System.arraycopy(audio.samples, f * ch, dst, 0, n * ch) },
            onPosition = onPosition,
            onFinished = onFinished
        )
    }

    /**
     * Plays frames [startFrame, endFrame) produced on the fly by [fill].
     * Used for the live Mix preview: volume changes are heard immediately.
     */
    fun playLive(
        sampleRate: Int,
        channels: Int,
        startFrame: Int,
        endFrame: Int,
        chunkFrames: Int,
        fill: (startFrame: Int, frames: Int, dst: ShortArray) -> Unit,
        onPosition: (Long) -> Unit,
        onFinished: () -> Unit,
        lowLatency: Boolean = false
    ) {
        stop()
        val ch = channels
        val sr = sampleRate
        if (startFrame >= endFrame) {
            onFinished()
            return
        }
        val mask = if (ch == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(sr, mask, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sr)
                    .setChannelMask(mask)
                    .build()
            )
            .setBufferSizeInBytes(if (lowLatency) max(minBuf, chunkFrames * ch * 4) else minBuf * 2)
            .setPerformanceMode(if (lowLatency) AudioTrack.PERFORMANCE_MODE_LOW_LATENCY else AudioTrack.PERFORMANCE_MODE_NONE)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        val j = Job(sr)
        j.frame = startFrame
        j.startFrame = startFrame
        j.endFrame = endFrame
        j.track = track
        job = j

        Thread {
            var finished = false
            try {
                track.play()
                val buf = ShortArray(chunkFrames * ch)
                var frame = startFrame
                while (j.active && frame < endFrame) {
                    val n = min(chunkFrames, endFrame - frame)
                    fill(frame, n, buf)
                    val written = track.write(buf, 0, n * ch)
                    if (written <= 0) break
                    frame += written / ch
                    val played = min(startFrame + track.playbackHeadPosition, endFrame)
                    j.frame = played
                    if (j.active) main.post { if (j.active) onPosition(played * 1000L / sr) }
                }
                if (j.active) {
                    val target = endFrame - startFrame
                    val deadline = System.currentTimeMillis() + 1500
                    while (j.active && track.playbackHeadPosition < target &&
                        System.currentTimeMillis() < deadline
                    ) {
                        Thread.sleep(20)
                    }
                    finished = j.active
                }
            } catch (_: Exception) {
            } finally {
                try { track.stop() } catch (_: Exception) {}
                track.release()
            }
            if (finished) {
                j.active = false
                main.post { onFinished() }
            }
        }.start()
    }

    /** Stops playback and returns the last played position in ms. */
    fun stop(): Long {
        val j = job ?: return 0L
        val exact = currentMs()
        job = null
        j.active = false
        return exact ?: (j.frame * 1000L / j.sampleRate)
    }
}
