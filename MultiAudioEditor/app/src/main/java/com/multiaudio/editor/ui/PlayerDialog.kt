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
fun PlayerDialog(onClose: () -> Unit, showTotal: Boolean = false) {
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
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}
