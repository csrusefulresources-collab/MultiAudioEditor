package com.multiaudio.editor.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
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
import com.multiaudio.editor.MergeEngine
import com.multiaudio.editor.audio.ExportFormat
import com.multiaudio.editor.audio.FadePresets
import com.multiaudio.editor.audio.FilePlayer
import com.multiaudio.editor.audio.PlayItem
import com.multiaudio.editor.formatSize

// =====================================================================================================
// Merge screen (same layout as Convert, without format and bitrate)
// =====================================================================================================

@Composable
fun MergeScreen(vm: MainViewModel, onOpen: (Screen) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    remember { MergeEngine.init(ctx); ConvertEngine.init(ctx); 0 }

    var showAccess by remember { mutableStateOf(false) }
    var showChooseBy by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf(0) }   // 2 = notification permission, 4 = start

    fun afterAccess() {
        if (ConvertEngine.hasAccess(ctx)) showChooseBy = true
        else vm.showMessage("Access to the files was not allowed, so the audios cannot be listed.")
    }
    val allFilesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { afterAccess() }
    val legacyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { afterAccess() }
    val filesOnlyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        MergeEngine.addUris(ctx, uris)
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { stage = 4 }

    LaunchedEffect(stage) {
        when (stage) {
            2 -> {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                else stage = 4
            }
            4 -> {
                stage = 0
                val err = MergeEngine.prepare(ctx)
                if (err != null) vm.showMessage(err)
                else {
                    try {
                        ContextCompat.startForegroundService(
                            ctx, Intent(ctx, ConvertService::class.java).putExtra(ConvertService.EXTRA_MERGE, true)
                        )
                    } catch (t: Throwable) {
                        MergeEngine.abortPrepared()
                        vm.showMessage("The merge could not be started: ${t.message ?: t.javaClass.simpleName}")
                    }
                }
            }
        }
    }

    ScreenScaffold("Merge", vm, onBack) {
        val running = MergeEngine.running
        val items = MergeEngine.items

        // while merging, only the merging layout is shown
        if (running) {
            SectionTitle("Merging audios")
            Text(
                MergeEngine.stageText,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            ProgressCard("Progress", MergeEngine.progress)
            OutlinedButton(
                onClick = { MergeEngine.cancel() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Cancel") }
            return@ScreenScaffold
        }

        if (vm.viewRecent) {
            OutlinedButton(
                onClick = { onOpen(Screen.MERGE_RECENT) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("View Recent Files") }
        }
        SectionTitle("Choose Your Audios")
        Button(
            onClick = { if (ConvertEngine.hasAccess(ctx)) showChooseBy = true else showAccess = true },
            enabled = !running,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Choose") }

        if (items.isEmpty()) {
            Text("No audios chosen yet.")
        } else {
            Text(
                "${items.size} audios selected, ${formatSize(MergeEngine.totalBytes)}",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            OutlinedButton(
                onClick = { onOpen(Screen.MERGE_LIST) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("List") }
        }

        HorizontalDivider()

        CheckRow("Use only for merging", MergeEngine.mergeOnly) { MergeEngine.updateMergeOnly(it) }
        // Format | Bitrate | Sample Rate (left to right): the merged audio uses exactly these
        val mf = MergeEngine.format
        val formats = ExportFormat.values()
        val lossless = mf == ExportFormat.WAV || mf == ExportFormat.FLAC
        val rates = ConvertEngine.rateOptions(mf)
        val bitrates = ConvertEngine.bitrateOptions(mf, MergeEngine.sampleRate)
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SimpleCombo(
                "Format", formats.map { it.label }, mf.ordinal,
                { MergeEngine.updateFormat(formats[it]) }, Modifier.weight(1f)
            )
            if (!lossless) {
                SimpleCombo(
                    "Bitrate", bitrates.map { "$it kbps" }, bitrates.indexOf(MergeEngine.bitrate).coerceAtLeast(0),
                    { MergeEngine.updateBitrate(bitrates[it]) }, Modifier.weight(1f)
                )
            }
            // the sample rate is applied in both modes (a low rate such as 8000 Hz gives a smaller, lower quality file)
            SimpleCombo(
                "Sample Rate", rates.map { "$it Hz" }, rates.indexOf(MergeEngine.sampleRate).coerceAtLeast(0),
                { MergeEngine.updateSampleRate(rates[it]) }, Modifier.weight(1f)
            )
        }
        if (lossless) Text("Bitrate is not used by WAV and FLAC (lossless).", style = MaterialTheme.typography.bodySmall)
        if (MergeEngine.mergeOnly) {
            Text("The audios are only joined, no fades.", style = MaterialTheme.typography.bodySmall)
        }
        Text(
            if (vm.defaultFolderUri != null)
                "The merged audio is saved in the Default Storage Location of Settings (${vm.defaultFolderName}) as ${MergeEngine.format.label}, ${MergeEngine.sampleRate} Hz."
            else
                "The merged audio is saved in Music/Multi Audio Editor as ${MergeEngine.format.label}, ${MergeEngine.sampleRate} Hz.",
            style = MaterialTheme.typography.bodySmall
        )

        if (items.isNotEmpty() && !MergeEngine.mergeOnly) {
            SwitchRow("Use Fade In / Fade Out", MergeEngine.useFade) { if (!running) MergeEngine.updateUseFade(it) }
            if (MergeEngine.useFade) {
                SectionTitle("Fade Out")
                val outs = FadePresets.OUT
                SimpleCombo(
                    "Choose Fade Out", outs.map { it.name }, MergeEngine.fadeOutPreset,
                    { if (!running) MergeEngine.updateFadeOut(it) }, Modifier.fillMaxWidth()
                )
                SectionTitle("Fade In")
                val ins = FadePresets.IN
                SimpleCombo(
                    "Choose Fade In", ins.map { it.name }, MergeEngine.fadeInPreset,
                    { if (!running) MergeEngine.updateFadeIn(it) }, Modifier.fillMaxWidth()
                )
                Text(
                    "The end of each audio fades out and the start of the next audio fades in.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        HorizontalDivider()
        Button(
            onClick = {
                val err = MergeEngine.check(ctx)
                if (err != null) vm.showMessage(err) else stage = 2
            },
            enabled = !running && items.size >= 2,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        ) { Text("Merge") }

        if (running) {
            ProgressCard("Merging: ${MergeEngine.stageText}", MergeEngine.progress)
            OutlinedButton(
                onClick = { MergeEngine.cancel() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Cancel") }
            Text(
                "You can leave this screen or the app: the merge goes on in the background. You can also stop it from the notification.",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            MergeEngine.summary?.let {
                Text(it, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }

    if (showAccess) {
        AlertDialog(
            onDismissRequest = { showAccess = false },
            title = { Text("Allow access to files") },
            text = { Text("To list the folders and audios of your phone, Multi Audio Editor needs access to all files.") },
            confirmButton = {
                TextButton(onClick = {
                    showAccess = false
                    if (Build.VERSION.SDK_INT >= 30) {
                        val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                        try { allFilesLauncher.launch(i) }
                        catch (_: Exception) { allFilesLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                    } else {
                        legacyLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                    }
                }) { Text("Allow") }
            },
            dismissButton = { TextButton(onClick = { showAccess = false }) { Text("Cancel") } }
        )
    }

    if (showChooseBy) {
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
                        ConvertEngine.beginPick(true, MergeEngine.items)
                        ConvertEngine.openRoot(ConvertEngine.internalRoot(), "Internal Storage")
                        onOpen(Screen.CONVERT_BROWSER)
                    }
                    "SD Card" -> if (sd != null) {
                        ConvertEngine.beginPick(true, MergeEngine.items)
                        ConvertEngine.openRoot(sd, "SD Card")
                        onOpen(Screen.CONVERT_BROWSER)
                    }
                    else -> filesOnlyLauncher.launch(arrayOf("audio/*", "application/ogg"))
                }
            },
            onDismiss = { showChooseBy = false }
        )
    }

    // after the merge is finished: play the merged audio
    if (MergeEngine.showResult && !MergeEngine.running) {
        val res = MergeEngine.result
        if (res != null) {
            LaunchedEffect(res) {
                FilePlayer.open(ctx, listOf(PlayItem(res.name, Uri.parse(res.uri), res.size)), 0, autoPlay = false)
            }
            PlayerDialog(
                onClose = { MergeEngine.dismissResult() },
                shareDelete = true, onDeleted = { MergeEngine.dismissResult() }
            )
        }
    }
}

// =====================================================================================================
// List of the audios to merge: tap = play, long-press (or the Actions menu of the screen reader) = Move / Remove / Close
// =====================================================================================================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MergeListScreen(vm: MainViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    val listState = rememberLazyListState()
    val list = MergeEngine.items

    var menuFor by remember { mutableStateOf<ConvItem?>(null) }
    var moving by remember { mutableStateOf<ConvItem?>(null) }
    var removing by remember { mutableStateOf<ConvItem?>(null) }
    var playing by remember { mutableStateOf(false) }
    var scrollTo by remember { mutableStateOf(-1) }

    LaunchedEffect(scrollTo) {
        if (scrollTo >= 0) {
            // header item + the moved audio: the list keeps the moved audio in view
            listState.scrollToItem(scrollTo + 1)
            scrollTo = -1
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Audios to Merge (${list.size})", modifier = Modifier.semantics { heading() }) },
                navigationIcon = { TextButton(onClick = onClose) { Text("Close") } }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { pad ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text(
                    "Total: ${list.size} audios, ${formatSize(MergeEngine.totalBytes)}. The audios are merged in this order. " +
                        "Tap an audio to play it. Double-tap and hold an audio for Move, Remove and Close.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            if (list.isEmpty()) item { Text("The list is empty.") }
            itemsIndexed(list, key = { _, a -> a.path }) { idx, a ->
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
                            onLongClickLabel = "Options",
                            onLongClick = { menuFor = a }
                        )
                        .semantics {
                            contentDescription = "${a.name}, ${formatSize(a.size)}, position ${idx + 1} of ${list.size}"
                            customActions = listOf(
                                CustomAccessibilityAction("Move") { moving = a; true },
                                CustomAccessibilityAction("Remove") { removing = a; true },
                                CustomAccessibilityAction("Close") { onClose(); true }
                            )
                        }
                ) {
                    androidx.compose.foundation.layout.Column(Modifier.padding(12.dp)) {
                        Text("${idx + 1}. ${a.name}", style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(formatSize(a.size), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }

    // long-press menu: audio name, then Move, Remove, Close
    menuFor?.let { a ->
        ChoiceDialog(
            title = a.name,
            options = listOf("Move", "Remove", "Close"),
            onPick = { i ->
                menuFor = null
                when (i) {
                    0 -> moving = a
                    1 -> removing = a
                    else -> onClose()      // Close: leave the list and go back to the Merge page
                }
            },
            onDismiss = { menuFor = null }
        )
    }

    // Move Position 1, 2, 3 ... for the audios that are in the list now
    moving?.let { a ->
        val cur = list.indexOfFirst { it.path == a.path }
        ChoiceDialog(
            title = "Move ${a.name}",
            options = list.indices.map { "Move Position ${it + 1}" + if (it == cur) " (current)" else "" },
            onPick = { i ->
                moving = null
                if (i != cur) {
                    MergeEngine.move(a.path, i + 1)
                    scrollTo = i
                    vm.showMessage("Moved to position ${i + 1}.")
                }
            },
            onDismiss = { moving = null }
        )
    }

    removing?.let { a ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove audio") },
            text = { Text("Remove ${a.name} from the list? The audio itself is not deleted.") },
            confirmButton = {
                TextButton(onClick = { MergeEngine.remove(a.path); removing = null; vm.showMessage("Removed.") }) { Text("Yes") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("No") } }
        )
    }

    if (playing) {
        PlayerDialog(onClose = {
            playing = false
            if (list.size <= 1) onClose()
        })
    }
}
