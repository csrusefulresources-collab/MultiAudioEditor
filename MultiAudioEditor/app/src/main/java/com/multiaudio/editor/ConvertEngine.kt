package com.multiaudio.editor

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.multiaudio.editor.audio.AudioDecoder
import com.multiaudio.editor.audio.AudioExporter
import com.multiaudio.editor.audio.ExportFormat
import com.multiaudio.editor.audio.ExportSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.min

/** One audio file chosen for conversion. */
class ConvItem(
    val path: String, val name: String, val size: Long, val modified: Long = 0L,
    /** set when the audio came from the system file picker and has no usable file path (content:// address) */
    val uri: String? = null
) {
    val folder: String get() = if (uri != null) "picked" else path.substringBeforeLast('/', "")
}

/** A finished (converted) audio. */
class OutFile(val name: String, val size: Long, val uri: String)

class ConvFailure(val name: String, val reason: String)

fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    bytes >= 1024L -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

/**
 * Batch Audio Converter. Lives for the whole process (like the recorder), so the conversion keeps going when the
 * screen is left; [ConvertService] keeps the process alive and shows the notification with the Stop button.
 *
 *  - Choosing: audios are picked file by file (any folder level), or by folder (maximum 5 folders, all audios inside
 *    them, sub-folders included). There is no limit on the number of audios.
 *  - Converting: the audios are cut into batches (10 audios of one folder, or up to 5 audios of every chosen folder).
 *    The audios of a batch are converted together; the next batch starts when the batch is finished.
 *  - Saving: "Overwrite" puts every converted file in the folder of the original and replaces the original;
 *    otherwise the files go to the default storage location of Settings.
 */
object ConvertEngine {

    const val MAX_FOLDERS = 5
    private const val BATCH_ONE_FOLDER = 10
    private const val BATCH_PER_FOLDER = 5

    private val AUDIO_EXT = setOf(
        "mp3", "m4a", "m4b", "aac", "wav", "flac", "ogg", "oga", "opus", "amr", "awb", "3gp", "3ga", "mka", "mp2"
    )
    val BITRATES = listOf(32, 48, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val RATES = listOf(8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000, 88200, 96000)

    private const val KEY_FORMAT = "conv_format"
    private const val KEY_RATE = "conv_rate"
    private const val KEY_BITRATE = "conv_bitrate"
    private const val KEY_OVERWRITE = "conv_overwrite"
    private const val KEY_ONLY = "conv_only_format"
    private const val KEY_DEFAULT_FOLDER = "default_folder"

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val VIDEO_EXT = setOf("mp4", "mkv", "3gp", "3gpp", "webm", "avi", "mov", "m4v", "ts", "flv", "wmv", "mpg", "mpeg")

    /** Video to Audio mode: the same browser lists videos instead of audios. */
    var videoMode by mutableStateOf(false)

    /** Video Mode of the app: the converter works with videos. Without "Video to Audio" it is video to video. */
    var appVideo by mutableStateOf(false)
    /** "Video to Audio" checkbox (Video Mode): the output is an audio file. */
    var toAudio by mutableStateOf(false)
    val videoOut: Boolean get() = appVideo && !toAudio

    var vFormat by mutableStateOf(com.multiaudio.editor.audio.VideoFormat.MP4_H264); private set
    var vHeight by mutableStateOf(0); private set
    var vFps by mutableStateOf(0); private set
    var vBitrate by mutableStateOf(0); private set
    fun updateVFormat(f: com.multiaudio.editor.audio.VideoFormat) { vFormat = f; prefs?.edit()?.putString("conv_vformat", f.name)?.apply() }
    fun updateVHeight(h: Int) { vHeight = h; prefs?.edit()?.putInt("conv_vheight", h)?.apply() }
    fun updateVFps(f: Int) { vFps = f; prefs?.edit()?.putInt("conv_vfps", f)?.apply() }
    fun updateVBitrate(b: Int) { vBitrate = b; prefs?.edit()?.putInt("conv_vbitrate", b)?.apply() }

    fun isAudioName(name: String): Boolean {
        if (name.startsWith(".")) return false
        val e = name.substringAfterLast('.', "").lowercase()
        return if (videoMode) e in VIDEO_EXT else e in AUDIO_EXT
    }

    /** Lossless formats and AAC/M4A may go up to 96 kHz; MP3 and Opus/OGG stop at 48 kHz. */
    fun maxRate(f: ExportFormat): Int = when (f) {
        ExportFormat.WAV, ExportFormat.FLAC -> 96000
        else -> 48000
    }

    /** Opus / OGG only exist at 8, 12, 16, 24 and 48 kHz, every other format offers the normal list. */
    fun rateOptions(f: ExportFormat): List<Int> =
        if (f == ExportFormat.OPUS || f == ExportFormat.OGG) listOf(8000, 12000, 16000, 24000, 48000)
        else RATES.filter { it <= maxRate(f) }

    /** The bitrates that really work for [f] at [rate] (MP3 below 32 kHz stops at 160, Opus at 256, AAC depends on the rate). */
    fun bitrateOptions(f: ExportFormat, rate: Int): List<Int> {
        val max = when (f) {
            ExportFormat.MP3 -> if (rate <= 24000) 160 else 320
            ExportFormat.OPUS, ExportFormat.OGG -> 256
            ExportFormat.AAC, ExportFormat.M4A -> if (rate <= 16000) 128 else if (rate <= 24000) 192 else 320
            else -> 320
        }
        return BITRATES.filter { it <= max }
    }

    fun fitBitrate(b: Int, f: ExportFormat, rate: Int): Int {
        val opts = bitrateOptions(f, rate)
        return if (b in opts) b else opts.lastOrNull { it <= b } ?: opts.first()
    }

    // ------------------------------------------------------------------ settings

    private var prefs: SharedPreferences? = null

    var format by mutableStateOf(ExportFormat.MP3); private set
    var sampleRate by mutableStateOf(44100); private set
    var bitrate by mutableStateOf(128); private set
    var overwrite by mutableStateOf(false); private set
    /** "Use only for conversion": only the format changes, sample rate and bitrate stay at their defaults */
    var convOnly by mutableStateOf(false); private set
    fun updateConvOnly(v: Boolean) { convOnly = v; prefs?.edit()?.putBoolean(KEY_ONLY, v)?.apply() }

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences(MainViewModel.PREFS, Context.MODE_PRIVATE)
        prefs = p
        ToolRecents.init(ctx)
        format = runCatching { ExportFormat.valueOf(p.getString(KEY_FORMAT, null) ?: "") }.getOrDefault(ExportFormat.MP3)
        bitrate = p.getInt(KEY_BITRATE, 128).let { if (it in BITRATES) it else 128 }
        sampleRate = p.getInt(KEY_RATE, 44100)
        overwrite = p.getBoolean(KEY_OVERWRITE, false)
        convOnly = p.getBoolean(KEY_ONLY, false)
        vFormat = runCatching { com.multiaudio.editor.audio.VideoFormat.valueOf(p.getString("conv_vformat", null) ?: "") }
            .getOrDefault(com.multiaudio.editor.audio.VideoFormat.MP4_H264)
        vHeight = p.getInt("conv_vheight", 0).let { if (it in com.multiaudio.editor.audio.VideoTranscoder.HEIGHTS) it else 0 }
        vFps = p.getInt("conv_vfps", 0).let { if (it in com.multiaudio.editor.audio.VideoTranscoder.FPS) it else 0 }
        vBitrate = p.getInt("conv_vbitrate", 0).let { if (it in com.multiaudio.editor.audio.VideoTranscoder.BITRATES) it else 0 }
        sampleRate = fitRate(sampleRate, format)
        bitrate = fitBitrate(bitrate, format, sampleRate)
    }

    fun fitRate(r: Int, f: ExportFormat): Int {
        val opts = rateOptions(f)
        return if (r in opts) r else opts.lastOrNull { it <= r } ?: opts.first()
    }

    fun updateFormat(f: ExportFormat) {
        format = f
        sampleRate = fitRate(sampleRate, f)
        bitrate = fitBitrate(bitrate, f, sampleRate)
        prefs?.edit()?.putString(KEY_FORMAT, f.name)?.putInt(KEY_RATE, sampleRate)?.putInt(KEY_BITRATE, bitrate)?.apply()
    }

    fun updateSampleRate(r: Int) {
        sampleRate = fitRate(r, format)
        bitrate = fitBitrate(bitrate, format, sampleRate)
        prefs?.edit()?.putInt(KEY_RATE, sampleRate)?.putInt(KEY_BITRATE, bitrate)?.apply()
    }
    fun updateBitrate(b: Int) { bitrate = fitBitrate(b, format, sampleRate); prefs?.edit()?.putInt(KEY_BITRATE, bitrate)?.apply() }
    fun updateOverwrite(v: Boolean) { overwrite = v; prefs?.edit()?.putBoolean(KEY_OVERWRITE, v)?.apply() }

    /** Message for the screen (shown as a snackbar, then cleared). */
    var notice by mutableStateOf<String?>(null)

    // ------------------------------------------------------------------ storage access

    fun hasAccess(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else androidx.core.content.ContextCompat.checkSelfPermission(
            ctx, android.Manifest.permission.READ_EXTERNAL_STORAGE
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun internalRoot(): File = Environment.getExternalStorageDirectory()

    /** The root folder of the removable SD card, or null when there is none. */
    fun sdCardRoot(ctx: Context): File? {
        val dirs = try { ctx.getExternalFilesDirs(null) } catch (_: Exception) { return null }
        for (i in 1 until dirs.size) {
            val path = dirs[i]?.absolutePath ?: continue
            val root = File(path.substringBefore("/Android/data"))
            if (root.exists() && root.canRead()) return root
        }
        return null
    }

    // ------------------------------------------------------------------ browsing

    var browseRoot by mutableStateOf<File?>(null); private set
    var browseRootLabel by mutableStateOf(""); private set
    var browseDir by mutableStateOf<File?>(null); private set

    fun openRoot(root: File, label: String) {
        browseRoot = root
        browseRootLabel = label
        browseDir = root
    }

    fun enter(dir: File) { browseDir = dir }

    /** One folder up. False when the browser is already at its root. */
    fun up(): Boolean {
        val root = browseRoot
        val dir = browseDir
        if (root == null || dir == null || dir.absolutePath == root.absolutePath) return false
        val parent = dir.parentFile
        browseDir = if (parent == null || !parent.absolutePath.startsWith(root.absolutePath)) root else parent
        return true
    }

    fun atRoot(): Boolean = browseDir?.absolutePath == browseRoot?.absolutePath

    class Listing(val folders: List<File>, val files: List<File>)

    fun list(dir: File, isRoot: Boolean): Listing {
        val kids = dir.listFiles() ?: return Listing(emptyList(), emptyList())
        val folders = ArrayList<File>()
        val files = ArrayList<File>()
        for (k in kids) {
            val n = k.name
            if (n.startsWith(".")) continue
            if (k.isDirectory) {
                if (isRoot && n == "Android") continue
                folders += k
            } else if (isAudioName(n)) {
                files += k
            }
        }
        return Listing(folders, files)
    }

    /** All audios inside [root], sub-folders included. */
    private fun scanAudio(root: File): List<ConvItem> {
        val out = ArrayList<ConvItem>()
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val d = stack.removeLast()
            val kids = d.listFiles() ?: continue
            for (k in kids) {
                if (k.isDirectory) {
                    if (!k.name.startsWith(".")) stack.add(k)
                } else if (isAudioName(k.name)) {
                    out += ConvItem(k.absolutePath, k.name, k.length(), k.lastModified())
                }
            }
        }
        out.sortBy { it.path.lowercase() }
        return out
    }

    /** A converted audio is remembered in Converter > View Recent Files. */
    private fun recOut(o: OutFile): OutFile {
        ToolRecents.add(ToolRecents.CONVERT, "Converted", o.name, o.uri, o.size)
        return o
    }

    // ------------------------------------------------------------------ selection

    private var pickedFiles by mutableStateOf<Map<String, ConvItem>>(emptyMap())
    private var pickedFolders by mutableStateOf<Map<String, List<ConvItem>>>(emptyMap())
    var scanning by mutableStateOf<Set<String>>(emptySet()); private set

    /** Everything chosen so far (files and the audios of chosen folders), without duplicates. */
    var items by mutableStateOf<List<ConvItem>>(emptyList()); private set
    var totalBytes by mutableStateOf(0L); private set
    var pickedPaths by mutableStateOf<Set<String>>(emptySet()); private set
    var folderCount by mutableStateOf(0); private set

    private fun recompute() {
        val all = LinkedHashMap<String, ConvItem>()
        for (list in pickedFolders.values) for (i in list) all.putIfAbsent(i.path, i)
        for (i in pickedFiles.values) all.putIfAbsent(i.path, i)
        // Converter > View Recent Files: every audio chosen here is remembered (Merge records its own choices)
        if (!pickingForMerge) {
            val had = items.map { it.path }.toHashSet()
            for (i in all.values) if (i.path !in had) {
                ToolRecents.add(ToolRecents.CONVERT, if (videoMode) "Video chosen" else "Chosen", i.name,
                    i.uri ?: Uri.fromFile(File(i.path)).toString(), i.size)
            }
        }
        items = all.values.toList()
        pickedPaths = all.keys.toHashSet()
        totalBytes = items.sumOf { it.size }
        folderCount = pickedFolders.size + scanning.size
    }

    // ---- the browser is shared with Merge: while Merge chooses, the converter's own selection is put aside ----
    var pickingForMerge by mutableStateOf(false); private set
    private var savedFiles: Map<String, ConvItem> = emptyMap()
    private var savedFolders: Map<String, List<ConvItem>> = emptyMap()

    fun beginPick(forMerge: Boolean, preselected: List<ConvItem> = emptyList()) {
        if (!forMerge || pickingForMerge) return
        videoMode = false
        savedFiles = pickedFiles
        savedFolders = pickedFolders
        pickedFiles = LinkedHashMap<String, ConvItem>().also { m -> preselected.forEach { m[it.path] = it } }
        pickedFolders = emptyMap()
        pickingForMerge = true
        recompute()
    }

    /** Called when the browser is closed. Merge gets what was chosen, the converter gets its own selection back. */
    fun endPick() {
        if (!pickingForMerge) return
        scope.launch {
            while (scanning.isNotEmpty()) kotlinx.coroutines.delay(100)
            MergeEngine.applyPicked(items)
            pickedFiles = savedFiles
            pickedFolders = savedFolders
            savedFiles = emptyMap()
            savedFolders = emptyMap()
            pickingForMerge = false
            recompute()
        }
    }

    fun isFolderPicked(path: String) = pickedFolders.containsKey(path)

    fun toggleFile(f: File) {
        val path = f.absolutePath
        if (path in pickedPaths) removeItem(path)
        else {
            pickedFiles = pickedFiles + (path to ConvItem(path, f.name, f.length(), f.lastModified()))
            recompute()
        }
    }

    fun selectFiles(files: List<File>) {
        if (files.isEmpty()) return
        val add = LinkedHashMap<String, ConvItem>()
        for (f in files) if (f.absolutePath !in pickedPaths) add[f.absolutePath] = ConvItem(f.absolutePath, f.name, f.length(), f.lastModified())
        if (add.isEmpty()) return
        pickedFiles = pickedFiles + add
        recompute()
    }

    /** Audios chosen with the system file picker ("Choose Files Only"). */
    fun selectUris(ctx: Context, uris: List<Uri>) {
        val add = LinkedHashMap<String, ConvItem>()
        for (i in itemsFromUris(ctx, uris)) if (i.path !in pickedPaths) add[i.path] = i
        if (add.isEmpty()) return
        pickedFiles = pickedFiles + add
        recompute()
    }

    /** Turns picker addresses into audio entries (a real file path when the audio is on the phone's storage). */
    fun itemsFromUris(ctx: Context, uris: List<Uri>): List<ConvItem> {
        val out = ArrayList<ConvItem>()
        for (u in uris) {
            val real = realPath(u)
            if (real != null && File(real).isFile) {
                val f = File(real)
                out += ConvItem(f.absolutePath, f.name, f.length(), f.lastModified())
            } else {
                var name = "audio"
                var size = 0L
                try {
                    ctx.contentResolver.query(u, null, null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                            if (ni >= 0) name = c.getString(ni) ?: name
                            if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                        }
                    }
                } catch (_: Exception) {
                }
                val key = u.toString()
                out += ConvItem(key, name, size, 0L, key)
            }
        }
        return out
    }

    /** The real file path of a document of the phone's storage (internal or SD card), or null. */
    private fun realPath(u: Uri): String? {
        if (u.authority != "com.android.externalstorage.documents") return null
        return try {
            val id = DocumentsContract.getDocumentId(u)
            val vol = id.substringBefore(':')
            val rel = id.substringAfter(':', "")
            if (vol.equals("primary", true)) File(Environment.getExternalStorageDirectory(), rel).absolutePath
            else "/storage/$vol/$rel"
        } catch (_: Exception) {
            null
        }
    }

    fun toggleFolder(dir: File) {
        val path = dir.absolutePath
        if (pickedFolders.containsKey(path)) {
            pickedFolders = pickedFolders - path
            recompute()
            return
        }
        if (path in scanning) return
        if (pickedFolders.size + scanning.size >= MAX_FOLDERS) {
            notice = "You can select a maximum of $MAX_FOLDERS folders."
            return
        }
        scanning = scanning + path
        recompute()
        scope.launch {
            val found = try {
                withContext(Dispatchers.IO) { scanAudio(dir) }
            } catch (t: Throwable) {
                ErrorLog.log("Convert: scan folder", t)
                emptyList()
            }
            scanning = scanning - path
            if (found.isEmpty()) {
                notice = "No audio files were found in ${dir.name}."
            } else {
                pickedFolders = pickedFolders + (path to found)
            }
            recompute()
        }
    }

    fun removeItem(path: String) {
        pickedFiles = pickedFiles - path
        val left = LinkedHashMap<String, List<ConvItem>>()
        for ((k, list) in pickedFolders) {
            val kept = list.filter { it.path != path }
            if (kept.isNotEmpty()) left[k] = kept
        }
        pickedFolders = left
        recompute()
    }

    fun clearAll() {
        pickedFiles = emptyMap()
        pickedFolders = emptyMap()
        recompute()
    }

    // ------------------------------------------------------------------ conversion state

    var running by mutableStateOf(false); private set
    var total by mutableStateOf(0); private set
    /** Audios that are finished (converted or failed). */
    var finishedCount by mutableStateOf(0); private set
    var failedCount by mutableStateOf(0); private set
    var progress by mutableStateOf(0f); private set
    var batchNo by mutableStateOf(0); private set
    var batchTotal by mutableStateOf(0); private set
    var activeNames by mutableStateOf<List<String>>(emptyList()); private set
    var summary by mutableStateOf<String?>(null); private set
    var failures by mutableStateOf<List<ConvFailure>>(emptyList()); private set

    /** The converted audios of the last finished conversion (shown in the dialog that appears after it). */
    var outputs by mutableStateOf<List<OutFile>>(emptyList()); private set
    var showResult by mutableStateOf(false)

    @Volatile private var cancelled = false
    @Volatile var onTick: (() -> Unit)? = null
    @Volatile var onFinished: ((String) -> Unit)? = null

    private class Run(val list: List<ConvItem>, val format: ExportFormat, val rate: Int, val bitrate: Int, val overwrite: Boolean, val tree: String?, val only: Boolean, val video: com.multiaudio.editor.audio.VideoConvSettings? = null)
    @Volatile private var pendingRun: Run? = null
    val pending: Boolean get() = pendingRun != null

    fun cancel() { cancelled = true }

    /** Checks that a conversion can start. Returns a message when it cannot, else null. Nothing is changed. */
    fun check(ctx: Context): String? {
        init(ctx)
        if (running) return "A conversion is already running."
        if (items.isEmpty()) return if (videoMode) "Choose the videos first." else "Choose the audios first."
        if (!hasAccess(ctx)) return "Allow access to all files first (press Choose)."
        return null
    }

    /** Prepares the run (the service then starts it). Returns a message when the conversion cannot start, else null. */
    fun prepare(ctx: Context): String? {
        check(ctx)?.let { return it }
        val tree = prefs?.getString(KEY_DEFAULT_FOLDER, null)
        pendingRun = Run(items.toList(), format, sampleRate, bitrate, overwrite, tree, convOnly,
            if (videoOut) com.multiaudio.editor.audio.VideoConvSettings(vFormat, vHeight, vFps, vBitrate) else null)
        cancelled = false
        running = true
        total = items.size
        finishedCount = 0
        failedCount = 0
        progress = 0f
        batchNo = 0
        batchTotal = 0
        activeNames = emptyList()
        summary = null
        failures = emptyList()
        outputs = emptyList()
        showResult = false
        return null
    }

    /** The service could not start: undo [prepare]. */
    fun abortPrepared() {
        pendingRun = null
        running = false
    }

    /** Called by the service: starts the worker thread for the prepared run. */
    fun launch(ctx: Context) {
        val run = pendingRun ?: return
        pendingRun = null
        val app = ctx.applicationContext
        Thread({ runAll(app, run) }, "ConvertEngine").start()
    }

    /** Folder used when no Default Storage Location was chosen. */
    fun fallbackDir(video: Boolean = false): File =
        if (video) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Multi Video Editor").also { it.mkdirs() }
        else File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Multi Audio Editor").also { it.mkdirs() }

    fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (f.exists()) { f = File(dir, "$base ($i)" + if (ext.isEmpty()) "" else ".$ext"); i++ }
        return f
    }

    /** Deletes a converted / merged audio (a file, or a document of the default folder). */
    fun deleteAudio(ctx: Context, uri: Uri): Boolean = try {
        if (uri.scheme == "file") {
            val f = File(uri.path ?: "")
            val ok = f.delete()
            MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), null, null)
            ok
        } else DocumentsContract.deleteDocument(ctx.contentResolver, uri)
    } catch (t: Throwable) {
        ErrorLog.log("Delete audio", t)
        false
    }

    /** Close of the result dialog: the converted audios leave the list, the summary is hidden. */
    fun dismissResult() {
        for (p in convertedSources) removeItem(p)
        convertedSources = emptyList()
        outputs = emptyList()
        showResult = false
        summary = null
        failures = emptyList()
    }

    fun removeOutput(uri: String) { outputs = outputs.filter { it.uri != uri } }

    private var convertedSources: List<String> = emptyList()

    /** Size of a document (0 when unknown). */
    fun sizeOf(ctx: Context, uri: Uri): Long = try {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
        } ?: 0L
    } catch (_: Exception) {
        0L
    }

    // ------------------------------------------------------------------ the conversion itself

    private class MemoryGate(val capacity: Long) {
        private val lock = ReentrantLock()
        private val cond = lock.newCondition()
        private var used = 0L

        fun acquire(n: Long, cancelled: () -> Boolean) {
            lock.withLock {
                while (used > 0 && used + n > capacity) {
                    if (cancelled()) throw CancellationException("Cancelled")
                    cond.await(400, TimeUnit.MILLISECONDS)
                }
                used += n
            }
        }

        fun release(n: Long) {
            lock.withLock { used -= n; cond.signalAll() }
        }
    }

    private fun makeBatches(list: List<ConvItem>): List<List<ConvItem>> {
        val groups = list.groupBy { it.folder }.values.toList()
        if (groups.size <= 1) return list.chunked(BATCH_ONE_FOLDER)
        // several folders: every batch has up to 5 audios of each folder
        val chunked = groups.map { it.chunked(BATCH_PER_FOLDER) }
        val rounds = chunked.maxOf { it.size }
        return (0 until rounds).map { r -> chunked.mapNotNull { it.getOrNull(r) }.flatten() }
    }

    private fun openPfd(ctx: Context, uri: Uri): android.os.ParcelFileDescriptor =
        if (uri.scheme == "file") android.os.ParcelFileDescriptor.open(
            File(uri.path!!), android.os.ParcelFileDescriptor.MODE_READ_WRITE or android.os.ParcelFileDescriptor.MODE_CREATE or android.os.ParcelFileDescriptor.MODE_TRUNCATE
        ) else ctx.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("The output file could not be opened")

    /** One video, converted and saved like an audio (overwrite / default folder / Movies/Multi Video Editor). */
    private fun convertVideoItem(
        ctx: Context, item: ConvItem, run: Run, src: File, srcUri: Uri, canOverwrite: Boolean,
        isCancelled: () -> Boolean, onProg: (Float) -> Unit
    ): OutFile {
        val vs = run.video!!
        val baseName = item.name.substringBeforeLast('.', item.name)
        val outName = "$baseName.${vs.format.ext}"
        fun write(target: Uri) {
            openPfd(ctx, target).use { pfd ->
                com.multiaudio.editor.audio.VideoTranscoder.transcode(ctx, srcUri, pfd, vs, isCancelled, onProg)
            }
        }
        if (canOverwrite) {
            val dir = src.parentFile ?: throw IOException("The folder of the video was not found")
            val tmp = File(dir, ".$baseName.${vs.format.ext}.converting")
            try {
                write(Uri.fromFile(tmp))
                val target = File(dir, outName)
                if (target.exists() && !target.delete()) throw IOException("Could not replace $outName")
                if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
                if (src.exists() && src.absolutePath != target.absolutePath) src.delete()
                MediaScannerConnection.scanFile(ctx, arrayOf(target.absolutePath, src.absolutePath), null, null)
                return OutFile(outName, target.length(), Uri.fromFile(target).toString())
            } finally {
                runCatching { if (tmp.exists()) tmp.delete() }
            }
        }
        if (run.tree != null) {
            val treeUri = Uri.parse(run.tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            val doc = DocumentsContract.createDocument(ctx.contentResolver, parent, vs.format.mime, outName)
                ?: throw IOException("Could not create the file in the default folder")
            try {
                write(doc)
                return OutFile(outName, sizeOf(ctx, doc), doc.toString())
            } catch (t: Throwable) {
                runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, doc) }
                throw t
            }
        }
        val target = uniqueFile(fallbackDir(true), outName)
        try {
            write(Uri.fromFile(target))
            MediaScannerConnection.scanFile(ctx, arrayOf(target.absolutePath), null, null)
            return OutFile(target.name, target.length(), Uri.fromFile(target).toString())
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
    }

    private fun runAll(ctx: Context, run: Run) {
        val t0 = System.nanoTime()
        val n = run.list.size
        val batches = makeBatches(run.list)
        main.post { batchTotal = batches.size }
        ErrorLog.action(
            "Convert", "audios=$n batches=${batches.size} format=${run.format.label} rate=${run.rate} Hz " +
                "bitrate=${run.bitrate} kbps overwrite=${run.overwrite}"
        )

        val workers = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val pool = Executors.newFixedThreadPool(workers)
        val gate = MemoryGate((Runtime.getRuntime().maxMemory() * 0.45).toLong().coerceAtLeast(48L * 1024 * 1024))
        val partial = ConcurrentHashMap<String, Float>()
        val outMap = ConcurrentHashMap<String, OutFile>()
        val batchOf = HashMap<String, Int>()
        for ((bi, b) in batches.withIndex()) for (ci in b) batchOf[ci.path] = bi
        val finished = AtomicInteger(0)
        val okCount = AtomicInteger(0)
        val failList = java.util.Collections.synchronizedList(ArrayList<ConvFailure>())
        var lastPublish = 0L

        fun publish(force: Boolean) {
            val now = SystemClock.elapsedRealtime()
            if (!force && now - lastPublish < 300) return
            lastPublish = now
            val fin = finished.get()
            var part = 0f
            for (v in partial.values) part += v
            val p = ((fin + part) / max(1, n)).coerceIn(0f, 1f)
            val names = partial.keys.map { File(it).name }.sorted().take(3)
            val failedNow = failList.size
            main.post {
                finishedCount = fin
                failedCount = failedNow
                progress = p
                activeNames = names
                onTick?.invoke()
            }
        }

        fun check() { if (cancelled) throw CancellationException("Cancelled") }

        fun work(item: ConvItem) {
            if (cancelled) return
            val src = File(item.path)
            val srcUri = item.uri?.let { Uri.parse(it) } ?: Uri.fromFile(src)
            val canOverwrite = run.overwrite && item.uri == null
            var temp: File? = null
            var createdDoc: Uri? = null
            var tempFile: File? = null
            var counted = false
            try {
                partial[item.path] = 0f
                publish(false)
                if (run.video != null) {
                    // Video Mode, video to video
                    outMap[item.path] = convertVideoItem(ctx, item, run, src, srcUri, canOverwrite, { cancelled }) { p ->
                        partial[item.path] = p
                        publish(false)
                    }
                    okCount.incrementAndGet()
                    counted = true
                    return
                }
                val uri = srcUri
                val probe = AudioDecoder.probe(ctx, uri)
                // "Use only for conversion": the sample rate of the audio itself (fitted to the format), bitrate 128 kbps
                val wantRate = if (run.only) fitRate(probe?.sampleRate ?: 44100, run.format) else run.rate
                val outRate = AudioExporter.effectiveRate(run.format, wantRate)
                val useBitrate = if (run.only) fitBitrate(128, run.format, outRate) else run.bitrate
                val ch = min(2, probe?.channels ?: 2)
                val durSec = (probe?.durationUs ?: 0L) / 1_000_000.0
                val capacity = gate.capacity
                val pcmBytes = if (durSec > 0) (durSec * outRate * ch * 2).toLong() else item.size * 10L
                // Audios that do not fit in memory (long audios, files of 100 MB and more) are decoded to a temporary file
                // in the private cache and encoded from there, so the length no longer matters.
                val big = pcmBytes > capacity
                val need = if (big) 24L * 1024 * 1024 else min(capacity, max(16L * 1024 * 1024, (pcmBytes * 1.3).toLong()))
                gate.acquire(need) { cancelled }
                var spill: File? = null
                var disk: com.multiaudio.editor.audio.DiskPcm? = null
                try {
                    val pcm: com.multiaudio.editor.audio.PcmSource
                    if (big) {
                        val sp = File(ctx.cacheDir, "conv_${System.nanoTime()}.pcm")
                        spill = sp
                        if (ctx.cacheDir.usableSpace < pcmBytes + 64L * 1024 * 1024) {
                            throw IllegalStateException(
                                "Not enough free storage on the phone to convert this long audio (about ${pcmBytes / 1048576 + 64} MB needed temporarily)."
                            )
                        }
                        java.io.BufferedOutputStream(java.io.FileOutputStream(sp), 1 shl 16).use { os ->
                            AudioDecoder.decodeToStream(ctx, uri, os, outRate, ch) { p ->
                                check()
                                partial[item.path] = p * 0.5f
                                publish(false)
                            }
                        }
                        val d = com.multiaudio.editor.audio.DiskPcm(sp, outRate, ch)
                        disk = d
                        pcm = d
                    } else {
                        pcm = AudioDecoder.decode(ctx, uri, capacity, {}, outRate) { p ->
                            partial[item.path] = p * 0.5f
                            check()
                            publish(false)
                        }
                    }
                    check()
                    val settings = ExportSettings(run.format, useBitrate, outRate, pcm.channels)
                    val baseName = item.name.substringBeforeLast('.', item.name)
                    val outName = "$baseName.${run.format.ext}"
                    val onProg: (Float) -> Unit = { p ->
                        check()
                        partial[item.path] = 0.5f + p * 0.5f
                        publish(false)
                    }
                    if (canOverwrite) {
                        val dir = src.parentFile ?: throw IOException("The folder of the audio was not found")
                        val tmp = File(dir, ".$baseName.${run.format.ext}.converting")
                        temp = tmp
                        AudioExporter.export(ctx, pcm, Uri.fromFile(tmp), settings, onProg)
                        val target = File(dir, outName)
                        if (target.exists() && !target.delete()) throw IOException("Could not replace $outName")
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                        temp = null
                        if (src.exists() && src.absolutePath != target.absolutePath) src.delete()
                        MediaScannerConnection.scanFile(ctx, arrayOf(target.absolutePath, src.absolutePath), null, null)
                        outMap[item.path] = recOut(OutFile(outName, target.length(), Uri.fromFile(target).toString()))
                    } else if (run.tree != null) {
                        val treeUri = Uri.parse(run.tree)
                        val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                        val doc = DocumentsContract.createDocument(ctx.contentResolver, parent, run.format.mime, outName)
                            ?: throw IOException("Could not create the file in the default folder")
                        createdDoc = doc
                        AudioExporter.export(ctx, pcm, doc, settings, onProg)
                        createdDoc = null
                        outMap[item.path] = recOut(OutFile(outName, sizeOf(ctx, doc), doc.toString()))
                    } else {
                        // no Default Storage Location chosen: Music/Multi Audio Editor (works with or without "Ask before saving")
                        val target = uniqueFile(fallbackDir(), outName)
                        tempFile = target
                        AudioExporter.export(ctx, pcm, Uri.fromFile(target), settings, onProg)
                        tempFile = null
                        MediaScannerConnection.scanFile(ctx, arrayOf(target.absolutePath), null, null)
                        outMap[item.path] = recOut(OutFile(target.name, target.length(), Uri.fromFile(target).toString()))
                    }
                } finally {
                    disk?.close()
                    spill?.let { runCatching { it.delete() } }
                    gate.release(need)
                }
                okCount.incrementAndGet()
                counted = true
            } catch (c: CancellationException) {
                // stopped by the user: not a failure
            } catch (t: Throwable) {
                ErrorLog.log("Convert: ${item.name}", t)
                val reason = when {
                    t is OutOfMemoryError -> "Not enough memory for this audio."
                    t is IllegalStateException && !t.message.isNullOrBlank() -> t.message!!
                    else -> t.message ?: t.javaClass.simpleName
                }
                failList += ConvFailure(item.name, reason)
                counted = true
            } finally {
                temp?.let { runCatching { it.delete() } }
                tempFile?.let { runCatching { it.delete() } }
                createdDoc?.let { d -> runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, d) } }
                partial.remove(item.path)
                if (counted) finished.incrementAndGet()
                publish(false)
            }
        }

        try {
            // all audios go into the pool in batch order and the workers never wait for the slowest audio of a batch,
            // so every core stays busy until the last audio
            val futures = ArrayList<java.util.concurrent.Future<*>>()
            for (batch in batches) for (item in batch) {
                futures += pool.submit(Runnable {
                    if (!cancelled) {
                        val bn = (batchOf[item.path] ?: 0) + 1
                        main.post { if (bn > batchNo) batchNo = bn }
                        work(item)
                    }
                })
            }
            for (f in futures) {
                try { f.get() } catch (_: Exception) {}
            }
        } finally {
            pool.shutdownNow()
        }

        val ok = okCount.get()
        val failedNow = failList.toList()
        val text = buildString {
            append(if (cancelled) "Conversion stopped. " else "Conversion finished. ")
            append("Converted $ok of $n audios")
            if (failedNow.isNotEmpty()) append(", ${failedNow.size} failed")
            append(".")
        }
        ErrorLog.result("Convert", ok > 0 || n == 0, (System.nanoTime() - t0) / 1_000_000, text)
        val outList = run.list.mapNotNull { outMap[it.path] }
        val doneSources = run.list.filter { outMap.containsKey(it.path) }.map { it.path }
        main.post {
            convertedSources = doneSources
            outputs = outList
            showResult = !cancelled && outList.isNotEmpty() && run.video == null
            finishedCount = if (cancelled) finishedCount else n
            failedCount = failedNow.size
            progress = if (cancelled) progress else 1f
            activeNames = emptyList()
            failures = failedNow
            summary = text
            running = false
            onTick?.invoke()
            onFinished?.invoke(text)
        }
    }
}
