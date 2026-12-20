package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.MarkerMode
import com.multiaudio.editor.MixScope
import com.multiaudio.editor.SelectionMode
import com.multiaudio.editor.audio.DuckPresets
import com.multiaudio.editor.formatDuration
import kotlin.math.roundToInt

/** Mix and Audio Ducking share one window: music list, start marker, volumes, loop, preview, apply. */
@Composable
fun MixScreen(vm: MainViewModel, ducking: Boolean, onBack: () -> Unit) {
    ScreenScaffold(if (ducking) "Audio Ducking" else "Mix", vm, onBack) {
        val audio = vm.selectedAudio
        if (audio == null) {
            Text("No audio selected.")
            return@ScreenScaffold
        }
        val music = vm.mixMusicAudio()

        Text("Main audio: ${audio.name}", style = MaterialTheme.typography.titleMedium)
        Text("Duration: ${formatDuration(audio.durationMs)}")

        if (ducking) {
            SimpleCombo(
                label = "Ducking preset",
                options = DuckPresets.ALL.map { it.name },
                index = vm.duckPresetIndex,
                onChange = { vm.updateDuckPreset(it) },
                modifier = Modifier.fillMaxWidth()
            )
            LabeledSlider(
                "Silence level", "${vm.duckSilence}%", vm.duckSilence.toFloat(), 0f..100f
            ) { vm.updateDuckSilence(it.roundToInt()) }
            Text(
                "Higher values treat even very soft pauses as silence, so the music comes back up sooner.",
                style = MaterialTheme.typography.bodySmall
            )
            LabeledSlider(
                "Fade Out (music goes down)", "${vm.duckFadeOutMs} ms", vm.duckFadeOutMs.toFloat(),
                MainViewModel.FADE_MIN_MS.toFloat()..MainViewModel.FADE_MAX_MS.toFloat()
            ) { vm.updateDuckFadeOut(it.roundToInt()) }
            LabeledSlider(
                "Fade In (music comes back)", "${vm.duckFadeInMs} ms", vm.duckFadeInMs.toFloat(),
                MainViewModel.FADE_MIN_MS.toFloat()..MainViewModel.FADE_MAX_MS.toFloat()
            ) { vm.updateDuckFadeIn(it.roundToInt()) }
            Text("Music is lowered by ${vm.duckAmount}% while the main audio plays", fontWeight = FontWeight.Bold)
            Slider(
                value = vm.duckAmount.toFloat(),
                onValueChange = { vm.updateDuckAmount(it.roundToInt()) },
                valueRange = 10f..90f,
                modifier = Modifier.semantics {
                    contentDescription = "Ducking amount"
                    stateDescription = "${vm.duckAmount} percent"
                }
            )
        }

        // ---- where the music is applied ----
        SectionTitle("Apply music to")
        MixScope.values().forEach { sc ->
            val sel = vm.mixScope == sc
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = sel, role = Role.RadioButton, onClick = { vm.updateMixScope(sc) })
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = sel, onClick = null)
                Text(sc.label, modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (vm.mixScope == MixScope.SELECTION) {
            Text(
                "Selected part: ${formatDuration(audio.startMs)}  to  ${formatDuration(audio.endMs)}. " +
                    "Change it in Selection (the All button selects the whole audio).",
                style = MaterialTheme.typography.bodySmall
            )
        }

        // ---- imported audios shown directly: tap one to use it as the music ----
        SectionTitle("Select music")
        vm.mixSourceOptions().forEach { (id, name) ->
            val dur = vm.audios.firstOrNull { it.id == id }?.durationMs ?: 0L
            val sel = vm.mixSourceId == id
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = sel, role = Role.RadioButton, onClick = { vm.setMixSource(id) })
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = sel, onClick = null)
                Column(Modifier.padding(start = 8.dp)) {
                    Text(name)
                    Text(formatDuration(dur), style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        HorizontalDivider()
        SectionTitle("Volume")
        Text(
            "-50 is mute and 50 is the balanced default. Double-tap a slider to return to 50. 100 is the loudest.",
            style = MaterialTheme.typography.bodySmall
        )
        VolumeControl("Audio volume", vm.mixAudioVol) { vm.updateAudioVol(it) }
        VolumeControl("Music volume", vm.mixMusicVol) { vm.updateMusicVol(it) }

        HorizontalDivider()
        if (vm.mixScope == MixScope.WHOLE) {
            SectionTitle("Start marker mode")
            val modes = MarkerMode.values()
            SimpleCombo(
                "Start marker mode", modes.map { it.label }, vm.mixMarkerMode.ordinal,
                { vm.updateMixMarkerMode(modes[it]) }, Modifier.fillMaxWidth()
            )
            Text(
                if (vm.mixMarkerMode == MarkerMode.CUT_PREVIOUS)
                    "The music before the Start Marker is cut. The music starts from the Start Marker, together with the audio."
                else
                    "The music is not cut: it plays from its beginning and the audio starts exactly at the Start Marker. " +
                        "With no marker, the mix covers the whole audio.",
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            SectionTitle("Where the music starts")
            Text(
                "The music is played inside the selected part, starting from the Start Marker. " +
                    "With no marker, it starts from the beginning of the music.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (music != null) {
            Text("Music Duration: ${formatDuration(music.durationMs)}")
            MusicPlayhead(vm, music.durationMs)
            MusicControls(vm)
            Text("Start Marker: ${formatDuration(vm.mixMusicStartMs)}", fontWeight = FontWeight.Bold)
            if (vm.selectionMode == SelectionMode.MARKER) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.setMusicStartFromPlayhead() },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("Set Start Marker", fontSize = 13.sp, textAlign = TextAlign.Center) }
                    OutlinedButton(
                        onClick = { vm.setMusicStart(0L, true) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("Move Start to Beginning", fontSize = 12.sp, textAlign = TextAlign.Center) }
                }
            } else {
                MusicTypingStart(vm, music.durationMs)
            }
        }

        SwitchRow("Loop music (repeat if the music is shorter)", vm.mixLoop) { vm.updateMixLoop(it) }

        HorizontalDivider()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { vm.previewMix(ducking) },
                enabled = !vm.isBusy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) { Text(if (vm.isPreviewPlaying && !vm.isMusicPlaying) "Stop Preview" else "Preview") }
            Button(
                onClick = { vm.applyMix(ducking) },
                enabled = !vm.isBusy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) { Text("Apply") }
        }
        Text(
            "Preview starts right away and volume changes are heard live.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun MusicPlayhead(vm: MainViewModel, durationMs: Long) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val shown = if (dragging) dragValue.toLong() else vm.musicPositionMs
    Column {
        Text("Music Position: ${formatDuration(shown)}", fontWeight = FontWeight.Bold)
        Slider(
            value = if (dragging) dragValue else vm.musicPositionMs.toFloat(),
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = { dragging = false; vm.seekMusic(dragValue.toLong()) },
            valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
            modifier = Modifier.semantics {
                contentDescription = "Music position"
                stateDescription = formatDuration(shown)
            }
        )
    }
}

@Composable
private fun MusicControls(vm: MainViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { vm.musicRewind() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 4.dp)
        ) { Text("Rewind\n10 sec", fontSize = 12.sp, textAlign = TextAlign.Center) }
        Button(
            onClick = { vm.toggleMusicPreview() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 4.dp)
        ) { Text(if (vm.isMusicPlaying) "Pause" else "Play Music", fontSize = 13.sp) }
        OutlinedButton(
            onClick = { vm.musicForward() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 4.dp)
        ) { Text("Fast Forward\n10 sec", fontSize = 12.sp, textAlign = TextAlign.Center) }
    }
}

@Composable
private fun MusicTypingStart(vm: MainViewModel, musicDurationMs: Long) {
    var show by remember { mutableStateOf(false) }
    Button(
        onClick = { show = true },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) { Text("Enter Start Duration") }
    if (show) {
        TimeInputDialog(
            title = "Enter Start Time",
            durationMs = musicDurationMs,
            initialMs = vm.mixMusicStartMs,
            onDismiss = { show = false },
            onOk = { vm.setMusicStart(it, true); show = false }
        )
    }
}
