package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiaudio.editor.AudioItem
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PlayMode
import com.multiaudio.editor.SelectionMode
import com.multiaudio.editor.StepPresets
import com.multiaudio.editor.formatDuration
import com.multiaudio.editor.stepLabel

@Composable
fun SelectionScreen(vm: MainViewModel, onBack: () -> Unit) {
    ScreenScaffold("Selection (${vm.selectionMode.label})", vm, onBack) {
        val audio = vm.selectedAudio
        if (audio == null) {
            Text("No audio selected.")
        } else {
            Text(audio.name, style = MaterialTheme.typography.titleMedium)
            Text("Total Duration: ${formatDuration(audio.durationMs)}")

            PlayheadSection(vm, audio)
            HorizontalDivider()

            if (vm.selectionMode == SelectionMode.MARKER) MarkerSection(vm, audio)
            else TypingSection(vm, audio)

            HorizontalDivider()
            AllButton(vm)
            MediaControls(vm)

            // Save keeps the selection and returns to the Home screen
            Button(
                onClick = {
                    vm.confirmSelection()
                    onBack()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Save") }
        }
    }
}

// ------------------------- shared pieces (also used by Mix) -------------------------

@Composable
internal fun PlayheadSection(vm: MainViewModel, audio: AudioItem) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val shown = if (dragging) dragValue.toLong() else vm.positionMs
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Current Position: ${formatDuration(shown)}", fontWeight = FontWeight.Bold)
        Slider(
            value = if (dragging) dragValue else vm.positionMs.toFloat(),
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = { dragging = false; vm.seekTo(dragValue.toLong()) },
            valueRange = 0f..audio.durationMs.toFloat().coerceAtLeast(1f),
            modifier = Modifier.semantics {
                contentDescription = "Playback position"
                stateDescription = formatDuration(shown)
            }
        )
    }
}

@Composable
internal fun JumpButtons(vm: MainViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { vm.moveStartToBeginning() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 6.dp)
        ) { Text("Move Start to Beginning", fontSize = 12.sp, textAlign = TextAlign.Center) }
        OutlinedButton(
            onClick = { vm.moveFinishToEnd() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 6.dp)
        ) { Text("Move Finish to End", fontSize = 12.sp, textAlign = TextAlign.Center) }
    }
}

/** Play Mode combo (left of Rewind) + Rewind / Play-Pause / Fast Forward (10 seconds). */
@Composable
internal fun MediaControls(vm: MainViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val modes = PlayMode.values()
        SimpleCombo(
            label = "Play Mode",
            options = modes.map { it.label },
            index = vm.playMode.ordinal,
            onChange = { vm.updatePlayMode(modes[it]) },
            modifier = Modifier.weight(1.7f),
            display = modes.map { it.shortLabel }
        )
        OutlinedButton(
            onClick = { vm.rewind() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 2.dp)
        ) { Text("Rewind\n${com.multiaudio.editor.formatSkip(vm.skipMs)}", fontSize = 11.sp, lineHeight = 13.sp, textAlign = TextAlign.Center) }
        Button(
            onClick = { vm.togglePlay() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 2.dp)
        ) { Text(if (vm.isPlaying) "Pause" else "Play", fontSize = 13.sp) }
        OutlinedButton(
            onClick = { vm.fastForward() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 2.dp)
        ) { Text("Fast Forward\n${com.multiaudio.editor.formatSkip(vm.skipMs)}", fontSize = 11.sp, lineHeight = 13.sp, textAlign = TextAlign.Center) }
    }
}

// ------------------------- Marker mode -------------------------

@Composable
internal fun MarkerSection(vm: MainViewModel, a: AudioItem) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        MarkerBlock("Start Marker", a.startMs, "Set Start Marker", { vm.setStartFromPlayhead() }, "Move Start to Beginning", { vm.moveStartToBeginning() }) { vm.nudgeStart(it) }
        MarkerBlock("End Marker", a.endMs, "Set End Marker", { vm.setEndFromPlayhead() }, "Move Finish to End", { vm.moveFinishToEnd() }) { vm.nudgeEnd(it) }
    }
}

@Composable
private fun MarkerBlock(
    title: String,
    valueMs: Long,
    setLabel: String,
    onSet: () -> Unit,
    jumpLabel: String,
    onJump: () -> Unit,
    onNudge: (Long) -> Boolean
) {
    var stepIndex by remember { mutableIntStateOf(6) } // default: 1 second
    val step = StepPresets[stepIndex]
    val label = stepLabel(step)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // heading on the left, timing next to it, the jump button on the right
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                formatDuration(valueMs), fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$title ${formatDuration(valueMs)}" }
            )
            OutlinedButton(
                onClick = onJump,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text(jumpLabel, fontSize = 12.sp, textAlign = TextAlign.Center) }
        }
        Button(onClick = onSet, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(setLabel) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            StepCombo(stepIndex, { stepIndex = it }, Modifier.weight(1.3f))
            RepeatButton("Decrease\n$label", Modifier.weight(1f)) { onNudge(-step) }
            RepeatButton("Increase\n$label", Modifier.weight(1f)) { onNudge(step) }
        }
    }
}

// ------------------------- Typing mode (single tap opens the typing window) -------------------------

@Composable
internal fun TypingSection(vm: MainViewModel, a: AudioItem) {
    var editing by remember { mutableIntStateOf(0) } // 1 = start, 2 = end

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TypingRow("Start Time", a.startMs, "Enter Start Duration", "Move Start to Beginning", { vm.moveStartToBeginning() }) { editing = 1 }
        TypingRow("End Time", a.endMs, "Enter End Duration", "Move Finish to End", { vm.moveFinishToEnd() }) { editing = 2 }
    }

    if (editing == 1) {
        TimeInputDialog(
            title = "Enter Start Time",
            durationMs = a.durationMs,
            initialMs = a.startMs,
            onDismiss = { editing = 0 },
            onOk = { vm.setStartMarker(it, true); editing = 0 }
        )
    } else if (editing == 2) {
        TimeInputDialog(
            title = "Enter End Time",
            durationMs = a.durationMs,
            initialMs = a.endMs,
            onDismiss = { editing = 0 },
            onOk = { vm.setEndMarker(it, true); editing = 0 }
        )
    }
}

@Composable
private fun TypingRow(title: String, valueMs: Long, buttonLabel: String, jumpLabel: String, onJump: () -> Unit, onOpen: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                formatDuration(valueMs), fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$title ${formatDuration(valueMs)}" }
            )
            OutlinedButton(
                onClick = onJump,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text(jumpLabel, fontSize = 12.sp, textAlign = TextAlign.Center) }
        }
        Button(onClick = onOpen, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(buttonLabel) }
    }
}

/** One tap selects the whole audio: Start Marker at the very beginning, End Marker at the very end. */
@Composable
internal fun AllButton(vm: MainViewModel) {
    OutlinedButton(
        onClick = { vm.selectAll() },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
            contentDescription = "All. Select the whole audio."
        }
    ) { Text("All") }
}
