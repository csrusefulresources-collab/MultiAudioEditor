package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.LibraryStore
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.audio.PlayItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Recent Files (Recovery Browser): audios kept in the private folder that are not open now - edited, imported
 * without edits, or discarded before recovery - exactly as they were kept.
 * Every file has Play, Import, Delete and Share.
 */
@Composable
fun RecentFilesScreen(vm: MainViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var showPlayer by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<LibraryStore.Entry?>(null) }
    var confirmImport by remember { mutableStateOf<LibraryStore.Entry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.refreshRecent() }
    // when an audio was imported from here the list changes: refresh it
    LaunchedEffect(vm.audios.size) { vm.refreshRecent() }
    // the files that were opened are kept as records too, so the list is not empty after an import

    ScreenScaffold("Recent Files", vm, onBack) {
        if (!vm.historyEnabled) {
            Text("Remember history is off in Settings, so no files are kept.")
        }
        if (vm.recentList.isEmpty()) {
            Text("No recent files.")
        } else {
            OutlinedButton(
                onClick = { confirmClear = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Clear All") }
        }
        vm.recentList.forEach { e ->
            val open = vm.isOpenAudio(e.id)
            val status = when {
                open -> "Open in the editor"
                e.discarded -> "Discarded"
                e.edited -> "Edited"
                else -> "Imported, no edits"
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(e.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "$status | " +
                            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                                .format(java.util.Date(e.savedAt)),
                        style = MaterialTheme.typography.bodySmall
                    )
                    val acts = e.actions.filter { it != "Imported" }
                    if (acts.isNotEmpty()) {
                        Text("Actions: " + acts.takeLast(6).joinToString(", "), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (working) return@OutlinedButton
                                working = true
                                scope.launch {
                                    try {
                                        val f = withContext(Dispatchers.IO) { LibraryStore.exportWav(ctx, e) }
                                        com.multiaudio.editor.audio.FilePlayer.open(
                                            ctx, listOf(PlayItem(e.name, android.net.Uri.fromFile(f), f.length())), 0, true
                                        )
                                        showPlayer = true
                                    } catch (t: Throwable) {
                                        vm.notify("Could not play: ${t.message ?: t.javaClass.simpleName}")
                                    }
                                    working = false
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "Play ${e.name}" },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                        ) { Text("Play") }
                        Button(
                            onClick = { confirmImport = e },
                            enabled = !vm.isBusy && !open,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "Import ${e.name}" },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                        ) { Text("Import") }
                        OutlinedButton(
                            onClick = { confirm = e },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "Delete ${e.name}" },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                        ) { Text("Delete") }
                        OutlinedButton(
                            onClick = {
                                if (working) return@OutlinedButton
                                working = true
                                scope.launch {
                                    try {
                                        val f = withContext(Dispatchers.IO) { LibraryStore.exportWav(ctx, e) }
                                        shareAudio(ctx, PlayItem(e.name, android.net.Uri.fromFile(f), f.length()))
                                    } catch (t: Throwable) {
                                        vm.notify("Could not share: ${t.message ?: t.javaClass.simpleName}")
                                    }
                                    working = false
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "Share ${e.name}" },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                        ) { Text("Share") }
                    }
                }
            }
        }
    }

    if (showPlayer) PlayerDialog(onClose = { showPlayer = false })

    confirmImport?.let { e ->
        AlertDialog(
            onDismissRequest = { confirmImport = null },
            title = { Text("Do you want to import this audio?") },
            text = { Text(e.name) },
            confirmButton = { TextButton(onClick = { confirmImport = null; vm.importRecent(e) }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { confirmImport = null }) { Text("Cancel") } }
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all recent files?") },
            text = {
                Text(
                    "All recent audios are removed from the history and from the private folder of this app, and the " +
                        "Convert and Merge recent lists are cleared too. Audios that are open in the editor stay."
                )
            },
            confirmButton = { TextButton(onClick = { confirmClear = false; vm.clearAllRecent() }) { Text("Clear All") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }

    confirm?.let { e ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete ${e.name}?") },
            text = { Text("It is removed from the history and from the private folder of this app.") },
            confirmButton = { TextButton(onClick = { confirm = null; vm.deleteRecent(e) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } }
        )
    }
}
