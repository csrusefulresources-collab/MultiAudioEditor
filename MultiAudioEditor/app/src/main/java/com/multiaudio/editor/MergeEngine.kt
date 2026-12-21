package com.multiaudio.editor

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.multiaudio.editor.audio.AudioDecoder
import com.multiaudio.editor.audio.AudioExporter
import com.multiaudio.editor.audio.ExportFormat
import com.multiaudio.editor.audio.ExportSettings
import com.multiaudio.editor.audio.FadeEffect
import com.multiaudio.editor.audio.FadePresets
import com.multiaudio.editor.audio.FilePlayer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlin.math.max
import kotlin.math.min

/**
 * Merge: joins the chosen audios, one after the other, into one audio.
 * Lives for the whole process like [ConvertEngine]; [ConvertService] keeps it running in the background.
 *  - the order of [items] is the order of the merged audio (long-press in the list: Move / Remove)
 *  - "Use Fade In / Fade Out": the end of every audio fades out and the start of the next one fades in
 *    (the presets work in the background, there are no sliders)
 *  - the result is saved in the Default Storage Location of Settings, in the export format of Settings
 */
object MergeEngine {

    private const val KEY_RATE = "merge_rate"
    private const val KEY_FADE = "merge_fade"
    private const val KEY_FADE_OUT = "merge_fade_out"
    private const val KEY_FADE_IN = "merge_fade_in"
    private const val KEY_ONLY = "merge_only"
    private const val KEY_DEFAULT_FOLDER = "default_folder"
    /** length of every fade at a joint (shortened for very short audios) */
    private const val FADE_MS = 2000L

    val RATES = listOf(8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000)

    private val main = Handler(Looper.getMainLooper())
    private var prefs: SharedPreferences? = null

    var sampleRate by mutableIntStateOf(44100); private set
    var useFade by mutableStateOf(false); private set
    /** "Use only for merging": no sample rate / fade options, the defaults are used */
    var mergeOnly by mutableStateOf(false); private set
    fun updateMergeOnly(v: Boolean) { mergeOnly = v; prefs?.edit()?.putBoolean(KEY_ONLY, v)?.apply() }
    var fadeOutPreset by mutableIntStateOf(2); private set
    var fadeInPreset by mutableIntStateOf(3); private set

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences(MainViewModel.PREFS, Context.MODE_PRIVATE)
        prefs = p
        sampleRate = p.getInt(KEY_RATE, 44100).let { if (it in RATES) it else 44100 }
        useFade = p.getBoolean(KEY_FADE, false)
        mergeOnly = p.getBoolean(KEY_ONLY, false)
        fadeOutPreset = p.getInt(KEY_FADE_OUT, 2).coerceIn(0, FadePresets.OUT.size - 1)
        fadeInPreset = p.getInt(KEY_FADE_IN, 3).coerceIn(0, FadePresets.IN.size - 1)
    }

    fun updateSampleRate(r: Int) { sampleRate = r; prefs?.edit()?.putInt(KEY_RATE, r)?.apply() }
    fun updateUseFade(v: Boolean) { useFade = v; prefs?.edit()?.putBoolean(KEY_FADE, v)?.apply() }
    fun updateFadeOut(i: Int) { fadeOutPreset = i; prefs?.edit()?.putInt(KEY_FADE_OUT, i)?.apply() }
    fun updateFadeIn(i: Int) { fadeInPreset = i; prefs?.edit()?.putInt(KEY_FADE_IN, i)?.apply() }

    // ------------------------------------------------------------------ the list

    var items by mutableStateOf<List<ConvItem>>(emptyList()); private set
    val totalBytes: Long get() = items.sumOf { it.size }

    /** The audios chosen in the browser: the old ones keep their place, the new ones are added at the end. */
    fun applyPicked(list: List<ConvItem>) {
        val keep = items.filter { cur -> list.any { it.path == cur.path } }
        val added = list.filter { n -> keep.none { it.path == n.path } }
        items = keep + added
    }

    fun addUris(ctx: Context, uris: List<Uri>) {
        val add = ConvertEngine.itemsFromUris(ctx, uris).filter { n -> items.none { it.path == n.path } }
        if (add.isNotEmpty()) items = items + add
    }

    fun remove(path: String) { items = items.filter { it.path != path } }

    /** Moves the audio to [position] (1 = first). */
    fun move(path: String, position: Int) {
        val cur = items.indexOfFirst { it.path == path }
        if (cur < 0) return
        val list = items.toMutableList()
        val it = list.removeAt(cur)
        list.add((position - 1).coerceIn(0, list.size), it)
        items = list
    }

    // ------------------------------------------------------------------ run state

    var running by mutableStateOf(false); private set
    var progress by mutableStateOf(0f); private set
    var stageText by mutableStateOf(""); private set
    var summary by mutableStateOf<String?>(null); private set
    var result by mutableStateOf<OutFile?>(null); private set
    var showResult by mutableStateOf(false)

    @Volatile private var cancelled = false
    @Volatile var onTick: (() -> Unit)? = null
    @Volatile var onFinished: ((String) -> Unit)? = null

    private class Run(val list: List<ConvItem>, val format: ExportFormat, val bitrate: Int, val rate: Int, val tree: String?,
                       val fadeOut: Int, val fadeIn: Int, val fade: Boolean)
    @Volatile private var pendingRun: Run? = null
    val pending: Boolean get() = pendingRun != null

    // used by the service notification
    val total: Int get() = pendingTotal
    @Volatile private var pendingTotal = 0

    fun cancel() { cancelled = true }

    /** Close of the result dialog: the merged audios leave the list and the summary is hidden. */
    fun dismissResult() {
        if (result != null) items = emptyList()
        result = null
        showResult = false
        summary = null
    }

    fun check(ctx: Context): String? {
        init(ctx)
        if (running) return "A merge is already running."
        if (items.size < 2) return "Choose at least two audios to merge."
        if (!ConvertEngine.hasAccess(ctx)) return "Allow access to all files first (press Choose)."
        return null
    }

    fun prepare(ctx: Context, format: ExportFormat, bitrate: Int): String? {
        check(ctx)?.let { return it }
        val only = mergeOnly
        pendingRun = Run(
            items.toList(), format, bitrate, if (only) 44100 else sampleRate, prefs?.getString(KEY_DEFAULT_FOLDER, null),
            fadeOutPreset, fadeInPreset, useFade && !only
        )
        pendingTotal = items.size
        cancelled = false
        running = true
        progress = 0f
        stageText = "Starting..."
        summary = null
        result = null
        showResult = false
        return null
    }

    fun abortPrepared() { pendingRun = null; running = false }

    fun launch(ctx: Context) {
        val run = pendingRun ?: return
        pendingRun = null
        val app = ctx.applicationContext
        Thread({ runMerge(app, run) }, "MergeEngine").start()
    }

    private fun post(p: Float, text: String) {
        main.post {
            progress = p.coerceIn(0f, 1f)
            stageText = text
            onTick?.invoke()
        }
    }

    private fun runMerge(ctx: Context, run: Run) {
        val t0 = System.nanoTime()
        var createdDoc: Uri? = null
        var createdFile: java.io.File? = null
        var text: String
        var out: OutFile? = null
        try {
            val n = run.list.size
            val outRate = AudioExporter.effectiveRate(run.format, run.rate)
            // ---- plan: output channels and a memory check before anything is decoded ----
            var ch = 1
            var estFrames = 0L
            for (it in run.list) {
                val pr = AudioDecoder.probe(ctx, AudioUriOf(it))
                    ?: throw IllegalStateException("${it.name} could not be read.")
                if (pr.channels >= 2) ch = 2
                estFrames += (pr.durationUs * outRate / 1_000_000L)
            }
            val capacity = (Runtime.getRuntime().maxMemory() * 0.45).toLong().coerceAtLeast(48L * 1024 * 1024)
            val needBytes = (estFrames * ch * 2 * 1.1).toLong()
            if (needBytes > capacity) {
                val minutes = (capacity / (outRate.toDouble() * ch * 2) / 60).toInt()
                throw IllegalStateException(
                    "These audios are too long to merge at $outRate Hz with the memory of this phone " +
                        "(about $minutes minutes fit). Choose a lower sample rate or fewer audios."
                )
            }
            var buf = ShortArray((estFrames * ch + 4096L * n).toInt())
            var used = 0
            val perItemBudget = max(16L * 1024 * 1024, capacity - needBytes)

            for ((i, item) in run.list.withIndex()) {
                if (cancelled) throw CancellationException("Cancelled")
                val pcm0 = AudioDecoder.decode(ctx, AudioUriOf(item), perItemBudget + needBytes, {}, outRate) { p ->
                    if (cancelled) throw CancellationException("Cancelled")
                    post(0.8f * (i + p) / n, "Reading ${i + 1} of $n: ${item.name}")
                }
                val pcm = pcm0.convertTo(outRate, ch)
                if (run.fade) applyFades(pcm, i > 0, i < n - 1, run)
                if (used + pcm.samples.size > buf.size) buf = buf.copyOf(used + pcm.samples.size + 4096 * ch)
                System.arraycopy(pcm.samples, 0, buf, used, pcm.samples.size)
                used += pcm.samples.size
                post(0.8f * (i + 1) / n, "Reading ${i + 1} of $n: ${item.name}")
            }
            if (cancelled) throw CancellationException("Cancelled")

            val merged = com.multiaudio.editor.audio.PcmAudio(outRate, ch, if (buf.size == used) buf else buf.copyOf(used))
            buf = ShortArray(0)

            // ---- save ----
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val name = "Merged_$stamp.${run.format.ext}"
            var last = -1
            val onProg: (Float) -> Unit = { p ->
                if (cancelled) throw CancellationException("Cancelled")
                val pct = (p * 100).toInt()
                if (pct != last) { last = pct; post(0.8f + 0.2f * p, "Saving the merged audio") }
            }
            val settings = ExportSettings(run.format, run.bitrate, outRate, ch)
            if (run.tree != null) {
                val treeUri = Uri.parse(run.tree)
                val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                val doc = DocumentsContract.createDocument(ctx.contentResolver, parent, run.format.mime, name)
                    ?: throw java.io.IOException("Could not create the file in the default folder")
                createdDoc = doc
                AudioExporter.export(ctx, merged, doc, settings, onProg)
                createdDoc = null
                out = OutFile(name, ConvertEngine.sizeOf(ctx, doc), doc.toString())
            } else {
                // no Default Storage Location chosen: Music/Multi Audio Editor
                val target = ConvertEngine.uniqueFile(ConvertEngine.fallbackDir(), name)
                createdFile = target
                AudioExporter.export(ctx, merged, Uri.fromFile(target), settings, onProg)
                createdFile = null
                android.media.MediaScannerConnection.scanFile(ctx, arrayOf(target.absolutePath), null, null)
                out = OutFile(target.name, target.length(), Uri.fromFile(target).toString())
            }
            text = "Merge finished. $n audios were joined into $name."
        } catch (c: CancellationException) {
            text = "Merge stopped."
        } catch (t: OutOfMemoryError) {
            ErrorLog.log("Merge", t)
            text = "Merge failed: not enough memory for these audios."
        } catch (t: Throwable) {
            ErrorLog.log("Merge", t)
            text = "Merge failed: " + (t.message ?: t.javaClass.simpleName)
        } finally {
            createdDoc?.let { d -> runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, d) } }
            createdFile?.let { f -> runCatching { f.delete() } }
        }
        ErrorLog.result("Merge", out != null, (System.nanoTime() - t0) / 1_000_000, text)
        val finalOut = out
        main.post {
            result = finalOut
            showResult = finalOut != null
            summary = text
            progress = if (finalOut != null) 1f else progress
            running = false
            onTick?.invoke()
            onFinished?.invoke(text)
        }
    }

    /** Fade In at the start of an audio that follows another one, Fade Out at the end of an audio that is followed. */
    private fun applyFades(pcm: com.multiaudio.editor.audio.PcmAudio, fadeIn: Boolean, fadeOut: Boolean, run: Run) {
        val durMs = pcm.durationMs
        val len = min(FADE_MS, durMs / 2)
        if (len < 50) return
        val ch = pcm.channels
        if (fadeOut) {
            val p = FadePresets.OUT[run.fadeOut.coerceIn(0, FadePresets.OUT.size - 1)]
            val s = pcm.msToFrame(durMs - len)
            val region = pcm.slice(durMs - len, durMs)
            val res = FadeEffect.process(region, true, p.levelDb, p.curve, len)
            System.arraycopy(res.samples, 0, pcm.samples, s * ch, res.samples.size)
        }
        if (fadeIn) {
            val p = FadePresets.IN[run.fadeIn.coerceIn(0, FadePresets.IN.size - 1)]
            val region = pcm.slice(0, len)
            val res = FadeEffect.process(region, false, p.levelDb, p.curve, len)
            System.arraycopy(res.samples, 0, pcm.samples, 0, res.samples.size)
        }
    }

    @Suppress("FunctionName")
    private fun AudioUriOf(item: ConvItem): Uri = FilePlayer.uriOf(item.path, item.uri)
}
