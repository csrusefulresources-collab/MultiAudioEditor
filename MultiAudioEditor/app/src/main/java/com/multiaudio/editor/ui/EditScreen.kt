package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.formatDuration

@Composable
fun EditScreen(vm: MainViewModel, onBack: () -> Unit) {
    ScreenScaffold("Edit", vm, onBack) {
        val a = vm.selectedAudio
        val enabled = !vm.isBusy
        if (a == null) {
            Text("No audio selected.")
        } else {
            Text(a.name, style = MaterialTheme.typography.titleMedium)
            Text("Selection: ${formatDuration(a.startMs)}  to  ${formatDuration(a.endMs)}")
            Text("Clipboard: " + (vm.clipboard?.let { formatDuration(it.durationMs) } ?: "empty"))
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
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(text) }
}
