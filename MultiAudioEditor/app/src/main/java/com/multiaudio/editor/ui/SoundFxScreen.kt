package com.multiaudio.editor.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.audio.SoundFx
import com.multiaudio.editor.audio.SoundFxLibrary

/** One effect in the list: tap = choose it, long press = apply it at once with the last saved volume. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FxRow(fx: SoundFx, chosen: Boolean, onTap: () -> Unit, onLong: () -> Unit) {
    val border = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .border(if (chosen) 2.dp else 1.dp, border, RoundedCornerShape(10.dp))
            .combinedClickable(
                role = Role.Button,
                onClickLabel = "Choose ${fx.name}",
                onLongClickLabel = "Apply ${fx.name} now",
                onClick = onTap,
                onLongClick = onLong
            )
            .semantics { selected = chosen; contentDescription = fx.name + if (chosen) ", chosen" else "" }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) { Text(fx.name) }
}

/** Sound Effects: categories (A-Z), the effects of a category (A-Z). Tapping an effect opens its own window. */
@Composable
fun SoundFxScreen(vm: MainViewModel, onBack: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { SoundFxLibrary.refreshReal(ctx) } }
    val cats = SoundFxLibrary.categories
    var catIdx by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<SoundFx?>(null) }
    var showApplyTo by remember { mutableStateOf(false) }
    var showVolume by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(SoundFxLibrary.version) { if (SoundFxLibrary.version > 0) loaded = true }
    if (catIdx >= cats.size || catIdx < 0) catIdx = 0
    // never read an element of an empty list: the screen shows "loading" or "no sound effects" instead
    val list = if (cats.isEmpty()) emptyList() else SoundFxLibrary.effects(cats[catIdx])

    ScreenScaffold("Sound Effects", vm, onBack) {
        val a = vm.selectedAudio
        Text(if (a == null) "No audio selected." else "Audio: ${a.name}")
        Text(
            "Choose a category, then tap an effect: its own window opens with Play, Apply and Close. " +
                "Long press an effect to apply it at once with the last saved effect volume. " +
                "With a selection the effect goes into the selection; when stopped it goes at the Start Marker; " +
                "while audio is playing it is layered at the playing position.",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            "You can add your own audio files in Music/Multi Audio Editor/Sound Effects/<Category name>/. " +
                "Licences and authors of the built-in sounds are listed in assets/soundfx_info/sources_and_licenses.csv.",
            style = MaterialTheme.typography.bodySmall
        )
        if (cats.isEmpty()) {
            Text(
                if (!loaded) "Loading the sound effects..." else
                    "No sound effects were found. Add audio files in Music/Multi Audio Editor/Sound Effects/<Category name>/ and open this screen again.",
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
            )
        } else SimpleCombo("Category", cats, catIdx, { catIdx = it; open = null; vm.stopPreview() })
        list.forEach { fx ->
            FxRow(fx, open == fx, onTap = { open = fx }, onLong = { vm.applySoundFx(fx, stopAudio = false) })
        }
    }

    val c = open
    if (c != null) {
        // the effect's own window: Play, Apply, Close
        AlertDialog(
            onDismissRequest = { vm.stopPreview(); open = null },
            title = { Text(c.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Category: ${c.category}" + if (c.isReal) " (real recording)" else " (generated sound)")
                    Text("Play it, apply it, or close this window and choose the next effect.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { if (vm.isPreviewPlaying) vm.stopPreview() else vm.previewSoundFx(c) }) {
                        Text(if (vm.isPreviewPlaying) "Stop" else "Play")
                    }
                    TextButton(onClick = { showApplyTo = true }, enabled = !vm.isBusy) { Text("Apply") }
                    TextButton(onClick = { vm.stopPreview(); open = null }) { Text("Close") }
                }
            }
        )
    }
    if (showApplyTo && c != null) {
        ChoiceDialog(
            title = "Apply \"${c.name}\"",
            options = listOf("Apply and Stop Audio and Apply This Effect", "Apply This Effect During Audio"),
            onPick = { i ->
                showApplyTo = false
                vm.stopPreview()
                if (i == 0) vm.applySoundFx(c, stopAudio = true) else showVolume = true
            },
            onDismiss = { showApplyTo = false }
        )
    }
    if (showVolume && c != null) {
        AlertDialog(
            onDismissRequest = { showVolume = false },
            title = { Text("Effect Volume") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VolumeControl("Effect volume", vm.fxVolume) { vm.updateFxVolume(it) }
                    Text("The effect is layered over the audio like mixing. 50 is the balanced default.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showVolume = false; vm.applySoundFx(c, stopAudio = false) }) { Text("Apply") } },
            dismissButton = { TextButton(onClick = { showVolume = false }) { Text("Cancel") } }
        )
    }
}
