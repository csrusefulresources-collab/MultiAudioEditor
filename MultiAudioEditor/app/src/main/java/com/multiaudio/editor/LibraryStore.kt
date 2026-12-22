package com.multiaudio.editor

import android.content.Context
import com.multiaudio.editor.audio.PcmAudio
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * The private library of the editor: the imported audios (in their current, edited state), the selected part,
 * the playing position and the list of actions are kept in the app's private folder, so they can be recovered
 * after the app was closed. Nothing is written to a public folder.
 */
object LibraryStore {

    class Entry(
        val id: Long, val name: String, val uri: String, val rate: Int, val channels: Int, val file: String,
        val startMs: Long, val endMs: Long, val edited: Boolean, val selTouched: Boolean, val closed: Boolean,
        val savedAt: Long, val actions: List<String>, val discarded: Boolean = false
    )

    class Session(val entries: List<Entry>, val selectedId: Long, val positionMs: Long)

    private val lock = Any()
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "LibraryStore").also { it.priority = Thread.MIN_PRIORITY } }
    /** what was written last for every audio (compared by identity: edits always create a new PcmAudio) */
    private val written = HashMap<Long, PcmAudio>()

    private fun dir(ctx: Context): File = File(ctx.filesDir, "library").also { it.mkdirs() }
    private fun metaFile(ctx: Context) = File(dir(ctx), "session.json")

    // ------------------------------------------------------------------ saving

    /** Saves the current state in the background. [audios] is a snapshot (the PCM arrays are never modified). */
    fun saveAsync(
        ctx: Context, audios: List<AudioItem>, selectedId: Long, positionMs: Long, actions: Map<Long, List<String>>
    ) {
        val app = ctx.applicationContext
        exec.execute {
            try { save(app, audios, selectedId, positionMs, actions) } catch (t: Throwable) { ErrorLog.log("Library save", t) }
        }
    }

    private fun save(ctx: Context, audios: List<AudioItem>, selectedId: Long, positionMs: Long, actions: Map<Long, List<String>>) {
        synchronized(lock) { saveLocked(ctx, audios, selectedId, positionMs, actions) }
    }

    private fun saveLocked(ctx: Context, audios: List<AudioItem>, selectedId: Long, positionMs: Long, actions: Map<Long, List<String>>) {
        val d = dir(ctx)
        val old = readEntries(ctx)
        val now = System.currentTimeMillis()
        val arr = JSONArray()
        val keep = HashSet<String>()
        val openIds = audios.map { it.id }.toSet()
        for (a in audios) {
            val f = "a${a.id}.pcm"
            if (written[a.id] !== a.pcm || !File(d, f).exists()) {
                writePcm(File(d, f), a.pcm)
                written[a.id] = a.pcm
            }
            keep += f
            arr.put(toJson(Entry(a.id, a.name, a.uri.toString(), a.pcm.sampleRate, a.pcm.channels, f, a.startMs, a.endMs,
                a.edited, a.selTouched, false, now, actions[a.id] ?: emptyList())))
        }
        // audios that were closed by the user stay recoverable
        for (o in old) {
            if (o.id in openIds) continue
            if (!File(d, o.file).exists()) continue
            keep += o.file
            arr.put(toJson(Entry(o.id, o.name, o.uri, o.rate, o.channels, o.file, o.startMs, o.endMs, o.edited, o.selTouched,
                true, o.savedAt, o.actions, o.discarded)))
        }
        val root = JSONObject().put("entries", arr).put("selectedId", selectedId).put("positionMs", positionMs)
        val tmp = File(d, "session.json.tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(metaFile(ctx))) { metaFile(ctx).writeText(root.toString()); tmp.delete() }
        d.listFiles()?.forEach { f -> if (f.name.endsWith(".pcm") && f.name !in keep) f.delete() }
    }

    private fun toJson(e: Entry) = JSONObject()
        .put("id", e.id).put("name", e.name).put("uri", e.uri).put("rate", e.rate).put("channels", e.channels)
        .put("file", e.file).put("startMs", e.startMs).put("endMs", e.endMs).put("edited", e.edited)
        .put("selTouched", e.selTouched).put("closed", e.closed).put("savedAt", e.savedAt)
        .put("actions", JSONArray(e.actions)).put("discarded", e.discarded)

    private fun writePcm(f: File, pcm: PcmAudio) {
        FileOutputStream(f).use { os ->
            val s = pcm.samples
            val buf = ByteArray(1 shl 16)
            var i = 0
            while (i < s.size) {
                val n = minOf(buf.size / 2, s.size - i)
                for (k in 0 until n) {
                    val v = s[i + k].toInt()
                    buf[k * 2] = (v and 0xFF).toByte()
                    buf[k * 2 + 1] = (v shr 8).toByte()
                }
                os.write(buf, 0, n * 2)
                i += n
            }
        }
    }

    // ------------------------------------------------------------------ loading

    private fun readEntries(ctx: Context): List<Entry> = readSession(ctx)?.entries ?: emptyList()

    fun readSession(ctx: Context): Session? {
        val f = metaFile(ctx)
        if (!f.exists()) return null
        return try {
            val root = JSONObject(f.readText())
            val arr = root.getJSONArray("entries")
            val list = ArrayList<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val acts = ArrayList<String>()
                o.optJSONArray("actions")?.let { a -> for (k in 0 until a.length()) acts += a.getString(k) }
                list += Entry(
                    o.getLong("id"), o.getString("name"), o.optString("uri"), o.getInt("rate"), o.getInt("channels"),
                    o.getString("file"), o.getLong("startMs"), o.getLong("endMs"), o.optBoolean("edited"),
                    o.optBoolean("selTouched"), o.optBoolean("closed"), o.optLong("savedAt"), acts, o.optBoolean("discarded")
                )
            }
            Session(list, root.optLong("selectedId", -1L), root.optLong("positionMs", 0L))
        } catch (t: Throwable) {
            null
        }
    }

    /** Entries that can be recovered (older ones than [days] days are deleted first). */
    fun recoverable(ctx: Context, days: Int): Session? {
        purge(ctx, days)
        val s = readSession(ctx) ?: return null
        val ok = s.entries.filter { !it.discarded && File(dir(ctx), it.file).exists() }
        return if (ok.isEmpty()) null else Session(ok, s.selectedId, s.positionMs)
    }

    fun readPcm(ctx: Context, e: Entry): PcmAudio {
        val f = File(dir(ctx), e.file)
        val n = (f.length() / 2).toInt()
        val out = ShortArray(n)
        FileInputStream(f).use { ins ->
            val buf = ByteArray(1 shl 16)
            var pos = 0
            while (pos < n) {
                val want = minOf(buf.size, (n - pos) * 2)
                var got = 0
                while (got < want) {
                    val k = ins.read(buf, got, want - got)
                    if (k < 0) break
                    got += k
                }
                if (got < 2) break
                for (k in 0 until got / 2) out[pos + k] = ((buf[k * 2].toInt() and 0xFF) or (buf[k * 2 + 1].toInt() shl 8)).toShort()
                pos += got / 2
            }
        }
        return PcmAudio(e.rate, e.channels, out)
    }

    /** The recovered audio is already on disk in this state: no need to write it again. */
    fun markWritten(id: Long, pcm: PcmAudio) { synchronized(written) { written[id] = pcm } }

    // ------------------------------------------------------------------ removing

    fun clearAll(ctx: Context) {
        val app = ctx.applicationContext
        exec.execute {
            try {
                dir(app).listFiles()?.forEach { it.delete() }
                synchronized(written) { written.clear() }
            } catch (_: Throwable) {
            }
        }
    }

    /** Deletes the entries that are older than [days] days. */
    fun purge(ctx: Context, days: Int) = synchronized(lock) {
        val s = readSession(ctx) ?: return@synchronized
        val limit = System.currentTimeMillis() - days.coerceAtLeast(1) * 86_400_000L
        val keep = s.entries.filter { it.savedAt >= limit }
        if (keep.size == s.entries.size) return@synchronized
        val arr = JSONArray()
        keep.forEach { arr.put(toJson(it)) }
        metaFile(ctx).writeText(JSONObject().put("entries", arr).put("selectedId", s.selectedId).put("positionMs", s.positionMs).toString())
        val names = keep.map { it.file }.toSet()
        dir(ctx).listFiles()?.forEach { f -> if (f.name.endsWith(".pcm") && f.name !in names) f.delete() }
    }

    // ------------------------------------------------------------------ Recent Files (View Recent Files)

    private fun rewrite(ctx: Context, s: Session, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(toJson(it)) }
        val tmp = File(dir(ctx), "session.json.tmp")
        val text = JSONObject().put("entries", arr).put("selectedId", s.selectedId).put("positionMs", s.positionMs).toString()
        tmp.writeText(text)
        if (!tmp.renameTo(metaFile(ctx))) { metaFile(ctx).writeText(text); tmp.delete() }
    }

    /** Audios kept in the private folder that are NOT open in the editor now (edited, imported only, or discarded). */
    fun recent(ctx: Context, days: Int, openIds: Set<Long>): List<Entry> = synchronized(lock) {
        purge(ctx, days)
        val s = readSession(ctx) ?: return@synchronized emptyList()
        s.entries.filter { it.id !in openIds && File(dir(ctx), it.file).exists() }.sortedByDescending { it.savedAt }
    }

    /** The audios of the recovery dialog were discarded: they leave the recovery prompt but stay in Recent Files. */
    fun markDiscarded(ctx: Context, ids: Set<Long>) = synchronized(lock) {
        val s = readSession(ctx) ?: return@synchronized
        rewrite(ctx, s, s.entries.map { if (it.id in ids) Entry(it.id, it.name, it.uri, it.rate, it.channels, it.file, it.startMs,
            it.endMs, it.edited, it.selTouched, true, it.savedAt, it.actions, true) else it })
    }

    fun markDiscardedAsync(ctx: Context, ids: Set<Long>) {
        val app = ctx.applicationContext
        exec.execute { try { markDiscarded(app, ids) } catch (t: Throwable) { ErrorLog.log("Library discard", t) } }
    }

    /** Removes the audio from the history and deletes its file from the private folder. */
    fun delete(ctx: Context, id: Long) = synchronized(lock) {
        val s = readSession(ctx) ?: return@synchronized
        val gone = s.entries.firstOrNull { it.id == id } ?: return@synchronized
        rewrite(ctx, s, s.entries.filter { it.id != id })
        File(dir(ctx), gone.file).delete()
        synchronized(written) { written.remove(id) }
    }

    /** Writes the audio as WAV into the cache (for Play and Share). The private copy stays untouched. */
    fun exportWav(ctx: Context, e: Entry): File {
        val d = File(ctx.cacheDir, "recent").also { it.mkdirs() }
        val base = e.name.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").ifBlank { "audio" }
        val f = File(d, "$base.wav")
        FileOutputStream(f).use { com.multiaudio.editor.audio.WavWriter.write(it, readPcm(ctx, e)) { } }
        return f
    }
}
