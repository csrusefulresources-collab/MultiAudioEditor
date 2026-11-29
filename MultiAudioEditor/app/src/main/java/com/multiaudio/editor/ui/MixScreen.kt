package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.SelectionMode
import com.multiaudio.editor.formatDuration

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MixScreen(vm: MainViewModel, onBack: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    DisposableEffect(Unit) { onDispose { vm.stopAllPlayback() } }

    val audio = vm.selectedAudio
    val music = vm.mixMusicAudio()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Mix") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { pad ->
        if (audio == null) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("Koi audio select nahi hai.")
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(audio.name, style = MaterialTheme.typography.titleMedium)
                Text("Total Duration: ${formatDuration(audio.durationMs)}")

                // ---- Volumes (audio + music), -40 .. 100 ----
                Text("Volume", style = MaterialTheme.typography.titleSmall)
                VolumeControl("Audio volume", vm.mixAudioVol) { vm.setAudioVol(it) }
                VolumeControl("Music volume", vm.mixMusicVol) { vm.setMusicVol(it) }

                HorizontalDivider()

                // ---- Which part of the audio gets the music ----
                Text("Music kis hisse par lagani hai", style = MaterialTheme.typography.titleSmall)
                SwitchRow("All (poori audio par music)", vm.mixApplyAll) { vm.updateMixApplyAll(it) }
                if (vm.mixApplyAll) {
                    Text("Music poori audio par lagegi.", style = MaterialTheme.typography.bodySmall)
                } else {
                    PlayheadSection(vm, audio)
                    if (vm.selectionMode == SelectionMode.MARKER) MarkerSection(vm, audio)
                    else TypingSection(vm, audio)
                    JumpButtons(vm)
                    MediaControls(vm)
                }

                HorizontalDivider()

                // ---- Music source, preview and start point ----
                Text("Music", style = MaterialTheme.typography.titleSmall)
                val options = vm.mixSourceOptions()
                SimpleCombo(
                    label = "Music audio",
                    options = options.map { it.second },
                    index = options.indexOfFirst { it.first == vm.mixSourceId }.coerceAtLeast(0),
                    onChange = { vm.setMixSource(options[it].first) },
                    modifier = Modifier.fillMaxWidth()
                )

                if (music != null) {
                    Text("Music Duration: ${formatDuration(music.durationMs)}")
                    MusicPlayhead(vm, music.durationMs)
                    MusicControls(vm)
                    Text(
                        "Music Start Point: ${formatDuration(vm.mixMusicStartMs)}",
                        fontWeight = FontWeight.Bold
                    )
                    if (vm.selectionMode == SelectionMode.MARKER) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.setMusicStartFromPlayhead() },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp)
                            ) { Text("Set Start Marker", fontSize = 13.sp, textAlign = TextAlign.Center) }
                            OutlinedButton(
                                onClick = { vm.setMusicStart(0L, true) },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp)
                            ) { Text("Move Start to Beginning", fontSize = 12.sp, textAlign = TextAlign.Center) }
                        }
                    } else {
                        MusicTypingStart(vm, music.durationMs)
                    }
                }

                SwitchRow("Loop (music chhoti ho to baar baar repeat)", vm.mixLoop) { vm.updateMixLoop(it) }

                HorizontalDivider()

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.previewMix() },
                        enabled = !vm.isBusy,
                        modifier = Modifier.weight(1f)
                    ) { Text(if (vm.isPreviewPlaying && !vm.isMusicPlaying) "Stop Preview" else "Preview Mix") }
                    Button(
                        onClick = { vm.applyMix() },
                        enabled = !vm.isBusy,
                        modifier = Modifier.weight(1f)
                    ) { Text("Apply Mix") }
                }
                Text(
                    "Music sirf chuny gaye hisse par lagti hai; baqi audio normal rehti hai.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun MusicPlayhead(vm: MainViewModel, durationMs: Long) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    Column {
        Text(
            "Music Position: ${formatDuration(if (dragging) dragValue.toLong() else vm.musicPositionMs)}",
            fontWeight = FontWeight.Bold
        )
        Slider(
            value = if (dragging) dragValue else vm.musicPositionMs.toFloat(),
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = { dragging = false; vm.seekMusic(dragValue.toLong()) },
            valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f)
        )
    }
}

@Composable
private fun MusicControls(vm: MainViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { vm.musicRewind() },
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 4.dp)
        ) { Text("<< Rewind\n10 sec", fontSize = 12.sp, textAlign = TextAlign.Center) }
        Button(
            onClick = { vm.toggleMusicPreview() },
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 4.dp)
        ) { Text(if (vm.isMusicPlaying) "Pause" else "Play Music", fontSize = 13.sp) }
        OutlinedButton(
            onClick = { vm.musicForward() },
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 4.dp)
        ) { Text("Fast Forward\n10 sec >>", fontSize = 12.sp, textAlign = TextAlign.Center) }
    }
}

@Composable
private fun MusicTypingStart(vm: MainViewModel, musicDurationMs: Long) {
    var show by remember { mutableStateOf(false) }
    TapButton(
        label = "Enter Start Duration",
        modifier = Modifier.fillMaxWidth(),
        onDoubleClick = { show = true },
        onClick = { vm.showMessage("Typing box kholne ke liye button par double-tap karein.") }
    )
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
