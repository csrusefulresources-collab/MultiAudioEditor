package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.multiaudio.editor.MainViewModel

/**
 * The dialogs that sit on top of every screen:
 *  - import: only this dialog is open while audios are imported (title, names, progress bar, Cancel)
 *  - recovery: after the app was closed, recover or discard the audios of the private library
 */
@Composable
fun ImportAndRecoveryDialogs(vm: MainViewModel) {
    // audio / video shared from WhatsApp or another app
    if (vm.sharedUris.isNotEmpty() && !vm.importing) {
        val n = vm.sharedUris.size
        AlertDialog(
            onDismissRequest = { vm.cancelShared() },
            title = { Text("Import your audio in Multi Editor") },
            text = {
                Text(
                    if (n == 1) "The audio (or the audio of the video) you shared will be imported and can be used like any other audio."
                    else "$n shared files will be imported as audios (a video is imported as its audio) and can be used like any other audio."
                )
            },
            confirmButton = { TextButton(onClick = { vm.confirmShared() }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { vm.cancelShared() }) { Text("Cancel") } }
        )
    }
    if (vm.importing) {
        val many = vm.importNames.size > 1
        val pct = (vm.importProgress.coerceIn(0f, 1f) * 100).toInt()
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(vm.progressTitle ?: if (many) "Importing audios" else "Importing audio") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.importNames.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    LinearProgressIndicator(
                        progress = { vm.importProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().semantics {
                            contentDescription = "Import progress"
                            stateDescription = "$pct percent"
                        }
                    )
                    Text("$pct%", fontWeight = FontWeight.Bold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            },
            confirmButton = { TextButton(onClick = { vm.cancelImport() }) { Text("Cancel") } }
        )
        return
    }

    val entries = vm.recoverEntries
    if (entries.isNotEmpty()) {
        val many = entries.size > 1
        if (vm.showDiscardConfirm) {
            AlertDialog(
                onDismissRequest = { vm.showDiscardConfirm = false },
                title = { Text(if (many) "Do you want to discard these audios?" else "Do you want to discard this audio?") },
                dismissButton = { TextButton(onClick = { vm.showDiscardConfirm = false }) { Text("Cancel") } },
                confirmButton = { TextButton(onClick = { vm.confirmDiscard() }) { Text("OK") } }
            )
        } else {
            AlertDialog(
                onDismissRequest = {},
                properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
                title = { Text(if (many) "Recover these audios?" else "Recover this audio?") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        entries.forEach { e ->
                            Column {
                                Text(e.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                                val acts = e.actions.filter { it != "Imported" }
                                if (acts.isNotEmpty()) {
                                    Text("Actions: " + acts.takeLast(6).joinToString(", "), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                },
                dismissButton = { TextButton(onClick = { vm.showDiscardConfirm = true }) { Text("Discard") } },
                confirmButton = { TextButton(onClick = { vm.showRecoverConfirm = true }) { Text("Recover") } }
            )
            if (vm.showRecoverConfirm) {
                AlertDialog(
                    onDismissRequest = { vm.showRecoverConfirm = false },
                    title = { Text(if (many) "Do you want to recover these audios?" else "Do you want to recover this audio?") },
                    dismissButton = { TextButton(onClick = { vm.showRecoverConfirm = false }) { Text("Cancel") } },
                    confirmButton = { TextButton(onClick = { vm.recoverNow() }) { Text("OK") } }
                )
            }
        }
    }
}
