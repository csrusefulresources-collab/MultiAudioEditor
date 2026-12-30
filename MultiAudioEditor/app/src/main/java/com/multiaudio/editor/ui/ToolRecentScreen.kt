package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.ToolRecents
import com.multiaudio.editor.audio.FilePlayer
import com.multiaudio.editor.audio.PlayItem
import com.multiaudio.editor.formatSize

/**
 * View Recent Files of the Converter or of the Merger: only the audios that were chosen (imported) in that tool or
 * produced by it. It follows the history settings of the main Recent Files (Remember history, days).
 */
@Composable
fun ToolRecentScreen(vm: MainViewModel, tool: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    remember { ToolRecents.init(ctx); 0 }
    val title = if (tool == ToolRecents.MERGE) "Merge Recent Files" else "Convert Recent Files"
    val list = if (tool == ToolRecents.MERGE) ToolRecents.merge else ToolRecents.convert
    val shown = ToolRecents.list(tool).let { l -> if (list.isEmpty()) emptyList() else l }
    var showPlayer by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }
    var confirmOne by remember { mutableStateOf<ToolRecents.Rec?>(null) }

    ScreenScaffold(title, vm, onBack) {
        if (!vm.historyEnabled) Text("Remember history is off in Settings, so new files are not recorded.")
        if (shown.isEmpty()) {
            Text(
                if (tool == ToolRecents.MERGE) "No recent files. The audios you choose in Merge and the audios it creates are listed here."
                else "No recent files. The audios you choose in Convert and the audios it creates are listed here."
            )
        } else {
            OutlinedButton(
                onClick = { confirmAll = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Clear All") }
        }
        shown.forEach { r ->
            val exists = if (r.uri.startsWith("file:")) java.io.File(android.net.Uri.parse(r.uri).path ?: "").exists() else true
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(r.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "${r.kind} | ${formatSize(r.size)} | " +
                            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                                .format(java.util.Date(r.time)) + if (exists) "" else " | file not found",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (!exists) { vm.notify("This file is no longer on the phone."); return@OutlinedButton }
                                FilePlayer.open(ctx, listOf(PlayItem(r.name, android.net.Uri.parse(r.uri), r.size)), 0, true)
                                showPlayer = true
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "Play ${r.name}" },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                        ) { Text("Play") }
                        OutlinedButton(
                            onClick = {
                                if (!exists) { vm.notify("This file is no longer on the phone."); return@OutlinedButton }
                                shareAudio(ctx, PlayItem(r.name, android.net.Uri.parse(r.uri), r.size))
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "Share ${r.name}" },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                        ) { Text("Share") }
                        OutlinedButton(
                            onClick = { confirmOne = r },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "Remove ${r.name} from the list" },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                        ) { Text("Remove") }
                    }
                }
            }
        }
    }

    if (showPlayer) PlayerDialog(onClose = { showPlayer = false })

    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("Clear all recent files?") },
            text = { Text("The list is cleared. The audio files themselves stay on the phone.") },
            confirmButton = { TextButton(onClick = { confirmAll = false; ToolRecents.clear(tool); vm.notify("Recent files cleared.") }) { Text("Clear All") } },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } }
        )
    }
    confirmOne?.let { r ->
        AlertDialog(
            onDismissRequest = { confirmOne = null },
            title = { Text("Remove ${r.name}?") },
            text = { Text("It is removed from this list. The audio file itself stays on the phone.") },
            confirmButton = { TextButton(onClick = { confirmOne = null; ToolRecents.remove(tool, r) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmOne = null }) { Text("Cancel") } }
        )
    }
}
