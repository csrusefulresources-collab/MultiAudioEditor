package com.multiaudio.editor

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.multiaudio.editor.audio.AudioDecoder
import com.multiaudio.editor.audio.AudioExporter
import com.multiaudio.editor.audio.DuckParams
import com.multiaudio.editor.audio.Ducking
import com.multiaudio.editor.audio.VolumeCurve
import com.multiaudio.editor.audio.DuckPresets
import com.multiaudio.editor.audio.ExportFormat
import com.multiaudio.editor.audio.ExportSettings
import com.multiaudio.editor.audio.MixSource
import com.multiaudio.editor.audio.PcmAudio
import com.multiaudio.editor.audio.SplicedStereoSource
import com.multiaudio.editor.audio.WavWriter
import com.multiaudio.editor.audio.PcmPlayer
import com.multiaudio.editor.audio.PhonePresets
import com.multiaudio.editor.audio.EchoPresets
import com.multiaudio.editor.audio.ReverbPresets
import com.multiaudio.editor.audio.DuckPreset
import com.multiaudio.editor.audio.LiveMode
import com.multiaudio.editor.audio.RecConfig
import com.multiaudio.editor.audio.RecSource
import com.multiaudio.editor.audio.RecState
import com.multiaudio.editor.audio.RecorderEngine
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        const val MAX_AUDIOS = 10
        const val SKIP_MS = 10_000L
        const val PREVIEW_MS = 10_000L
        const val VOL_MIN = -50
        const val VOL_MAX = 100
        const val MIX_NONE = -1L
        const val FADE_MIN_MS = 10
        const val FADE_MAX_MS = 3000
        private const val MAX_UNDO = 10
        private const val PERSIST_STEPS = 5
        private const val MAX_UNDO_BYTES = 160L * 1024 * 1024
        const val PREFS = "multi_audio_prefs"
        const val KEY_ERROR_LOG = "error_log"
        private const val KEY_MODE = "selection_mode"
        private const val KEY_FORMAT = "export_format"
        private const val KEY_BITRATE = "export_bitrate"
        private const val KEY_RATE = "export_rate"
        private const val KEY_CHANNELS = "export_channels"
        private const val KEY_ASK = "ask_before_saving"
        private const val KEY_FOLDER = "default_folder"
        private const val KEY_REC_LISTEN = "rec_listen_voice"
        private const val KEY_REQ_HANDSFREE = "require_handsfree"
        private const val KEY_SKIP = "skip_ms"
        private const val KEY_SKIP_CUSTOM = "skip_custom"
        private const val KEY_HISTORY = "history_on"
        private const val KEY_RECENT = "show_recent"
        private const val KEY_HISTORY_DAYS = "history_days"
        private const val KEY_HISTORY_CUSTOM = "history_custom"
    }

    private class EditResult(val pcm: PcmAudio, val startMs: Long, val endMs: Long, val clip: PcmAudio? = null)
    private class Snap(val pcm: PcmAudio, val startMs: Long, val endMs: Long, val edited: Boolean)
    private class History {
        val undo = ArrayDeque<Snap>()
        val redo = ArrayDeque<Snap>()
    }

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val player = PcmPlayer()
    private val previewPlayer = PcmPlayer()
    private val histories = mutableMapOf<Long, History>()
    /** the selection as it was when Save was last pressed in Selection (or after the last edit): Undo goes back to it */
    private val confirmedSel = HashMap<Long, Pair<Long, Long>>()
    /** audios whose record was deleted in Recent Files while they are still open: they are not saved again */
    private val noHistory = HashSet<Long>()
    // time based, so new audios never collide with the ids of audios kept in the private library
    private var nextId = System.currentTimeMillis()
    private var pausedMs: Long? = null

    @Volatile private var liveMusicGain = VolumeCurve.gain(VolumeCurve.DEFAULT, VolumeCurve.MUSIC_BASE)
    @Volatile private var liveAudioGain = VolumeCurve.gain(VolumeCurve.DEFAULT, VolumeCurve.AUDIO_BASE)
    @Volatile private var exportCancelled = false
    private var activeMix: MixSource? = null
    private var activeDucking = false
    private var duckJob: Job? = null
    private var effectPreviewActive = false
    private var effectPreviewPos = 0L
    private var effectPreviewAudio: AudioItem? = null
    private var effectRefreshJob: Job? = null
    private var musicCacheSrc: PcmAudio? = null
    private var musicCacheRate = 0
    private var musicCacheCh = 0
    private var musicCache: PcmAudio? = null

    // ---- state ----
    var audios by mutableStateOf<List<AudioItem>>(emptyList()); private set
    var selectedIndex by mutableStateOf<Int?>(null); private set
    var selectionMode by mutableStateOf(
        runCatching { SelectionMode.valueOf(prefs.getString(KEY_MODE, null) ?: "") }.getOrDefault(SelectionMode.MARKER)
    ); private set
    var message by mutableStateOf<String?>(null); private set
    var isBusy by mutableStateOf(false); private set
    var busyText by mutableStateOf(""); private set
    var clipboard by mutableStateOf<PcmAudio?>(null); private set
    var positionMs by mutableStateOf(0L); private set
    var isPlaying by mutableStateOf(false); private set
    var playMode by mutableStateOf(PlayMode.BEGINNING); private set
    var importProgress by mutableStateOf(-1f); private set
    var importLabel by mutableStateOf(""); private set
    /** Title of the progress dialog when it is not the normal import ("Importing audio" / "Recovering audio") */
    var progressTitle by mutableStateOf<String?>(null); private set
    var exportProgress by mutableStateOf(-1f); private set
    var undoCount by mutableStateOf(0); private set
    var redoCount by mutableStateOf(0); private set

    // effects
    var pendingEffect by mutableStateOf<PendingEffect?>(null); private set
    var isPreviewPlaying by mutableStateOf(false); private set

    // mix / ducking
    var mixSourceId by mutableStateOf(MIX_NONE); private set
    var mixMusicStartMs by mutableStateOf(0L); private set
    var mixMusicVol by mutableStateOf(VolumeCurve.DEFAULT); private set
    var mixAudioVol by mutableStateOf(VolumeCurve.DEFAULT); private set
    var mixLoop by mutableStateOf(false); private set
    var musicPositionMs by mutableStateOf(0L); private set
    var isMusicPlaying by mutableStateOf(false); private set
    var duckPresetIndex by mutableStateOf(0); private set
    var duckAmount by mutableStateOf(DuckPresets.ALL[0].amount); private set
    var duckSilence by mutableStateOf(DuckPresets.ALL[0].silence); private set
    /** Fade Out: how fast the music goes down when the voice starts. Fade In: how fast it comes back. */
    var duckFadeOutMs by mutableStateOf(DuckPresets.ALL[0].attackMs); private set
    var duckFadeInMs by mutableStateOf(DuckPresets.ALL[0].releaseMs); private set
    /** GoldWave-style ducking values: Fade volume (dB), Voice volume (dB), Silence level (dB), Silence allowed (ms) */
    var duckFadeDb by mutableStateOf(DuckPresets.ALL[0].fadeDb); private set
    var duckVoiceDb by mutableStateOf(DuckPresets.ALL[0].voiceDb); private set
    var duckSilenceDb by mutableStateOf(DuckPresets.ALL[0].silenceDb); private set
    var duckHoldMs by mutableStateOf(DuckPresets.ALL[0].holdMs); private set
    @Volatile private var duckVoiceLin = Math.pow(10.0, DuckPresets.ALL[0].voiceDb / 20.0).toFloat()
    /** Increases whenever an action finished successfully: the app then returns to the Home screen. */
    var homeRequest by mutableStateOf(0); private set
    var mixScope by mutableStateOf(MixScope.WHOLE); private set
    var mixMarkerMode by mutableStateOf(MarkerMode.KEEP); private set
    var exportStatus by mutableStateOf(""); private set

    // recorder
    var recSource by mutableStateOf(RecSource.MIC); private set
    var recLive by mutableStateOf(false); private set
    var recLiveMode by mutableStateOf(LiveMode.DUCKING); private set
    var recMusicName by mutableStateOf<String?>(null); private set
    var recMusicStartMs by mutableStateOf(0L); private set
    /** 0 = the music plays to its end */
    var recMusicEndMs by mutableStateOf(0L); private set
    var recMusicLoop by mutableStateOf(true); private set
    /** Start marker mode of the live recording (same two modes as Mix / Ducking) */
    var recMarkerMode by mutableStateOf(MarkerMode.CUT_PREVIOUS); private set
    fun updateRecMarkerMode(m: MarkerMode) { recMarkerMode = m }
    var recMusicVol by mutableStateOf(VolumeCurve.DEFAULT); private set
    var recVoiceVol by mutableStateOf(VolumeCurve.DEFAULT); private set
    var recDuckPreset by mutableStateOf(0); private set
    var recDuckAmount by mutableStateOf(DuckPresets.ALL[0].amount); private set
    var recDuckSilence by mutableStateOf(DuckPresets.ALL[0].silence); private set
    var recDuckFadeOutMs by mutableStateOf(DuckPresets.ALL[0].attackMs); private set
    var recDuckFadeInMs by mutableStateOf(DuckPresets.ALL[0].releaseMs); private set
    var recDuckFadeDb by mutableStateOf(DuckPresets.ALL[0].fadeDb); private set
    var recDuckSilenceDb by mutableStateOf(DuckPresets.ALL[0].silenceDb); private set
    var recDuckHoldMs by mutableStateOf(DuckPresets.ALL[0].holdMs); private set
    /** Listen Your Audio During Recording: on = you hear your voice and the music, off = only the music. */
    // ---- live voice effects (Live Recording): Echo, Reverb, Telephonic ----
    var recEchoOn by mutableStateOf(false); private set
    var recEchoPreset by mutableStateOf(0); private set
    var recEchoCount by mutableStateOf(EchoPresets.LIST[0].echoes.toFloat()); private set
    var recEchoDelay by mutableStateOf(EchoPresets.LIST[0].delay); private set
    var recEchoVolDb by mutableStateOf(EchoPresets.LIST[0].volumeDb); private set
    var recEchoFbDb by mutableStateOf(EchoPresets.LIST[0].feedbackDb); private set
    var recEchoStereo by mutableStateOf(EchoPresets.LIST[0].stereo); private set
    var recReverbOn by mutableStateOf(false); private set
    var recReverbIdx by mutableStateOf(ReverbPresets.LIVE.indexOfFirst { it.first == "Room 20 m" }.coerceAtLeast(0)); private set
    var recReverbVol by mutableStateOf(VolumeCurve.DEFAULT); private set
    var recPhoneOn by mutableStateOf(false); private set
    var recPhoneIdx by mutableStateOf(1); private set

    // Routing: Echo keeps Echo active; Reverb switches Echo off; Telephonic switches Echo off
    fun setRecEcho(on: Boolean) { recEchoOn = on; pushRecLive() }
    fun setRecReverb(on: Boolean) { recReverbOn = on; if (on) recEchoOn = false; pushRecLive() }
    fun setRecPhone(on: Boolean) { recPhoneOn = on; if (on) recEchoOn = false; pushRecLive() }
    fun updateRecEchoPreset(i: Int) {
        val p = EchoPresets.LIST[i.coerceIn(0, EchoPresets.LIST.size - 1)]
        recEchoPreset = EchoPresets.LIST.indexOf(p)
        recEchoCount = p.echoes.toFloat(); recEchoDelay = p.delay; recEchoVolDb = p.volumeDb
        recEchoFbDb = p.feedbackDb; recEchoStereo = p.stereo
        pushRecLive()
    }
    fun updateRecEchoCount(v: Float) { recEchoCount = v.coerceIn(1f, 50f); pushRecLive() }
    fun updateRecEchoDelay(v: Float) { recEchoDelay = v.coerceIn(0.01f, 10f); pushRecLive() }
    fun updateRecEchoVolDb(v: Float) { recEchoVolDb = v.coerceIn(-100f, 0f); pushRecLive() }
    fun updateRecEchoFbDb(v: Float) { recEchoFbDb = v.coerceIn(-100f, -1f); pushRecLive() }
    fun updateRecEchoStereo(v: Boolean) { recEchoStereo = v; pushRecLive() }
    fun updateRecReverbIdx(i: Int) { recReverbIdx = i.coerceIn(0, ReverbPresets.LIVE.size - 1); pushRecLive() }
    fun updateRecReverbVol(v: Int) { recReverbVol = v.coerceIn(VOL_MIN, VOL_MAX); pushRecLive() }
    fun updateRecPhoneIdx(i: Int) { recPhoneIdx = i.coerceIn(0, PhonePresets.NAMES.size - 1); pushRecLive() }

    var requireHandsFree by mutableStateOf(prefs.getBoolean(KEY_REQ_HANDSFREE, true)); private set
    fun updateRequireHandsFree(v: Boolean) { requireHandsFree = v; prefs.edit().putBoolean(KEY_REQ_HANDSFREE, v).apply() }
    var recListenVoice by mutableStateOf(prefs.getBoolean(KEY_REC_LISTEN, true)); private set
    var recPhoneAec by mutableStateOf(prefs.getBoolean("rec_phone_aec", false)); private set
    fun updateRecPhoneAec(v: Boolean) { recPhoneAec = v; prefs.edit().putBoolean("rec_phone_aec", v).apply() }
    var recMusicPosMs by mutableStateOf(0L); private set
    /** The finished recording waiting for Preview / Save / Discard. */
    var recTake by mutableStateOf<PcmAudio?>(null); private set
    /** Simple (non-live) recording: saving starts by itself after Stop. */
    var recAutoSave by mutableStateOf(false); private set
    private var recMusic: PcmAudio? = null
    /** "Set Music Start Marker" mode: the music before the Start Marker is attached in front of the recording (not played live, not ducked) */
    private var recAttachLead = false

    private fun withLead(pcm: PcmAudio): PcmAudio {
        val m = recMusic
        if (!recAttachLead || m == null || recMusicStartMs <= 0L) return pcm
        return try {
            val lead = m.slice(0L, min(recMusicStartMs, m.durationMs)).convertTo(pcm.sampleRate, pcm.channels)
            val g = RecorderEngine.musicGain
            val o = ShortArray(lead.samples.size)
            for (i in o.indices) o[i] = (lead.samples[i] * g).toInt().coerceIn(-32768, 32767).toShort()
            pcm.insert(PcmAudio(lead.sampleRate, lead.channels, o), 0L)
        } catch (t: Throwable) {
            ErrorLog.log("Recorder: attach earlier music", t)
            pcm
        }
    }
    private var recLoading = false
    private var recLiveRun = false
    /** the running recording has the live voice effects (Echo / Reverb / Telephonic) */
    fun fxRunning(): Boolean = recLiveRun
    private var pendingSaveScope = SaveScope.FULL

    // export / settings
    var exportFormat by mutableStateOf(
        runCatching { ExportFormat.valueOf(prefs.getString(KEY_FORMAT, null) ?: "") }.getOrDefault(ExportFormat.WAV)
    ); private set
    var exportBitrate by mutableStateOf(prefs.getInt(KEY_BITRATE, 128)); private set
    var exportSampleRate by mutableStateOf(prefs.getInt(KEY_RATE, 44100)); private set
    var exportChannels by mutableStateOf(prefs.getInt(KEY_CHANNELS, 2)); private set
    // quality of the recorder only ("Set Quality for Recording"); the saved audios and the music import keep their own settings
    var recFormat by mutableStateOf(
        runCatching { ExportFormat.valueOf(prefs.getString("rec_format", null) ?: "") }.getOrDefault(exportFormat)
    ); private set
    var recBitrate by mutableStateOf(prefs.getInt("rec_bitrate", exportBitrate)); private set
    var recRate by mutableStateOf(prefs.getInt("rec_rate", exportSampleRate)); private set
    var recChannels by mutableStateOf(prefs.getInt("rec_channels", exportChannels)); private set
    fun updateRecFormat(f: ExportFormat) {
        recFormat = f; prefs.edit().putString("rec_format", f.name).apply()
        val rates = ConvertEngine.rateOptions(f)
        if (recRate !in rates) updateRecRate(rates.minByOrNull { abs(it - recRate) } ?: rates.first())
        val br = ConvertEngine.bitrateOptions(f, recRate)
        if (recBitrate !in br) updateRecBitrate(br.minByOrNull { abs(it - recBitrate) } ?: br.first())
    }
    fun updateRecBitrate(v: Int) { recBitrate = v; prefs.edit().putInt("rec_bitrate", v).apply() }
    fun updateRecRate(v: Int) {
        recRate = v; prefs.edit().putInt("rec_rate", v).apply()
        val br = ConvertEngine.bitrateOptions(recFormat, v)
        if (recBitrate !in br) updateRecBitrate(br.minByOrNull { abs(it - recBitrate) } ?: br.first())
    }
    fun updateRecChannels(v: Int) { recChannels = v; prefs.edit().putInt("rec_channels", v).apply() }
    var askBeforeSaving by mutableStateOf(prefs.getBoolean(KEY_ASK, true)); private set
    var defaultFolderUri by mutableStateOf(prefs.getString(KEY_FOLDER, null)); private set
    var errorLogEnabled by mutableStateOf(prefs.getBoolean(KEY_ERROR_LOG, false)); private set

    /** Fast forward / rewind step (Settings) and whether it was typed as a Custom value */
    var skipMs by mutableStateOf(prefs.getLong(KEY_SKIP, SKIP_MS)); private set
    var skipCustom by mutableStateOf(prefs.getBoolean(KEY_SKIP_CUSTOM, false)); private set
    fun updateSkipPreset(ms: Long) { skipMs = ms; skipCustom = false; prefs.edit().putLong(KEY_SKIP, ms).putBoolean(KEY_SKIP_CUSTOM, false).apply() }
    fun updateSkipCustom(ms: Long) {
        skipMs = ms.coerceIn(1L, 24L * 3600_000L); skipCustom = true
        prefs.edit().putLong(KEY_SKIP, skipMs).putBoolean(KEY_SKIP_CUSTOM, true).apply()
    }

    /** History (recovery of the imported audios): on/off and how long it is kept */
    var historyEnabled by mutableStateOf(prefs.getBoolean(KEY_HISTORY, true)); private set
    var historyDays by mutableStateOf(prefs.getInt(KEY_HISTORY_DAYS, 7)); private set
    var historyCustom by mutableStateOf(prefs.getBoolean(KEY_HISTORY_CUSTOM, false)); private set
    fun updateHistoryEnabled(v: Boolean) {
        historyEnabled = v; prefs.edit().putBoolean(KEY_HISTORY, v).apply()
        if (!v) LibraryStore.clearAll(getApplication<Application>())
    }
    fun updateHistoryPreset(days: Int) { historyDays = days; historyCustom = false; prefs.edit().putInt(KEY_HISTORY_DAYS, days).putBoolean(KEY_HISTORY_CUSTOM, false).apply() }
    fun updateHistoryCustom(days: Int) {
        historyDays = days.coerceIn(1, 365); historyCustom = true
        prefs.edit().putInt(KEY_HISTORY_DAYS, historyDays).putBoolean(KEY_HISTORY_CUSTOM, true).apply()
    }

    init {
        ErrorLog.init(app)
        ToolRecents.init(app)
        ErrorLog.enabled = errorLogEnabled
        ErrorLog.session(app)
        LibraryStore.video = prefs.getBoolean("video_mode", false)
        ConvertEngine.appVideo = LibraryStore.video
        ConvertEngine.videoMode = LibraryStore.video
        checkRecover()
    }

    val selectedAudio: AudioItem? get() = audios.getOrNull(selectedIndex ?: -1)
    /** counts up when an import from Recent is complete: the app returns to the player home screen */
    var goHomeTick by mutableStateOf(0); private set
    val importing: Boolean get() = importProgress >= 0f
    /** import / recover / delete / music import is running: the screen shows only that work until it is complete */
    val exclusiveWork: Boolean get() = importing || recMusicLoading ||
        (isBusy && (busyText.startsWith("Importing") || busyText.startsWith("Recovering") ||
            busyText.startsWith("Deleting") || busyText.startsWith("Loading background")))
    val exporting: Boolean get() = exportProgress >= 0f
    val hasEdits: Boolean get() = audios.any { it.edited }
    /** Save is shown when something was edited, or when the user has chosen a part of an audio. */
    val showSave: Boolean get() = selectedAudio != null
    val defaultFolderName: String
        get() = defaultFolderUri?.let {
            runCatching { Uri.decode(Uri.parse(it).lastPathSegment ?: it) }.getOrDefault(it)
        } ?: "Not set"

    fun clearMessage() { message = null }
    fun showMessage(text: String) { message = text }

    private fun describe(a: AudioItem): String =
        "audio=\"${a.name}\" duration=${formatDuration(a.durationMs)} " +
            "format=${a.pcm.sampleRate} Hz ${if (a.pcm.channels == 1) "mono" else "stereo"} " +
            "selection=${formatDuration(a.startMs)} to ${formatDuration(a.endMs)}"

    private fun fail(feature: String, t: Throwable, userMessage: String? = null) {
        ErrorLog.log(feature, t)
        message = userMessage
            ?: if (t is IllegalStateException && !t.message.isNullOrBlank()) t.message
            else "$feature failed: ${t.message ?: t.javaClass.simpleName}"
    }

    // ---------------- settings ----------------

    fun updateSelectionMode(mode: SelectionMode) {
        selectionMode = mode
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }
    fun updateExportFormat(f: ExportFormat) { exportFormat = f; prefs.edit().putString(KEY_FORMAT, f.name).apply() }
    fun updateExportBitrate(v: Int) { exportBitrate = v; prefs.edit().putInt(KEY_BITRATE, v).apply() }
    fun updateExportSampleRate(v: Int) { exportSampleRate = v; prefs.edit().putInt(KEY_RATE, v).apply() }
    fun updateExportChannels(v: Int) { exportChannels = v; prefs.edit().putInt(KEY_CHANNELS, v).apply() }
    fun updateAskBeforeSaving(v: Boolean) { askBeforeSaving = v; prefs.edit().putBoolean(KEY_ASK, v).apply() }
    fun updateDefaultFolder(uri: String) {
        defaultFolderUri = uri
        prefs.edit().putString(KEY_FOLDER, uri).apply()
        message = "Default folder set."
    }
    fun updateErrorLogEnabled(v: Boolean) {
        errorLogEnabled = v
        ErrorLog.enabled = v
        if (v) ErrorLog.session(getApplication<Application>())
        prefs.edit().putBoolean(KEY_ERROR_LOG, v).apply()
    }
    fun copyErrorLog() {
        val text = ErrorLog.read()
        if (text.isBlank()) { message = "The error log is empty."; return }
        val cm = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("APK Error Log", text))
        message = "Error log copied to the clipboard."
    }
    /** The newest part of the log, small enough to be shared as text. */
    fun errorLogShareText(): String = ErrorLog.read().takeLast(200_000)

    fun clearErrorLog() {
        ErrorLog.clear()
        message = "Error log cleared."
    }

    // ---------------- list / import / close ----------------

    fun canImportMore(): Boolean = audios.size < MAX_AUDIOS

    fun selectAudio(index: Int) {
        stopAllPlayback()
        selectedIndex = index
        positionMs = 0L
        pendingEffect = null
        refreshHistory()
    }

    fun closeAudio(index: Int) {
        val item = audios.getOrNull(index) ?: return
        stopAllPlayback()
        ErrorLog.action("Close audio", describe(item))
        audios = audios.toMutableList().also { it.removeAt(index) }
        histories.remove(item.id)
        confirmedSel.remove(item.id)
        val sel = selectedIndex
        selectedIndex = when {
            sel == null -> null
            sel == index -> null
            sel > index -> sel - 1
            else -> sel
        }
        pendingEffect = null
        positionMs = 0L
        refreshHistory()
        message = "Audio closed."
        persistNow()
    }

    /** Names of the audios that are being imported (shown in the import dialog). */
    var importNames by mutableStateOf<List<String>>(emptyList()); private set
    @Volatile private var importCancelled = false
    fun cancelImport() { importCancelled = true }

    fun importAudios(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (isBusy) { message = "Please wait..."; return }
        val free = MAX_AUDIOS - audios.size
        if (free <= 0) { message = "You can import a maximum of $MAX_AUDIOS audios."; return }
        val fresh = uris.distinct().filter { u -> audios.none { it.uri == u } }
        if (fresh.isEmpty()) { message = "This audio is already imported."; return }
        val toAdd = fresh.take(free)
        val skipped = fresh.size - toAdd.size

        isBusy = true
        busyText = "Importing audio..."
        importCancelled = false
        importProgress = 0f
        importNames = emptyList()
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val failed = mutableListOf<String>()
            val notes = java.util.Collections.synchronizedList(mutableListOf<String>())
            val reasons = mutableListOf<String>()
            val rt = Runtime.getRuntime()
            val maxMem = rt.maxMemory()
            val used = rt.totalMemory() - rt.freeMemory()
            val n = toAdd.size
            // all audios are imported at the same time and share the memory
            val budget = (min((maxMem * 0.22).toLong() * 2, ((maxMem - used) * 0.55).toLong()) / n)
                .coerceAtLeast(24L * 1024 * 1024)
            val names = withContext(Dispatchers.IO) { toAdd.map { AudioUtils.queryName(ctx, it) } }
            importNames = names
            val prog = FloatArray(n)
            class Res(val item: AudioItem?, val failName: String?, val reason: String)
            val ids = LongArray(n) { nextId++ }
            val results = toAdd.indices.map { i ->
                viewModelScope.async(Dispatchers.IO) {
                    val u = toAdd[i]
                    val name = names[i]
                    try {
                        val pcm = AudioDecoder.decode(ctx, u, budget, { notes += it }) { p ->
                            if (importCancelled) throw java.util.concurrent.CancellationException("Cancelled")
                            prog[i] = p
                            importProgress = prog.sum() / n
                        }
                        prog[i] = 1f
                        importProgress = prog.sum() / n
                        ErrorLog.action("Import audio", "file=\"$name\" imported duration=${formatDuration(pcm.durationMs)} " +
                            "format=${pcm.sampleRate} Hz ${if (pcm.channels == 1) "mono" else "stereo"}")
                        Res(AudioItem(ids[i], u, name, pcm, 0L, pcm.durationMs), null, "")
                    } catch (c: java.util.concurrent.CancellationException) {
                        Res(null, null, "")
                    } catch (t: Throwable) {
                        ErrorLog.log("Import audio ($name)", t)
                        Res(null, name, when {
                            t is OutOfMemoryError -> "Not enough memory for $name. Try a shorter audio."
                            t is IllegalStateException && !t.message.isNullOrBlank() -> t.message!!
                            else -> ""
                        })
                    }
                }
            }.map { it.await() }
            val wasCancelled = importCancelled
            importProgress = -1f
            importNames = emptyList()
            for (r in results) if (r.failName != null) { failed += r.failName; reasons += r.reason }
            val added = if (wasCancelled) emptyList() else results.mapNotNull { it.item }
            audios = audios + added
            // the imported audio is selected at once (with several audios: the first one)
            if (added.isNotEmpty()) {
                val first = audios.indexOfFirst { it.id == added.first().id }
                if (first >= 0) { selectedIndex = first; positionMs = 0L; pendingEffect = null; refreshHistory() }
            }
            for (a in added) actionLog.getOrPut(a.id) { mutableListOf() } += "Imported"
            val parts = mutableListOf<String>()
            if (wasCancelled) parts += "Import cancelled."
            if (skipped > 0) parts += "The limit is $MAX_AUDIOS, so $skipped audio(s) were not imported."
            parts += notes
            if (failed.isNotEmpty()) {
                parts += "Could not read: ${failed.joinToString()}"
                parts += reasons.filter { it.isNotBlank() }.distinct()
            }
            message = if (parts.isEmpty()) null else parts.joinToString("\n")
            isBusy = false
            persistNow()
        }
    }

    // ---------------- private library: history and recovery ----------------

    private val actionLog = HashMap<Long, MutableList<String>>()
    /** Audios of the last session that can be recovered (the dialog at the start of the app) */
    var recoverEntries by mutableStateOf<List<LibraryStore.Entry>>(emptyList()); private set
    var showDiscardConfirm by mutableStateOf(false)
    private var recoverSelectedId = -1L
    private var recoverPositionMs = 0L

    private fun checkRecover() {
        if (!historyEnabled) return
        viewModelScope.launch {
            val app = getApplication<Application>()
            val s = withContext(Dispatchers.IO) { LibraryStore.recoverable(app, historyDays) }
            if (s != null && audios.isEmpty()) {
                recoverEntries = s.entries
                recoverSelectedId = s.selectedId
                recoverPositionMs = s.positionMs
            }
        }
    }

    /** Saves the audios, their selection, position and actions in the private folder (background). */
    fun persistNow() {
        if (!historyEnabled) return
        val list = audios.filter { it.id !in noHistory }
        val snaps = HashMap<Long, List<LibraryStore.SnapData>>()
        for (a in list) {
            val h = histories[a.id] ?: continue
            snaps[a.id] = h.undo.toList().takeLast(PERSIST_STEPS).map { LibraryStore.SnapData(it.pcm, it.startMs, it.endMs, it.edited, false) } +
                h.redo.toList().takeLast(PERSIST_STEPS).map { LibraryStore.SnapData(it.pcm, it.startMs, it.endMs, it.edited, true) }
        }
        LibraryStore.saveAsync(
            getApplication<Application>(), list, selectedAudio?.id ?: -1L, positionMs,
            actionLog.mapValues { it.value.toList() }, snaps
        )
    }

    /** "Do you want to recover this audio?" (Cancel / OK) */
    var showRecoverConfirm by mutableStateOf(false)

    fun recoverNow() {
        showRecoverConfirm = false
        val all = recoverEntries
        val list = recoverEntries.sortedByDescending { it.savedAt }.take(MAX_AUDIOS - audios.size)
        if (list.isEmpty()) { recoverEntries = emptyList(); return }
        recoverEntries = emptyList()
        isBusy = true
        busyText = "Recovering..."
        importCancelled = false
        progressTitle = "Recovering audio"
        val ordered = list.sortedBy { it.id }
        importNames = ordered.map { it.name }
        importProgress = 0f
        viewModelScope.launch {
            val app = getApplication<Application>()
            val items = ArrayList<AudioItem>()
            var cancelled = false
            try {
                for ((k, e) in ordered.withIndex()) {
                    val pcm = withContext(Dispatchers.IO) {
                        LibraryStore.readPcm(app, e) { p ->
                            if (importCancelled) throw java.util.concurrent.CancellationException("Cancelled")
                            importProgress = ((k + p.coerceIn(0f, 1f)) / ordered.size).coerceIn(0f, 1f)
                        }
                    }
                    LibraryStore.markWritten(e.file, pcm)
                    val restored = withContext(Dispatchers.IO) { restoreHistory(app, e, pcm) }
                    if (restored != null) histories[e.id] = restored
                    confirmedSel[e.id] = Pair(e.startMs.coerceAtMost(pcm.durationMs), e.endMs.coerceIn(0L, pcm.durationMs))
                    items += AudioItem(
                        e.id, android.net.Uri.parse(e.uri), e.name, pcm, e.startMs.coerceAtMost(pcm.durationMs),
                        e.endMs.coerceIn(0L, pcm.durationMs), e.edited, e.selTouched
                    )
                    actionLog[e.id] = e.actions.toMutableList()
                    nextId = max(nextId, e.id + 1)
                }
                audios = audios + items
                val sel = items.indexOfFirst { it.id == recoverSelectedId }
                if (sel >= 0) { selectedIndex = audios.indexOfFirst { it.id == items[sel].id }; positionMs = recoverPositionMs }
                refreshHistory()
                message = "Recovered ${items.size} audio(s) with their effects, positions and actions."
            } catch (c: java.util.concurrent.CancellationException) {
                // cancelled: the audios are offered for recovery again
                cancelled = true
                for (e in items) { histories.remove(e.id); confirmedSel.remove(e.id); actionLog.remove(e.id) }
                recoverEntries = all
                message = "Recovery cancelled."
            } catch (t: Throwable) {
                fail("Recover", t, "The audios could not be recovered: ${t.message ?: t.javaClass.simpleName}")
            }
            importProgress = -1f
            importNames = emptyList()
            progressTitle = null
            isBusy = false
            if (!cancelled) persistNow()
        }
    }

    /** Undo / Redo steps of a recovered audio (as many as fit in the undo memory budget). */
    private fun restoreHistory(app: Application, e: LibraryStore.Entry, current: PcmAudio): History? {
        if (e.snaps.isEmpty()) return null
        val h = History()
        val cache = HashMap<String, PcmAudio>()
        cache[e.file] = current
        var bytes = 0L
        for (r in e.snaps) {
            val pcm = cache[r.file] ?: run {
                val f = java.io.File(LibraryStore.dirFor(app), r.file)
                if (!f.exists()) return@run null
                if (bytes + f.length() > MAX_UNDO_BYTES) return@run null
                bytes += f.length()
                val x = LibraryStore.readFile(app, r.file, r.rate, r.channels)
                LibraryStore.markWritten(r.file, x)
                cache[r.file] = x
                x
            } ?: continue
            val snap = Snap(pcm, r.startMs, r.endMs, r.edited)
            if (r.redo) h.redo.addLast(snap) else h.undo.addLast(snap)
        }
        return if (h.undo.isEmpty() && h.redo.isEmpty()) null else h
    }

    /** Discard was confirmed (Do you want to discard? OK): everything is deleted from the private folder. */
    fun confirmDiscard() {
        showDiscardConfirm = false
        val ids = recoverEntries.map { it.id }.toSet()
        recoverEntries = emptyList()
        // the audios leave the recovery prompt but stay available in Recent Files (Settings > View Recent Files)
        LibraryStore.markDiscardedAsync(getApplication<Application>(), ids)
        message = "Discarded."
    }

    // ---------------- Home screen buttons (shown / hidden / order) ----------------

    var homeOrder by mutableStateOf(HomeLayout.loadOrder(prefs)); private set
    var homeHidden by mutableStateOf(HomeLayout.loadHidden(prefs)); private set

    fun setHomeItemShown(id: String, shown: Boolean) {
        if (id == HomeLayout.SETTINGS) return
        homeHidden = if (shown) homeHidden - id else homeHidden + id
        HomeLayout.saveHidden(prefs, homeHidden)
    }

    /** Move to Position [position] among the buttons that are shown ([shown] in their current order). */
    fun moveHomeItem(id: String, shown: List<String>, position: Int) {
        homeOrder = HomeLayout.move(homeOrder, shown, id, position)
        HomeLayout.saveOrder(prefs, homeOrder)
        val label = HomeLayout.item(id)?.label ?: id
        message = "$label moved to position ${position.coerceIn(1, shown.size)}."
    }

    fun resetHomeLayout() {
        homeOrder = HomeLayout.defaultOrder()
        homeHidden = emptySet()
        HomeLayout.saveOrder(prefs, homeOrder)
        HomeLayout.saveHidden(prefs, homeHidden)
        updateViewRecent(true)
        message = "The Home screen buttons are back in their original order and all are shown."
    }

    // ---------------- Recent Files ----------------

    var viewRecent by mutableStateOf(prefs.getBoolean(KEY_RECENT, true)); private set
    fun updateViewRecent(v: Boolean) { viewRecent = v; prefs.edit().putBoolean(KEY_RECENT, v).apply() }

    fun isOpenAudio(id: Long): Boolean = audios.any { it.id == id }

    fun notify(text: String) { message = text }

    var recentList by mutableStateOf<List<LibraryStore.Entry>>(emptyList()); private set

    fun refreshRecent() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            recentList = withContext(Dispatchers.IO) { LibraryStore.recent(app, historyDays) }
        }
    }

    /** Imports a recent audio exactly as it was kept (edits and selection included). The original stays in the list. */
    fun importRecent(e: LibraryStore.Entry) {
        if (isBusy) return
        if (audios.size >= MAX_AUDIOS) { message = "You can import up to $MAX_AUDIOS audios. Close one first."; return }
        isBusy = true
        busyText = "Importing..."
        importCancelled = false
        progressTitle = "Importing audio"
        importNames = listOf(e.name)
        importProgress = 0f
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val pcm = withContext(Dispatchers.IO) {
                    LibraryStore.readPcm(app, e) { p ->
                        if (importCancelled) throw java.util.concurrent.CancellationException("Cancelled")
                        importProgress = p.coerceIn(0f, 1f)
                    }
                }
                val id = nextId++
                audios = audios + AudioItem(
                    id, android.net.Uri.parse(e.uri), e.name, pcm, e.startMs.coerceAtMost(pcm.durationMs),
                    e.endMs.coerceIn(0L, pcm.durationMs), e.edited, e.selTouched
                )
                actionLog[id] = e.actions.toMutableList()
                confirmedSel[id] = Pair(e.startMs.coerceAtMost(pcm.durationMs), e.endMs.coerceIn(0L, pcm.durationMs))
                selectedIndex = audios.size - 1
                message = "${e.name} imported."
                persistNow()
                goHomeTick++
            } catch (c: java.util.concurrent.CancellationException) {
                message = "Import cancelled."
            } catch (t: Throwable) {
                fail("Import recent", t, "The audio could not be imported: ${t.message ?: t.javaClass.simpleName}")
            }
            importProgress = -1f
            importNames = emptyList()
            progressTitle = null
            isBusy = false
        }
    }

    /** Clear All in Recent Files (after the confirmation): audios that are open in the editor stay. */
    fun clearAllRecent() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val keep = audios.map { it.id }.toSet()
            val n = withContext(Dispatchers.IO) { LibraryStore.clearAll(app, keep) }
            ToolRecents.clearAll()
            recentList = recentList.filter { it.id in keep }
            message = if (n > 0) "All recent files were cleared." else "There was nothing to clear."
        }
    }

    /** Delete from the history and from the private folder. */
    fun deleteRecent(e: LibraryStore.Entry) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            isBusy = true
            busyText = "Deleting ${e.name}..."
            try {
            // an audio that is still open must not be written back at once
            if (audios.any { it.id == e.id }) noHistory += e.id
            withContext(Dispatchers.IO) { LibraryStore.delete(app, e.id) }
            recentList = recentList.filter { it.id != e.id }
            message = "${e.name} deleted."
            } finally { isBusy = false }
        }
    }

    // ---------------- main playback ----------------

    fun updatePlayMode(m: PlayMode) { playMode = m }

    fun togglePlay() {
        val a = selectedAudio ?: return
        if (isPlaying) {
            val p = min(player.stop(), a.durationMs)
            isPlaying = false
            positionMs = p
            pausedMs = p
            return
        }
        when (playMode) {
            PlayMode.CONTINUE -> {
                // plays on from the End Marker (when a part was selected); otherwise from the current position
                var from = if (a.selTouched && a.endMs < a.durationMs - 50) a.endMs else positionMs
                if (from >= a.durationMs - 50) from = 0L
                positionMs = from
                startPlay(a, from)
            }
            PlayMode.SELECTION -> {
                if (a.endMs <= a.startMs) { message = "Set the start and end markers first."; return }
                // plays on from the playhead when it is inside the selection (e.g. after a millisecond nudge of the
                // Start marker); after the End marker was nudged it plays the last seconds before it
                var from = positionMs
                if (from < a.startMs || from >= a.endMs - 20) {
                    from = if (markerEditTail) max(a.startMs, a.endMs - 3000L) else a.startMs
                }
                markerEditTail = false
                positionMs = from
                startPlay(a, from, a.endMs)
            }
            PlayMode.BEGINNING -> {
                positionMs = 0L
                startPlay(a, 0L)
            }
            PlayMode.NORMAL -> {
                // normal audio: ignores the selection, plays on from the current position
                var from = positionMs
                if (from >= a.durationMs - 50) from = 0L
                positionMs = from
                startPlay(a, from)
            }
        }
    }

    private var markerEditTail = false

    private fun startPlay(a: AudioItem, from: Long, to: Long? = null) {
        stopPreview()
        isPlaying = true
        player.play(
            a.pcm, from, to,
            onPosition = { positionMs = it },
            onFinished = { isPlaying = false; positionMs = to ?: a.durationMs }
        )
    }

    fun stopPlayback() {
        val p = player.stop()
        if (isPlaying) {
            positionMs = min(p, selectedAudio?.durationMs ?: p)
            isPlaying = false
        }
    }

    /** Stops everything (main playback + previews). The position is kept so Play 3 can continue. */
    fun stopAllPlayback() {
        stopPlayback()
        stopPreview()
        pausedMs = null
    }

    fun seekTo(ms: Long) {
        val a = selectedAudio ?: return
        if (playMode == PlayMode.SELECTION && a.endMs > a.startMs) {
            // Selection mode: rewind / fast forward stay inside the selected part and stop at its start / end
            positionMs = ms.coerceIn(a.startMs, a.endMs)
            if (pausedMs != null) pausedMs = positionMs
            if (isPlaying) {
                if (positionMs >= a.endMs - 30) {
                    // nothing is left to play: stop cleanly at the end of the selection instead of going silent
                    player.stop()
                    isPlaying = false
                    pausedMs = positionMs
                    message = "End of the selection."
                } else startPlay(a, positionMs, a.endMs)
            }
            return
        }
        positionMs = ms.coerceIn(0L, a.durationMs)
        if (pausedMs != null) pausedMs = positionMs
        if (isPlaying) startPlay(a, positionMs)
    }

    fun rewind() = seekTo(positionMs - skipMs)
    fun fastForward() = seekTo(positionMs + skipMs)

    private fun movePlayhead(ms: Long) {
        stopAllPlayback()
        positionMs = ms
        pausedMs = ms
    }

    /** Play 1: whole audio. */
    fun play1() {
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        stopAllPlayback()
        positionMs = 0L
        startPlay(a, 0L)
    }

    /** Play 2: only the selected part. */
    fun play2() {
        val a = requireSelection() ?: return
        stopAllPlayback()
        positionMs = a.startMs
        startPlay(a, a.startMs, a.endMs)
    }

    /** Play 3: continue from where the selection ended / playback stopped. */
    fun play3() {
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        stopAllPlayback()
        val from = if (positionMs > 0L) positionMs else a.endMs
        if (from >= a.durationMs - 50) {
            message = "The audio is already at its end. Use Play 1 or Play 2."
            return
        }
        positionMs = from
        startPlay(a, from)
    }

    override fun onCleared() {
        player.stop()
        previewPlayer.stop()
    }

    // ---------------- preview player ----------------

    private fun playPreview(pcm: PcmAudio, from: Long, music: Boolean, onPos: (Long) -> Unit = {}, onDone: () -> Unit = {}) {
        stopPlayback()
        isPreviewPlaying = true
        isMusicPlaying = music
        previewPlayer.play(pcm, from, null, onPos) {
            isPreviewPlaying = false
            isMusicPlaying = false
            onDone()
        }
    }

    fun stopPreview(): Long {
        val p = previewPlayer.stop()
        isPreviewPlaying = false
        isMusicPlaying = false
        activeMix = null
        effectPreviewActive = false
        duckJob?.cancel()
        effectRefreshJob?.cancel()
        return p
    }

    // ---------------- markers ----------------

    private fun updateSelected(transform: (AudioItem) -> AudioItem) {
        val i = selectedIndex ?: return
        audios = audios.toMutableList().also { it[i] = transform(it[i]) }
    }

    fun setStartMarker(ms: Long, movePlayhead: Boolean = false) {
        val a = selectedAudio ?: return
        val v = ms.coerceIn(0L, a.durationMs)
        updateSelected { it.copy(startMs = v, endMs = max(it.endMs, v), selTouched = true) }
        markerEditTail = false
        if (movePlayhead) movePlayhead(v)
    }

    fun setEndMarker(ms: Long, movePlayhead: Boolean = false) {
        val a = selectedAudio ?: return
        val v = ms.coerceIn(0L, a.durationMs)
        updateSelected { it.copy(endMs = v, startMs = min(it.startMs, v), selTouched = true) }
        markerEditTail = true
        if (movePlayhead) movePlayhead(v)
    }

    /** The exact position right now (not the last reported chunk), so the marker lands where the user pressed. */
    private fun nowMs(): Long = if (isPlaying) (player.currentMs() ?: positionMs) else positionMs

    fun setStartFromPlayhead() = setStartMarker(nowMs())
    fun setEndFromPlayhead() = setEndMarker(nowMs())

    fun nudgeStart(delta: Long): Boolean {
        val a = selectedAudio ?: return false
        val target = a.startMs + delta
        val v = target.coerceIn(0L, a.endMs)
        markerEditTail = false
        if (v != a.startMs) { updateSelected { it.copy(startMs = v, selTouched = true) }; movePlayhead(v) }
        return v == target
    }

    fun nudgeEnd(delta: Long): Boolean {
        val a = selectedAudio ?: return false
        val target = a.endMs + delta
        val v = target.coerceIn(a.startMs, a.durationMs)
        markerEditTail = true
        if (v != a.endMs) { updateSelected { it.copy(endMs = v, selTouched = true) }; movePlayhead(v) }
        return v == target
    }

    fun moveStartToBeginning() = setStartMarker(0L, true)
    fun moveFinishToEnd() {
        val a = selectedAudio ?: return
        setEndMarker(a.durationMs, true)
    }

    // ---------------- undo / redo ----------------

    private fun refreshHistory() {
        val h = selectedAudio?.id?.let { histories[it] }
        undoCount = h?.undo?.size ?: 0
        redoCount = h?.redo?.size ?: 0
    }

    private fun pushUndo(a: AudioItem, startMs: Long = a.startMs, endMs: Long = a.endMs) {
        val h = histories.getOrPut(a.id) { History() }
        h.redo.clear()
        h.undo.addLast(Snap(a.pcm, startMs, endMs, a.edited))
        while (h.undo.size > MAX_UNDO) h.undo.removeFirst()
        var bytes = h.undo.sumOf { it.pcm.samples.size.toLong() * 2 }
        val cap = max(24L * 1024 * 1024, (Runtime.getRuntime().maxMemory() * 0.2).toLong())
        while (bytes > cap && h.undo.size > 1) {
            bytes -= h.undo.removeFirst().pcm.samples.size.toLong() * 2
        }
    }

    private fun restore(s: Snap) {
        selectedAudio?.let { confirmedSel[it.id] = Pair(s.startMs, s.endMs) }
        updateSelected { it.copy(pcm = s.pcm, startMs = s.startMs, endMs = s.endMs, edited = s.edited) }
        positionMs = min(s.startMs, s.pcm.durationMs)
    }

    fun undo() {
        if (isBusy) return
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        val h = histories[a.id]
        val s = h?.undo?.removeLastOrNull()
        if (h == null || s == null) { message = "Nothing to undo."; return }
        stopAllPlayback()
        h.redo.addLast(Snap(a.pcm, a.startMs, a.endMs, a.edited))
        restore(s)
        refreshHistory()
        ErrorLog.action("Undo", describe(a))
        message = "Undo done."
    }

    fun redo() {
        if (isBusy) return
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        val h = histories[a.id]
        val s = h?.redo?.removeLastOrNull()
        if (h == null || s == null) { message = "Nothing to redo."; return }
        stopAllPlayback()
        h.undo.addLast(Snap(a.pcm, a.startMs, a.endMs, a.edited))
        restore(s)
        refreshHistory()
        ErrorLog.action("Redo", describe(a))
        message = "Redo done."
    }

    // ---------------- edit operations ----------------

    private fun requireSelection(needRange: Boolean = true): AudioItem? {
        val a = selectedAudio
        if (a == null) { message = "Select an audio from the list first."; return null }
        if (needRange && a.endMs <= a.startMs) {
            message = "Set the start and end markers in Selection first."
            return null
        }
        return a
    }

    @Volatile private var applyNote: String? = null

    private fun runEdit(
        feature: String, okMessage: String, needRange: Boolean = true, details: String = "",
        onDone: (() -> Unit)? = null,
        work: (AudioItem) -> EditResult
    ) {
        if (isBusy) return
        val a = requireSelection(needRange) ?: return
        stopAllPlayback()
        isBusy = true
        busyText = "Processing..."
        ErrorLog.action(feature, describe(a) + (if (details.isNotBlank()) " | $details" else ""))
        val t0 = System.nanoTime()
        viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.Default) { work(a) }
                val idx = audios.indexOfFirst { it.id == a.id }
                if (idx >= 0) {
                    pushUndo(a)
                    audios = audios.toMutableList().also {
                        it[idx] = it[idx].copy(
                            pcm = res.pcm, startMs = res.startMs, endMs = res.endMs, edited = true, selTouched = false
                        )
                    }
                }
                if (res.clip != null) clipboard = res.clip
                confirmedSel[a.id] = Pair(res.startMs, res.endMs)
                positionMs = min(res.startMs, res.pcm.durationMs)
                refreshHistory()
                actionLog.getOrPut(a.id) { mutableListOf() } += feature
                persistNow()
                message = applyNote?.let { "$okMessage $it" } ?: okMessage
                applyNote = null
                ErrorLog.result(feature, true, (System.nanoTime() - t0) / 1_000_000,
                    "result duration=${formatDuration(res.pcm.durationMs)}")
                homeRequest++
                onDone?.invoke()
            } catch (t: Throwable) {
                ErrorLog.result(feature, false, (System.nanoTime() - t0) / 1_000_000, t.message ?: t.javaClass.simpleName)
                fail(feature, t)
            }
            isBusy = false
        }
    }

    fun trim() = runEdit("Trim", "Trim done.") { a ->
        val p = a.pcm.slice(a.startMs, a.endMs)
        if (p.frames == 0) throw IllegalStateException("The selection is too short.")
        EditResult(p, 0L, p.durationMs)
    }

    fun deleteSelection() = runEdit("Delete", "Selected part deleted.") { a ->
        val p = a.pcm.delete(a.startMs, a.endMs)
        if (p.frames == 0) throw IllegalStateException("The whole audio cannot be deleted.")
        EditResult(p, 0L, p.durationMs)
    }

    fun selectAll() {
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        updateSelected { it.copy(startMs = 0L, endMs = it.durationMs, selTouched = true) }
        message = "Whole audio selected: ${formatDuration(a.durationMs)}."
    }

    fun copyAudio(source: CopySource) {
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        val s: Long
        val e: Long
        when (source) {
            CopySource.SELECTION -> { s = a.startMs; e = a.endMs }
            CopySource.START -> { s = 0L; e = a.startMs }
            CopySource.END -> { s = a.endMs; e = a.durationMs }
            CopySource.FULL -> { s = 0L; e = a.durationMs }
        }
        if (e <= s) { message = "Nothing to copy for this option. Check the markers in Selection."; return }
        val clip = a.pcm.slice(s, e)
        clipboard = clip
        ErrorLog.action("Copy", describe(a) + " | option=${source.name} copied=${formatDuration(clip.durationMs)}")
        message = "Copied (${formatDuration(clip.durationMs)})."
        homeRequest++
    }

    fun cutSelection() = runEdit("Cut", "Cut done.") { a ->
        val clip = a.pcm.slice(a.startMs, a.endMs)
        val p = a.pcm.delete(a.startMs, a.endMs)
        if (p.frames == 0) throw IllegalStateException("The whole audio cannot be cut.")
        EditResult(p, 0L, p.durationMs, clip)
    }

    fun paste(target: PasteTarget) {
        val clip = clipboard
        if (clip == null) { message = "The clipboard is empty. Copy or cut first."; return }
        val done = if (target == PasteTarget.REPLACE) "Replaced." else "Pasted."
        runEdit("Paste", done, needRange = false) { a ->
            val c = clip.convertTo(a.pcm.sampleRate, a.pcm.channels)
            val dur = a.pcm.durationMs
            when (target) {
                PasteTarget.REPLACE -> {
                    // the copied audio replaces the audio from the Start Marker, for the length of the clip
                    val s = a.startMs.coerceIn(0L, dur)
                    val e = min(dur, s + c.durationMs)
                    val base = if (e > s) a.pcm.delete(s, e) else a.pcm
                    val p = base.insert(c, s)
                    EditResult(p, s, min(p.durationMs, s + c.durationMs))
                }
                PasteTarget.AS_SELECTION -> {
                    // the copied audio takes the place of the selected part
                    val base = if (a.endMs > a.startMs) a.pcm.delete(a.startMs, a.endMs) else a.pcm
                    val p = base.insert(c, a.startMs)
                    EditResult(p, a.startMs, min(p.durationMs, a.startMs + c.durationMs))
                }
                PasteTarget.START -> {
                    val p = a.pcm.insert(c, 0L)
                    EditResult(p, 0L, min(p.durationMs, c.durationMs))
                }
                PasteTarget.END -> {
                    val p = a.pcm.insert(c, dur)
                    EditResult(p, dur, p.durationMs)
                }
            }
        }
    }

    // ---------------- effects (echo / reverb) ----------------

    fun selectEffect(e: PendingEffect?) {
        pendingEffect = e
        if (e != null && effectPreviewActive && isPreviewPlaying) scheduleEffectRefresh(e)
    }

    /** While an effect preview is playing, moving a slider re-renders it and continues from the same spot. */
    private fun scheduleEffectRefresh(eff: PendingEffect) {
        val a = effectPreviewAudio ?: return
        effectRefreshJob?.cancel()
        effectRefreshJob = viewModelScope.launch {
            delay(250)
            try {
                val from0 = if (eff.previewFromEnd) max(a.startMs, a.endMs - PREVIEW_MS) else a.startMs
                val end = min(a.endMs, from0 + PREVIEW_MS)
                val pcm = withContext(Dispatchers.Default) {
                    eff.transform(a.pcm.slice(from0, end).toStereo())
                }
                if (effectPreviewActive) {
                    val from = min(effectPreviewPos, pcm.durationMs)
                    playPreview(pcm, from, false, { effectPreviewPos = it }) { effectPreviewActive = false }
                }
            } catch (t: Throwable) {
                fail("Preview (${eff.name})", t)
            }
        }
    }

    /** Fast preview: only the first 10 seconds of the selected part are rendered. */
    fun previewEffect() {
        if (isBusy) return
        if (isPreviewPlaying) { stopPreview(); return }
        val eff = pendingEffect ?: run { message = "Choose an effect first."; return }
        val a = requireSelection() ?: return
        stopAllPlayback()
        isBusy = true
        busyText = "Preparing preview..."
        ErrorLog.action("Preview: ${eff.name}", describe(a) + " | " + eff.details)
        viewModelScope.launch {
            try {
                val from0 = if (eff.previewFromEnd) max(a.startMs, a.endMs - PREVIEW_MS) else a.startMs
                val end = min(a.endMs, from0 + PREVIEW_MS)
                val pcm = withContext(Dispatchers.Default) {
                    eff.transform(a.pcm.slice(from0, end).toStereo())
                }
                effectPreviewAudio = a
                effectPreviewPos = 0L
                playPreview(pcm, 0L, false, { effectPreviewPos = it }) { effectPreviewActive = false }
                effectPreviewActive = true
            } catch (t: Throwable) {
                fail("Preview (${eff.name})", t)
            }
            isBusy = false
        }
    }

    /** Applies the effect to the selected part only. */
    fun applyPendingEffect() {
        val eff = pendingEffect ?: run { message = "Choose an effect first."; return }
        requireSelection() ?: return
        pendingEffect = null
        runEdit(eff.name, "${eff.name} applied to the selected part.", details = eff.details) { a ->
            // Only the selected part is converted to stereo and processed (never the whole audio), so long audios
            // do not run out of memory.
            val src = a.pcm
            val region = src.slice(a.startMs, a.endMs).toStereo()
            val res = eff.transform(region)
            var target = res
            var base = src
            if (src.channels == 1) {
                // the whole audio becomes stereo only if the memory allows it, otherwise the result is kept mono
                val rt = Runtime.getRuntime()
                val free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
                val need = src.samples.size.toLong() * 2 * 2 + res.samples.size.toLong() * 2
                var ok = false
                if (free > need) {
                    try { base = src.toStereo(); ok = true } catch (_: OutOfMemoryError) { ok = false }
                }
                if (!ok) {
                    // does not fit in memory as stereo: the stereo result is streamed to a WAV file on the disk
                    val rate = src.sampleRate
                    val sf = (a.startMs * rate / 1000L).toInt()
                    val ef = (a.endMs * rate / 1000L).toInt()
                    val cutEnd = if (eff.lengthChanging) ef else sf + res.frames
                    var saved: java.io.File? = null
                    try {
                        val spliced = SplicedStereoSource(src, res, sf, cutEnd)
                        val dir = ConvertEngine.fallbackDir().also { it.mkdirs() }
                        val f = ConvertEngine.uniqueFile(dir, "${a.name}_stereo.wav")
                        java.io.BufferedOutputStream(java.io.FileOutputStream(f)).use { out -> WavWriter.write(out, spliced) { } }
                        saved = f
                    } catch (_: Throwable) { saved = null }
                    target = res.convertTo(res.sampleRate, 1)
                    applyNote = if (saved != null)
                        "The audio is very long, so it stays mono in the editor and the stereo version was saved to disk: ${saved.name} in Music/Multi Audio Editor."
                    else "The audio is very long, so the effect was saved in mono to fit in memory."
                }
            }
            if (eff.lengthChanging) {
                val p = base.delete(a.startMs, a.endMs).insert(target, a.startMs)
                EditResult(p, a.startMs, min(p.durationMs, a.startMs + target.durationMs))
            } else {
                val p = base.applyRegion(a.startMs, a.endMs) { target }
                EditResult(p, a.startMs, min(a.endMs, p.durationMs))
            }
        }
    }

    // ---------------- mix / audio ducking ----------------

    fun mixSourceOptions(): List<Pair<Long, String>> {
        val sel = selectedAudio?.id
        return audios.filter { it.id != sel }.map { it.id to it.name }
    }

    fun mixMusicAudio(): PcmAudio? =
        if (mixSourceId == MIX_NONE) null else audios.firstOrNull { it.id == mixSourceId }?.pcm

    fun openMix(): Boolean {
        if (selectedAudio == null) { message = "Select an audio from the list first."; return false }
        val options = mixSourceOptions()
        if (options.isEmpty()) { message = "Import another audio to use as music first."; return false }
        stopAllPlayback()
        if (options.none { it.first == mixSourceId }) mixSourceId = options.first().first
        mixMusicStartMs = 0L
        musicPositionMs = 0L
        mixMusicVol = VolumeCurve.DEFAULT
        mixAudioVol = VolumeCurve.DEFAULT
        liveMusicGain = VolumeCurve.gain(VolumeCurve.DEFAULT, VolumeCurve.MUSIC_BASE)
        liveAudioGain = VolumeCurve.gain(VolumeCurve.DEFAULT, VolumeCurve.AUDIO_BASE)
        mixLoop = false
        mixScope = MixScope.WHOLE
        mixMarkerMode = MarkerMode.KEEP
        return true
    }

    fun setMixSource(id: Long) {
        stopPreview()
        mixSourceId = id
        mixMusicStartMs = 0L
        musicPositionMs = 0L
    }

    fun updateMixLoop(v: Boolean) { mixLoop = v }
    fun updateMixScope(s: MixScope) { stopPreview(); mixScope = s }
    fun updateMixMarkerMode(m: MarkerMode) { stopPreview(); mixMarkerMode = m }
    fun updateDuckPreset(i: Int) {
        duckPresetIndex = i
        duckAmount = DuckPresets.ALL[i].amount
        duckSilence = DuckPresets.ALL[i].silence
        duckFadeOutMs = DuckPresets.ALL[i].attackMs
        duckFadeInMs = DuckPresets.ALL[i].releaseMs
        duckFadeDb = DuckPresets.ALL[i].fadeDb
        duckVoiceDb = 0f   // Voice volume control was removed: Audio volume covers it
        duckSilenceDb = DuckPresets.ALL[i].silenceDb
        duckHoldMs = DuckPresets.ALL[i].holdMs
        duckVoiceLin = Math.pow(10.0, duckVoiceDb / 20.0).toFloat()
        refreshDuckEnvelope()
    }
    fun updateDuckFadeDb(v: Float) { duckFadeDb = v.coerceIn(-60f, -1f); refreshDuckEnvelope() }
    fun updateDuckVoiceDb(v: Float) { duckVoiceDb = v.coerceIn(-24f, 12f); duckVoiceLin = Math.pow(10.0, duckVoiceDb / 20.0).toFloat() }
    fun updateDuckSilenceDb(v: Float) { duckSilenceDb = v.coerceIn(-80f, -6f); refreshDuckEnvelope() }
    fun updateDuckHoldMs(v: Int) { duckHoldMs = v.coerceIn(0, 5000); refreshDuckEnvelope() }
    fun updateDuckFadeOutSec(v: Float) = updateDuckFadeOut((v * 1000f).roundToInt())
    fun updateDuckFadeInSec(v: Float) = updateDuckFadeIn((v * 1000f).roundToInt())
    fun updateDuckSilence(v: Int) { duckSilence = v.coerceIn(0, 100); refreshDuckEnvelope() }
    fun updateDuckFadeOut(v: Int) { duckFadeOutMs = v.coerceIn(FADE_MIN_MS, FADE_MAX_MS); refreshDuckEnvelope() }
    fun updateDuckFadeIn(v: Int) { duckFadeInMs = v.coerceIn(FADE_MIN_MS, FADE_MAX_MS); refreshDuckEnvelope() }

    /** While a Ducking preview plays, preset / amount / silence changes are rebuilt and heard live. */
    private fun refreshDuckEnvelope() {
        val src = activeMix ?: return
        if (!activeDucking || !isPreviewPlaying) return
        val params = duckParams()
        duckJob?.cancel()
        duckJob = viewModelScope.launch {
            delay(120)
            val env = withContext(Dispatchers.Default) {
                Ducking.envelope(src.main, src.markerFrame, src.totalFrames, params)
            }
            src.duckEnv = env
        }
    }
    fun updateDuckAmount(v: Int) { duckAmount = v.coerceIn(10, 90); refreshDuckEnvelope() }

    /** Volume changes are heard immediately while a mix preview is playing. */
    fun updateMusicVol(v: Int) {
        mixMusicVol = v.coerceIn(VOL_MIN, VOL_MAX)
        liveMusicGain = VolumeCurve.gain(mixMusicVol, VolumeCurve.MUSIC_BASE)
    }

    fun updateAudioVol(v: Int) {
        mixAudioVol = v.coerceIn(VOL_MIN, VOL_MAX)
        liveAudioGain = VolumeCurve.gain(mixAudioVol, VolumeCurve.AUDIO_BASE)
    }

    fun toggleMusicPreview() {
        val m = mixMusicAudio() ?: run { message = "Select a music audio first."; return }
        if (isMusicPlaying) {
            musicPositionMs = min(stopPreview(), m.durationMs)
            return
        }
        var from = musicPositionMs
        if (from >= m.durationMs - 50) from = 0L
        musicPositionMs = from
        startMusic(m, from)
    }

    private fun startMusic(m: PcmAudio, from: Long) {
        playPreview(m, from, true, { musicPositionMs = it }) { musicPositionMs = m.durationMs }
    }

    fun seekMusic(ms: Long) {
        val m = mixMusicAudio() ?: return
        musicPositionMs = ms.coerceIn(0L, m.durationMs)
        if (isMusicPlaying) startMusic(m, musicPositionMs)
    }

    fun musicRewind() = seekMusic(musicPositionMs - skipMs)
    fun musicForward() = seekMusic(musicPositionMs + skipMs)

    /** Start marker on the MUSIC (where the main audio starts over it, or where the music starts in a selection). */
    fun setMusicStart(ms: Long, movePlayhead: Boolean = false) {
        val m = mixMusicAudio() ?: return
        val v = ms.coerceIn(0L, m.durationMs)
        mixMusicStartMs = v
        if (movePlayhead) {
            stopPreview()
            musicPositionMs = v
        }
    }

    fun setMusicStartFromPlayhead() =
        setMusicStart(if (isMusicPlaying) (previewPlayer.currentMs() ?: musicPositionMs) else musicPositionMs)

    private fun convertedMusic(music: PcmAudio, rate: Int, ch: Int): PcmAudio {
        val cached = musicCache
        if (cached != null && musicCacheSrc === music && musicCacheRate == rate && musicCacheCh == ch) return cached
        val c = music.convertTo(rate, ch)
        musicCacheSrc = music; musicCacheRate = rate; musicCacheCh = ch; musicCache = c
        return c
    }

    private fun duckParams(): DuckParams {
        val p = DuckPresets.ALL[duckPresetIndex.coerceIn(0, DuckPresets.ALL.size - 1)]
        return DuckParams(
            Math.pow(10.0, duckFadeDb / 20.0).toFloat(), duckFadeOutMs, duckFadeInMs, duckHoldMs, duckSilence, duckSilenceDb
        )
    }

    private fun buildMix(
        a: AudioItem, music: PcmAudio, startMs: Long, loop: Boolean, duck: DuckParams?, scope: MixScope,
        mode: MarkerMode
    ): MixSource {
        val ch = max(a.pcm.channels, music.channels)
        val sr = a.pcm.sampleRate
        val mus = convertedMusic(music, sr, ch)
        val full = a.pcm.convertTo(sr, ch)
        return if (scope == MixScope.WHOLE && mode == MarkerMode.CUT_PREVIOUS) {
            // the music BEFORE the Start Marker is cut: music (from the marker) and audio start together
            val offset = mus.msToFrame(startMs)
            val total = max(full.frames, mus.frames - offset)
            val env = duck?.let { Ducking.envelope(full, 0, total, it) }
            MixSource(full, mus, 0, loop, env, offset, total, 0, 0)
        } else if (scope == MixScope.WHOLE) {
            // music is NOT cut: it plays from its beginning and the audio starts exactly at the Start Marker
            val marker = mus.msToFrame(startMs)
            val total = max(mus.frames, marker + full.frames)
            val env = duck?.let { Ducking.envelope(full, marker, total, it) }
            val lead = if (duck != null) duck.attackMs * sr / 1000 else 0
            MixSource(full, mus, marker, loop, env, 0, total, 0, lead)
        } else {
            val region = full.slice(a.startMs, a.endMs)
            val offset = mus.msToFrame(startMs)
            val env = duck?.let { Ducking.envelope(region, 0, region.frames, it) }
            MixSource(region, mus, 0, loop, env, offset, region.frames, max(1, sr / 50), 0)
        }
    }

    /** Live preview: volume changes are heard immediately. */
    fun previewMix(ducking: Boolean) {
        if (isBusy) return
        if (isPreviewPlaying && !isMusicPlaying) { stopPreview(); return }
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        val music = mixMusicAudio() ?: run { message = "Select a music audio first."; return }
        val scope = mixScope
        if (scope == MixScope.SELECTION && a.endMs <= a.startMs) {
            message = "Set the start and end markers in Selection first."
            return
        }
        val startMs = mixMusicStartMs
        val loop = mixLoop
        val mode = mixMarkerMode
        val duck = if (ducking) duckParams() else null
        stopAllPlayback()
        isBusy = true
        busyText = "Preparing preview..."
        ErrorLog.action(if (ducking) "Preview: Audio Ducking" else "Preview: Mix", describe(a) + " | " + mixReport(a, ducking))
        viewModelScope.launch {
            try {
                val src = withContext(Dispatchers.Default) { buildMix(a, music, startMs, loop, duck, scope, mode) }
                val sr = src.sampleRate
                val from: Int
                val to: Int
                if (scope == MixScope.WHOLE && mode == MarkerMode.KEEP) {
                    // starts exactly at the Start Marker (no earlier lead-in)
                    from = src.markerFrame
                    to = min(src.totalFrames, src.markerFrame + src.main.frames + 3 * sr)
                } else if (scope == MixScope.WHOLE) {
                    from = 0
                    to = min(src.totalFrames, src.main.frames + 3 * sr)
                } else {
                    from = 0
                    to = min(src.totalFrames, 20 * sr)
                }
                stopPlayback()
                isPreviewPlaying = true
                isMusicPlaying = false
                activeMix = src
                activeDucking = ducking
                previewPlayer.playLive(
                    sr, src.channels, from, to, 1024,
                    fill = { s, n, dst -> src.fill(s, n, dst, liveMusicGain, liveAudioGain * (if (ducking) duckVoiceLin else 1f)) },
                    onPosition = {},
                    onFinished = { isPreviewPlaying = false; activeMix = null },
                    lowLatency = true
                )
            } catch (t: Throwable) {
                fail(if (ducking) "Audio Ducking preview" else "Mix preview", t)
            }
            isBusy = false
        }
    }

    private fun mixReport(a: AudioItem, ducking: Boolean): String {
        val music = audios.firstOrNull { it.id == mixSourceId }?.name ?: "?"
        val sb = StringBuilder()
        sb.append("music=\"$music\" scope=${mixScope.name} startMarker=${formatDuration(mixMusicStartMs)}")
        if (mixScope == MixScope.WHOLE) sb.append(" markerMode=${mixMarkerMode.name}")
        sb.append(" loop=$mixLoop audioVolume=$mixAudioVol musicVolume=$mixMusicVol")
        if (ducking) {
            val p = DuckPresets.ALL[duckPresetIndex.coerceIn(0, DuckPresets.ALL.size - 1)]
            sb.append(
                " duckPreset=\"${p.name}\" fadeVolume=${"%.2f".format(duckFadeDb)}dB voiceVolume=${"%.2f".format(duckVoiceDb)}dB " +
                    "silenceLevel=${"%.2f".format(duckSilenceDb)}dB silenceAllowed=${duckHoldMs}ms fadeOut=${duckFadeOutMs}ms fadeIn=${duckFadeInMs}ms"
            )
        }
        return sb.toString()
    }

    fun applyMix(ducking: Boolean) {
        if (isBusy) return
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        val music = mixMusicAudio() ?: run { message = "Select a music audio first."; return }
        val scope = mixScope
        val mode = mixMarkerMode
        val startMs = mixMusicStartMs
        val loop = mixLoop
        val duck = if (ducking) duckParams() else null
        val mg = VolumeCurve.gain(mixMusicVol, VolumeCurve.MUSIC_BASE)
        val ag = VolumeCurve.gain(mixAudioVol, VolumeCurve.AUDIO_BASE) * (if (ducking) duckVoiceLin else 1f)
        val name = if (ducking) "Audio Ducking" else "Mix"
        val report = mixReport(a, ducking)
        runEdit(name, "$name applied.", needRange = scope == MixScope.SELECTION, details = report) { item ->
            val rendered = buildMix(item, music, startMs, loop, duck, scope, mode).render(mg, ag)
            if (scope == MixScope.WHOLE) {
                EditResult(rendered, 0L, rendered.durationMs)
            } else {
                val base = item.pcm.convertTo(item.pcm.sampleRate, rendered.channels)
                val p = base.applyRegion(item.startMs, item.endMs) { rendered }
                EditResult(p, item.startMs, min(item.endMs, p.durationMs))
            }
        }
    }

    // ---------------- save / export ----------------

    fun confirmSelection() {
        stopAllPlayback()
        val a = selectedAudio
        if (a != null) {
            val prev = confirmedSel[a.id] ?: Pair(0L, a.durationMs)
            // the previous selection becomes an Undo step, so a mistake in Save can be taken back
            if (prev.first != a.startMs || prev.second != a.endMs) {
                pushUndo(a, prev.first, prev.second)
                refreshHistory()
            }
            confirmedSel[a.id] = Pair(a.startMs, a.endMs)
            persistNow()
        }
        message = "Selection saved."
    }

    /**
     * Save button: the user chose Full Audio or Selected Part. Returns true when saving can go on
     * (the caller then asks for the file location, or uses the default folder).
     */
    // ---------------- split list ----------------

    var splitParts by mutableStateOf<List<SplitPart>>(emptyList()); private set

    /** Effects > Add to Split: the selected part is added to the Save Selection list. */
    fun addToSplit() {
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        if (a.endMs <= a.startMs) { message = "No part is selected. Set the Start and End markers first."; return }
        splitParts = splitParts + SplitPart(a.name, a.pcm, a.startMs, a.endMs, a.uri)
        message = "Part ${splitParts.size} added to the Save Selection list: ${formatDuration(a.endMs - a.startMs)} " +
            "(total ${formatDuration(splitTotalMs())})."
    }

    fun clearSplit() { splitParts = emptyList(); message = "Save Selection parts cleared." }

    fun splitTotalMs(): Long = splitParts.sumOf { it.endMs - it.startMs }

    /** The split parts joined one after the other into one audio. */
    private fun joinSplit(): PcmAudio {
        val parts = splitParts
        val rate = parts.first().pcm.sampleRate
        val ch = parts.maxOf { it.pcm.channels }
        val slices = ArrayList<PcmAudio>()
        var total = 0L
        for (p in parts) {
            val sl = p.pcm.slice(p.startMs, p.endMs).convertTo(rate, ch)
            slices += sl
            total += sl.samples.size
        }
        if (total > 400_000_000L) throw IllegalStateException("The Save Selection parts are too long to join in memory.")
        val out = ShortArray(total.toInt())
        var pos = 0
        for (sl in slices) { System.arraycopy(sl.samples, 0, out, pos, sl.samples.size); pos += sl.samples.size }
        return PcmAudio(rate, ch, out)
    }

    fun beginSave(scope: SaveScope): Boolean {
        if (isBusy) { message = "Please wait, another job is still running."; return false }
        if (scope == SaveScope.SPLIT) {
            if (splitParts.isEmpty()) { message = "The Save Selection list is empty. Use Effects > Add to Save Selection first."; return false }
            pendingSaveScope = scope
            return true
        }
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return false }
        if (scope == SaveScope.SELECTION && a.endMs <= a.startMs) {
            message = "No part is selected. Set the Start and End markers (or press All) in Selection first."
            return false
        }
        pendingSaveScope = scope
        return true
    }

    fun suggestedSaveName(): String {
        val a = selectedAudio
        val n = a?.name ?: "audio"
        val tag = when {
            pendingSaveScope == SaveScope.SELECTION -> "_selection"
            pendingSaveScope == SaveScope.SPLIT -> "_split"
            a != null && a.edited -> "_edited"
            else -> "_full"
        }
        return n.substringBeforeLast('.', n) + tag + "." + saveExt
    }

    private fun currentExportSettings() =
        ExportSettings(exportFormat, exportBitrate, exportSampleRate, exportChannels)

    /** Ask-before-saving is on: the system file picker already created the file. */
    fun saveTo(uri: Uri) = exportAudio { uri }

    /** Ask-before-saving is off: the file is created in the default folder. */
    fun saveToDefaultFolder() {
        val provider = defaultFolderProvider(suggestedSaveName()) ?: return
        exportAudio(provider)
    }

    private fun defaultFolderProvider(name: String, mime: String = saveMime): ((Context) -> Uri)? {
        val tree = defaultFolderUri
        if (tree == null) {
            message = "Choose a default folder in Settings, or turn on Ask before saving."
            return null
        }
        return { ctx ->
            val treeUri = Uri.parse(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            DocumentsContract.createDocument(ctx.contentResolver, parent, mime, name)
                ?: throw IOException("Could not create the file in the default folder")
        }
    }

    private fun exportAudio(provider: (Context) -> Uri) {
        val a = selectedAudio ?: return
        if (pendingSaveScope == SaveScope.SPLIT) {
            if (videoMode) {
                message = "In Video Mode the Save Selection parts are saved one by one (Split Audio Part by Part), not joined."
                return
            }
            val settings = currentExportSettings()
            runExport(
                logText = "split parts=${splitParts.size} total=${formatDuration(splitTotalMs())}",
                status = "Saving the Save Selection audio as ${settings.format.label}...",
                okMessage = "Save Selection (${splitParts.size} parts joined) saved as ${settings.format.label}.",
                makeData = { joinSplit() }, onSuccess = {}, provider = provider
            )
            return
        }
        val selectionOnly = pendingSaveScope == SaveScope.SELECTION && a.endMs > a.startMs
        val settings = currentExportSettings()
        runExport(
            logText = describe(a) + " | part=${if (selectionOnly) "selected part only" else "whole audio"}",
            status = (if (selectionOnly) "Saving the selected part as " else if (videoMode) "Saving the full video as " else "Saving the full audio as ") + saveLabel + "...",
            okMessage = (if (selectionOnly) "Selected part saved as " else if (videoMode) "Full video saved as " else "Full audio saved as ") + saveLabel + ".",
            videoCut = if (videoMode) VideoCut(a.uri, if (selectionOnly) a.startMs else 0L, if (selectionOnly) a.endMs else a.durationMs, a.durationMs) else null,
            makeData = { if (selectionOnly) a.pcm.slice(a.startMs, a.endMs) else a.pcm },
            onSuccess = {
                if (!selectionOnly) {
                    audios = audios.map { if (it.id == a.id && it.pcm === a.pcm) it.copy(edited = false) else it }
                }
            },
            provider = provider
        )
    }

    /** Split Audio Part by Part: every part of the split list is saved as its own file in the folder [treeUriStr]. */
    fun savePartsToFolder(treeUriStr: String?) {
        if (isBusy) { message = "Please wait, another job is still running."; return }
        val parts = splitParts
        if (parts.isEmpty()) { message = "The Save Selection list is empty. Use Effects > Add to Save Selection first."; return }
        val tree = treeUriStr ?: run { message = "No folder was chosen."; return }
        stopAllPlayback()
        isBusy = true
        busyText = "Saving..."
        exportCancelled = false
        exportProgress = 0f
        val settings = currentExportSettings()
        exportStatus = "Saving ${parts.size} Save Selection parts one by one as $saveLabel..."
        ErrorLog.action("Save split part by part ($saveLabel)", "parts=${parts.size} total=${formatDuration(splitTotalMs())}")
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            var created: Uri? = null
            var done = 0
            try {
                withContext(Dispatchers.IO) {
                    val treeUri = Uri.parse(tree)
                    val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                    val digits = parts.size.toString().length.coerceAtLeast(2)
                    for ((i, part) in parts.withIndex()) {
                        if (exportCancelled) throw CancellationException("Saving cancelled")
                        val base = part.name.substringBeforeLast('.', part.name)
                        val name = base + "_part" + (i + 1).toString().padStart(digits, '0') + "." + saveExt
                        val uri = DocumentsContract.createDocument(ctx.contentResolver, parent, saveMime, name)
                            ?: throw IOException("Could not create the file in the chosen folder")
                        created = uri
                        var lastPct = -1
                        writeOut(ctx, part.pcm.slice(part.startMs, part.endMs), uri, settings, cutOf(part)) { p ->
                            if (exportCancelled) throw CancellationException("Saving cancelled")
                            val pct = (p * 100).toInt()
                            if (pct != lastPct) { lastPct = pct; exportProgress = (i + p) / parts.size }
                        }
                        created = null
                        done = i + 1
                        exportStatus = "Saved $done of ${parts.size} parts..."
                    }
                }
                message = "All ${parts.size} Save Selection parts were saved one by one as $saveLabel."
            } catch (c: CancellationException) {
                created?.let { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
                message = "Saving cancelled. $done of ${parts.size} parts were saved."
            } catch (t: Throwable) {
                created?.let { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
                fail("Save split part by part", t, if (t is IllegalStateException) t.message else null)
            }
            exportProgress = -1f
            exportStatus = ""
            isBusy = false
        }
    }

    // ---------------- Video Mode + Slideshow ----------------

    var videoMode by mutableStateOf(prefs.getBoolean("video_mode", false)); private set

    /** The launcher icon name follows the mode: Multi Audio Editor / Multi Video Editor (two launcher aliases). */
    private fun setLauncherName(video: Boolean) {
        try {
            val ctx = getApplication<Application>()
            val pm = ctx.packageManager
            fun set(name: String, on: Boolean) {
                val cn = android.content.ComponentName(ctx, "com.multiaudio.editor.$name")
                val want = if (on) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                if (pm.getComponentEnabledSetting(cn) != want) pm.setComponentEnabledSetting(cn, want, android.content.pm.PackageManager.DONT_KILL_APP)
            }
            // the new name is switched on first, so the app icon never disappears
            set(if (video) "VideoLauncher" else "AudioLauncher", true)
            set(if (video) "AudioLauncher" else "VideoLauncher", false)
        } catch (t: Throwable) {
            ErrorLog.log("Launcher name", t)
        }
    }

    /** MIME type / extension of what Save makes: an MP4 video in Video Mode, the chosen audio format otherwise. */
    val saveMime: String get() = if (videoMode) "video/mp4" else exportFormat.mime
    val saveExt: String get() = if (videoMode) "mp4" else exportFormat.ext
    val saveLabel: String get() = if (videoMode) "MP4 video" else exportFormat.label

    /**
     * Audio Mode <-> Video Mode. Each mode has its own imported list and its own history (Recent Files and the
     * Recovered prompt): the audios of one mode never appear in the other.
     */
    fun switchVideoMode(v: Boolean) {
        if (v == videoMode) return
        if (isBusy) { message = "Please wait, another job is still running."; return }
        if (RecorderEngine.state != RecState.IDLE) { message = "Stop the recording first."; return }
        stopAllPlayback()
        if (isPreviewPlaying) stopPreview()
        stopSlidePlay()
        persistNow() // the current mode's work goes to its own library (the save task remembers the mode)
        audios = emptyList()
        selectedIndex = null
        histories.clear()
        confirmedSel.clear()
        actionLog.clear()
        noHistory.clear()
        pendingEffect = null
        positionMs = 0L
        recoverEntries = emptyList()
        recentList = emptyList()
        splitParts = emptyList()
        splitResults = emptyList()
        splitRanges = emptyList()
        refreshHistory()
        videoMode = v
        LibraryStore.video = v
        prefs.edit().putBoolean("video_mode", v).apply()
        ConvertEngine.appVideo = v
        ConvertEngine.toAudio = false
        ConvertEngine.videoMode = v
        ConvertEngine.clearAll()
        setLauncherName(v)
        goHomeTick++
        message = if (v) "Video Mode: your videos have their own list and history." else "Audio Mode: your audios have their own list and history."
        checkRecover()
    }

    var slideAudio by mutableStateOf<com.multiaudio.editor.audio.PcmAudio?>(null); private set
    var slideAudioName by mutableStateOf(""); private set
    var slideAudioLoading by mutableStateOf(false); private set
    var slideImages by mutableStateOf<List<Uri>>(emptyList()); private set
    var slideImageNames by mutableStateOf<List<String>>(emptyList()); private set
    var slideSecondsManual by mutableStateOf(false)
    var slideSeconds by mutableStateOf(2f)
    var slideSaving by mutableStateOf(false); private set
    var slidePlaying by mutableStateOf(false); private set

    private fun displayName(uri: Uri): String {
        val ctx = getApplication<Application>()
        var name: String? = null
        try {
            ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (_: Exception) {
        }
        return name ?: (uri.lastPathSegment ?: "file")
    }

    fun slideChooseAudio(uri: Uri) {
        stopSlidePlay()
        slideAudioLoading = true
        val name = displayName(uri)
        viewModelScope.launch {
            try {
                val pcm = withContext(Dispatchers.IO) { AudioDecoder.decode(getApplication<Application>(), uri) }
                slideAudio = pcm
                slideAudioName = name
                message = "Audio chosen: $name (${formatDuration(pcm.durationMs)})."
            } catch (t: Throwable) {
                fail("Slideshow: choose audio", t, "This audio could not be read.")
            }
            slideAudioLoading = false
        }
    }

    fun slideChooseImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        slideImages = uris
        slideImageNames = uris.map { displayName(it) }
        message = "${uris.size} image(s) chosen."
    }

    fun slideTogglePlay() {
        val pcm = slideAudio ?: run { message = "Choose an audio first."; return }
        if (slidePlaying) { stopSlidePlay(); return }
        stopAllPlayback()
        if (isPreviewPlaying) stopPreview()
        slidePlaying = true
        isPreviewPlaying = true
        previewPlayer.play(pcm, 0L, null, { }) { isPreviewPlaying = false; slidePlaying = false }
    }

    fun stopSlidePlay() {
        if (slidePlaying) { stopPreview(); slidePlaying = false }
    }

    /** Save: creates the slideshow video (chosen audio + images) in [out]. */
    fun createSlideshow(out: Uri) {
        val pcm = slideAudio ?: run { message = "Choose an audio first."; return }
        if (slideImages.isEmpty()) { message = "Choose at least one image first."; return }
        if (isBusy || slideSaving) { message = "Please wait, another job is still running."; return }
        stopSlidePlay(); stopAllPlayback()
        slideSaving = true
        isBusy = true
        busyText = "Saving..."
        exportCancelled = false
        exportProgress = 0f
        exportStatus = "Creating the slideshow video..."
        val images = slideImages
        val manual = if (slideSecondsManual) slideSeconds else 0f
        ErrorLog.action("Create Slideshow", "audio=${formatDuration(pcm.durationMs)} images=${images.size} seconds=${if (manual > 0f) manual.toString() else "auto"}")
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            try {
                withContext(Dispatchers.IO) {
                    com.multiaudio.editor.audio.SlideshowEngine.render(ctx, pcm, images, manual, out, { exportCancelled }) { p -> exportProgress = p.coerceIn(0f, 1f) }
                }
                message = "Slideshow video saved."
            } catch (c: CancellationException) {
                runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, out) }
                message = "Saving cancelled."
            } catch (t: Throwable) {
                runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, out) }
                fail("Create Slideshow", t, "The slideshow video could not be made on this phone.")
            }
            exportProgress = -1f
            exportStatus = ""
            isBusy = false
            slideSaving = false
        }
    }

    // ---------------- Split Audios (Home) ----------------

    /** Parts made by Split Audios: part_1, part_2, ... (each one can be played and saved). */
    var splitResults by mutableStateOf<List<SplitPart>>(emptyList()); private set
    /** Time ranges saved with "Save" in Split by Time (start, end in ms). */
    var splitRanges by mutableStateOf<List<Pair<Long, Long>>>(emptyList()); private set
    var splitPlayingIndex by mutableStateOf(-1); private set

    fun splitAddRange(startMs: Long, endMs: Long): Boolean {
        val a = selectedAudio ?: run { message = "Import an audio first."; return false }
        if (startMs < 0 || endMs > a.durationMs + 1) { message = "The markers must be inside the audio (0 to ${formatDuration(a.durationMs)})."; return false }
        if (endMs <= startMs) { message = "The End Marker must be after the Start Marker."; return false }
        splitRanges = splitRanges + Pair(startMs, min(endMs, a.durationMs))
        message = "Part ${splitRanges.size} saved: ${formatDuration(startMs)} to ${formatDuration(min(endMs, a.durationMs))}."
        return true
    }
    fun splitRemoveRange(i: Int) { splitRanges = splitRanges.filterIndexed { k, _ -> k != i } }
    fun splitClearRanges() { splitRanges = emptyList() }

    private fun finishSplit(ranges: List<Pair<Long, Long>>) {
        val a = selectedAudio ?: return
        stopSplitPlay()
        splitResults = ranges.mapIndexed { i, r -> SplitPart("part_${i + 1}", a.pcm, r.first, r.second, a.uri) }
        message = "Split done: ${splitResults.size} part(s), part_1 to part_${splitResults.size}."
        ErrorLog.action("Split Audios", "parts=${splitResults.size} source=${formatDuration(a.durationMs)}")
    }

    /** Split by Parts: equal parts. */
    fun splitEqual(n: Int) {
        val a = selectedAudio ?: run { message = "Import an audio first."; return }
        if (n < 1) { message = "Enter a number of parts of 1 or more."; return }
        if (n > 1000) { message = "At most 1000 parts."; return }
        val total = a.durationMs
        if (total / n < 1) { message = "The audio is too short for $n parts."; return }
        val ranges = (0 until n).map { i ->
            Pair(total * i / n, if (i == n - 1) total else total * (i + 1) / n)
        }
        finishSplit(ranges)
    }

    /** Split by Time: every saved range becomes its own part. */
    fun splitByRanges() {
        if (splitRanges.isEmpty()) { message = "Save at least one part (Start - End) first."; return }
        finishSplit(splitRanges)
    }

    fun clearSplitResults() { stopSplitPlay(); splitResults = emptyList() }

    /** Play / stop the audio of the Split Audios player (whole audio from the current position). */
    fun splitPlayToggle() {
        val a = selectedAudio ?: run { message = "Import an audio first."; return }
        if (isPlaying) { togglePlay(); return }
        if (isPreviewPlaying) stopPreview()
        splitPlayingIndex = -1
        stopAllPlayback()
        var from = positionMs
        if (from >= a.durationMs - 50) from = 0L
        positionMs = from
        startPlay(a, from)
    }

    fun splitPlayPart(i: Int) {
        val part = splitResults.getOrNull(i) ?: return
        if (splitPlayingIndex == i) { stopSplitPlay(); return }
        stopAllPlayback()
        if (isPreviewPlaying) stopPreview()
        splitPlayingIndex = i
        isPreviewPlaying = true
        previewPlayer.play(part.pcm.slice(part.startMs, part.endMs), 0L, null, { }) {
            isPreviewPlaying = false
            if (splitPlayingIndex == i) splitPlayingIndex = -1
        }
    }

    fun stopSplitPlay() {
        if (splitPlayingIndex >= 0) { stopPreview(); splitPlayingIndex = -1 }
    }

    /** Save one split part (or all, when [index] < 0) into the folder [treeUriStr] as part_N.<ext>. */
    fun saveSplitResults(treeUriStr: String?, index: Int) {
        if (isBusy) { message = "Please wait, another job is still running."; return }
        val all = splitResults
        val list = if (index < 0) all.mapIndexed { i, p -> i to p } else listOfNotNull(all.getOrNull(index)?.let { index to it })
        if (list.isEmpty()) { message = "There is no split part to save."; return }
        val tree = treeUriStr ?: run { message = "No folder was chosen."; return }
        stopAllPlayback(); stopSplitPlay()
        isBusy = true
        busyText = "Saving..."
        exportCancelled = false
        exportProgress = 0f
        val settings = currentExportSettings()
        exportStatus = "Saving ${list.size} part(s) as $saveLabel..."
        ErrorLog.action("Save split audios ($saveLabel)", "parts=${list.size}")
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            var created: Uri? = null
            var done = 0
            try {
                withContext(Dispatchers.IO) {
                    val treeUri = Uri.parse(tree)
                    val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                    for ((k, entry) in list.withIndex()) {
                        if (exportCancelled) throw CancellationException("Saving cancelled")
                        val (i, part) = entry
                        val name = "part_${i + 1}." + saveExt
                        val uri = DocumentsContract.createDocument(ctx.contentResolver, parent, saveMime, name)
                            ?: throw IOException("Could not create the file in the chosen folder")
                        created = uri
                        var lastPct = -1
                        writeOut(ctx, part.pcm.slice(part.startMs, part.endMs), uri, settings, cutOf(part)) { p ->
                            if (exportCancelled) throw CancellationException("Saving cancelled")
                            val pct = (p * 100).toInt()
                            if (pct != lastPct) { lastPct = pct; exportProgress = (k + p) / list.size }
                        }
                        created = null
                        done = k + 1
                        exportStatus = "Saved $done of ${list.size}..."
                    }
                }
                message = if (list.size == 1) "part_${list[0].first + 1} saved as $saveLabel." else "All ${list.size} parts were saved as $saveLabel."
            } catch (c: CancellationException) {
                created?.let { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
                message = "Saving cancelled. $done of ${list.size} parts were saved."
            } catch (t: Throwable) {
                created?.let { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
                fail("Save split audios", t, if (t is IllegalStateException) t.message else null)
            }
            exportProgress = -1f
            exportStatus = ""
            isBusy = false
        }
    }

    // ---------------- Sound Effects library ----------------

    /** Effect volume of the Sound Effects (saved, used again by a long press). */
    var fxVolume by mutableStateOf(prefs.getInt("sound_fx_volume", 50)); private set
    fun updateFxVolume(v: Int) { fxVolume = v.coerceIn(VOL_MIN, VOL_MAX); prefs.edit().putInt("sound_fx_volume", fxVolume).apply() }

    /** Play Effect: listen to the effect from the menu. */
    fun previewSoundFx(fx: com.multiaudio.editor.audio.SoundFx) {
        if (isPreviewPlaying) stopPreview()
        viewModelScope.launch {
            val pcm = withContext(Dispatchers.Default) { com.multiaudio.editor.audio.SoundFxLibrary.get(fx) }
            isPreviewPlaying = true
            previewPlayer.play(pcm, 0L, null, { }) { isPreviewPlaying = false }
        }
    }

    /**
     * Apply a sound effect.
     *  - a selection exists: mixed in at the start of the selection and kept inside it
     *  - audio is playing and [stopAudio] is false: layered at the playing position and the playback goes on
     *  - otherwise: mixed in at the Start Marker
     * The effect is MIXED over the audio (the audio is not cut), with [volume] as its level.
     */
    fun applySoundFx(fx: com.multiaudio.editor.audio.SoundFx, stopAudio: Boolean, volume: Int = fxVolume) {
        if (volume != fxVolume) updateFxVolume(volume)
        val gain = VolumeCurve.gain(volume, 1f)
        val a = selectedAudio ?: run { message = "Select an audio from the list first."; return }
        val wasPlaying = isPlaying
        val playPos = positionMs
        val hasSel = a.endMs > a.startMs && (a.selTouched || a.endMs < a.durationMs - 50L)
        val at: Long = when {
            hasSel -> a.startMs
            wasPlaying && !stopAudio -> playPos
            else -> a.startMs
        }
        val limit: Long? = if (hasSel) a.endMs else null
        runEdit("Sound Effect: ${fx.name}", "\"${fx.name}\" was added.", needRange = false,
            details = "category=${fx.category} volume=$volume% at=${formatDuration(at)}",
            onDone = { if (wasPlaying && !stopAudio) selectedAudio?.let { startPlay(it, at) } }
        ) { item ->
            val effect = com.multiaudio.editor.audio.SoundFxLibrary.get(fx)
            val src = item.pcm
            var base = src
            if (src.channels == 1 && src.samples.size < 24_000_000) {
                try { base = src.toStereo() } catch (_: OutOfMemoryError) { base = src }
            }
            val eff = effect.convertTo(base.sampleRate, base.channels)
            val ch = base.channels
            val startFrame = base.msToFrame(at)
            val room = if (limit != null) min(base.frames, base.msToFrame(limit)) - startFrame else Int.MAX_VALUE
            val count = min(eff.frames, room)
            if (count <= 0) throw IllegalStateException("There is no room for the effect at this position.")
            val total = max(base.frames, startFrame + count)
            val out = if (total == base.frames) base.samples.copyOf() else base.samples.copyOf(total * ch)
            for (i in 0 until count * ch) {
                val j = startFrame * ch + i
                out[j] = com.multiaudio.editor.audio.ReverbEffect.softLimitPublic(out[j] + eff.samples[i] * gain)
            }
            val p = PcmAudio(base.sampleRate, ch, out)
            EditResult(p, at, min(p.durationMs, at + eff.durationMs))
        }
    }

    // ---------------- shared audio / video from other apps ----------------

    /** Audios or videos another app shared with Multi Audio Editor; the import dialog asks before they are imported. */
    var sharedUris by mutableStateOf<List<Uri>>(emptyList()); private set

    fun offerShared(uris: List<Uri>) { if (uris.isNotEmpty()) sharedUris = uris.distinct() }
    fun cancelShared() { sharedUris = emptyList() }
    fun confirmShared() {
        val list = sharedUris
        sharedUris = emptyList()
        importAudios(list)
    }

    fun cancelExport() {
        exportCancelled = true
        exportStatus = "Cancelling..."
    }

    /** Video Mode: the picture of [src] from [startMs] to [endMs] goes under the edited sound. */
    class VideoCut(val src: Uri, val startMs: Long, val endMs: Long, val fullMs: Long)
    @Volatile private var videoNote: String? = null

    private fun cutOf(part: SplitPart): VideoCut? =
        if (videoMode && part.srcUri != null) VideoCut(part.srcUri, part.startMs, part.endMs, part.pcm.durationMs) else null

    private fun writeOut(ctx: Context, pcm: PcmAudio, uri: Uri, settings: ExportSettings, cut: VideoCut?, onP: (Float) -> Unit) {
        if (cut != null) {
            val note = com.multiaudio.editor.audio.VideoExporter.export(ctx, cut.src, pcm, cut.startMs, cut.endMs, cut.fullMs, uri, { exportCancelled }, onP)
            if (note != null) videoNote = note
        } else {
            AudioExporter.export(ctx, pcm, uri, settings) { p ->
                if (exportCancelled) throw CancellationException("Saving cancelled")
                onP(p)
            }
        }
    }

    private fun runExport(
        logText: String, status: String, okMessage: String,
        makeData: () -> PcmAudio, onSuccess: () -> Unit, provider: (Context) -> Uri,
        settingsOverride: ExportSettings? = null, videoCut: VideoCut? = null
    ) {
        if (isBusy) return
        videoNote = null
        stopAllPlayback()
        isBusy = true
        busyText = "Saving..."
        exportCancelled = false
        exportProgress = 0f
        val settings = settingsOverride ?: currentExportSettings()
        exportStatus = status
        ErrorLog.action(
            "Save (${settings.format.label})",
            logText + " | bitrate=${settings.bitrateKbps} kbps sampleRate=${settings.sampleRate} Hz " +
                "channels=${if (settings.channels == 1) "mono" else "stereo"}"
        )
        val saveStart = System.nanoTime()
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            var created: Uri? = null
            try {
                withContext(Dispatchers.IO) {
                    // keep the screen responsive while a long audio is being encoded
                    val oldPriority = android.os.Process.getThreadPriority(android.os.Process.myTid())
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT + 4)
                    try {
                        val uri = provider(ctx)
                        created = uri
                        var lastPct = -1
                        writeOut(ctx, makeData(), uri, settings, videoCut) { p ->
                            if (exportCancelled) throw CancellationException("Saving cancelled")
                            // the encoders report thousands of times per second: only a whole-percent change reaches the screen
                            val pct = (p * 100).toInt()
                            if (pct != lastPct) {
                                lastPct = pct
                                exportProgress = p
                            }
                        }
                    } finally {
                        android.os.Process.setThreadPriority(oldPriority)
                    }
                }
                onSuccess()
                message = okMessage + (videoNote?.let { "\n" + it } ?: "")
                ErrorLog.result("Save (${settings.format.label})", true, (System.nanoTime() - saveStart) / 1_000_000)
            } catch (c: CancellationException) {
                ErrorLog.result("Save (${settings.format.label})", false, (System.nanoTime() - saveStart) / 1_000_000, "cancelled by the user")
                created?.let { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
                message = "Saving cancelled."
            } catch (t: Throwable) {
                ErrorLog.result("Save (${settings.format.label})", false, (System.nanoTime() - saveStart) / 1_000_000, t.message)
                created?.let { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
                fail("Save (${settings.format.label})", t, if (t is IllegalStateException) t.message else null)
            }
            exportProgress = -1f
            exportStatus = ""
            isBusy = false
        }
    }

    // ---------------- recorder ----------------

    fun updateRecSource(s: RecSource) { if (RecorderEngine.state == RecState.IDLE) recSource = s }
    fun updateRecLive(v: Boolean) { recLive = v }
    fun updateRecLiveMode(m: LiveMode) { recLiveMode = m; pushRecLive() }
    fun updateRecLoop(v: Boolean) { recMusicLoop = v }

    val recMusicDurationMs: Long get() = recMusic?.durationMs ?: 0L

    private fun pushRecLive() {
        RecorderEngine.musicGain = VolumeCurve.gain(recMusicVol, VolumeCurve.MUSIC_BASE)
        // Audio Ducking has no voice-volume control: the voice always plays at its natural level
        RecorderEngine.voiceGain =
            if (recLiveMode == LiveMode.MIXING) VolumeCurve.gain(recVoiceVol, VolumeCurve.AUDIO_BASE) else 1f
        val p = DuckPresets.ALL[recDuckPreset.coerceIn(0, DuckPresets.ALL.size - 1)]
        RecorderEngine.duckPreset = p
        RecorderEngine.duckAmount = recDuckAmount
        RecorderEngine.duckSilence = recDuckSilence
        RecorderEngine.duckFadeOutMs = recDuckFadeOutMs
        RecorderEngine.duckFadeInMs = recDuckFadeInMs
        RecorderEngine.duckGain = Math.pow(10.0, recDuckFadeDb / 20.0).toFloat()
        RecorderEngine.duckSilenceDb = recDuckSilenceDb
        RecorderEngine.duckHoldMs = recDuckHoldMs
        RecorderEngine.fxEchoOn = recEchoOn
        RecorderEngine.fxEchoCount = recEchoCount.toInt()
        RecorderEngine.fxEchoDelaySec = recEchoDelay
        RecorderEngine.fxEchoVolDb = recEchoVolDb
        RecorderEngine.fxEchoFbDb = recEchoFbDb
        RecorderEngine.fxEchoStereo = recEchoStereo
        RecorderEngine.fxReverbOn = recReverbOn
        RecorderEngine.fxReverb = ReverbPresets.LIVE[recReverbIdx].second.let { p ->
            // the Reverb level control scales the reverb tail (50 = the preset's own level)
            p.copy(mix = p.mix * (VolumeCurve.gain(recReverbVol, 1f)), early = p.early * VolumeCurve.gain(recReverbVol, 1f))
        }
        RecorderEngine.fxPhoneOn = recPhoneOn
        RecorderEngine.fxPhone = PhonePresets.preset(recPhoneIdx)
        RecorderEngine.listenVoice = recListenVoice
    }

    fun updateRecMusicVol(v: Int) { recMusicVol = v.coerceIn(VOL_MIN, VOL_MAX); pushRecLive() }
    fun updateRecVoiceVol(v: Int) { recVoiceVol = v.coerceIn(VOL_MIN, VOL_MAX); pushRecLive() }
    fun updateRecDuckPreset(i: Int) {
        recDuckPreset = i
        recDuckAmount = DuckPresets.ALL[i].amount
        recDuckSilence = DuckPresets.ALL[i].silence
        recDuckFadeOutMs = DuckPresets.ALL[i].attackMs
        recDuckFadeInMs = DuckPresets.ALL[i].releaseMs
        recDuckFadeDb = DuckPresets.ALL[i].fadeDb
        recDuckSilenceDb = DuckPresets.ALL[i].silenceDb
        recDuckHoldMs = DuckPresets.ALL[i].holdMs
        pushRecLive()
    }
    fun updateRecDuckSilenceDb(v: Float) { recDuckSilenceDb = v.coerceIn(-80f, -6f); pushRecLive() }
    fun updateRecDuckHoldMs(v: Int) { recDuckHoldMs = v.coerceIn(0, 5000); pushRecLive() }
    fun updateRecDuckFadeOut(v: Int) { recDuckFadeOutMs = v.coerceIn(FADE_MIN_MS, FADE_MAX_MS); pushRecLive() }
    fun updateRecDuckFadeIn(v: Int) { recDuckFadeInMs = v.coerceIn(FADE_MIN_MS, FADE_MAX_MS); pushRecLive() }
    fun updateRecListenVoice(v: Boolean) {
        recListenVoice = v
        prefs.edit().putBoolean(KEY_REC_LISTEN, v).apply()
        pushRecLive()
    }

    // ---- music position / play for finding the music start (Recorder setup) ----
    fun toggleRecMusicPreview() {
        val m = recMusic ?: run { message = "Choose the background music first."; return }
        if (isMusicPlaying) { recMusicPosMs = min(stopPreview(), m.durationMs); return }
        var from = recMusicPosMs
        if (from >= m.durationMs - 50) from = 0L
        recMusicPosMs = from
        stopAllPlayback()
        playPreview(m, from, true, { recMusicPosMs = it }) { recMusicPosMs = m.durationMs }
    }

    fun seekRecMusic(ms: Long) {
        val m = recMusic ?: return
        recMusicPosMs = ms.coerceIn(0L, m.durationMs)
        if (isMusicPlaying) playPreview(m, recMusicPosMs, true, { recMusicPosMs = it }) { recMusicPosMs = m.durationMs }
    }

    fun recMusicRewind() = seekRecMusic(recMusicPosMs - skipMs)
    fun recMusicForward() = seekRecMusic(recMusicPosMs + skipMs)

    /** Start marker at the exact spot of the music playhead. */
    fun setRecMusicStartFromPlayhead() =
        setRecMusicStart(if (isMusicPlaying) (previewPlayer.currentMs() ?: recMusicPosMs) else recMusicPosMs)

    fun moveRecMusicStartToBeginning() { stopPreview(); recMusicPosMs = 0L; recMusicStartMs = 0L }
    fun updateRecDuckAmount(v: Int) { recDuckAmount = v.coerceIn(10, 90); pushRecLive() }
    fun updateRecDuckSilence(v: Int) { recDuckSilence = v.coerceIn(0, 100); pushRecLive() }

    fun setRecMusicStart(ms: Long) {
        val end = if (recMusicEndMs <= 0L) recMusicDurationMs else recMusicEndMs
        if (ms >= end) { message = "The music start must be before the music end."; return }
        recMusicStartMs = ms
    }

    /** 0 = play to the end of the music. */
    fun setRecMusicEnd(ms: Long) {
        if (ms != 0L && ms <= recMusicStartMs) { message = "The music end must be after the music start."; return }
        recMusicEndMs = if (ms >= recMusicDurationMs) 0L else ms
    }

    /** Import of the live-recording music: name, progress (0..1) and Cancel are shown in the Recorder screen. */
    var recMusicLoading by mutableStateOf(false); private set
    var recMusicLoadName by mutableStateOf(""); private set
    var recMusicLoadProgress by mutableStateOf(0f); private set
    @Volatile private var recMusicCancelled = false
    fun cancelRecMusicImport() { recMusicCancelled = true }

    /** Background music for live recording: chosen with the picker, exactly like importing an audio. */
    fun importRecMusic(uri: Uri) {
        if (isBusy) { message = "Please wait..."; return }
        isBusy = true
        busyText = "Loading background music..."
        recMusicCancelled = false
        recMusicLoadProgress = 0f
        recMusicLoadName = ""
        recMusicLoading = true
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            try {
                val name = withContext(Dispatchers.IO) { AudioUtils.queryName(ctx, uri) }
                recMusicLoadName = name
                val rt = Runtime.getRuntime()
                val budget = min((rt.maxMemory() * 0.22).toLong(), ((rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) * 0.35).toLong())
                    .coerceAtLeast(24L * 1024 * 1024)
                val pcm = withContext(Dispatchers.IO) {
                    AudioDecoder.decode(ctx, uri, budget, {}) { p ->
                        if (recMusicCancelled) throw java.util.concurrent.CancellationException("Cancelled")
                        recMusicLoadProgress = p.coerceIn(0f, 1f)
                    }
                }
                recMusic = pcm
                recMusicName = name
                recMusicStartMs = 0L
                recMusicEndMs = 0L
                recMusicPosMs = 0L
                message = "Background music chosen: $name (${formatDuration(pcm.durationMs)})."
                ErrorLog.action("Recorder: choose music", "file=\"$name\" duration=${formatDuration(pcm.durationMs)}")
            } catch (c: java.util.concurrent.CancellationException) {
                message = "Music import cancelled."
            } catch (t: Throwable) {
                fail("Choose background music", t, if (t is OutOfMemoryError) "Not enough memory for this music. Try a shorter file." else null)
            }
            recMusicLoading = false
            isBusy = false
        }
    }

    /** Called after the permissions are granted (projCode / projData only for Internal Recording / Both). */
    fun beginRecording(projCode: Int, projData: Intent?) {
        if (isBusy || RecorderEngine.state != RecState.IDLE) return
        val src = recSource
        val live = src == RecSource.BOTH && recLive
        // Music mode Off: no background music, only the live voice effects
        val withMusic = live && recLiveMode != LiveMode.OFF
        val music = if (withMusic) recMusic else null
        if (withMusic && music == null) { message = "Choose the background music first."; return }
        val voiceFx = live || (src == RecSource.MIC && (recEchoOn || recReverbOn || recPhoneOn))
        stopAllPlayback()
        recTake = null
        RecorderEngine.discardTake()
        pushRecLive()
        isBusy = true
        busyText = "Starting the recorder..."
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            try {
                // the microphone is always captured at 44.1 / 48 kHz (low capture rates sound poor on many phones);
                // the chosen Sample Rate is applied when the recording is saved
                val sr = if (recRate >= 48000) 48000 else 44100
                val m = if (withMusic && music != null) withContext(Dispatchers.Default) { music.convertTo(sr, 2) } else null
                RecorderEngine.error = null
                RecorderEngine.note = null
                val reader = com.multiaudio.editor.audio.ScreenReaderGuard.isOn(ctx)
                RecorderEngine.pendingConfig = RecConfig(
                    source = src, sampleRate = sr, live = live, liveMode = if (live) recLiveMode else LiveMode.OFF,
                    music = m, musicStartMs = recMusicStartMs, musicEndMs = recMusicEndMs, loopMusic = recMusicLoop,
                    excludeUids = if (reader) com.multiaudio.editor.audio.ScreenReaderGuard.uidsToExclude(ctx) else emptyList(),
                    screenReader = reader,
                    listenVoice = recListenVoice,
                    handsFree = com.multiaudio.editor.ui.isHeadsetConnected(ctx),
                    phoneAec = recPhoneAec,
                    voiceFx = voiceFx,
                    keepLeadIn = false // live: only the part from the Start Marker is played; the earlier part is attached to the result
                )
                RecorderEngine.projResultCode = projCode
                RecorderEngine.projData = projData
                recLiveRun = live || voiceFx
                recAttachLead = live && withMusic && recMarkerMode == MarkerMode.KEEP && recMusicStartMs > 0L
                ContextCompat.startForegroundService(ctx, Intent(ctx, RecorderService::class.java))
                // Start must always start the recording: if the service did not take over the request (it can be
                // delayed right after the system capture dialog), it is asked once more, then the problem is reported
                viewModelScope.launch {
                    delay(2500)
                    if (RecorderEngine.pendingConfig != null && RecorderEngine.state == RecState.IDLE) {
                        try { ContextCompat.startForegroundService(ctx, Intent(ctx, RecorderService::class.java)) } catch (_: Throwable) {}
                        delay(3000)
                        if (RecorderEngine.pendingConfig != null && RecorderEngine.state == RecState.IDLE) {
                            RecorderEngine.pendingConfig = null
                            RecorderEngine.projData = null
                            ErrorLog.action("Recorder", "the recorder service did not start")
                            message = "The recording could not be started. Please press Start again."
                        }
                    }
                }
            } catch (t: Throwable) {
                fail("Recorder", t, "The recorder could not be started: ${t.message ?: t.javaClass.simpleName}")
            }
            isBusy = false
        }
    }

    fun pauseRecording() { RecorderEngine.pause(); message = "Recording paused." }
    fun resumeRecording() {
        if (isPreviewPlaying) stopPreview()
        RecorderEngine.resume(); message = "Recording resumed."
    }

    /** Paused recording: plays what was recorded so far (all of it, or only its last [lastSeconds] seconds). */
    fun previewPausedRecording(lastSeconds: Int) {
        if (isPreviewPlaying) { stopPreview(); return }
        if (RecorderEngine.state != RecState.PAUSED) return
        stopAllPlayback()
        viewModelScope.launch {
            val pcm = withContext(Dispatchers.IO) { RecorderEngine.snapshotTake()?.let { withLead(it) } }
            if (pcm == null) { message = "Nothing recorded yet."; return@launch }
            val from = if (lastSeconds > 0) max(0L, pcm.durationMs - lastSeconds * 1000L) else 0L
            playPreview(pcm, from, false)
        }
    }

    fun stopRecording() {
        if (RecorderEngine.state == RecState.IDLE && !RecorderEngine.hasTake) return
        ErrorLog.action("Recorder", "stop requested after ${formatDuration(RecorderEngine.elapsedMs)} source=${recSource.name}")
        RecorderEngine.requestStop()
        collectTake()
    }

    /** Loads the finished recording (also used when the recording stopped by itself). */
    fun collectTake() {
        if (recLoading || recTake != null) return
        recLoading = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { RecorderEngine.awaitStopped() }
                val pcm = withContext(Dispatchers.IO) { RecorderEngine.loadTake()?.let { withLead(it) } }
                if (pcm == null) {
                    message = "Nothing was recorded."
                } else {
                    recTake = pcm
                    // simple recording: it is saved straight away; live recording: preview first, then Save / Discard
                    recAutoSave = !recLiveRun
                    ErrorLog.action("Recorder", "finished duration=${formatDuration(pcm.durationMs)} rate=${pcm.sampleRate} ch=${pcm.channels}")
                    message = "Recording finished (${formatDuration(pcm.durationMs)})."
                }
            } catch (t: Throwable) {
                fail("Recorder", t, if (t is OutOfMemoryError) "Not enough memory to load the recording." else null)
            }
            recLoading = false
        }
    }

    fun toggleRecPreview() {
        val take = recTake ?: return
        if (isPreviewPlaying) { stopPreview(); return }
        stopAllPlayback()
        playPreview(take, 0L, false)
    }

    fun recordingFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "Recording_$stamp.${recFormat.ext}"
    }

    fun saveRecordingTo(uri: Uri) = exportRecording { uri }

    fun saveRecordingToDefaultFolder() {
        val provider = defaultFolderProvider(recordingFileName(), recFormat.mime) ?: run { recAutoSave = false; return }
        exportRecording(provider)
    }

    fun cancelRecAutoSave() { recAutoSave = false }

    private fun exportRecording(provider: (Context) -> Uri) {
        val take = recTake ?: return
        recAutoSave = false
        val settings = ExportSettings(recFormat, recBitrate, recRate, recChannels)
        runExport(
            logText = "recording duration=${formatDuration(take.durationMs)}",
            status = "Saving the recording as ${settings.format.label}...",
            okMessage = "Recording saved as ${settings.format.label}.",
            makeData = { take },
            onSuccess = { recTake = null },
            provider = provider,
            settingsOverride = settings
        )
    }

    fun discardRecording() {
        stopPreview()
        recTake = null
        recAutoSave = false
        RecorderEngine.discardTake()
        message = "Recording discarded."
    }
}


/** "10 sec", "5 min", "1 hr", "1 hr 2 min 3 sec" ... for the Rewind / Fast Forward buttons */
fun formatSkip(ms: Long): String {
    if (ms < 1000L) return "$ms ms"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val sec = totalSec % 60
    val rest = ms % 1000
    val parts = ArrayList<String>()
    if (h > 0) parts += "$h hr"
    if (m > 0) parts += "$m min"
    if (sec > 0) parts += "$sec sec"
    if (rest > 0) parts += "$rest ms"
    return parts.joinToString(" ")
}
