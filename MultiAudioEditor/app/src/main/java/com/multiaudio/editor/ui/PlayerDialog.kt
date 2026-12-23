package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.multiaudio.editor.audio.PlayItem
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.audio.FilePlayer
import com.multiaudio.editor.formatSize

/**
 * Player dialog (list of selected audios, finished conversions, finished merges).
 *  - several audios: name, Previous | Play/Pause | Next, Close
 *  - one audio     : name, Play/Pause, Close
 * [showTotal] adds the total size of all audios of the list.
 */
@Composable
fun PlayerDialog(
    onClose: () -> Unit, showTotal: Boolean = false,
    /** converted / merged audios: Share and Delete buttons (after Play-Pause, or after Next) */
    shareDelete: Boolean = false, onDeleted: (PlayItem) -> Unit = {}
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { FilePlayer.close() } }
    val item = FilePlayer.current ?: return
    val multiple = FilePlayer.multiple
    val total = FilePlayer.items.sumOf { it.size }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(item.name, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (multiple) {
                    Text("Audio ${FilePlayer.index + 1} of ${FilePlayer.items.size}", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    if (showTotal && multiple) "${formatSize(item.size)}. Total: ${formatSize(total)}"
                    else "Total: ${formatSize(item.size)}",
                    fontWeight = FontWeight.Bold
                )
                FilePlayer.error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (multiple) {
                        OutlinedButton(
                            onClick = { FilePlayer.previous() },
                            enabled = FilePlayer.index > 0,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Previous") }
                    }
                    OutlinedButton(
                        onClick = { FilePlayer.toggle() },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text(if (FilePlayer.playing) "Pause" else "Play") }
                    if (multiple) {
                        OutlinedButton(
                            onClick = { FilePlayer.next() },
                            enabled = FilePlayer.index < FilePlayer.items.size - 1,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Next") }
                    }
                    if (shareDelete && !multiple) {
                        OutlinedButton(
                            onClick = { shareAudio(ctx, item) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Share") }
                        OutlinedButton(
                            onClick = { confirmDelete = true },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Delete") }
                    }
                }
                if (shareDelete && multiple) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { shareAudio(ctx, item) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Share") }
                        OutlinedButton(
                            onClick = { confirmDelete = true },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Delete") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } }
    )

    if (confirmDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete audio") },
            text = { Text("Delete ${item.name}? This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val ok = com.multiaudio.editor.ConvertEngine.deleteAudio(ctx, item.uri)
                    if (ok) {
                        onDeleted(item)
                        if (!FilePlayer.removeCurrent()) onClose()
                    }
                }) { Text("Yes") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("No") } }
        )
    }
}

/** Shares a converted / merged audio with another app. */
internal fun shareAudio(ctx: android.content.Context, item: PlayItem) {
    try {
        val uri = if (item.uri.scheme == "file") {
            androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", java.io.File(item.uri.path ?: ""))
        } else item.uri
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(android.content.Intent.createChooser(send, "Share audio"))
    } catch (_: Throwable) {
    }
}
