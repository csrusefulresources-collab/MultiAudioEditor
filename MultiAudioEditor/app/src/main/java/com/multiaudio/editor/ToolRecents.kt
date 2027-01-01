package com.multiaudio.editor

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Recent files of the Converter and of the Merger. Only the audios that were chosen (imported) in that tool or
 * that the tool produced are listed there, so the two lists never mix with each other or with the main Recent Files.
 * They follow the same history settings (Remember history on/off, days) and are cleared by Clear All of the main
 * Recent Files too.
 */
object ToolRecents {
    const val CONVERT = "convert"
    const val MERGE = "merge"
    private const val MAX = 150

    class Rec(val kind: String, val name: String, val uri: String, val size: Long, val time: Long)

    private val main = Handler(Looper.getMainLooper())
    private var prefs: SharedPreferences? = null
    private val lock = Any()

    var convert by mutableStateOf<List<Rec>>(emptyList()); private set
    var merge by mutableStateOf<List<Rec>>(emptyList()); private set

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences(MainViewModel.PREFS, Context.MODE_PRIVATE)
        prefs = p
        convert = load(CONVERT)
        merge = load(MERGE)
    }

    private fun key(tool: String) = "tool_recent_$tool"

    private fun load(tool: String): List<Rec> {
        val p = prefs ?: return emptyList()
        return try {
            val a = JSONArray(p.getString(key(tool), "[]") ?: "[]")
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Rec(o.optString("kind"), o.optString("name"), o.optString("uri"), o.optLong("size"), o.optLong("time"))
            }
        } catch (_: Throwable) { emptyList() }
    }

    private fun save(tool: String, list: List<Rec>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("kind", it.kind).put("name", it.name).put("uri", it.uri).put("size", it.size).put("time", it.time))
        }
        prefs?.edit()?.putString(key(tool), a.toString())?.apply()
    }

    private fun current(tool: String) = if (tool == MERGE) merge else convert
    private fun publish(tool: String, list: List<Rec>) {
        main.post { if (tool == MERGE) merge = list else convert = list }
        synchronized(lock) { save(tool, list) }
        // keep the in-memory copy up to date for quick successive adds from background threads
        if (tool == MERGE) mergeCache = list else convertCache = list
    }
    @Volatile private var convertCache: List<Rec>? = null
    @Volatile private var mergeCache: List<Rec>? = null
    private fun base(tool: String): List<Rec> =
        (if (tool == MERGE) mergeCache else convertCache) ?: current(tool)

    /** Remember history (Settings) is off: nothing is recorded */
    private fun historyOn(): Boolean = prefs?.getBoolean("history_on", true) ?: true

    fun add(tool: String, kind: String, name: String, uri: String, size: Long) {
        if (prefs == null || !historyOn()) return
        synchronized(lock) {
            val cur = base(tool)
            // the same file in the same role is listed once (its first time stays)
            if (cur.any { it.kind == kind && it.uri == uri }) return
            val list = (listOf(Rec(kind, name, uri, size, System.currentTimeMillis())) + cur).take(MAX)
            publish(tool, list)
        }
    }

    /** The records that are still inside the history period of Settings, newest first. */
    fun list(tool: String): List<Rec> {
        val days = prefs?.getInt("history_days", 7) ?: 7
        val min = System.currentTimeMillis() - days * 86_400_000L
        return current(tool).filter { it.time >= min }
    }

    fun remove(tool: String, r: Rec) {
        synchronized(lock) { publish(tool, base(tool).filter { it !== r && !(it.kind == r.kind && it.uri == r.uri) }) }
    }

    fun clear(tool: String) { synchronized(lock) { publish(tool, emptyList()) } }
    fun clearAll() { clear(CONVERT); clear(MERGE) }
}
