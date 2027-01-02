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

    data class Entry(
        val id: Long, val name: String, val uri: String, val rate: Int, val channels: Int, val file: String,
        val startMs: Long, val endMs: Long, val edited: Boolean, val selTouched: Boolean, val closed: Boolean,
        val savedAt: Long, val actions: List<String>, val discarded: Boolean = false,
        /** Undo / Redo steps of this audio (kept so they are back after a recovery) */
        val snaps: List<SnapRef> = emptyList()
    )

    /** One Undo (redo = false) or Redo (redo = true) step on disk. */
    class SnapRef(
        val file: String, val rate: Int, val channels: Int, val startMs: Long, val endMs: Long,
        val edited: Boolean, val redo: Boolean
    )

    /** One Undo / Redo step in memory, handed over for saving. */
    class SnapData(val pcm: PcmAudio, val startMs: Long, val endMs: Long, val edited: Boolean, val redo: Boolean)

    private fun refs(e: Entry): List<String> = listOf(e.file) + e.snaps.map { it.file }

    class Session(val entries: List<Entry>, val selectedId: Long, val positionMs: Long)

    private val lock = Any()
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "LibraryStore").also { it.priority = Thread.MIN_PRIORITY } }
    /** the file every PcmAudio was written to (edits always create a new PcmAudio, so one file = one state) */
    private val names = java.util.WeakHashMap<PcmAudio, String>()
    private var counter = System.currentTimeMillis()

    private fun fileFor(d: File, pcm: PcmAudio): String {
        synchronized(names) {
            val known = names[pcm]
            if (known != null && File(d, known).exists()) return known
            val f = "p${counter++}.pcm"
            writePcm(File(d, f), pcm)
            names[pcm] = f
            return f
        }
    }

    /** Video Mode keeps its own library (Recent / Recovered), separate from the audio one. */
    @Volatile var video = false
    /** the mode a background save was started in (the mode can change while it waits in the queue) */
    private val modeOfTask = ThreadLocal<Boolean>()

    fun dirFor(ctx: Context): File = dir(ctx)
    private fun dir(ctx: Context): File =
        File(ctx.filesDir, if (modeOfTask.get() ?: video) "library_video" else "library").also { it.mkdirs() }
    private fun metaFile(ctx: Context) = File(dir(ctx), "session.json")

    // ------------------------------------------------------------------ saving

    /** Saves the current state in the background. [audios] is a snapshot (the PCM arrays are never modified). */
    fun saveAsync(
        ctx: Context, audios: List<AudioItem>, selectedId: Long, positionMs: Long, actions: Map<Long, List<String>>,
        snaps: Map<Long, List<SnapData>> = emptyMap()
    ) {
        val app = ctx.applicationContext
        val inVideo = video
        exec.execute {
            modeOfTask.set(inVideo)
            try { save(app, audios, selectedId, positionMs, actions, snaps) } catch (t: Throwable) { ErrorLog.log("Library save", t) }
            finally { modeOfTask.remove() }
        }
    }

    private fun save(
        ctx: Context, audios: List<AudioItem>, selectedId: Long, positionMs: Long, actions: Map<Long, List<String>>,
        snaps: Map<Long, List<SnapData>>
    ) {
        synchronized(lock) { saveLocked(ctx, audios, selectedId, positionMs, actions, snaps) }
    }

    private fun saveLocked(
        ctx: Context, audios: List<AudioItem>, selectedId: Long, positionMs: Long, actions: Map<Long, List<String>>,
        snaps: Map<Long, List<SnapData>>
    ) {
        val d = dir(ctx)
        val old = readEntries(ctx)
        val now = System.currentTimeMillis()
        val arr = JSONArray()
        val keep = HashSet<String>()
        val openIds = audios.map { it.id }.toSet()
        val all = ArrayList<Entry>()
        for (a in audios) {
            val f = fileFor(d, a.pcm)
            val refsOfSnaps = (snaps[a.id] ?: emptyList()).map { sd ->
                SnapRef(fileFor(d, sd.pcm), sd.pcm.sampleRate, sd.pcm.channels, sd.startMs, sd.endMs, sd.edited, sd.redo)
            }
            all += Entry(a.id, a.name, a.uri.toString(), a.pcm.sampleRate, a.pcm.channels, f, a.startMs, a.endMs,
                a.edited, a.selTouched, false, now, actions[a.id] ?: emptyList(), false, refsOfSnaps)
        }
        // audios that were closed by the user stay recoverable
        for (o in old) {
            if (o.id in openIds) continue
            if (!File(d, o.file).exists()) continue
            all += o.copy(closed = true)
        }
        for (e in all) { keep += refs(e); arr.put(toJson(e)) }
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
        .put("snaps", JSONArray().also { arr ->
            e.snaps.forEach { r ->
                arr.put(JSONObject().put("file", r.file).put("rate", r.rate).put("ch", r.channels).put("s", r.startMs)
                    .put("e", r.endMs).put("edited", r.edited).put("redo", r.redo))
            }
        })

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
                val sn = ArrayList<SnapRef>()
                o.optJSONArray("snaps")?.let { a ->
                    for (k in 0 until a.length()) {
                        val x = a.getJSONObject(k)
                        sn += SnapRef(x.getString("file"), x.getInt("rate"), x.getInt("ch"), x.getLong("s"), x.getLong("e"),
                            x.optBoolean("edited"), x.optBoolean("redo"))
                    }
                }
                list += Entry(
                    o.getLong("id"), o.getString("name"), o.optString("uri"), o.getInt("rate"), o.getInt("channels"),
                    o.getString("file"), o.getLong("startMs"), o.getLong("endMs"), o.optBoolean("edited"),
                    o.optBoolean("selTouched"), o.optBoolean("closed"), o.optLong("savedAt"), acts, o.optBoolean("discarded"), sn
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

    fun readPcm(ctx: Context, e: Entry, onProgress: ((Float) -> Unit)? = null): PcmAudio =
        readFile(ctx, e.file, e.rate, e.channels, onProgress)

    fun readFile(ctx: Context, file: String, rate: Int, channels: Int, onProgress: ((Float) -> Unit)? = null): PcmAudio {
        val f = File(dir(ctx), file)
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
                onProgress?.invoke(if (n > 0) pos.toFloat() / n else 1f)
            }
        }
        return PcmAudio(rate, channels, out)
    }

    /** The recovered audio is already on disk in this state: no need to write it again. */
    fun markWritten(file: String, pcm: PcmAudio) { synchronized(names) { names[pcm] = file } }

    // ------------------------------------------------------------------ removing

    fun clearAll(ctx: Context) {
        val app = ctx.applicationContext
        val inVideo = video
        exec.execute {
            modeOfTask.set(inVideo)
            try {
                dir(app).listFiles()?.forEach { it.delete() }
                synchronized(names) { names.clear() }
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
        val used = keep.flatMap { refs(it) }.toSet()
        dir(ctx).listFiles()?.forEach { f -> if (f.name.endsWith(".pcm") && f.name !in used) f.delete() }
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
    fun recent(ctx: Context, days: Int): List<Entry> = synchronized(lock) {
        purge(ctx, days)
        val s = readSession(ctx) ?: return@synchronized emptyList()
        s.entries.filter { File(dir(ctx), it.file).exists() }.sortedByDescending { it.savedAt }
    }

    /** The audios of the recovery dialog were discarded: they leave the recovery prompt but stay in Recent Files. */
    fun markDiscarded(ctx: Context, ids: Set<Long>) = synchronized(lock) {
        val s = readSession(ctx) ?: return@synchronized
        rewrite(ctx, s, s.entries.map { if (it.id in ids) it.copy(closed = true, discarded = true) else it })
    }

    fun markDiscardedAsync(ctx: Context, ids: Set<Long>) {
        val app = ctx.applicationContext
        val inVideo = video
        exec.execute {
            modeOfTask.set(inVideo)
            try { markDiscarded(app, ids) } catch (t: Throwable) { ErrorLog.log("Library discard", t) } finally { modeOfTask.remove() }
        }
    }

    /** Removes the audio from the history and deletes its file from the private folder. */
    fun delete(ctx: Context, id: Long) = synchronized(lock) {
        val s = readSession(ctx) ?: return@synchronized
        val gone = s.entries.firstOrNull { it.id == id } ?: return@synchronized
        val rest = s.entries.filter { it.id != id }
        rewrite(ctx, s, rest)
        val used = rest.flatMap { refs(it) }.toSet()
        refs(gone).filter { it !in used }.forEach { File(dir(ctx), it).delete() }
    }

    /** Clear All (Recent Files): every record except the audios in [keep] (open in the editor) and its files are deleted. */
    fun clearAll(ctx: Context, keep: Set<Long>): Int = synchronized(lock) {
        val s = readSession(ctx) ?: return@synchronized 0
        val gone = s.entries.filter { it.id !in keep }
        val rest = s.entries.filter { it.id in keep }
        rewrite(ctx, s, rest)
        val used = rest.flatMap { refs(it) }.toSet()
        gone.flatMap { refs(it) }.filter { it !in used }.toSet().forEach { File(dir(ctx), it).delete() }
        gone.size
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
