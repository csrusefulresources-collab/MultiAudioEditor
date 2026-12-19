package com.multiaudio.editor.audio

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class RecSource(val label: String, val help: String) {
    MIC("Microphone", "Only the microphone is recorded."),
    INTERNAL("Internal Recording", "Only the sound of the phone (media, games, calls from apps) is recorded. TalkBack speech is not included."),
    BOTH("Both", "The microphone and the sound of the phone are recorded together.")
}

enum class LiveMode(val label: String) {
    DUCKING("Audio Ducking"),
    MIXING("Mixing")
}

enum class RecState { IDLE, RECORDING, PAUSED }

/** Everything the engine needs to start. [music] must already be stereo (it is converted if the rate differs). */
class RecConfig(
    val source: RecSource,
    val sampleRate: Int,
    val live: Boolean,
    val liveMode: LiveMode,
    val music: PcmAudio?,
    val musicStartMs: Long,
    /** 0 = until the end of the music */
    val musicEndMs: Long,
    val loopMusic: Boolean
)

/**
 * Real-time speech-activity ducker (side-chain). It works block by block while the voice is being recorded:
 * follower -> adaptive reference -> on/off with hysteresis and hold -> smooth attack/release in dB.
 * (A live ducker cannot look ahead, so the music starts going down when the voice starts.)
 */
class LiveDucker {
    private var follow = 0f
    private var ref = 0.01f
    private var on = false
    private var holdLeft = 0f
    private var p = 0f

    fun reset() { follow = 0f; ref = 0.01f; on = false; holdLeft = 0f; p = 0f }

    /** Returns the music gain (0.05..1) for this block. */
    fun process(voice: ShortArray, n: Int, preset: DuckPreset, amountPct: Int, silence: Int, blockMs: Float): Float {
        var sum = 0f
        for (i in 0 until n) { val v = voice[i] / 32768f; sum += v * v }
        val level = sqrt(sum / max(1, n))
        follow = max(level, follow * exp(-blockMs / 60f))
        ref = max(follow, ref * exp(-blockMs / 4000f)).coerceAtLeast(0.01f)
        val belowDb = 50f - 0.4f * silence.coerceIn(0, 100)
        val thrOn = max(ref * Math.pow(10.0, -belowDb / 20.0).toFloat(), 0.004f)
        val thrOff = thrOn * 0.6f
        if (on) {
            if (follow < thrOff) { on = false; holdLeft = preset.holdMs.toFloat() }
        } else if (follow > thrOn) {
            on = true; holdLeft = 0f
        } else if (holdLeft > 0f) {
            holdLeft -= blockMs
        }
        val target = on || holdLeft > 0f
        p = if (target) min(1f, p + blockMs / max(preset.attackMs, 1))
        else max(0f, p - blockMs / max(preset.releaseMs, 1))
        val s = p * p * (3f - 2f * p)
        val duck = (1f - amountPct / 100f).coerceIn(0.05f, 1f).toDouble()
        return Math.pow(duck, s.toDouble()).toFloat()
    }
}

/**
 * Recording engine (one recording at a time). The audio is written to a temporary PCM file while recording
 * (so a long recording does not fill the memory) and loaded as [PcmAudio] when it is finished.
 *
 * Sources:
 *  - MIC       : AudioRecord (microphone), mono.
 *  - INTERNAL  : AudioPlaybackCapture (needs Android 10 + the user's screen-capture permission), stereo.
 *                Only USAGE_MEDIA / GAME / UNKNOWN are captured, so TalkBack speech is NOT recorded.
 *  - BOTH      : microphone + internal, summed.
 *  - BOTH + live music : microphone + background music chosen in the app, mixed or ducked in real time and
 *                played in the headset while it is recorded.
 */
object RecorderEngine {

    var state by mutableStateOf(RecState.IDLE); private set
    var elapsedMs by mutableStateOf(0L); private set
    /** True when a finished take is waiting in the temporary file. */
    var hasTake by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    var note by mutableStateOf<String?>(null)

    // ---- live-adjustable values (read for every block) ----
    @Volatile var musicGain = VolumeCurve.gain(VolumeCurve.DEFAULT, VolumeCurve.MUSIC_BASE)
    @Volatile var voiceGain = 1f
    @Volatile var duckPreset: DuckPreset = DuckPresets.ALL[0]
    @Volatile var duckAmount = DuckPresets.ALL[0].amount
    @Volatile var duckSilence = DuckPresets.ALL[0].silence

    // ---- hand-over from the UI to the foreground service ----
    @Volatile var pendingConfig: RecConfig? = null
    @Volatile var projResultCode = 0
    @Volatile var projData: Intent? = null
    @Volatile var onEnded: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var thread: Thread? = null
    private var projection: MediaProjection? = null
    private var tmp: File? = null
    private var takeChannels = 1
    private var takeRate = 44100
    @Volatile private var takeFrames = 0L

    fun needsProjection(src: RecSource) = src != RecSource.MIC

    /** Starts recording. Returns an error text, or null when recording started. Runs on the main thread. */
    @SuppressLint("MissingPermission")
    fun begin(ctx: Context, cfg: RecConfig, proj: MediaProjection?): String? {
        if (state != RecState.IDLE) return "A recording is already running."
        val useMic = cfg.source != RecSource.INTERNAL
        val useSys = cfg.source != RecSource.MIC && !(cfg.source == RecSource.BOTH && cfg.live)
        val liveMusic = cfg.source == RecSource.BOTH && cfg.live
        if (useSys && Build.VERSION.SDK_INT < 29) return "Internal Recording needs Android 10 or newer."
        if (useSys && proj == null) return "Permission to record internal audio was not given."

        var mic: AudioRecord? = null
        var sys: AudioRecord? = null
        var rate = cfg.sampleRate
        try {
            val rates = listOf(cfg.sampleRate, 44100, 48000).distinct()
            var ok = false
            for (r in rates) {
                mic?.release(); sys?.release(); mic = null; sys = null
                val block = r / 50
                try {
                    if (useMic) {
                        val minB = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                        val rec = AudioRecord(
                            MediaRecorder.AudioSource.MIC, r, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, max(minB, block * 2 * 8)
                        )
                        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); continue }
                        mic = rec
                    }
                    if (useSys && Build.VERSION.SDK_INT >= 29) {
                        val minB = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                        val s2 = buildSystemRecord(proj!!, r, max(minB, block * 4 * 8))
                        if (s2.state != AudioRecord.STATE_INITIALIZED) { s2.release(); mic?.release(); mic = null; continue }
                        sys = s2
                    }
                    rate = r
                    ok = true
                    break
                } catch (_: IllegalArgumentException) {
                } catch (_: UnsupportedOperationException) {
                }
            }
            if (!ok) return "The recorder could not be started. Another app may be using the microphone."

            val outCh = if (cfg.source == RecSource.MIC) 1 else 2
            var music = cfg.music
            if (liveMusic && music != null && (music.sampleRate != rate || music.channels != 2)) {
                music = music.convertTo(rate, 2)
            }
            val file = File.createTempFile("rec_", ".pcm", ctx.cacheDir)
            tmp = file
            takeChannels = outCh
            takeRate = rate
            takeFrames = 0L
            hasTake = false
            elapsedMs = 0L
            projection = proj
            paused = false
            running = true
            state = RecState.RECORDING
            mic?.startRecording()
            sys?.startRecording()

            val t = Thread {
                runLoop(cfg, mic, sys, music, rate, outCh, file)
            }
            thread = t
            t.start()
            return null
        } catch (e: SecurityException) {
            cleanup(mic, sys)
            return "Microphone permission is missing."
        } catch (e: Exception) {
            cleanup(mic, sys)
            return "The recorder could not be started: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun cleanup(mic: AudioRecord?, sys: AudioRecord?) {
        try { mic?.release() } catch (_: Exception) {}
        try { sys?.release() } catch (_: Exception) {}
        running = false
        state = RecState.IDLE
        tmp?.delete()
        tmp = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
    }

    @RequiresApi(29)
    private fun buildSystemRecord(proj: MediaProjection, sr: Int, bytes: Int): AudioRecord {
        val cfg = AudioPlaybackCaptureConfiguration.Builder(proj)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        return AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(cfg)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sr)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bytes)
            .build()
    }

    private fun readFull(r: AudioRecord, buf: ShortArray, n: Int): Boolean {
        var got = 0
        while (got < n && running) {
            val k = r.read(buf, got, n - got)
            if (k <= 0) return false
            got += k
        }
        return got == n
    }

    private fun softClip(v: Float): Short {
        val a = abs(v)
        if (a <= 29491f) return v.toInt().toShort()
        val t = (a - 29491f) / 3276f
        val o = (29491f + 3276f * (t / (1f + t))).coerceAtMost(32767f)
        return (if (v < 0) -o else o).toInt().toShort()
    }

    private fun runLoop(
        cfg: RecConfig, mic: AudioRecord?, sys: AudioRecord?, music: PcmAudio?,
        rate: Int, outCh: Int, file: File
    ) {
        val block = rate / 50                       // 20 ms
        val blockMs = 1000f * block / rate
        val liveMusic = cfg.source == RecSource.BOTH && cfg.live && music != null
        val micBuf = ShortArray(block)
        val sysBuf = ShortArray(block * 2)
        val out = ShortArray(block * outCh)
        val bytes = ByteArray(block * outCh * 2)
        var monitor: AudioTrack? = null
        val ducker = LiveDucker()
        var prevEnv = 1f

        // music segment [mStart, mEnd)
        var mStart = 0
        var segLen = 0
        if (music != null) {
            mStart = music.msToFrame(cfg.musicStartMs)
            val mEnd = if (cfg.musicEndMs <= 0L) music.frames else max(mStart, music.msToFrame(cfg.musicEndMs))
            segLen = mEnd - mStart
        }
        var musicPos = 0
        var maxFrames = Long.MAX_VALUE

        try {
            val rt = Runtime.getRuntime()
            val budget = (rt.maxMemory() * 0.15).toLong().coerceAtLeast(24L * 1024 * 1024)
            maxFrames = budget / (2L * outCh)

            if (liveMusic) {
                val minB = AudioTrack.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_OUT_STEREO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                monitor = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
                    )
                    .setBufferSizeInBytes(max(minB, block * 4 * 2))
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                monitor?.play()
            }

            BufferedOutputStream(FileOutputStream(file), 1 shl 16).use { os ->
                var lastTick = 0L
                while (running) {
                    if (mic != null && !readFull(mic, micBuf, block)) break
                    if (sys != null && !readFull(sys, sysBuf, block)) break
                    if (paused) continue

                    if (outCh == 1) {
                        System.arraycopy(micBuf, 0, out, 0, block)
                    } else {
                        var envNow = 1f
                        val mode = cfg.liveMode
                        if (liveMusic && mode == LiveMode.DUCKING) {
                            envNow = ducker.process(micBuf, block, duckPreset, duckAmount, duckSilence, blockMs)
                        }
                        val mg = musicGain
                        val vg = if (mode == LiveMode.MIXING) voiceGain else 1f
                        for (i in 0 until block) {
                            val e = prevEnv + (envNow - prevEnv) * (i + 1) / block
                            val m = if (mic != null) micBuf[i] * vg else 0f
                            var l = m
                            var r = m
                            if (sys != null) { l += sysBuf[i * 2]; r += sysBuf[i * 2 + 1] }
                            if (liveMusic && segLen > 0) {
                                var mi = musicPos + i
                                if (mi >= segLen) mi = if (cfg.loopMusic) mi % segLen else -1
                                if (mi >= 0) {
                                    val idx = (mStart + mi) * 2
                                    l += music!!.samples[idx] * mg * e
                                    r += music.samples[idx + 1] * mg * e
                                }
                            }
                            out[i * 2] = softClip(l)
                            out[i * 2 + 1] = softClip(r)
                        }
                        prevEnv = envNow
                        musicPos += block
                        if (segLen > 0 && cfg.loopMusic) musicPos %= segLen
                    }

                    // hear it live (voice + music + effect) while it is recorded
                    monitor?.write(out, 0, out.size)

                    var bi = 0
                    for (s in out) { bytes[bi++] = (s.toInt() and 0xFF).toByte(); bytes[bi++] = (s.toInt() shr 8).toByte() }
                    os.write(bytes, 0, bi)
                    takeFrames += block
                    val now = System.currentTimeMillis()
                    if (now - lastTick > 250) {
                        lastTick = now
                        elapsedMs = takeFrames * 1000L / rate
                    }
                    if (takeFrames >= maxFrames) {
                        note = "The maximum recording length for this phone's memory was reached, so the recording was stopped."
                        break
                    }
                }
            }
        } catch (t: Throwable) {
            error = "Recording stopped: ${t.message ?: t.javaClass.simpleName}"
        } finally {
            running = false
            try { mic?.stop() } catch (_: Exception) {}
            try { sys?.stop() } catch (_: Exception) {}
            mic?.release(); sys?.release()
            try { monitor?.stop() } catch (_: Exception) {}
            monitor?.release()
            try { projection?.stop() } catch (_: Exception) {}
            projection = null
            elapsedMs = takeFrames * 1000L / rate
            hasTake = takeFrames > 0
            state = RecState.IDLE
            main.post { onEnded?.invoke() }
        }
    }

    fun pause() { if (state == RecState.RECORDING) { paused = true; state = RecState.PAUSED } }
    fun resume() { if (state == RecState.PAUSED) { paused = false; state = RecState.RECORDING } }

    /** Asks the recording to finish. Use [awaitStopped] (off the main thread) before loading the take. */
    fun requestStop() { running = false }

    fun awaitStopped() {
        try { thread?.join(3000) } catch (_: InterruptedException) {}
    }

    /** Reads the finished take. Blocking: call it off the main thread. The temporary file is deleted. */
    fun loadTake(): PcmAudio? {
        val f = tmp ?: return null
        if (!f.exists() || takeFrames <= 0) { discardTake(); return null }
        val total = (f.length() / 2).toInt()
        val samples = ShortArray(total - total % takeChannels)
        BufferedInputStream(FileInputStream(f), 1 shl 16).use { ins ->
            val buf = ByteArray(1 shl 16)
            var si = 0
            var carry = -1
            while (si < samples.size) {
                val n = ins.read(buf)
                if (n <= 0) break
                var i = 0
                if (carry >= 0 && n > 0) {
                    samples[si++] = ((buf[0].toInt() shl 8) or carry).toShort(); i = 1; carry = -1
                }
                while (i + 1 < n && si < samples.size) {
                    samples[si++] = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort()
                    i += 2
                }
                if (i < n && si < samples.size) carry = buf[i].toInt() and 0xFF
            }
        }
        val pcm = PcmAudio(takeRate, takeChannels, samples)
        discardTake()
        return pcm
    }

    fun discardTake() {
        tmp?.delete()
        tmp = null
        hasTake = false
        takeFrames = 0
    }
}
