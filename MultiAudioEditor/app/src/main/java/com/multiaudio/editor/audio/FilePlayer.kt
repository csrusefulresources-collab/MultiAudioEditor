package com.multiaudio.editor.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One audio the small player can play. */
class PlayItem(val name: String, val uri: Uri, val size: Long)

/**
 * Small player for the dialogs of the converter and the merger (a list of audios with Previous / Play-Pause / Next).
 * Only one is open at a time; it plays the audio at once and goes on with the next audio of the list.
 */
object FilePlayer {
    var items by mutableStateOf<List<PlayItem>>(emptyList()); private set
    var index by mutableIntStateOf(0); private set
    var playing by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set

    private var mp: MediaPlayer? = null
    private var appCtx: Context? = null
    private var ready = false
    private var gen = 0

    val current: PlayItem? get() = items.getOrNull(index)
    val multiple: Boolean get() = items.size > 1

    fun open(ctx: Context, list: List<PlayItem>, start: Int = 0, autoPlay: Boolean = true) {
        appCtx = ctx.applicationContext
        release()
        items = list
        index = start.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        error = null
        if (autoPlay) startCurrent()
    }

    private fun release() {
        gen++
        val p = mp
        mp = null
        ready = false
        if (p != null) {
            try { p.setOnCompletionListener(null); p.setOnPreparedListener(null); p.setOnErrorListener(null) } catch (_: Exception) {}
            try { p.stop() } catch (_: Exception) {}
            try { p.release() } catch (_: Exception) {}
        }
        playing = false
    }

    private fun startCurrent() {
        release()
        error = null
        val ctx = appCtx ?: return
        val item = current ?: return
        val myGen = gen
        try {
            val p = MediaPlayer()
            mp = p
            p.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            p.setDataSource(ctx, item.uri)
            p.setOnPreparedListener {
                if (myGen != gen) return@setOnPreparedListener
                ready = true
                try { it.start(); playing = true } catch (_: Exception) { playing = false }
            }
            p.setOnCompletionListener {
                if (myGen != gen) return@setOnCompletionListener
                if (index < items.size - 1) {
                    index += 1
                    startCurrent()
                } else {
                    playing = false
                }
            }
            p.setOnErrorListener { _, _, _ ->
                if (myGen == gen) {
                    error = "This audio could not be played."
                    playing = false
                }
                true
            }
            p.prepareAsync()
        } catch (t: Throwable) {
            error = "This audio could not be played."
            release()
        }
    }

    fun toggle() {
        val p = mp
        if (p == null || !ready) {
            // finished (or not started): play the current audio again from the start
            startCurrent()
            return
        }
        try {
            if (p.isPlaying) { p.pause(); playing = false }
            else {
                if (p.currentPosition >= p.duration - 50) p.seekTo(0)
                p.start(); playing = true
            }
        } catch (_: Exception) {
            startCurrent()
        }
    }

    fun next() { if (index < items.size - 1) { index += 1; startCurrent() } }
    fun previous() { if (index > 0) { index -= 1; startCurrent() } }

    /** Address of a chosen / converted audio for the player. */
    fun uriOf(path: String, uri: String?): Uri = if (uri != null) Uri.parse(uri) else Uri.fromFile(java.io.File(path))

    /** The current audio was deleted: it leaves the list. True when audios are left. */
    fun removeCurrent(): Boolean {
        val list = items.toMutableList()
        if (index !in list.indices) return list.isNotEmpty()
        release()
        list.removeAt(index)
        items = list
        if (list.isEmpty()) { index = 0; return false }
        index = index.coerceAtMost(list.size - 1)
        return true
    }

    fun close() {
        release()
        items = emptyList()
        index = 0
        error = null
    }
}
