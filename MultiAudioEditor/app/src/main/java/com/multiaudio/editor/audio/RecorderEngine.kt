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
import android.media.audiofx.AcousticEchoCanceler
import androidx.annotation.RequiresApi
import com.multiaudio.editor.ErrorLog
import com.multiaudio.editor.formatDuration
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
    MIXING("Mixing"),
    DUCKING("Ducking"),
    /** no background music: only the live voice effects (Echo / Reverb / Telephonic) */
    OFF("Off")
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
    val loopMusic: Boolean,
    /** uids of screen readers / their speech engine: their voice is never recorded from the phone sound */
    val excludeUids: List<Int> = emptyList(),
    /** a screen reader is on: the microphone uses echo cancelling so its speech from the speaker is not recorded */
    val screenReader: Boolean = false,
    /** Listen Your Audio During Recording, as it was set BEFORE the recording started */
    val listenVoice: Boolean = true,
    /** a headset is connected: the music and the voice are played in it. Without one nothing is played aloud (no echo). */
    val handsFree: Boolean = true,
    /** "Phone echo canceller (no headset)": off = stable voice level (VOICE_RECOGNITION, no processing) */
    val phoneAec: Boolean = false,
    /** the microphone goes through the live voice effects (stereo output, effects can be switched while recording) */
    val voiceFx: Boolean = false,
    /**
     * Start marker mode "Set Music Start Marker" (the music is NOT cut): the music plays from its beginning and the
     * audio / voice is recorded from the Start Marker ([musicStartMs]). false = "Cut Previous Music": the music starts
     * at the Start Marker together with the recording.
     */
    val keepLeadIn: Boolean = false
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
    private var floorL = 1f
    private var lpY = 0f
    private var hpX = 0f
    private var hpY = 0f
    private var leakRatio = 1f
    private var onsetMs = 0f

    fun reset() {
        follow = 0f; ref = 0.01f; on = false; holdLeft = 0f; p = 0f; floorL = 1f
        hpX = 0f; hpY = 0f; lpY = 0f; leakRatio = 1f; onsetMs = 0f
    }

    /**
     * Returns the music gain (0.05..1) for this block.
     *
     * Only a real voice may duck the music. The detection signal is therefore cleaned first:
     *  - a high-pass filter removes the DC offset and the low rumble / wind that many phone microphones
     *    (especially dual-microphone / stereo-speaker phones) report even in a silent room,
     *  - the part of the signal that is only the music coming back into the microphone (speaker leak) is subtracted
     *    ([musicRms] is the level of the music that is playing now, 0..1),
     *  - the threshold always stays above the measured noise floor of the microphone,
     *  - the level must stay above the threshold for a short time (a click or a puff of air is ignored).
     */
    fun process(
        voice: ShortArray, n: Int, gain: Float, silenceDb: Float, holdMs: Int, blockMs: Float,
        fadeOutMs: Int, fadeInMs: Int, musicRms: Float = 0f
    ): Float {
        var sum = 0f
        var x0 = hpX
        var y0 = hpY
        var l0 = lpY
        // Detection uses only the speech band (about 250 Hz - 3.8 kHz). Many phones (for example the Redmi Note 13 with its
        // MediaTek audio chain) deliver low rumble, hum and high hiss bursts in a silent room: they must never duck the music.
        val sr = n * 1000f / blockMs
        val lpA = (1.0 - exp(-2.0 * Math.PI * 3800.0 / sr)).toFloat()
        for (i in 0 until n) {
            val x = voice[i] / 32768f
            val y = 0.965f * (y0 + x - x0)
            x0 = x; y0 = y
            l0 += lpA * (y - l0)
            sum += l0 * l0
        }
        hpX = x0; hpY = y0; lpY = l0
        val raw = sqrt(sum / max(1, n))
        var level = raw
        if (musicRms > 0.01f) {
            // Leak of the music into the microphone = "microphone level / music level" while nobody speaks.
            // It drops at once, rises slowly (only while the music is not being ducked for a voice) so that a phone
            // whose microphone hears the speaker loudly never ducks the music by itself (up-and-down ducking).
            val ratio = raw / musicRms
            leakRatio = if (ratio < leakRatio) ratio
            else if (!on) min(ratio, leakRatio * (1f + 0.012f * blockMs / 20f) + 0.0005f)
            else leakRatio
            level = max(0f, raw - 1.6f * leakRatio * musicRms)
        }
        follow = max(level, follow * exp(-blockMs / 180f))
        ref = max(follow, ref * exp(-blockMs / 4000f)).coerceAtLeast(0.02f)
        // noise floor: drops at once, rises slowly (6 dB per second) and never above a quarter of the voice level
        floorL = min(max(level, 1e-5f), floorL * exp(blockMs / 1000f * 0.69f))
        floorL = min(floorL, ref * 0.25f)
        // same rule as the Audio Ducking effect: Silence level is an absolute level in dB
        var thrOn = Math.pow(10.0, silenceDb / 20.0).toFloat()
        thrOn = min(thrOn, ref * 0.4f)
        // the noise floor protection comes last so that nothing can lower the threshold below the microphone noise
        thrOn = max(thrOn, floorL * 3f)
        thrOn = max(thrOn, 0.006f)
        val thrOff = thrOn * 0.5f
        if (on) {
            if (follow < thrOff) { on = false; onsetMs = 0f; holdLeft = (holdMs + Ducking.MIN_HOLD_MS).toFloat() }
        } else {
            if (level > thrOn) onsetMs += blockMs else onsetMs = 0f
            if (onsetMs >= 100f) { on = true; holdLeft = 0f }
            else if (holdLeft > 0f) holdLeft -= blockMs
        }
        val target = on || holdLeft > 0f
        p = if (target) min(1f, p + blockMs / max(fadeOutMs, 1))
        else max(0f, p - blockMs / max(fadeInMs, 1))
        val s = p * p * (3f - 2f * p)
        val duck = gain.coerceIn(0.05f, 1f).toDouble()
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
    /** "Set Music Start Marker" mode: how long only the music is recorded before the voice starts (0 = voice is on) */
    var leadInLeftMs by mutableStateOf(0L); private set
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
    /** Audio Ducking values, the same as in the Effects menu */
    @Volatile var duckGain = Math.pow(10.0, DuckPresets.ALL[0].fadeDb / 20.0).toFloat()
    @Volatile var duckSilenceDb = DuckPresets.ALL[0].silenceDb
    @Volatile var duckHoldMs = DuckPresets.ALL[0].holdMs
    /** Fade Out = the music goes down when the voice starts; Fade In = the music comes back after the voice */
    @Volatile var duckFadeOutMs = DuckPresets.ALL[0].attackMs
    @Volatile var duckFadeInMs = DuckPresets.ALL[0].releaseMs
    /** Listen Your Audio During Recording: on = voice + music in the headset, off = only the music */
    @Volatile var listenVoice = true

    // ---- live voice effects (Echo / Reverb / Telephonic), read for every block ----
    @Volatile var fxEchoOn = false
    @Volatile var fxEchoCount = 6
    @Volatile var fxEchoDelaySec = 0.5f
    @Volatile var fxEchoVolDb = -6f
    @Volatile var fxEchoFbDb = -60f
    @Volatile var fxEchoStereo = true
    @Volatile var fxReverbOn = false
    @Volatile var fxReverb: ReverbParams = ReverbPresets.room(20)
    @Volatile var fxPhoneOn = false
    @Volatile var fxPhone: PhoneParams = PhonePresets.preset(1)

    @Volatile private var recRate = 44100
    val recordingRate: Int get() = recRate

    // ---- hand-over from the UI to the foreground service ----
    @Volatile var pendingConfig: RecConfig? = null
    @Volatile var projResultCode = 0
    @Volatile var projData: Intent? = null
    @Volatile var onEnded: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var flushReq = false
    @Volatile private var flushDone = false

    /**
     * Preview of a PAUSED recording: everything recorded so far (the earlier parts stay attached, the music of the live
     * recording is already in it). Call off the main thread. Recording is not changed; Resume attaches the next part.
     */
    fun snapshotTake(): PcmAudio? {
        if (state != RecState.PAUSED || takeFrames <= 0) return null
        flushDone = false
        flushReq = true
        val t0 = System.currentTimeMillis()
        while (!flushDone && state == RecState.PAUSED && System.currentTimeMillis() - t0 < 2000) {
            try { Thread.sleep(10) } catch (_: InterruptedException) { break }
        }
        flushReq = false
        if (!flushDone) return null
        return try { loadTake() } catch (_: Throwable) { null }
    }
    @Volatile private var thread: Thread? = null
    @Volatile private var curMic: AudioRecord? = null
    @Volatile private var curSys: AudioRecord? = null
    @Volatile private var sysPeak = 0
    private var aec: AcousticEchoCanceler? = null
    private var agc: android.media.audiofx.AutomaticGainControl? = null
    private var nsFx: android.media.audiofx.NoiseSuppressor? = null
    private var projection: MediaProjection? = null
    private var tmp: File? = null
    private var takeChannels = 1
    private var takeRate = 44100
    @Volatile private var takeFrames = 0L

    /**
     * The system screen-capture permission (Entire screen / A single app) is only needed to record the sound that other
     * apps play. A live recording (Both + live music) mixes the chosen music itself and records the microphone, so it
     * needs no permission dialog at all: Start begins the recording straight away.
     */
    fun needsProjection(src: RecSource, live: Boolean = false) =
        src != RecSource.MIC && !(src == RecSource.BOTH && live)

    /** The shared app / screen of the capture permission ended while recording (e.g. the shared app was closed) */
    @Volatile var phoneSoundLost = false

    /** Called by the capture permission callback. With a microphone the recording goes on with the microphone only. */
    fun onProjectionStopped(source: RecSource) {
        if (state == RecState.IDLE) return
        if (source == RecSource.BOTH) {
            phoneSoundLost = true
            ErrorLog.warn("Recorder: phone sound", "the screen-capture permission ended; the recording goes on with the microphone only")
            note = "The phone sound is no longer captured (the shared app was closed), so only the microphone is recorded now."
        } else requestStop()
    }

    /** Number of microphone channels of the current take (2 = the phone has two microphones and records stereo). */
    @Volatile private var micChannels = 1

    /** True when the phone reports two or more microphones (or cannot tell: then stereo is tried anyway). */
    private fun hasDualMic(ctx: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                val mics = am.microphones.filter { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC }
                mics.size >= 2
            } else true
        } catch (_: Throwable) { true }
    }

    /** Starts recording. Returns an error text, or null when recording started. Runs on the main thread. */
    @SuppressLint("MissingPermission")
    fun begin(ctx: Context, cfg: RecConfig, proj: MediaProjection?): String? {
        if (state != RecState.IDLE) return "A recording is already running."
        val useMic = cfg.source != RecSource.INTERNAL
        var useSys = cfg.source != RecSource.MIC && !(cfg.source == RecSource.BOTH && cfg.live)
        val liveMusic = cfg.source == RecSource.BOTH && cfg.live
        if (useSys && Build.VERSION.SDK_INT < 29) return "Internal Recording needs Android 10 or newer."
        if (useSys && proj == null) {
            // Both: the recording must still start, with the microphone only
            if (cfg.source == RecSource.BOTH) {
                useSys = false
                note = "The permission to record the phone sound was not given, so only the microphone is recorded."
            } else return "Permission to record internal audio was not given."
        }

        var mic: AudioRecord? = null
        var sys: AudioRecord? = null
        var rate = cfg.sampleRate
        phoneSoundLost = false
        try {
            val rates = listOf(cfg.sampleRate, 44100, 48000).distinct()
            var ok = false
            for (r in rates) {
                mic?.release(); sys?.release(); mic = null; sys = null
                val block = r / 50
                try {
                    if (useMic) {
                        val minB = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                        // with a screen reader on, the "voice communication" source lets the phone cancel the
                        // reader's own speech (coming from the speaker) so it is not recorded
                        // live recording without a headset: the phone's own echo cancelling keeps the speaker music
                        // out of the microphone
                        // stable level: live music without a headset uses the unprocessed VOICE_RECOGNITION source (flat response,
                        // no echo cancelling / noise reduction that dip the voice while music plays). The phone echo canceller
                        // (VOICE_COMMUNICATION) is used only if the user turned it on, or for TalkBack speech outside live mode.
                        val liveNoHeadset = cfg.live && cfg.music != null && !cfg.handsFree
                        val src = if ((cfg.screenReader && !cfg.live) || (liveNoHeadset && cfg.phoneAec)) MediaRecorder.AudioSource.VOICE_COMMUNICATION
                        else if (liveNoHeadset) MediaRecorder.AudioSource.VOICE_RECOGNITION
                        else MediaRecorder.AudioSource.MIC
                        // dual microphone phones record the microphone in stereo; otherwise it is mono
                        var rec: AudioRecord? = null
                        var chs = 1
                        if (src == MediaRecorder.AudioSource.MIC && hasDualMic(ctx)) {
                            try {
                                val minS = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                                val st = AudioRecord(src, r, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, max(minS, block * 4 * 8))
                                if (st.state == AudioRecord.STATE_INITIALIZED) { rec = st; chs = 2 } else {
                                    st.release()
                                    ErrorLog.warn("Recorder: microphone", "stereo (dual) microphone was not available at $r Hz, mono is used")
                                }
                            } catch (e: Exception) {
                                ErrorLog.log("Recorder: dual microphone", e, "rate=$r, mono is used")
                            }
                        }
                        if (rec == null) {
                            rec = AudioRecord(
                                src, r, AudioFormat.CHANNEL_IN_MONO,
                                AudioFormat.ENCODING_PCM_16BIT, max(minB, block * 2 * 8)
                            )
                            chs = 1
                        }
                        if (rec.state != AudioRecord.STATE_INITIALIZED) {
                            rec.release()
                            ErrorLog.warn("Recorder: microphone", "AudioRecord not initialized at $r Hz (source=$src); next rate is tried")
                            continue
                        }
                        micChannels = chs
                        mic = rec
                        // the phone's automatic gain control and noise suppressor pump the microphone level up and down
                        // while music plays: they are switched off for a stable voice level
                        try {
                            if (android.media.audiofx.AutomaticGainControl.isAvailable()) {
                                agc = android.media.audiofx.AutomaticGainControl.create(rec.audioSessionId)?.also { it.enabled = false }
                            }
                            if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                                nsFx = android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)?.also { it.enabled = false }
                            }
                        } catch (e: Exception) {
                            ErrorLog.log("Recorder: gain control", e)
                        }
                        if ((cfg.screenReader && !cfg.live) || (cfg.live && cfg.music != null && !cfg.handsFree && cfg.phoneAec)) {
                            try {
                                if (AcousticEchoCanceler.isAvailable()) {
                                    aec = AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.enabled = true }
                                    if (aec == null) ErrorLog.warn("Recorder: echo canceller", "the phone refused to create the echo canceller; speaker music may reach the microphone")
                                } else {
                                    ErrorLog.warn("Recorder: echo canceller", "not available on this phone; the leak gate alone separates speaker music from the voice")
                                }
                            } catch (e: Exception) {
                                ErrorLog.log("Recorder: echo canceller", e)
                            }
                            // no noise suppressor: it pumps the voice level up and down (voice sometimes lost)
                        }
                    }
                    if (useSys && Build.VERSION.SDK_INT >= 29) {
                        val minB = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                        val s2 = buildSystemRecord(proj!!, r, max(minB, block * 4 * 32), cfg.excludeUids)
                        if (s2.state != AudioRecord.STATE_INITIALIZED) { s2.release(); mic?.release(); mic = null; continue }
                        sys = s2
                    }
                    rate = r
                    ok = true
                    break
                } catch (e: IllegalArgumentException) {
                    ErrorLog.log("Recorder: start at $r Hz", e, "next rate is tried")
                } catch (e: UnsupportedOperationException) {
                    ErrorLog.log("Recorder: start at $r Hz", e, "next rate is tried")
                }
            }
            if (!ok) {
                ErrorLog.warn("Recorder", "no sample rate worked (source=${cfg.source.name}); another app may be using the microphone")
                return "The recorder could not be started. Another app may be using the microphone."
            }

            recRate = rate
            val micCh = if (mic != null) micChannels else 1
            val outCh = if (cfg.source == RecSource.MIC) (if (cfg.voiceFx) 2 else micCh) else 2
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
            leadInLeftMs = 0L
            projection = proj
            paused = false
            sysPeak = 0
            curMic = mic
            curSys = sys
            listenVoice = cfg.listenVoice
            running = true
            state = RecState.RECORDING
            mic?.startRecording()
            sys?.startRecording()
            try {
                val srcName = when (mic?.audioSource) {
                    MediaRecorder.AudioSource.MIC -> "MIC (plain microphone)"
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION -> "VOICE_COMMUNICATION (echo cancelling)"
                    null -> "none"
                    else -> "other(${mic.audioSource})"
                }
                ErrorLog.recorderReport(ctx, listOf(
                    "Source: ${cfg.source.name}  (microphone=${mic != null}, phone sound=${sys != null})",
                    "Android audio source: $srcName, automatic gain control=${if (agc != null) "forced off" else "not present"}, noise suppressor=${if (nsFx != null) "forced off" else "not present"}",
                    "Sample rate: $rate Hz, microphone channels: $micCh, saved channels: $outCh, dual microphone phone=${hasDualMic(ctx)}",
                    "Live recording: ${cfg.live}, mode=${cfg.liveMode.name}, music=${music != null}, loop=${cfg.loopMusic}, " +
                        "music from ${cfg.musicStartMs} ms to ${if (cfg.musicEndMs == 0L) "end" else cfg.musicEndMs.toString() + " ms"}",
                    "Headset connected (hands-free): ${cfg.handsFree}, listen to own voice: ${cfg.listenVoice} (effective: ${cfg.listenVoice && cfg.handsFree})",
                    "Screen reader on: ${cfg.screenReader}, excluded apps: ${cfg.excludeUids.size}",
                    "Live voice effects: ${cfg.voiceFx} (echo=$fxEchoOn reverb=$fxReverbOn telephone=$fxPhoneOn)",
                    "Ducking: gain=${"%.2f".format(duckGain)} silence=${duckSilenceDb} dB hold=${duckHoldMs} ms fadeOut=${duckFadeOutMs} ms fadeIn=${duckFadeInMs} ms",
                    "Music volume gain=${"%.2f".format(musicGain)}, voice gain=${"%.2f".format(voiceGain)}",
                    "Phone-sound capture permission (projection): ${proj != null}"
                ))
            } catch (e: Throwable) {
                ErrorLog.log("Recorder: report", e)
            }

            val t = Thread {
                runLoop(cfg, mic, sys, music, rate, outCh, micCh, file)
            }
            thread = t
            t.start()
            return null
        } catch (e: SecurityException) {
            ErrorLog.log("Recorder: permission", e)
            cleanup(mic, sys)
            return "Microphone permission is missing."
        } catch (e: Exception) {
            ErrorLog.log("Recorder: start", e)
            cleanup(mic, sys)
            return "The recorder could not be started: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun cleanup(mic: AudioRecord?, sys: AudioRecord?) {
        try { aec?.release() } catch (_: Exception) {}
        aec = null
        try { agc?.release() } catch (_: Exception) {}
        agc = null
        try { nsFx?.release() } catch (_: Exception) {}
        nsFx = null
        curMic = null; curSys = null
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
    private fun buildSystemRecord(proj: MediaProjection, sr: Int, bytes: Int, excludeUids: List<Int>): AudioRecord {
        fun capture(withExclusion: Boolean): AudioPlaybackCaptureConfiguration {
            val b = AudioPlaybackCaptureConfiguration.Builder(proj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            // the screen reader (TalkBack, Jieshuo...) and its speech engine are never captured
            if (withExclusion) for (u in excludeUids) b.excludeUid(u)
            return b.build()
        }
        val cfg = try {
            capture(excludeUids.isNotEmpty())
        } catch (_: Exception) {
            capture(false)
        }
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
            if (k <= 0) {
                if (running) ErrorLog.warn("Recorder: microphone read", "AudioRecord.read returned $k (" + when (k) {
                    AudioRecord.ERROR_DEAD_OBJECT -> "dead object: the microphone was taken by another app or the audio service restarted"
                    AudioRecord.ERROR_INVALID_OPERATION -> "invalid operation"
                    AudioRecord.ERROR_BAD_VALUE -> "bad value"
                    0 -> "no data"
                    else -> "unknown error"
                } + ") after $got of $n samples; the recording is stopped")
                return false
            }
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

    /** Non-blocking read: how many shorts were added (0 = nothing available right now, -1 = the recorder failed). */
    private fun readNow(r: AudioRecord, buf: ShortArray, off: Int, n: Int): Int {
        val k = r.read(buf, off, n, AudioRecord.READ_NON_BLOCKING)
        return if (k >= 0) k else -1
    }

    private fun runLoop(
        cfg: RecConfig, mic: AudioRecord?, sys: AudioRecord?, music: PcmAudio?,
        rate: Int, outCh: Int, micCh: Int, file: File
    ) {
        val block = rate / 50                       // 20 ms
        val blockMs = 1000f * block / rate
        val blockNs = (blockMs * 1_000_000f).toLong()
        val liveMusic = cfg.source == RecSource.BOTH && cfg.live && music != null
        val fxActive = liveMusic || cfg.voiceFx || (cfg.source == RecSource.BOTH && cfg.live)
        val sysNeed = block * 2
        val micBuf = ShortArray(block * micCh)
        val micMono = if (micCh == 1) micBuf else ShortArray(block)
        val sysBuf = ShortArray(sysNeed)
        val out = ShortArray(block * outCh)
        val monBuf = ShortArray(block * 2)
        val bytes = ByteArray(block * outCh * 2)
        var monitor: AudioTrack? = null
        val ducker = LiveDucker()
        val fx = LiveFx(rate)
        val vl = FloatArray(block)
        val vr = FloatArray(block)
        var leakRatio = 1f
        var gate = 1f
        var gateHold = 0
        var prevEnv = 1f
        // FIFO for the phone sound: real samples are never thrown away, silence is only added on a real gap
        val sysQ = ShortArray(rate * 2 * 2)
        var sysFill = 0
        var sysFailed = false
        val startNs = System.nanoTime()
        var failNote: String? = null

        // music segment [mStart, mEnd)
        var mStart = 0
        var segLen = 0
        if (music != null) {
            mStart = if (cfg.keepLeadIn) 0 else music.msToFrame(cfg.musicStartMs)
            val mEnd = if (cfg.musicEndMs <= 0L) music.frames else max(mStart, music.msToFrame(cfg.musicEndMs))
            segLen = mEnd - mStart
        }
        var musicPos = 0
        // lead-in (Set Music Start Marker mode): frames that are recorded with the music only
        val leadFrames: Long = if (music != null && cfg.keepLeadIn) music.msToFrame(cfg.musicStartMs).toLong() else 0L
        var framesDone = 0L
        var maxFrames = Long.MAX_VALUE

        try {
            val rt = Runtime.getRuntime()
            val budget = (rt.maxMemory() * 0.15).toLong().coerceAtLeast(24L * 1024 * 1024)
            maxFrames = budget / (2L * outCh)

            // The music is always played to the user (headset or speaker). Without a headset the microphone uses the
            // phone's echo cancelling and a leak gate below, so the speaker music is not recorded a second time.
            // voice-only effects are monitored only in a headset (on the speaker they would feed back into the microphone)
            if (liveMusic || (fxActive && cfg.handsFree)) {
                val minB = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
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

            ErrorLog.action(
                "Recorder: live setup",
                "source=${cfg.source.name} rate=$rate micChannels=$micCh outChannels=$outCh live=${cfg.live} mode=${cfg.liveMode.name} " +
                    "handsFree=${cfg.handsFree} phoneAec=${cfg.phoneAec} screenReader=${cfg.screenReader} voiceFx=${cfg.voiceFx} aec=${aec != null} " +
                    "music=${music != null} loop=${cfg.loopMusic} leadIn=${cfg.keepLeadIn} monitor=${monitor != null} " +
                    "duck=${"%.2f".format(duckGain)} silenceDb=$duckSilenceDb hold=${duckHoldMs}ms"
            )
            // diagnostics of the live part: faults that would otherwise stay invisible are written to the error log
            var dgBlocks = 0
            var dgDuckChanges = 0
            var dgDucked = false
            var dgMicSum = 0.0
            var dgSilent = 0
            var dgGateLow = 0
            var dgWarned = 0
            var dgUnderruns = 0
            var dgPaused = 0
            BufferedOutputStream(FileOutputStream(file), 1 shl 16).use { os ->
                var lastTick = 0L
                while (running) {
                    // 1) microphone: a blocking read that sets the pace (it is released when Stop stops the recorder)
                    if (mic != null && !readFull(mic, micBuf, block * micCh)) break
                    if (micCh == 2) {
                        // the louder microphone is used for detection (the average of two microphones can cancel itself)
                        var el = 0L
                        var er = 0L
                        for (i in 0 until block) { val l = micBuf[i * 2].toLong(); val r = micBuf[i * 2 + 1].toLong(); el += l * l; er += r * r }
                        val o = if (el >= er) 0 else 1
                        for (i in 0 until block) micMono[i] = micBuf[i * 2 + o]
                    }

                    // 2) phone sound: never waits longer than one block, so Stop always works even when nothing is playing
                    if (sys != null && phoneSoundLost) {
                        // the capture permission ended: the phone sound is silence, the microphone goes on
                        java.util.Arrays.fill(sysBuf, 0, sysNeed, 0.toShort())
                    } else if (sys != null) {
                        // with a microphone the mic sets the pace (wait only a little); without it the phone sound sets the
                        // pace (wait up to 100 ms for real data before a gap is filled with silence)
                        val deadline = System.nanoTime() + (if (mic != null) 8_000_000L else 100_000_000L)
                        while (running && sysFill < sysNeed) {
                            val space = sysQ.size - sysFill
                            if (space <= 0) {
                                System.arraycopy(sysQ, sysNeed, sysQ, 0, sysFill - sysNeed)
                                sysFill -= sysNeed
                                continue
                            }
                            val k = readNow(sys, sysQ, sysFill, min(space, sysNeed * 4))
                            if (k < 0) { sysFailed = true; break }
                            if (k == 0) {
                                if (System.nanoTime() >= deadline) break
                                try { Thread.sleep(2) } catch (_: InterruptedException) { break }
                            } else {
                                sysFill += k
                            }
                        }
                        if (sysFailed) { failNote = "The phone-sound recorder stopped working."; ErrorLog.warn("Recorder: phone sound", "the internal-sound AudioRecord failed (screen-capture permission ended?)"); break }
                        if (!running) break
                        if (sysFill >= sysNeed) {
                            System.arraycopy(sysQ, 0, sysBuf, 0, sysNeed)
                            System.arraycopy(sysQ, sysNeed, sysQ, 0, sysFill - sysNeed)
                            sysFill -= sysNeed
                            var pk = sysPeak
                            for (i in 0 until sysNeed) { val a = abs(sysBuf[i].toInt()); if (a > pk) pk = a }
                            sysPeak = pk
                        } else {
                            // a real gap (nothing played): the little that arrived, then silence
                            System.arraycopy(sysQ, 0, sysBuf, 0, sysFill)
                            java.util.Arrays.fill(sysBuf, sysFill, sysNeed, 0.toShort())
                            sysFill = 0
                        }
                    }
                    if (paused) {
                        // a paused recording can be previewed: the part recorded so far is written to the file first
                        if (flushReq) { os.flush(); flushDone = true; flushReq = false }
                        continue
                    }

                    var monitorIsOut = true
                    if (outCh == 1) {
                        System.arraycopy(micMono, 0, out, 0, block)
                    } else {
                        var envNow = 1f
                        val mode = cfg.liveMode
                        val leadIn = framesDone < leadFrames
                        if (liveMusic && mode == LiveMode.DUCKING && !leadIn) {
                            // level of the music that is playing right now (it can come back into the microphone)
                            var mRms = 0f
                            if (segLen > 0) {
                                var ms = 0f
                                for (i in 0 until block) {
                                    val mi0 = musicPos + i
                                    if (mi0 < segLen || cfg.loopMusic) {
                                        val idx0 = (mStart + (if (mi0 >= segLen) mi0 % segLen else mi0)) * 2
                                        val v = music!!.samples[idx0] * musicGain * prevEnv
                                        ms += v * v
                                    }
                                }
                                mRms = sqrt(ms / block) / 32768f
                            }
                            // with a headset nothing of the music can come back into the microphone: no leak subtraction at all
                            envNow = ducker.process(micMono, block, duckGain, duckSilenceDb, duckHoldMs, blockMs, duckFadeOutMs, duckFadeInMs, if (cfg.handsFree) 0f else mRms)
                        }
                        val mg = musicGain
                        val vg = (if (mode == LiveMode.MIXING) voiceGain else 1f) * (if (leadIn) 0f else 1f)
                        // without a headset the processed voice (echo / reverb) must never come out of the speaker: the microphone
                        // would record it again (feedback loop, double recording). Only the music is monitored then.
                        val listen = listenVoice && cfg.handsFree
                        monitorIsOut = listen

                        // leak gate (live recording without a headset): when the microphone only hears the speaker music
                        // (level close to what it heard before for the same music level), it is turned down
                        var gateTarget = 1f
                        if (liveMusic && !cfg.handsFree && mic != null) {
                            var ms = 0f
                            var ls = 0f
                            for (i in 0 until block) {
                                val mi0 = musicPos + i
                                if (segLen > 0 && (mi0 < segLen || cfg.loopMusic)) {
                                    val idx0 = (mStart + (if (mi0 >= segLen) mi0 % segLen else mi0)) * 2
                                    val v = music!!.samples[idx0] * mg * envNow
                                    ms += v * v
                                }
                                val m = micMono[i].toFloat()
                                ls += m * m
                            }
                            val musicRms = sqrt(ms / block)
                            val micRms = sqrt(ls / block)
                            if (musicRms > 300f) {
                                val ratio = micRms / musicRms
                                leakRatio = if (ratio < leakRatio) ratio else min(leakRatio * 1.01f, 4f)
                                val speaking = ratio > leakRatio * 1.5f + 0.004f
                                if (speaking) gateHold = 40
                                if (!speaking && gateHold > 0) gateHold--
                                // only a very small dip (-1 dB): a bigger one is heard as the microphone gain going up and down
                                gateTarget = if (speaking || gateHold > 0) 1f else 0.9f
                            }
                        }
                        val gateStep = if (gateTarget > gate) 0.25f else 0.03f
                        gate += (gateTarget - gate) * gateStep

                        // ---- diagnostics (error log) ----
                        if (liveMusic) {
                            dgBlocks++
                            var ls0 = 0.0
                            var allZero = true
                            for (i in 0 until block) { val m = micMono[i].toInt(); ls0 += (m * m).toDouble(); if (m != 0) allZero = false }
                            dgMicSum += kotlin.math.sqrt(ls0 / block) / 32768.0
                            if (allZero) dgSilent++
                            if (gate < 0.8f) dgGateLow++
                            val nowDucked = envNow < 0.9f
                            if (nowDucked != dgDucked) { dgDucked = nowDucked; dgDuckChanges++ }
                            if (dgBlocks >= 250) { // about 5 seconds
                                val avg = dgMicSum / dgBlocks
                                val under = if (Build.VERSION.SDK_INT >= 24) (try { monitor?.underrunCount ?: 0 } catch (_: Exception) { 0 }) else 0
                                if (dgWarned < 12) {
                                    if (cfg.liveMode == LiveMode.DUCKING && dgDuckChanges >= 6 && avg < 0.02) {
                                        ErrorLog.warn("Live ducking", "the music ducked $dgDuckChanges times in 5 s while the microphone level was low (avg=${"%.4f".format(avg)}); " +
                                            "suspected automatic ducking without speech. leakRatio=${"%.3f".format(leakRatio)} gate=${"%.2f".format(gate)} handsFree=${cfg.handsFree}")
                                        dgWarned++
                                    }
                                    if (dgSilent >= dgBlocks * 0.95) {
                                        ErrorLog.warn("Live recording: microphone", "the microphone delivered only digital silence for 5 s (another app or a privacy switch may block it)")
                                        dgWarned++
                                    }
                                    if (dgGateLow >= dgBlocks * 0.9 && avg > 0.01) {
                                        ErrorLog.warn("Live recording: voice", "the leak gate held the microphone down for 5 s while it heard sound (avg=${"%.4f".format(avg)}); the voice may be too quiet")
                                        dgWarned++
                                    }
                                    if (under > dgUnderruns) {
                                        ErrorLog.warn("Live recording: music playback", "the music player under-ran ${under - dgUnderruns} time(s) (clicks or gaps in the headset)")
                                        dgUnderruns = under; dgWarned++
                                    }
                                }
                                dgBlocks = 0; dgDuckChanges = 0; dgMicSum = 0.0; dgSilent = 0; dgGateLow = 0
                            }
                        }

                        for (i in 0 until block) {
                            vl[i] = if (mic != null) (if (micCh == 2) micBuf[i * 2] else micBuf[i]) * vg * gate else 0f
                            vr[i] = if (mic != null) (if (micCh == 2) micBuf[i * 2 + 1] else micBuf[i]) * vg * gate else 0f
                        }
                        if (fxActive) {
                            fx.echoOn = fxEchoOn; fx.echoCount = fxEchoCount; fx.echoDelaySec = fxEchoDelaySec
                            fx.echoVolDb = fxEchoVolDb; fx.echoFbDb = fxEchoFbDb; fx.echoStereo = fxEchoStereo
                            if (fx.reverb !== fxReverb) fx.reverb = fxReverb
                            fx.reverbOn = fxReverbOn
                            if (fx.phone !== fxPhone) fx.phone = fxPhone
                            fx.phoneOn = fxPhoneOn
                            fx.process(vl, vr, block)
                        }
                        for (i in 0 until block) {
                            val e = prevEnv + (envNow - prevEnv) * (i + 1) / block
                            var l = vl[i]
                            var r = vr[i]
                            var ml = 0f
                            var mr = 0f
                            if (sys != null && !leadIn) { l += sysBuf[i * 2]; r += sysBuf[i * 2 + 1] }
                            if (liveMusic && segLen > 0) {
                                var mi = musicPos + i
                                if (mi >= segLen) mi = if (cfg.loopMusic) mi % segLen else -1
                                if (mi >= 0) {
                                    val idx = (mStart + mi) * 2
                                    ml = music!!.samples[idx] * mg * e
                                    mr = music.samples[idx + 1] * mg * e
                                    l += ml
                                    r += mr
                                }
                            }
                            out[i * 2] = softClip(l)
                            out[i * 2 + 1] = softClip(r)
                            if (!listen) { monBuf[i * 2] = softClip(ml); monBuf[i * 2 + 1] = softClip(mr) }
                        }
                        prevEnv = envNow
                        musicPos += block
                        framesDone += block
                        if (segLen > 0 && cfg.loopMusic) musicPos %= segLen
                    }

                    // hear it live while it is recorded: voice + music, or only the music (Listen Your Audio is off)
                    val mon = monitor
                    if (mon != null) {
                        if (monitorIsOut) mon.write(out, 0, out.size) else mon.write(monBuf, 0, monBuf.size)
                    }

                    var bi = 0
                    for (s in out) { bytes[bi++] = (s.toInt() and 0xFF).toByte(); bytes[bi++] = (s.toInt() shr 8).toByte() }
                    os.write(bytes, 0, bi)
                    takeFrames += block
                    val now = System.currentTimeMillis()
                    if (now - lastTick > 250) {
                        lastTick = now
                        elapsedMs = takeFrames * 1000L / rate
                        leadInLeftMs = if (framesDone < leadFrames) (leadFrames - framesDone) * 1000L / rate else 0L
                    }
                    if (takeFrames >= maxFrames) {
                        note = "The maximum recording length for this phone's memory was reached, so the recording was stopped."
                        ErrorLog.warn("Recorder", "memory limit reached after ${takeFrames / rate} s; recording stopped")
                        break
                    }
                }
            }
        } catch (t: Throwable) {
            error = "Recording stopped: ${t.message ?: t.javaClass.simpleName}"
            failNote = error
            ErrorLog.log("Recorder: recording loop", t, "source=${cfg.source.name} live=${cfg.live} mode=${cfg.liveMode.name}")
        } finally {
            running = false
            try { mic?.stop() } catch (_: Exception) {}
            try { sys?.stop() } catch (_: Exception) {}
            try { aec?.release() } catch (_: Exception) {}
            aec = null
            try { agc?.release() } catch (_: Exception) {}
            agc = null
            try { nsFx?.release() } catch (_: Exception) {}
            nsFx = null
            try { mic?.release() } catch (_: Exception) {}
            try { sys?.release() } catch (_: Exception) {}
            curMic = null; curSys = null
            try { monitor?.stop() } catch (_: Exception) {}
            try { monitor?.release() } catch (_: Exception) {}
            try { projection?.stop() } catch (_: Exception) {}
            projection = null
            elapsedMs = takeFrames * 1000L / rate
            leadInLeftMs = 0L
            hasTake = takeFrames > 0
            if (takeFrames <= 0 && error == null) {
                error = failNote ?: "Nothing was recorded."
            } else if (cfg.source == RecSource.INTERNAL && takeFrames > 0 && sysPeak == 0 && note == null) {
                note = "Only silence was captured. The app that played the sound may not allow its audio to be recorded."
            }
            ErrorLog.result(
                "Recorder (${cfg.source.name})", takeFrames > 0,
                (System.nanoTime() - startNs) / 1_000_000,
                "stopped frames=$takeFrames duration=${formatDuration(elapsedMs)} rate=$rate channels=$outCh" +
                    (if (failNote != null) " problem=$failNote" else "") +
                    (if (cfg.source != RecSource.MIC) " peak=$sysPeak" else "")
            )
            state = RecState.IDLE
            main.post { onEnded?.invoke() }
        }
    }

    fun pause() { if (state == RecState.RECORDING) { paused = true; state = RecState.PAUSED } }
    fun resume() { if (state == RecState.PAUSED) { paused = false; state = RecState.RECORDING } }

    /**
     * Asks the recording to finish. The recorders are stopped too, so a read that is waiting for sound
     * is released at once (this is what made Stop do nothing before). Use [awaitStopped] (off the main thread)
     * before loading the take.
     */
    fun requestStop() {
        running = false
        try { curMic?.stop() } catch (_: Exception) {}
        try { curSys?.stop() } catch (_: Exception) {}
    }

    fun awaitStopped() {
        val t = thread ?: return
        try { t.join(3000) } catch (_: InterruptedException) {}
        if (t.isAlive) {
            // the recording thread did not finish by itself: end it by force so the screen never stays "in progress"
            ErrorLog.action("Recorder", "the recording thread did not stop in time: forced finish")
            try { t.interrupt() } catch (_: Exception) {}
            try { t.join(1500) } catch (_: InterruptedException) {}
            if (t.isAlive) {
                running = false
                hasTake = takeFrames > 0
                state = RecState.IDLE
                main.post { onEnded?.invoke() }
            }
        }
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
