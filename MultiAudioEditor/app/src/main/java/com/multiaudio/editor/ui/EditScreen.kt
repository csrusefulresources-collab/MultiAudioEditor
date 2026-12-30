package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.CopySource
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PasteTarget
import com.multiaudio.editor.formatDuration

@Composable
fun EditScreen(vm: MainViewModel, onOpen: (Screen) -> Unit, onBack: () -> Unit) {
    var showCopy by remember { mutableStateOf(false) }
    var showPaste by remember { mutableStateOf(false) }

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
                EditBtn("Copy", enabled) { showCopy = true }
                EditBtn("Cut", enabled) { vm.cutSelection() }
                EditBtn("Paste", enabled && vm.clipboard != null) { showPaste = true }
            }
            OutlinedButton(
                onClick = { vm.paste(PasteTarget.REPLACE) },
                enabled = enabled && vm.clipboard != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Replace") }
            OutlinedButton(
                onClick = { onOpen(Screen.ADD_SILENCE) },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Insert Silence") }
            Text(
                "Replace puts the copied audio at the Start Marker, in place of the same length of audio.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    if (showCopy) {
        val opts = CopySource.values()
        ChoiceDialog(
            title = "Copy",
            options = opts.map { it.label },
            onPick = { showCopy = false; vm.copyAudio(opts[it]) },
            onDismiss = { showCopy = false }
        )
    }
    if (showPaste) {
        val opts = PasteTarget.values().filter { it != PasteTarget.REPLACE }
        ChoiceDialog(
            title = "Paste",
            options = opts.map { it.label },
            onPick = { showPaste = false; vm.paste(opts[it]) },
            onDismiss = { showPaste = false }
        )
    }
}

@Composable
private fun RowScope.EditBtn(text: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(text) }
}
