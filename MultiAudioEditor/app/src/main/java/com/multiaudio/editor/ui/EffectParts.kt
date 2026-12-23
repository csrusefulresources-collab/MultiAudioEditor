package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.formatDuration

@Composable
internal fun EffectInfo(vm: MainViewModel) {
    val a = vm.selectedAudio
    if (a == null) {
        Text("No audio selected.")
    } else {
        Text(a.name, style = MaterialTheme.typography.titleMedium)
        Text("Selected part: ${formatDuration(a.startMs)}  to  ${formatDuration(a.endMs)}")
    }
}

/** Shows the chosen effect with Preview and Apply. The effect is applied to the selected part only. */
@Composable
internal fun EffectActions(vm: MainViewModel) {
    val pending = vm.pendingEffect?.name
    Text(
        if (pending == null) "Choose an effect." else "Selected effect: $pending",
        style = MaterialTheme.typography.bodyLarge
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { vm.previewEffect() },
            enabled = !vm.isBusy && pending != null,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
        ) { Text(if (vm.isPreviewPlaying) "Stop Preview" else "Preview") }
        Button(
            onClick = { vm.applyPendingEffect() },
            enabled = !vm.isBusy && pending != null,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
        ) { Text("Save") }
    }
    Text(
        "Preview plays the first 10 seconds of the selected part. Save applies the effect only to the selected part.",
        style = MaterialTheme.typography.bodySmall
    )
}
