package com.multiaudio.editor.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.SelectionMode
import com.multiaudio.editor.formatDuration

/** Home > Split Audios: splits the audio that is already imported (no import step here). */
@Composable
fun SplitAudiosScreen(vm: MainViewModel, onBack: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var mode by remember { mutableStateOf(0) } // 0 = by Time, 1 = by Parts
    var partsChoice by remember { mutableStateOf(1) }
    var customText by remember { mutableStateOf("2") }
    var saveIndex by remember { mutableStateOf(-1) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (_: Exception) {
            }
            vm.saveSplitResults(uri.toString(), saveIndex)
        }
    }

    val vid = vm.videoMode
    ScreenScaffold(if (vid) "Split Videos" else "Split Audios", vm, onBack) {
        val audio = vm.selectedAudio
        if (audio == null) {
            Text(if (vid) "No video is imported. Import a video on the Home screen first, then open Split Videos." else "No audio is imported. Import an audio on the Home screen first, then open Split Audios.")
            return@ScreenScaffold
        }
        Text(audio.name, style = MaterialTheme.typography.titleMedium)
        Text("Total Duration: ${formatDuration(audio.durationMs)}")

        // ----- player -----
        Text("Current Position: ${formatDuration(vm.positionMs)}", fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.rewind() }, modifier = Modifier.weight(1f)) { Text("Rewind") }
            Button(onClick = { vm.splitPlayToggle() }, modifier = Modifier.weight(1f)) { Text(if (vm.isPlaying) "Pause" else "Play") }
            OutlinedButton(onClick = { vm.fastForward() }, modifier = Modifier.weight(1f)) { Text("Fast Forward") }
        }
        HorizontalDivider()

        SimpleCombo("Split Mode", listOf("Split by Time", "Split by Parts"), mode, { mode = it })

        if (mode == 1) {
            val opts = listOf("1 Part", "2 Parts", "3 Parts", "5 Parts", "Custom")
            val vals = listOf(1, 2, 3, 5, -1)
            SimpleCombo("Number of Parts", opts, vals.indexOf(partsChoice).coerceAtLeast(0), { partsChoice = vals[it] })
            if (partsChoice == -1) {
                OutlinedTextField(
                    value = customText, onValueChange = { customText = it.filter { c -> c.isDigit() }.take(4) },
                    label = { Text("Number of parts") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Button(onClick = {
                val n = if (partsChoice == -1) customText.toIntOrNull() ?: 0 else partsChoice
                vm.splitEqual(n)
            }, modifier = Modifier.fillMaxWidth()) { Text("Split") }
        } else {
            // the same way of setting the Start / End as in Settings > Selection By: Marker or Typing (text box)
            if (vm.selectionMode == SelectionMode.MARKER) {
                PlayheadSection(vm, audio)
                MarkerSection(vm, audio)
            } else {
                TypingSection(vm, audio)
            }
            OutlinedButton(onClick = { vm.selectAll() }, modifier = Modifier.fillMaxWidth()) { Text("All") }
            Button(onClick = { vm.splitAddRange(audio.startMs, audio.endMs) }, modifier = Modifier.fillMaxWidth()) { Text("Save") }
            if (vm.splitRanges.isNotEmpty()) {
                Text("Saved parts: ${vm.splitRanges.size}", fontWeight = FontWeight.Bold)
                vm.splitRanges.forEachIndexed { i, r ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("Part ${i + 1}: ${formatDuration(r.first)} to ${formatDuration(r.second)}", modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { vm.splitRemoveRange(i) }) { Text("Remove") }
                    }
                }
                OutlinedButton(onClick = { vm.splitClearRanges() }, modifier = Modifier.fillMaxWidth()) { Text("Clear Saved Parts") }
            }
            Button(onClick = { vm.splitByRanges() }, modifier = Modifier.fillMaxWidth()) { Text("Split") }
        }

        if (vm.splitResults.isNotEmpty()) {
            HorizontalDivider()
            Text("Split result: ${vm.splitResults.size} part(s)", style = MaterialTheme.typography.titleMedium)
            vm.splitResults.forEachIndexed { i, p ->
                Text("${p.name}  (${formatDuration(p.endMs - p.startMs)})", fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.splitPlayPart(i) }, modifier = Modifier.weight(1f)) {
                        Text(if (vm.splitPlayingIndex == i) "Stop ${p.name}" else "Play ${p.name}")
                    }
                    Button(onClick = { saveIndex = i; folderPicker.launch(null) }, modifier = Modifier.weight(1f)) { Text("Save ${p.name}") }
                }
            }
            Button(onClick = { saveIndex = -1; folderPicker.launch(null) }, modifier = Modifier.fillMaxWidth()) { Text("Save All Parts") }
            OutlinedButton(onClick = { vm.clearSplitResults() }, modifier = Modifier.fillMaxWidth()) { Text("Clear Result") }
            Text(if (vid) "Each part is saved as a video (part_1.mp4, part_2.mp4, ...) in the folder you choose, with its own picture and sound." else "Files are saved as part_1, part_2, ... in the folder you choose, in the format set in Settings.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
