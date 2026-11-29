package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.formatDuration

/** Shown on the Home screen when the "Edit" button is tapped. */
@Composable
fun EditPanel(vm: MainViewModel) {
    val a = vm.selectedAudio
    val enabled = !vm.isBusy

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Edit", style = MaterialTheme.typography.titleSmall)
            Text(
                if (a == null) "Audio select nahi hai."
                else "${a.name}\nSelection: ${formatDuration(a.startMs)}  ->  ${formatDuration(a.endMs)}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Clipboard: " + (vm.clipboard?.let { formatDuration(it.durationMs) } ?: "khali"),
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditBtn("Trim", enabled) { vm.trim() }
                EditBtn("Delete", enabled) { vm.deleteSelection() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditBtn("Copy", enabled) { vm.copySelection() }
                EditBtn("Cut", enabled) { vm.cutSelection() }
                EditBtn("Paste", enabled && vm.clipboard != null) { vm.paste() }
            }
        }
    }
}

@Composable
private fun RowScope.EditBtn(text: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.weight(1f)) { Text(text) }
}
