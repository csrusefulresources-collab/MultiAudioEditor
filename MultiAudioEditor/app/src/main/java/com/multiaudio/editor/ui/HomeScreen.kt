package com.multiaudio.editor.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiaudio.editor.HomeLayout
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.SaveScope
import com.multiaudio.editor.audio.RecState
import com.multiaudio.editor.audio.RecorderEngine
import com.multiaudio.editor.formatDuration

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(vm: MainViewModel, onOpen: (Screen) -> Unit) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var closeIndex by remember { mutableStateOf<Int?>(null) }
    var showSaveChoice by remember { mutableStateOf(false) }
    var showSplitChoice by remember { mutableStateOf(false) }

    // Split Audio Part by Part: a folder is needed (the default folder is used when Ask before saving is off)
    val partsFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.savePartsToFolder(uri.toString())
    }

    MessageEffect(vm, snackbar)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }
        vm.importAudios(uris)
    }

    // Used only when "Ask before saving" is on
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(vm.saveMime)
    ) { uri -> if (uri != null) vm.saveTo(uri) }

    // buttons that are shown now (Settings is always there), in their order
    val shownIds = vm.homeOrder.filter { id ->
        id == HomeLayout.SETTINGS || (id !in vm.homeHidden && when (id) {
            "recent" -> vm.viewRecent
            "save" -> vm.showSave
            // Video Mode: no recorder / merge (they work on audio files); the slideshow button is only there
            "recorder", "merge" -> !vm.videoMode
            "slideshow" -> vm.videoMode
            else -> true
        })
    }
    val homeRows = HomeLayout.rows(shownIds)
    var moveFor by remember { mutableStateOf<String?>(null) }

    fun open(s: Screen) {
        if (vm.selectedAudio == null) vm.showMessage(if (vm.videoMode) "Select a video from the list first." else "Select an audio from the list first.") else onOpen(s)
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(if (vm.videoMode) "Multi Video Editor" else "Multi Audio Editor", fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() }) }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // The buttons: shown / hidden and their order come from Settings > Home Screen. Long press (or the Actions
            // menu of a screen reader) on a button: Move to Position 1, 2, 3 ...
            homeRows.forEach { row ->
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { it ->
                            val busy = vm.isBusy
                            when (it.id) {
                                "import" -> HomeBtn(it, enabled = !busy, label = if (vm.videoMode) "Multiple Import Videos" else null, onMove = { moveFor = it.id }) {
                                    if (vm.canImportMore()) picker.launch(if (vm.videoMode) arrayOf("video/*") else arrayOf("audio/*", "video/*", "application/ogg"))
                                    else vm.showMessage("You can import a maximum of ${MainViewModel.MAX_AUDIOS} audios.")
                                }
                                "recent" -> HomeBtn(it, enabled = !busy, onMove = { moveFor = it.id }) { onOpen(Screen.RECENT_FILES) }
                                "save" -> HomeBtn(it, enabled = !busy, onMove = { moveFor = it.id }) { showSaveChoice = true }
                                // Undo / Redo: disabled with 0 steps, active from 1 step (also for a recovered audio)
                                "undo" -> HomeBtn(
                                    it, enabled = vm.selectedAudio != null && vm.undoCount > 0 && !busy,
                                    description = "Undo, ${vm.undoCount} steps available", onMove = { moveFor = it.id }
                                ) { vm.undo() }
                                "redo" -> HomeBtn(
                                    it, enabled = vm.selectedAudio != null && vm.redoCount > 0 && !busy,
                                    description = "Redo, ${vm.redoCount} steps available", onMove = { moveFor = it.id }
                                ) { vm.redo() }
                                "selection" -> HomeBtn(it, onMove = { moveFor = it.id }) { open(Screen.SELECTION) }
                                "edit" -> HomeBtn(it, onMove = { moveFor = it.id }) { open(Screen.EDIT) }
                                "effects" -> HomeBtn(it, onMove = { moveFor = it.id }) { open(Screen.EFFECTS) }
                                "removesilence" -> HomeBtn(it, onMove = { moveFor = it.id }) { open(Screen.SILENCE_REMOVE) }
                                "splitaudios" -> HomeBtn(it, onMove = { moveFor = it.id }) { open(Screen.SPLIT_AUDIOS) }
                                "recorder" -> HomeBtn(it, onMove = { moveFor = it.id }) { onOpen(Screen.RECORDER) }
                                "convert" -> HomeBtn(it, onMove = { moveFor = it.id }) {
                                    // Video Mode: the converter lists videos and converts them to audio formats
                                    if (vm.videoMode && !com.multiaudio.editor.ConvertEngine.videoMode) {
                                        com.multiaudio.editor.ConvertEngine.videoMode = true
                                        com.multiaudio.editor.ConvertEngine.clearAll()
                                    }
                                    onOpen(Screen.CONVERT)
                                }
                                "merge" -> HomeBtn(it, onMove = { moveFor = it.id }) { onOpen(Screen.MERGE) }
                                "videomode" -> HomeBtn(it, enabled = !busy, label = if (vm.videoMode) "Switch to Audio Mode" else null, onMove = { moveFor = it.id }) { vm.switchVideoMode(!vm.videoMode) }
                                "slideshow" -> HomeBtn(it, enabled = !busy, onMove = { moveFor = it.id }) { onOpen(Screen.VIDEO_SLIDESHOW) }
                                HomeLayout.SETTINGS -> HomeBtn(it, onMove = { moveFor = it.id }) { onOpen(Screen.SETTINGS) }
                                "play1" -> HomeBtn(it, onMove = { moveFor = it.id }) { vm.play1() }
                                "play2" -> HomeBtn(it, onMove = { moveFor = it.id }) { vm.play2() }
                                "play3" -> HomeBtn(it, onMove = { moveFor = it.id }) { vm.play3() }
                                "stop" -> HomeBtn(it, onMove = { moveFor = it.id }) { vm.stopAllPlayback() }
                            }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (RecorderEngine.state != RecState.IDLE) {
                        Text(
                            (if (RecorderEngine.state == RecState.PAUSED) "Recording paused: " else "Recording: ") +
                                formatDuration(RecorderEngine.elapsedMs) + ". Open Recorder to pause or stop.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (vm.isPlaying) {
                        Text("Playing: ${formatDuration(vm.positionMs)}", style = MaterialTheme.typography.bodySmall)
                    } else if (vm.isPreviewPlaying) {
                        Text("Preview is playing...", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // Import / Save progress (with percentage) or generic busy bar
            if (!vm.importing && vm.isBusy && !vm.exporting) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(vm.busyText, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // Heading + list only when something is imported
            if (vm.audios.isNotEmpty()) {
                item {
                    Text(
                        (if (vm.videoMode) "Imported Videos" else "Imported Audios") + " (${vm.audios.size}/${MainViewModel.MAX_AUDIOS})",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading() }
                    )
                }
                itemsIndexed(vm.audios) { index, audio ->
                    val sel = vm.selectedIndex == index
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClickLabel = "Select audio",
                                onClick = { vm.selectAudio(index) },
                                onLongClickLabel = "Close audio",
                                onLongClick = { closeIndex = index }
                            )
                            .semantics { selected = sel },
                        border = if (sel) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
                        colors = CardDefaults.cardColors(
                            containerColor = if (sel) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(audio.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("Duration: ${formatDuration(audio.durationMs)}", style = MaterialTheme.typography.bodyMedium)
                            if (sel) {
                                Text("Selected", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }

    if (vm.exporting) {
        val p = vm.exportProgress.coerceIn(0f, 1f)
        val pct = (p * 100).toInt()
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Saving audio") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        vm.exportStatus,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "$pct%",
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics {
                            contentDescription = "Saving progress ${pct / 10 * 10} percent"
                            liveRegion = LiveRegionMode.Polite
                        }
                    )
                }
            },
            confirmButton = { TextButton(onClick = { vm.cancelExport() }) { Text("Cancel") } }
        )
    }

    if (showSaveChoice) {
        ChoiceDialog(
            title = "Save",
            // "Save Selection" (the collected parts) only exists while the split list has parts
            options = if (vm.splitParts.isNotEmpty()) listOf("Save Selected Audio", "Save Full Audio", "Save Selection")
            else listOf("Save Selected Audio", "Save Full Audio"),
            onPick = { i ->
                showSaveChoice = false
                if (i >= 2) { showSplitChoice = true; return@ChoiceDialog }
                val scope = when (i) { 0 -> SaveScope.SELECTION; else -> SaveScope.FULL }
                if (vm.beginSave(scope)) {
                    // Ask before saving ON: the user chooses the folder / name; OFF: default folder
                    if (vm.askBeforeSaving) saveLauncher.launch(vm.suggestedSaveName())
                    else vm.saveToDefaultFolder()
                }
            },
            onDismiss = { showSaveChoice = false }
        )
    }

    if (showSplitChoice) {
        ChoiceDialog(
            title = "Save Selection (${vm.splitParts.size} parts)",
            options = listOf("Save Selection as One Audio (all parts joined)", "Save Selection Part by Part (one file per part)"),
            onPick = { i ->
                showSplitChoice = false
                if (i == 0) {
                    if (vm.beginSave(SaveScope.SPLIT)) {
                        if (vm.askBeforeSaving) saveLauncher.launch(vm.suggestedSaveName())
                        else vm.saveToDefaultFolder()
                    }
                } else if (vm.askBeforeSaving || vm.defaultFolderUri == null) {
                    partsFolderPicker.launch(null)
                } else {
                    vm.savePartsToFolder(vm.defaultFolderUri)
                }
            },
            onDismiss = { showSplitChoice = false }
        )
    }

    moveFor?.let { id ->
        val item = HomeLayout.item(id)
        if (item != null && id in shownIds) {
            MovePositionDialog(
                title = "Move ${item.label}", count = shownIds.size, current = shownIds.indexOf(id) + 1,
                onPick = { pos -> moveFor = null; vm.moveHomeItem(id, shownIds, pos) },
                onDismiss = { moveFor = null }
            )
        } else moveFor = null
    }

    closeIndex?.let { idx ->
        AlertDialog(
            onDismissRequest = { closeIndex = null },
            title = { Text("Close audio") },
            text = { Text("Are you sure you want to close this audio?") },
            confirmButton = { TextButton(onClick = { vm.closeAudio(idx); closeIndex = null }) { Text("Yes") } },
            dismissButton = { TextButton(onClick = { closeIndex = null }) { Text("No") } }
        )
    }
}

/** A Home button: tap = its action, long press (or the "Move" action of a screen reader) = Move to Position. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.HomeBtn(
    item: HomeLayout.Item,
    enabled: Boolean = true,
    description: String? = null,
    label: String? = null,
    onMove: () -> Unit,
    onClick: () -> Unit
) {
    val filled = item.filled
    val container = if (filled) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent
    val content = if (filled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
    val fade = if (enabled) 1f else 0.38f
    androidx.compose.material3.Surface(
        modifier = Modifier
            .weight(item.weight)
            .heightIn(min = 48.dp)
            .combinedClickable(
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Button,
                onClickLabel = null,
                onLongClickLabel = "Move",
                onClick = onClick,
                onLongClick = onMove
            )
            .semantics {
                contentDescription = description ?: (label ?: item.label)
                customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("Move") { onMove(); true })
            },
        shape = androidx.compose.material3.ButtonDefaults.outlinedShape,
        color = if (filled) container.copy(alpha = fade) else container,
        border = if (filled) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = fade))
    ) {
        androidx.compose.foundation.layout.Box(
            contentAlignment = androidx.compose.ui.Alignment.Center,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
        ) {
            // the label is already in the description of the button: the text itself is hidden from the screen reader,
            // otherwise the name would be announced twice
            Text(
                (label ?: item.label),
                modifier = Modifier.clearAndSetSemantics { },
                color = content.copy(alpha = fade),
                fontSize = if (item.weight >= 2f && item.id != "import") 14.sp else 12.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 3
            )
        }
    }
}

/** "Move to Position 1, 2, 3 ..." for a Home button; the other buttons shift on. */
@Composable
fun MovePositionDialog(title: String, count: Int, current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (i in 1..count) {
                    OutlinedButton(
                        onClick = { onPick(i) },
                        enabled = i != current,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Move to Position $i" + if (i == current) " (current)" else "") }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
