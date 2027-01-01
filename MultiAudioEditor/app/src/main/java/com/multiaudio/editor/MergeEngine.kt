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
    private const val KEY_FORMAT = "merge_format"
    private const val KEY_BITRATE = "merge_bitrate"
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
    /** Merge has its own Format and Bitrate (the merged audio is encoded exactly in these) */
    var format by mutableStateOf(ExportFormat.MP3); private set
    var bitrate by mutableIntStateOf(128); private set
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
        ToolRecents.init(ctx)
        format = runCatching { ExportFormat.valueOf(p.getString(KEY_FORMAT, null) ?: "") }.getOrDefault(ExportFormat.MP3)
        sampleRate = ConvertEngine.fitRate(p.getInt(KEY_RATE, 44100), format)
        bitrate = ConvertEngine.fitBitrate(p.getInt(KEY_BITRATE, 128), format, sampleRate)
        useFade = p.getBoolean(KEY_FADE, false)
        mergeOnly = p.getBoolean(KEY_ONLY, false)
        fadeOutPreset = p.getInt(KEY_FADE_OUT, 2).coerceIn(0, FadePresets.OUT.size - 1)
        fadeInPreset = p.getInt(KEY_FADE_IN, 3).coerceIn(0, FadePresets.IN.size - 1)
    }

    fun updateFormat(f: ExportFormat) {
        format = f
        sampleRate = ConvertEngine.fitRate(sampleRate, f)
        bitrate = ConvertEngine.fitBitrate(bitrate, f, sampleRate)
        prefs?.edit()?.putString(KEY_FORMAT, f.name)?.putInt(KEY_RATE, sampleRate)?.putInt(KEY_BITRATE, bitrate)?.apply()
    }
    fun updateSampleRate(r: Int) {
        sampleRate = ConvertEngine.fitRate(r, format)
        bitrate = ConvertEngine.fitBitrate(bitrate, format, sampleRate)
        prefs?.edit()?.putInt(KEY_RATE, sampleRate)?.putInt(KEY_BITRATE, bitrate)?.apply()
    }
    fun updateBitrate(b: Int) { bitrate = ConvertEngine.fitBitrate(b, format, sampleRate); prefs?.edit()?.putInt(KEY_BITRATE, bitrate)?.apply() }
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
        recordChosen(added)
    }

    private fun recordChosen(list: List<ConvItem>) {
        for (i in list) ToolRecents.add(ToolRecents.MERGE, "Chosen", i.name, i.uri ?: Uri.fromFile(java.io.File(i.path)).toString(), i.size)
    }

    fun addUris(ctx: Context, uris: List<Uri>) {
        val add = ConvertEngine.itemsFromUris(ctx, uris).filter { n -> items.none { it.path == n.path } }
        if (add.isNotEmpty()) { items = items + add; recordChosen(add) }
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

    fun prepare(ctx: Context): String? {
        check(ctx)?.let { return it }
        val only = mergeOnly
        pendingRun = Run(
            items.toList(), format, bitrate, sampleRate, prefs?.getString(KEY_DEFAULT_FOLDER, null),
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
        var spill: java.io.File? = null
        var diskPcm: com.multiaudio.editor.audio.DiskPcm? = null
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
            // Every audio is decoded straight into ONE temporary raw-PCM file in the private cache, so the total length is
            // limited by free storage only, not by memory. The merged file is encoded from there.
            val needBytes = estFrames * ch * 2
            if (ctx.cacheDir.usableSpace < needBytes + 64L * 1024 * 1024) {
                throw IllegalStateException(
                    "Not enough free storage on the phone to merge these audios (about ${needBytes / 1048576 + 64} MB needed temporarily)."
                )
            }
            val tmpFile = java.io.File(ctx.cacheDir, "merge_${System.nanoTime()}.pcm")
            spill = tmpFile
            val starts = LongArray(n + 1)
            java.io.BufferedOutputStream(java.io.FileOutputStream(tmpFile), 1 shl 16).use { os ->
                var framesSoFar = 0L
                for ((i, item) in run.list.withIndex()) {
                    if (cancelled) throw CancellationException("Cancelled")
                    starts[i] = framesSoFar
                    framesSoFar += AudioDecoder.decodeToStream(ctx, AudioUriOf(item), os, outRate, ch) { p ->
                        if (cancelled) throw CancellationException("Cancelled")
                        post(0.7f * (i + p) / n, "Reading ${i + 1} of $n: ${item.name}")
                    }
                    post(0.7f * (i + 1) / n, "Reading ${i + 1} of $n: ${item.name}")
                }
                starts[n] = framesSoFar
            }
            if (cancelled) throw CancellationException("Cancelled")
            if (run.fade) {
                for (i in 0 until n) {
                    applyFadesOnDisk(tmpFile, outRate, ch, starts[i], starts[i + 1], i > 0, i < n - 1, run)
                }
            }
            val merged = com.multiaudio.editor.audio.DiskPcm(tmpFile, outRate, ch)
            diskPcm = merged

            // ---- save ----
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val name = "Merged_$stamp.${run.format.ext}"
            var last = -1
            val onProg: (Float) -> Unit = { p ->
                if (cancelled) throw CancellationException("Cancelled")
                val pct = (p * 100).toInt()
                if (pct != last) { last = pct; post(0.7f + 0.3f * p, "Saving the merged audio") }
            }
            // the bitrate is fitted to the chosen sample rate, so 8000 Hz really gives a smaller, lower quality file than 44100 Hz
            val settings = ExportSettings(run.format, ConvertEngine.fitBitrate(run.bitrate, run.format, outRate), outRate, ch)
            if (run.tree != null) {
                val treeUri = Uri.parse(run.tree)
                val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                val doc = DocumentsContract.createDocument(ctx.contentResolver, parent, run.format.mime, name)
                    ?: throw java.io.IOException("Could not create the file in the default folder")
                createdDoc = doc
                AudioExporter.export(ctx, merged, doc, settings, onProg)
                createdDoc = null
                out = OutFile(name, ConvertEngine.sizeOf(ctx, doc), doc.toString()).also { ToolRecents.add(ToolRecents.MERGE, "Merged", it.name, it.uri, it.size) }
            } else {
                // no Default Storage Location chosen: Music/Multi Audio Editor
                val target = ConvertEngine.uniqueFile(ConvertEngine.fallbackDir(), name)
                createdFile = target
                AudioExporter.export(ctx, merged, Uri.fromFile(target), settings, onProg)
                createdFile = null
                android.media.MediaScannerConnection.scanFile(ctx, arrayOf(target.absolutePath), null, null)
                out = OutFile(target.name, target.length(), Uri.fromFile(target).toString()).also { ToolRecents.add(ToolRecents.MERGE, "Merged", it.name, it.uri, it.size) }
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
            diskPcm?.close()
            spill?.let { f -> runCatching { f.delete() } }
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

    /** Fade In at the start of an audio that follows another one, Fade Out at the end of an audio that is followed (edited in the file). */
    private fun applyFadesOnDisk(
        file: java.io.File, rate: Int, ch: Int, startFrame: Long, endFrame: Long, fadeIn: Boolean, fadeOut: Boolean, run: Run
    ) {
        val total = endFrame - startFrame
        val durMs = total * 1000L / rate
        val len = min(FADE_MS, durMs / 2)
        if (len < 50) return
        val lenFrames = (len * rate / 1000L).toInt()
        if (fadeOut) {
            val p = FadePresets.OUT[run.fadeOut.coerceIn(0, FadePresets.OUT.size - 1)]
            val from = endFrame - lenFrames
            val region = com.multiaudio.editor.audio.DiskPcm.readPcm(file, rate, ch, from, lenFrames)
            val res = FadeEffect.process(region, true, p.levelDb, p.curve, len)
            com.multiaudio.editor.audio.DiskPcm.writePcm(file, from, res)
        }
        if (fadeIn) {
            val p = FadePresets.IN[run.fadeIn.coerceIn(0, FadePresets.IN.size - 1)]
            val region = com.multiaudio.editor.audio.DiskPcm.readPcm(file, rate, ch, startFrame, lenFrames)
            val res = FadeEffect.process(region, false, p.levelDb, p.curve, len)
            com.multiaudio.editor.audio.DiskPcm.writePcm(file, startFrame, res)
        }
    }

    @Suppress("FunctionName")
    private fun AudioUriOf(item: ConvItem): Uri = FilePlayer.uriOf(item.path, item.uri)
}
