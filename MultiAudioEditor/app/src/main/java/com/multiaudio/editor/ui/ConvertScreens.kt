package com.multiaudio.editor.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.multiaudio.editor.ConvItem
import com.multiaudio.editor.ConvertEngine
import com.multiaudio.editor.ConvertService
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.audio.ExportFormat
import com.multiaudio.editor.audio.FilePlayer
import com.multiaudio.editor.audio.PlayItem
import com.multiaudio.editor.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Shows the messages of the converter (the snackbar of the screen it is on). */
@Composable
private fun ConvertNoticeEffect(vm: MainViewModel) {
    LaunchedEffect(ConvertEngine.notice) {
        ConvertEngine.notice?.let {
            vm.showMessage(it)
            ConvertEngine.notice = null
        }
    }
}

// =====================================================================================================
// Convert screen
// =====================================================================================================

@Composable
fun ConvertScreen(vm: MainViewModel, onOpen: (Screen) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    remember { ConvertEngine.init(ctx); 0 }
    ConvertNoticeEffect(vm)

    var showAccess by remember { mutableStateOf(false) }
    var showChooseBy by remember { mutableStateOf(false) }
    var showOverwriteConfirm by remember { mutableStateOf(false) }
    var showBattery by remember { mutableStateOf(false) }
    var batteryAsked by rememberSaveable { mutableStateOf(false) }
    // start sequence: 2 = notifications permission, 3 = battery permission, 4 = start the service
    var stage by remember { mutableIntStateOf(0) }

    fun afterAccess() {
        if (ConvertEngine.hasAccess(ctx)) showChooseBy = true
        else vm.showMessage("Access to the files was not allowed, so the audios cannot be listed.")
    }

    val allFilesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { afterAccess() }
    val legacyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { afterAccess() }
    val filesOnlyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        ConvertEngine.selectUris(ctx, uris)
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { stage = 3 }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { stage = 4 }

    LaunchedEffect(stage) {
        when (stage) {
            2 -> {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else stage = 3
            }
            3 -> {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(ctx.packageName) && !batteryAsked) {
                    batteryAsked = true
                    showBattery = true
                    stage = 30            // waiting for the answer of the dialog
                } else stage = 4
            }
            4 -> {
                stage = 0
                val err = ConvertEngine.prepare(ctx)
                if (err != null) {
                    vm.showMessage(err)
                } else {
                    try {
                        ContextCompat.startForegroundService(ctx, Intent(ctx, ConvertService::class.java))
                    } catch (t: Throwable) {
                        ConvertEngine.abortPrepared()
                        vm.showMessage("The conversion could not be started: ${t.message ?: t.javaClass.simpleName}")
                    }
                }
            }
        }
    }

    fun onChoose() {
        if (ConvertEngine.hasAccess(ctx)) showChooseBy = true else showAccess = true
    }

    fun onConvert() {
        val err = ConvertEngine.check(ctx)
        if (err != null) { vm.showMessage(err); return }
        if (ConvertEngine.overwrite) showOverwriteConfirm = true else stage = 2
    }

    ScreenScaffold("Convert", vm, onBack) {
        val running = ConvertEngine.running
        val items = ConvertEngine.items

        // while converting, only the converting layout is shown
        if (running) {
            val many = ConvertEngine.total > 1
            SectionTitle(if (ConvertEngine.videoOut) (if (many) "Converting videos" else "Converting video") else if (many) "Converting audios" else "Converting audio")
            if (many) {
                Text(
                    "${minOf(ConvertEngine.finishedCount + 1, ConvertEngine.total)} of ${ConvertEngine.total}",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            // one element per audio, so a swipe reads the next name
            ConvertEngine.activeNames.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
            ProgressCard("Progress", ConvertEngine.progress)
            OutlinedButton(
                onClick = { ConvertEngine.cancel() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Cancel") }
            return@ScreenScaffold
        }

        if (vm.viewRecent) {
            OutlinedButton(
                onClick = { onOpen(Screen.CONVERT_RECENT) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("View Recent Files") }
        }
        val videoOut = ConvertEngine.videoOut
        val noun = if (videoOut) "video" else "audio"
        SectionTitle(if (ConvertEngine.videoMode) "Choose Your Videos" else "Choose Your Audios")
        if (ConvertEngine.appVideo) {
            // Video Mode: unticked = video to video, ticked = the sound of the videos is saved as audio
            CheckRow("Video to Audio", ConvertEngine.toAudio) { if (!running) ConvertEngine.toAudio = it }
            Text(
                if (ConvertEngine.toAudio) "The videos are converted to audio files."
                else "The videos are converted to videos: choose the video format, resolution and frame rate below.",
                style = MaterialTheme.typography.bodySmall
            )
        } else Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(
                    value = ConvertEngine.videoMode, role = Role.Switch,
                    onValueChange = { ConvertEngine.videoMode = it; ConvertEngine.clearAll() }
                )
        ) {
            Text("Switch Video to Audio", modifier = Modifier.weight(1f))
            Switch(checked = ConvertEngine.videoMode, onCheckedChange = null)
        }
        Button(
            onClick = { onChoose() },
            enabled = !running,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Choose") }

        if (items.isEmpty()) {
            Text(if (ConvertEngine.videoMode) "No videos chosen yet." else "No audios chosen yet.")
        } else {
            Text(
                "${items.size} ${if (ConvertEngine.videoMode) "videos" else "audios"} selected, ${formatSize(ConvertEngine.totalBytes)}",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            OutlinedButton(
                onClick = { onOpen(Screen.CONVERT_LIST) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("List") }
        }

        HorizontalDivider()

        if (videoOut) {
            val vfs = com.multiaudio.editor.audio.VideoTranscoder.availableFormats()
            SimpleCombo(
                "Choose Video Format", vfs.map { it.label }, vfs.indexOf(ConvertEngine.vFormat).coerceAtLeast(0),
                { if (!running) ConvertEngine.updateVFormat(vfs[it]) }, Modifier.fillMaxWidth()
            )
            val hs = com.multiaudio.editor.audio.VideoTranscoder.HEIGHTS
            SimpleCombo(
                "Choose Resolution", hs.map { com.multiaudio.editor.audio.VideoTranscoder.heightLabel(it) }, hs.indexOf(ConvertEngine.vHeight).coerceAtLeast(0),
                { if (!running) ConvertEngine.updateVHeight(hs[it]) }, Modifier.fillMaxWidth()
            )
            val fs = com.multiaudio.editor.audio.VideoTranscoder.FPS
            SimpleCombo(
                "Choose Frame Rate", fs.map { com.multiaudio.editor.audio.VideoTranscoder.fpsLabel(it) }, fs.indexOf(ConvertEngine.vFps).coerceAtLeast(0),
                { if (!running) ConvertEngine.updateVFps(fs[it]) }, Modifier.fillMaxWidth()
            )
            val bs = com.multiaudio.editor.audio.VideoTranscoder.BITRATES
            SimpleCombo(
                "Choose Video Bitrate", bs.map { com.multiaudio.editor.audio.VideoTranscoder.bitrateLabel(it) }, bs.indexOf(ConvertEngine.vBitrate).coerceAtLeast(0),
                { if (!running) ConvertEngine.updateVBitrate(bs[it]) }, Modifier.fillMaxWidth()
            )
            Text(
                "The resolution is the short side of the picture (it is never enlarged). The sound is kept as it is. " +
                    "The video is converted by the processor, so long or HD videos take time.",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
        val formats = ExportFormat.values()
        SimpleCombo(
            "Choose Format", formats.map { it.label }, ConvertEngine.format.ordinal,
            { if (!running) ConvertEngine.updateFormat(formats[it]) }, Modifier.fillMaxWidth()
        )
        val f = ConvertEngine.format
        val lossless = f == ExportFormat.WAV || f == ExportFormat.FLAC
        val bitrates = ConvertEngine.bitrateOptions(f, ConvertEngine.sampleRate)
        CheckRow("Use only for conversion", ConvertEngine.convOnly) { if (!running) ConvertEngine.updateConvOnly(it) }
        if (ConvertEngine.convOnly) {
            Text(
                "Only the format changes. The sample rate stays the same as the audio and the bitrate stays at 128 kbps.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (!ConvertEngine.convOnly && !lossless) {
            SimpleCombo(
                "Choose Bitrate", bitrates.map { "$it kbps" },
                bitrates.indexOf(ConvertEngine.bitrate).coerceAtLeast(0),
                { if (!running) ConvertEngine.updateBitrate(bitrates[it]) }, Modifier.fillMaxWidth()
            )
        }
        val rates = ConvertEngine.rateOptions(f)
        if (!ConvertEngine.convOnly) {
            SimpleCombo(
                "Choose Sample Rate", rates.map { "$it Hz" }, rates.indexOf(ConvertEngine.sampleRate).coerceAtLeast(0),
                { if (!running) ConvertEngine.updateSampleRate(rates[it]) }, Modifier.fillMaxWidth()
            )
        }
        if (!ConvertEngine.convOnly && lossless) {
            Text("Bitrate is not used by WAV and FLAC (lossless).", style = MaterialTheme.typography.bodySmall)
        }
        if (f == ExportFormat.OGG || f == ExportFormat.OPUS) {
            Text("OGG and Opus are saved as Opus audio and need Android 10 or newer.", style = MaterialTheme.typography.bodySmall)
        }
        }

        CheckRow("Overwrite All Files and Folders", ConvertEngine.overwrite) { if (!running) ConvertEngine.updateOverwrite(it) }
        Text(
            if (ConvertEngine.overwrite)
                "Each converted $noun is saved in its own folder and replaces the original $noun."
            else if (vm.defaultFolderUri != null)
                "Converted ${noun}s are saved in the Default Storage Location of Settings (${vm.defaultFolderName})."
            else
                if (videoOut) "Converted videos are saved in Movies/Multi Video Editor." else "Converted audios are saved in Music/Multi Audio Editor.",
            style = MaterialTheme.typography.bodySmall
        )

        HorizontalDivider()
        Button(
            onClick = { onConvert() },
            enabled = !running && items.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        ) { Text("Convert") }

        if (running) {
            val title = (if (videoOut) "Converted Videos: " else "Converted Audios: ") + "${ConvertEngine.finishedCount} of ${ConvertEngine.total}" +
                if (ConvertEngine.batchTotal > 1) " (batch ${ConvertEngine.batchNo} of ${ConvertEngine.batchTotal})" else ""
            ProgressCard(title, ConvertEngine.progress)
            if (ConvertEngine.activeNames.isNotEmpty()) {
                Text("Now: " + ConvertEngine.activeNames.joinToString(", "), style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(
                onClick = { ConvertEngine.cancel() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Cancel") }
            Text(
                "You can leave this screen or the app: the conversion goes on in the background. " +
                    "You can also stop it from the notification.",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            ConvertEngine.summary?.let { text ->
                Text(text, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                ConvertEngine.failures.take(20).forEach {
                    Text("${it.name}: ${it.reason}", style = MaterialTheme.typography.bodySmall)
                }
                if (ConvertEngine.failures.size > 20) {
                    Text("... and ${ConvertEngine.failures.size - 20} more.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (showAccess) {
        AlertDialog(
            onDismissRequest = { showAccess = false },
            title = { Text("Allow access to files") },
            text = {
                Text(
                    "To list the folders and audios of your phone and to save the converted audios next to the originals, " +
                        "Multi Audio Editor needs access to all files."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showAccess = false
                    if (Build.VERSION.SDK_INT >= 30) {
                        val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                        try {
                            allFilesLauncher.launch(i)
                        } catch (_: Exception) {
                            allFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        }
                    } else {
                        legacyLauncher.launch(
                            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        )
                    }
                }) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { showAccess = false }) { Text("Cancel") } }
        )
    }

    if (showChooseBy) {
        // the SD Card entry only exists when the phone has an SD card
        val sd = remember(showChooseBy) { ConvertEngine.sdCardRoot(ctx) }
        val labels = buildList {
            add("Internal Storage")
            if (sd != null) add("SD Card")
            add("Choose Files Only")
        }
        ChoiceDialog(
            title = "Choose By",
            options = labels,
            onPick = { i ->
                showChooseBy = false
                when (labels[i]) {
                    "Internal Storage" -> {
                        ConvertEngine.openRoot(ConvertEngine.internalRoot(), "Internal Storage")
                        onOpen(Screen.CONVERT_BROWSER)
                    }
                    "SD Card" -> if (sd != null) {
                        ConvertEngine.openRoot(sd, "SD Card")
                        onOpen(Screen.CONVERT_BROWSER)
                    }
                    else -> filesOnlyLauncher.launch((if (ConvertEngine.videoMode) arrayOf("video/*") else arrayOf("audio/*", "application/ogg")))
                }
            },
            onDismiss = { showChooseBy = false }
        )
    }

    // after the whole conversion is finished: play the converted audios
    if (ConvertEngine.showResult && !ConvertEngine.running) {
        val outs = ConvertEngine.outputs
        LaunchedEffect(outs) {
            FilePlayer.open(ctx, outs.map { PlayItem(it.name, android.net.Uri.parse(it.uri), it.size) }, 0, autoPlay = false)
        }
        PlayerDialog(
            onClose = { ConvertEngine.dismissResult() }, showTotal = true,
            shareDelete = true, onDeleted = { ConvertEngine.removeOutput(it.uri.toString()) }
        )
    }

    if (showOverwriteConfirm) {
        AlertDialog(
            onDismissRequest = { showOverwriteConfirm = false },
            title = { Text("Replace the original audios?") },
            text = {
                Text(
                    "Overwrite All Files and Folders is on. After each conversion, the converted audio replaces the original " +
                        "in its folder. This cannot be undone."
                )
            },
            confirmButton = { TextButton(onClick = { showOverwriteConfirm = false; stage = 2 }) { Text("Convert") } },
            dismissButton = { TextButton(onClick = { showOverwriteConfirm = false }) { Text("Cancel") } }
        )
    }

    if (showBattery) {
        AlertDialog(
            onDismissRequest = { showBattery = false; stage = 4 },
            title = { Text("Keep converting in the background") },
            text = {
                Text(
                    "To keep converting when the app is not open, allow Multi Audio Editor to run in the background " +
                        "without battery restrictions."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showBattery = false
                    try {
                        batteryLauncher.launch(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                        )
                    } catch (_: Exception) {
                        stage = 4
                    }
                }) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { showBattery = false; stage = 4 }) { Text("Not now") } }
        )
    }
}

// =====================================================================================================
// Folder browser
// =====================================================================================================

private enum class SortBy(val label: String) {
    NAME_AZ("A-Z"),
    NAME_ZA("Z-A"),
    NEWEST("Modify Newest first"),
    OLDEST("Modify Oldest first"),
    SMALL("Small"),
    LARGE("Large")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConvertBrowserScreen(vm: MainViewModel, onBack: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    ConvertNoticeEffect(vm)

    val root = ConvertEngine.browseRoot
    val dir = ConvertEngine.browseDir
    if (root == null || dir == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val isRoot = ConvertEngine.atRoot()
    val sorts = SortBy.values()

    var query by remember(dir.absolutePath) { mutableStateOf("") }
    var sortIndex by remember { mutableIntStateOf(0) }
    var listing by remember(dir.absolutePath) { mutableStateOf<ConvertEngine.Listing?>(null) }
    LaunchedEffect(dir.absolutePath) {
        listing = null
        listing = withContext(Dispatchers.IO) { ConvertEngine.list(dir, isRoot) }
    }

    val sort = sorts[sortIndex]
    val shown = remember(listing, query, sortIndex) {
        val l = listing
        if (l == null) null
        else {
            val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
            fun ok(f: File): Boolean {
                if (words.isEmpty()) return true
                val n = f.name.lowercase()
                return words.all { n.contains(it) }
            }
            val folders = l.folders.filter { ok(it) }
            val files = l.files.filter { ok(it) }
            val byName = compareBy<File, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            ConvertEngine.Listing(
                when (sort) {
                    SortBy.NAME_ZA -> folders.sortedWith(byName.reversed())
                    SortBy.NEWEST -> folders.sortedByDescending { it.lastModified() }
                    SortBy.OLDEST -> folders.sortedBy { it.lastModified() }
                    else -> folders.sortedWith(byName)
                },
                when (sort) {
                    SortBy.NAME_AZ -> files.sortedWith(byName)
                    SortBy.NAME_ZA -> files.sortedWith(byName.reversed())
                    SortBy.NEWEST -> files.sortedByDescending { it.lastModified() }
                    SortBy.OLDEST -> files.sortedBy { it.lastModified() }
                    SortBy.SMALL -> files.sortedBy { it.length() }
                    SortBy.LARGE -> files.sortedByDescending { it.length() }
                }
            )
        }
    }

    fun goBack() { if (!ConvertEngine.up()) onBack() }
    BackHandler(enabled = true) { goBack() }

    val folderName = if (isRoot) ConvertEngine.browseRootLabel else dir.name
    val anySelected = ConvertEngine.items.isNotEmpty() || ConvertEngine.scanning.isNotEmpty()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(folderName, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
                navigationIcon = { TextButton(onClick = { goBack() }) { Text("Back") } }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Selected: ${ConvertEngine.items.size} audios, ${formatSize(ConvertEngine.totalBytes)}",
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                    Button(
                        onClick = {
                            // Done works like choosing the folder: inside a folder with nothing ticked, that folder is chosen
                            if (!isRoot && ConvertEngine.items.isEmpty() && ConvertEngine.scanning.isEmpty()) {
                                ConvertEngine.toggleFolder(dir)
                            }
                            onBack()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Done") }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text(folderName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                SimpleCombo(
                    "Sort By", sorts.map { it.label }, sortIndex, { sortIndex = it }, Modifier.fillMaxWidth()
                )
            }
            // the main storage screen has no Select All / Clear All; they exist inside the folders
            if (!isRoot) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { shown?.let { ConvertEngine.selectFiles(it.files) } },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Select All") }
                        // Clear All only appears once something is selected
                        if (anySelected) {
                            OutlinedButton(
                                onClick = { ConvertEngine.clearAll() },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) { Text("Clear All") }
                        }
                    }
                }
            }
            item {
                Text(
                    "Folders selected: ${ConvertEngine.folderCount} of ${ConvertEngine.MAX_FOLDERS}. " +
                        "Tick a folder to select all audios inside it, or open it to choose single audios.",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            val s = shown
            if (s == null) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            } else {
                if (s.folders.isEmpty() && s.files.isEmpty()) {
                    item { Text(if (query.isBlank()) "No folders or audios here." else "Nothing found for this search.") }
                }
                items(s.folders, key = { "d:" + it.absolutePath }) { d ->
                    FolderRow(d) { ConvertEngine.enter(d) }
                }
                items(s.files, key = { "f:" + it.absolutePath }) { f ->
                    FileRow(f)
                }
            }
        }
    }
}

@Composable
private fun FolderRow(dir: File, onOpen: () -> Unit) {
    val picked = ConvertEngine.isFolderPicked(dir.absolutePath)
    val busy = dir.absolutePath in ConvertEngine.scanning
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // tick / untick the whole folder
        Row(
            Modifier
                .heightIn(min = 56.dp)
                .toggleable(value = picked, role = Role.Checkbox, onValueChange = { ConvertEngine.toggleFolder(dir) })
                .semantics { contentDescription = "Select folder ${dir.name}" + if (busy) ", scanning" else "" },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = picked, onCheckedChange = null)
        }
        // opening the folder
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClickLabel = "Open folder", onClick = onOpen)
                .semantics { contentDescription = "Open folder ${dir.name}" }
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(dir.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (busy) "Scanning..." else "Folder", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun FileRow(file: File) {
    val picked = file.absolutePath in ConvertEngine.pickedPaths
    val date = remember(file.absolutePath) { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(file.lastModified())) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = picked, role = Role.Checkbox, onValueChange = { ConvertEngine.toggleFile(file) })
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = picked, onCheckedChange = null)
        Column(Modifier.padding(start = 8.dp)) {
            Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${formatSize(file.length())}, $date", style = MaterialTheme.typography.bodySmall)
        }
    }
}

// =====================================================================================================
// List of the selected audios
// =====================================================================================================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ConvertListScreen(vm: MainViewModel, onClose: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    val ctx = LocalContext.current
    var removing by remember { mutableStateOf<ConvItem?>(null) }
    var playing by remember { mutableStateOf(false) }
    val list = ConvertEngine.items

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Selected Audios (${list.size})", modifier = Modifier.semantics { heading() }) },
                // Close is at the top-left
                navigationIcon = { TextButton(onClick = onClose) { Text("Close") } }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text(
                    "Total: ${list.size} audios, ${formatSize(ConvertEngine.totalBytes)}. " +
                        "Tap an audio to play it. Double-tap and hold an audio to remove it from the list.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (list.isEmpty()) item { Text("The list is empty.") }
            itemsIndexed(list, key = { _, it -> it.path }) { idx, it0 ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClickLabel = "Play",
                            onClick = {
                                FilePlayer.open(
                                    ctx, list.map { PlayItem(it.name, FilePlayer.uriOf(it.path, it.uri), it.size) }, idx
                                )
                                playing = true
                            },
                            onLongClickLabel = "Remove from the list",
                            onLongClick = { removing = it0 }
                        )
                        .semantics {
                            customActions = listOf(CustomAccessibilityAction("Remove from the list") { removing = it0; true })
                        }
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(it0.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(formatSize(it0.size), style = MaterialTheme.typography.bodyMedium)
                        Text(if (it0.uri != null) "Chosen with the file picker" else it0.folder, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    if (playing) {
        PlayerDialog(onClose = {
            playing = false
            // with only one audio, Close goes back to the converter
            if (list.size <= 1) onClose()
        })
    }

    removing?.let { item ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove audio") },
            text = { Text("Remove ${item.name} from the list? The audio itself is not deleted.") },
            confirmButton = {
                TextButton(onClick = { ConvertEngine.removeItem(item.path); removing = null; vm.showMessage("Removed.") }) { Text("Yes") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("No") } }
        )
    }
}
