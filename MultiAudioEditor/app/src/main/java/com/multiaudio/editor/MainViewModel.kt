package com.multiaudio.editor

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.multiaudio.editor.audio.AudioDecoder
import com.multiaudio.editor.audio.MixParams
import com.multiaudio.editor.audio.Mixer
import com.multiaudio.editor.audio.PcmAudio
import com.multiaudio.editor.audio.PcmPlayer
import com.multiaudio.editor.audio.WavWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

class MainViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        const val MAX_AUDIOS = 4
        const val SKIP_MS = 10_000L
        const val MIX_NONE = -1L
        const val MIX_CLIPBOARD = -2L
        const val VOL_MIN = -40
        const val VOL_MAX = 100
        private const val PREFS = "multi_audio_prefs"
        private const val KEY_MODE = "selection_mode"
    }

    private class EditResult(
        val pcm: PcmAudio,
        val startMs: Long,
        val endMs: Long,
        val clip: PcmAudio? = null
    )

    private class MixJob(
        val a: AudioItem,
        val music: PcmAudio,
        val s: Long,
        val e: Long,
        val params: MixParams
    )

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val player = PcmPlayer()
    private val previewPlayer = PcmPlayer()
    private var nextId = 1L

    var audios by mutableStateOf<List<AudioItem>>(emptyList())
        private set
    var selectedIndex by mutableStateOf<Int?>(null)
        private set
    var selectionMode by mutableStateOf(
        runCatching { SelectionMode.valueOf(prefs.getString(KEY_MODE, null) ?: "") }
            .getOrDefault(SelectionMode.MARKER)
    )
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var isBusy by mutableStateOf(false)
        private set
    var busyText by mutableStateOf("")
        private set
    var clipboard by mutableStateOf<PcmAudio?>(null)
        private set
    var positionMs by mutableStateOf(0L)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var importProgress by mutableStateOf(-1f)
        private set
    var importLabel by mutableStateOf("")
        private set

    // Effects
    var pendingEffect by mutableStateOf<PendingEffect?>(null)
        private set
    var isPreviewPlaying by mutableStateOf(false)
        private set

    // Mix
    var mixSourceId by mutableStateOf(MIX_NONE)
        private set
    var mixMusicStartMs by mutableStateOf(0L)
        private set
    var mixApplyAll by mutableStateOf(false)
        private set
    var mixMusicVol by mutableStateOf(0)
        private set
    var mixAudioVol by mutableStateOf(0)
        private set
    var mixLoop by mutableStateOf(false)
        private set
    var musicPositionMs by mutableStateOf(0L)
        private set
    var isMusicPlaying by mutableStateOf(false)
        private set

    val selectedAudio: AudioItem?
        get() = audios.getOrNull(selectedIndex ?: -1)

    val importing: Boolean get() = importProgress >= 0f
    val hasEdits: Boolean get() = audios.any { it.edited }

    fun clearMessage() { message = null }
    fun showMessage(text: String) { message = text }

    // ---------------- Home: settings / import / select ----------------

    fun updateSelectionMode(mode: SelectionMode) {
        selectionMode = mode
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    fun canImportMore(): Boolean = audios.size < MAX_AUDIOS

    fun selectAudio(index: Int) {
        stopAllPlayback()
        selectedIndex = index
        positionMs = 0L
        pendingEffect = null
    }

    fun importAudios(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (isBusy) { message = "Thora intezar karein..."; return }
        val free = MAX_AUDIOS - audios.size
        if (free <= 0) {
            message = "Maximum $MAX_AUDIOS audios import ho sakti hain."
            return
        }
        val fresh = uris.distinct().filter { u -> audios.none { it.uri == u } }
        if (fresh.isEmpty()) {
            message = "Yeh audio pehle se import ho chuki hai."
            return
        }
        val toAdd = fresh.take(free)
        val skipped = fresh.size - toAdd.size

        isBusy = true
        busyText = "Audio import ho rahi hai..."
        importProgress = 0f
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val added = mutableListOf<AudioItem>()
            val failed = mutableListOf<String>()
            for ((i, u) in toAdd.withIndex()) {
                val name = withContext(Dispatchers.IO) { AudioUtils.queryName(ctx, u) }
                importLabel = "(${i + 1}/${toAdd.size}) $name"
                importProgress = i.toFloat() / toAdd.size
                try {
                    val pcm = withContext(Dispatchers.IO) {
                        AudioDecoder.decode(ctx, u) { p -> importProgress = (i + p) / toAdd.size }
                    }
                    added += AudioItem(nextId++, u, name, pcm, 0L, pcm.durationMs)
                } catch (t: Throwable) {
                    failed += name
                }
            }
            importProgress = -1f
            audios = audios + added
            val parts = mutableListOf<String>()
            if (skipped > 0) parts += "Limit $MAX_AUDIOS hai, $skipped audio(s) import nahi hui."
            if (failed.isNotEmpty()) parts += "Decode nahi ho saki: ${failed.joinToString()}"
            message = if (parts.isEmpty()) null else parts.joinToString("\n")
            isBusy = false
        }
    }

    // ---------------- Main playback ----------------

    fun togglePlay() {
        val a = selectedAudio ?: return
        if (isPlaying) {
            positionMs = min(player.stop(), a.durationMs)
            isPlaying = false
            return
        }
        var from = positionMs
        if (from >= a.durationMs - 50) from = 0L
        positionMs = from
        startPlay(a, from)
    }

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

    /** Stops main playback AND any preview. Position is kept (Play 3 continues from here). */
    fun stopAllPlayback() {
        stopPlayback()
        stopPreview()
    }

    fun seekTo(ms: Long) {
        val a = selectedAudio ?: return
        positionMs = ms.coerceIn(0L, a.durationMs)
        if (isPlaying) startPlay(a, positionMs)
    }

    fun rewind() = seekTo(positionMs - SKIP_MS)
    fun fastForward() = seekTo(positionMs + SKIP_MS)

    private fun movePlayhead(ms: Long) {
        stopAllPlayback()
        positionMs = ms
    }

    // Home buttons ------------------------------------------------

    /** Play 1: whole audio, start to end. */
    fun play1() {
        val a = selectedAudio ?: run { message = "Pehle list se audio select karein."; return }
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

    /** Play 3: continue from where the selection ended / where playback stopped, to the end. */
    fun play3() {
        val a = selectedAudio ?: run { message = "Pehle list se audio select karein."; return }
        stopAllPlayback()
        val from = if (positionMs > 0L) positionMs else a.endMs
        if (from >= a.durationMs - 50) {
            message = "Audio pehle hi akhir tak pahunch chuki hai. Play 1 ya Play 2 istemaal karein."
            return
        }
        positionMs = from
        startPlay(a, from)
    }

    override fun onCleared() {
        player.stop()
        previewPlayer.stop()
    }

    // ---------------- Preview player (effects / music / mix) ----------------

    private fun playPreview(
        pcm: PcmAudio,
        from: Long,
        music: Boolean,
        onPos: (Long) -> Unit = {},
        onDone: () -> Unit = {}
    ) {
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
        return p
    }

    // ---------------- Markers ----------------

    private fun updateSelected(transform: (AudioItem) -> AudioItem) {
        val i = selectedIndex ?: return
        audios = audios.toMutableList().also { it[i] = transform(it[i]) }
    }

    fun setStartMarker(ms: Long, movePlayhead: Boolean = false) {
        val a = selectedAudio ?: return
        val v = ms.coerceIn(0L, a.durationMs)
        updateSelected { it.copy(startMs = v, endMs = max(it.endMs, v)) }
        if (movePlayhead) movePlayhead(v)
    }

    fun setEndMarker(ms: Long, movePlayhead: Boolean = false) {
        val a = selectedAudio ?: return
        val v = ms.coerceIn(0L, a.durationMs)
        updateSelected { it.copy(endMs = v, startMs = min(it.startMs, v)) }
        if (movePlayhead) movePlayhead(v)
    }

    fun setStartFromPlayhead() = setStartMarker(positionMs)
    fun setEndFromPlayhead() = setEndMarker(positionMs)

    /** Returns true if it can keep going (limit not reached) - used by the repeat button. */
    fun nudgeStart(delta: Long): Boolean {
        val a = selectedAudio ?: return false
        val target = a.startMs + delta
        val v = target.coerceIn(0L, a.endMs)
        if (v != a.startMs) {
            updateSelected { it.copy(startMs = v) }
            movePlayhead(v)
        }
        return v == target
    }

    fun nudgeEnd(delta: Long): Boolean {
        val a = selectedAudio ?: return false
        val target = a.endMs + delta
        val v = target.coerceIn(a.startMs, a.durationMs)
        if (v != a.endMs) {
            updateSelected { it.copy(endMs = v) }
            movePlayhead(v)
        }
        return v == target
    }

    fun moveStartToBeginning() = setStartMarker(0L, true)
    fun moveFinishToEnd() {
        val a = selectedAudio ?: return
        setEndMarker(a.durationMs, true)
    }

    // ---------------- Edit operations ----------------

    private fun requireSelection(needRange: Boolean = true): AudioItem? {
        val a = selectedAudio
        if (a == null) { message = "Pehle list se audio select karein."; return null }
        if (needRange && a.endMs <= a.startMs) {
            message = "Pehle Selection mein Start aur End marker set karein."
            return null
        }
        return a
    }

    private fun runEdit(okMessage: String, needRange: Boolean = true, work: (AudioItem) -> EditResult) {
        if (isBusy) return
        val a = requireSelection(needRange) ?: return
        stopAllPlayback()
        isBusy = true
        busyText = "Processing..."
        viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.Default) { work(a) }
                val idx = audios.indexOfFirst { it.id == a.id }
                if (idx >= 0) {
                    audios = audios.toMutableList().also {
                        it[idx] = it[idx].copy(
                            pcm = res.pcm, startMs = res.startMs, endMs = res.endMs, edited = true
                        )
                    }
                }
                if (res.clip != null) clipboard = res.clip
                positionMs = min(res.startMs, res.pcm.durationMs)
                message = okMessage
            } catch (t: Throwable) {
                message = if (t is IllegalStateException) t.message
                else "Edit fail ho gaya: ${t.message ?: t.javaClass.simpleName}"
            }
            isBusy = false
        }
    }

    fun trim() = runEdit("Trim ho gaya.") { a ->
        val p = a.pcm.slice(a.startMs, a.endMs)
        if (p.frames == 0) throw IllegalStateException("Selection bohat chhoti hai.")
        EditResult(p, 0L, p.durationMs)
    }

    fun deleteSelection() = runEdit("Selected hissa delete ho gaya.") { a ->
        val p = a.pcm.delete(a.startMs, a.endMs)
        if (p.frames == 0) throw IllegalStateException("Poora audio delete nahi kiya ja sakta.")
        EditResult(p, 0L, p.durationMs)
    }

    fun copySelection() {
        val a = requireSelection() ?: return
        val clip = a.pcm.slice(a.startMs, a.endMs)
        clipboard = clip
        message = "Copy ho gaya (${formatDuration(clip.durationMs)})."
    }

    fun cutSelection() = runEdit("Cut ho gaya.") { a ->
        val clip = a.pcm.slice(a.startMs, a.endMs)
        val p = a.pcm.delete(a.startMs, a.endMs)
        if (p.frames == 0) throw IllegalStateException("Poora audio cut nahi kiya ja sakta.")
        EditResult(p, 0L, p.durationMs, clip)
    }

    fun paste() {
        val clip = clipboard
        if (clip == null) { message = "Clipboard khali hai. Pehle Copy ya Cut karein."; return }
        runEdit("Paste ho gaya.", needRange = false) { a ->
            val c = clip.convertTo(a.pcm.sampleRate, a.pcm.channels)
            val p = a.pcm.insert(c, a.startMs)
            EditResult(p, a.startMs, min(p.durationMs, a.startMs + c.durationMs))
        }
    }

    // ---------------- Effects (Echo / Reverb): preview + apply ----------------

    fun selectEffect(e: PendingEffect?) {
        pendingEffect = e
    }

    /** Plays ONLY the selected part with the effect on it. */
    fun previewEffect() {
        if (isBusy) return
        if (isPreviewPlaying) { stopPreview(); return }
        val eff = pendingEffect ?: run { message = "Pehle koi Echo ya Reverb chunein."; return }
        val a = requireSelection() ?: return
        stopAllPlayback()
        isBusy = true
        busyText = "Preview ban raha hai..."
        viewModelScope.launch {
            try {
                val pcm = withContext(Dispatchers.Default) {
                    eff.transform(a.pcm.slice(a.startMs, a.endMs).toStereo())
                }
                playPreview(pcm, 0L, false)
            } catch (t: Throwable) {
                message = "Preview fail: ${t.message ?: t.javaClass.simpleName}"
            }
            isBusy = false
        }
    }

    /** Applies the effect ONLY to the selected part. The rest of the audio is untouched. */
    fun applyPendingEffect() {
        val eff = pendingEffect ?: run { message = "Pehle koi Echo ya Reverb chunein."; return }
        requireSelection() ?: return
        pendingEffect = null
        runEdit("${eff.name} lag gaya (sirf selected hissa par, Stereo mode).") { a ->
            val base = a.pcm.toStereo()
            val p = base.applyRegion(a.startMs, a.endMs, eff.transform)
            EditResult(p, a.startMs, min(a.endMs, p.durationMs))
        }
    }

    // ---------------- Mix ----------------

    fun mixSourceOptions(): List<Pair<Long, String>> {
        val sel = selectedAudio?.id
        val list = audios.filter { it.id != sel }.map { it.id to it.name }.toMutableList()
        if (clipboard != null) list += (MIX_CLIPBOARD to "Copied audio (clipboard)")
        return list
    }

    fun mixMusicAudio(): PcmAudio? = when (mixSourceId) {
        MIX_NONE -> null
        MIX_CLIPBOARD -> clipboard
        else -> audios.firstOrNull { it.id == mixSourceId }?.pcm
    }

    fun openMix(): Boolean {
        if (selectedAudio == null) { message = "Pehle list se audio select karein."; return false }
        val options = mixSourceOptions()
        if (options.isEmpty()) {
            message = "Mix ke liye pehle music wali doosri audio import karein, ya kisi audio ko Copy karein."
            return false
        }
        stopAllPlayback()
        mixSourceId = options.first().first
        mixMusicStartMs = 0L
        musicPositionMs = 0L
        mixAudioVol = 0
        mixMusicVol = 0
        mixLoop = false
        mixApplyAll = false
        return true
    }

    fun setMixSource(id: Long) {
        stopPreview()
        mixSourceId = id
        mixMusicStartMs = 0L
        musicPositionMs = 0L
    }

    fun updateMixApplyAll(v: Boolean) { mixApplyAll = v }
    fun updateMixLoop(v: Boolean) { mixLoop = v }
    fun setMusicVol(v: Int) { mixMusicVol = v.coerceIn(VOL_MIN, VOL_MAX) }
    fun setAudioVol(v: Int) { mixAudioVol = v.coerceIn(VOL_MIN, VOL_MAX) }

    // music preview + start point
    fun toggleMusicPreview() {
        val m = mixMusicAudio() ?: run { message = "Pehle music chunein."; return }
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

    fun musicRewind() = seekMusic(musicPositionMs - SKIP_MS)
    fun musicForward() = seekMusic(musicPositionMs + SKIP_MS)

    fun setMusicStart(ms: Long, movePlayhead: Boolean = false) {
        val m = mixMusicAudio() ?: return
        val v = ms.coerceIn(0L, m.durationMs)
        mixMusicStartMs = v
        if (movePlayhead) {
            stopPreview()
            musicPositionMs = v
        }
    }

    fun setMusicStartFromPlayhead() = setMusicStart(musicPositionMs)

    private fun gain(percent: Int) = 1f + percent / 100f

    private fun prepareMix(): MixJob? {
        val a = selectedAudio
        if (a == null) { message = "Pehle list se audio select karein."; return null }
        val music = mixMusicAudio()
        if (music == null) { message = "Pehle music wali audio chunein."; return null }
        val s = if (mixApplyAll) 0L else a.startMs
        val e = if (mixApplyAll) a.durationMs else a.endMs
        if (e <= s) { message = "Pehle selection set karein, ya All on karein."; return null }
        val p = MixParams(mixMusicStartMs, mixLoop, gain(mixMusicVol), gain(mixAudioVol))
        return MixJob(a, music, s, e, p)
    }

    /** Plays the mixed result of the chosen part only. */
    fun previewMix() {
        if (isBusy) return
        if (isPreviewPlaying && !isMusicPlaying) { stopPreview(); return }
        val j = prepareMix() ?: return
        stopAllPlayback()
        isBusy = true
        busyText = "Mix preview ban raha hai..."
        viewModelScope.launch {
            try {
                val pcm = withContext(Dispatchers.Default) {
                    val ch = max(j.a.pcm.channels, j.music.channels)
                    val base = j.a.pcm.convertTo(j.a.pcm.sampleRate, ch)
                    Mixer.process(base.slice(j.s, j.e), j.music, j.params)
                }
                playPreview(pcm, 0L, false)
            } catch (t: Throwable) {
                message = "Preview fail: ${t.message ?: t.javaClass.simpleName}"
            }
            isBusy = false
        }
    }

    /** Mixes the music into the chosen part only; the rest of the audio stays normal. */
    fun applyMix() {
        if (isBusy) return
        val j = prepareMix() ?: return
        runEdit("Music mix ho gaya (sirf chuny gaye hisse par).", needRange = false) { a ->
            val ch = max(a.pcm.channels, j.music.channels)
            val base = a.pcm.convertTo(a.pcm.sampleRate, ch)
            val p = base.applyRegion(j.s, j.e) { Mixer.process(it, j.music, j.params) }
            EditResult(p, j.s, min(j.e, p.durationMs))
        }
    }

    // ---------------- Save ----------------

    fun confirmSelection() {
        stopAllPlayback()
        message = "Selection save ho gayi."
    }

    fun canSave(): Boolean {
        if (isBusy) { message = "Editing abhi jari hai, thora intezar karein."; return false }
        val a = selectedAudio
        if (a == null) { message = "Pehle list se audio select karein."; return false }
        if (!a.edited) { message = "Is audio par abhi editing mukammal nahi hui."; return false }
        return true
    }

    fun suggestedSaveName(): String {
        val n = selectedAudio?.name ?: "audio"
        return n.substringBeforeLast('.', n) + "_edited.wav"
    }

    /** Saves the WHOLE audio (not only the selected part). */
    fun saveWav(uri: Uri) {
        val a = selectedAudio ?: return
        if (isBusy) return
        stopAllPlayback()
        isBusy = true
        busyText = "Save ho raha hai..."
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            message = try {
                withContext(Dispatchers.IO) { WavWriter.write(ctx, uri, a.pcm) }
                audios = audios.map { if (it.id == a.id && it.pcm === a.pcm) it.copy(edited = false) else it }
                "Poori audio save ho gayi (WAV)."
            } catch (t: Throwable) {
                "Save fail: ${t.message ?: t.javaClass.simpleName}"
            }
            isBusy = false
        }
    }
}
