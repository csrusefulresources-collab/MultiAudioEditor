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
        ActivityResultContracts.CreateDocument(vm.exportFormat.mime)
    ) { uri -> if (uri != null) vm.saveTo(uri) }

    fun open(s: Screen) {
        if (vm.selectedAudio == null) vm.showMessage("Select an audio from the list first.") else onOpen(s)
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Multi Audio Editor", fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() }) }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Import | Save | Undo | Redo
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(
                        onClick = {
                            if (vm.canImportMore()) picker.launch(arrayOf("audio/*", "video/*", "application/ogg"))
                            else vm.showMessage("You can import a maximum of ${MainViewModel.MAX_AUDIOS} audios.")
                        },
                        enabled = !vm.isBusy,
                        modifier = Modifier.weight(2f).heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("Multiple Import Audios", fontSize = 12.sp) }

                    // Recent Files sits right of Import (it can be switched off in Settings)
                    if (vm.viewRecent) {
                        OutlinedButton(
                            onClick = { onOpen(Screen.RECENT_FILES) },
                            enabled = !vm.isBusy,
                            modifier = Modifier.weight(1.2f).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) { Text("Recent Files", fontSize = 12.sp) }
                    }

                    if (vm.showSave) {
                        Button(
                            onClick = { showSaveChoice = true },
                            enabled = !vm.isBusy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) { Text("Save", fontSize = 12.sp) }
                    }
                    // Undo / Redo: disabled with 0 steps, active from 1 step (also for a recovered audio: its steps are back)
                    val canUndo = vm.selectedAudio != null && vm.undoCount > 0 && !vm.isBusy
                    val canRedo = vm.selectedAudio != null && vm.redoCount > 0 && !vm.isBusy
                    OutlinedButton(
                        onClick = { vm.undo() },
                        enabled = canUndo,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            .semantics { contentDescription = "Undo, ${vm.undoCount} steps available" },
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) { Text("Undo", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = { vm.redo() },
                        enabled = canRedo,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            .semantics { contentDescription = "Redo, ${vm.redoCount} steps available" },
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) { Text("Redo", fontSize = 12.sp) }
                }
            }

            // Selection | Edit | Effects
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavBtn("Selection") { open(Screen.SELECTION) }
                    NavBtn("Edit") { open(Screen.EDIT) }
                    NavBtn("Effects") { open(Screen.EFFECTS) }
                }
            }

            // Recorder | Play 1 | Play 2 | Play 3 | Stop | Settings
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // Recorder | Convert | Merge | Settings
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        PlayBtn("Recorder", 12) { onOpen(Screen.RECORDER) }
                        PlayBtn("Convert", 12) { onOpen(Screen.CONVERT) }
                        PlayBtn("Merge", 12) { onOpen(Screen.MERGE) }
                        PlayBtn("Settings", 12) { onOpen(Screen.SETTINGS) }
                    }
                    // Play 1 | Play 2 | Play 3 | Stop
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        PlayBtn("Play 1", 12) { vm.play1() }
                        PlayBtn("Play 2", 12) { vm.play2() }
                        PlayBtn("Play 3", 12) { vm.play3() }
                        PlayBtn("Stop", 12) { vm.stopAllPlayback() }
                    }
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
                        "Imported Audios (${vm.audios.size}/${MainViewModel.MAX_AUDIOS})",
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
            // "Save Split Audio" only exists while the split list has parts
            options = if (vm.splitParts.isNotEmpty()) listOf("Save Selected Audio", "Save Full Audio", "Save Split Audio")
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
            title = "Save Split Audio (${vm.splitParts.size} parts)",
            options = listOf("Save as One Audio (all parts joined)", "Split Audio Part by Part (one file per part)"),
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

@Composable
private fun RowScope.NavBtn(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(text) }
}

@Composable
private fun RowScope.PlayBtn(text: String, size: Int = 10, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = 2.dp)
    ) { Text(text, fontSize = size.sp, maxLines = 1) }
}
