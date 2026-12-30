package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel

private val SKIP_PRESETS = listOf(
    1_000L to "1 second", 5_000L to "5 seconds", 10_000L to "10 seconds", 20_000L to "20 seconds",
    30_000L to "30 seconds", 40_000L to "40 seconds", 60_000L to "1 minute", 300_000L to "5 minutes",
    600_000L to "10 minutes", 1_800_000L to "30 minutes", 3_600_000L to "1 hour"
)

private val HISTORY_PRESETS = listOf(1 to "1 day", 7 to "7 days", 30 to "30 days")

/** Fast forward / rewind duration and the "Remember history" options of Settings. */
@Composable
fun SkipAndHistorySettings(vm: MainViewModel, onOpenRecent: () -> Unit) {
    // ---------------- fast forward / rewind ----------------
    HorizontalDivider()
    SectionTitle("Fast Forward and Rewind")
    val presetIdx = if (vm.skipCustom) -1 else SKIP_PRESETS.indexOfFirst { it.first == vm.skipMs }
    val labels = SKIP_PRESETS.map { it.second } + "Custom"
    val selected = if (presetIdx >= 0) presetIdx else SKIP_PRESETS.size
    var showCustom by remember { mutableStateOf(selected == SKIP_PRESETS.size) }
    SimpleCombo(
        "Choose fast forward or rewind duration", labels, selected,
        { i ->
            if (i < SKIP_PRESETS.size) { showCustom = false; vm.updateSkipPreset(SKIP_PRESETS[i].first) }
            else { showCustom = true; vm.updateSkipCustom(vm.skipMs) }
        },
        Modifier.fillMaxWidth()
    )
    if (showCustom || vm.skipCustom) {
        val ms = vm.skipMs
        Text("Custom duration: ${com.multiaudio.editor.formatSkip(ms)}", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TimePartField("Hour", (ms / 3_600_000L).toInt(), 24, Modifier.weight(1f)) {
                vm.updateSkipCustom(it * 3_600_000L + ms % 3_600_000L)
            }
            TimePartField("Minute", ((ms / 60_000L) % 60).toInt(), 59, Modifier.weight(1f)) {
                vm.updateSkipCustom(ms - ((ms / 60_000L) % 60) * 60_000L + it * 60_000L)
            }
            TimePartField("Second", ((ms / 1000L) % 60).toInt(), 59, Modifier.weight(1f)) {
                vm.updateSkipCustom(ms - ((ms / 1000L) % 60) * 1000L + it * 1000L)
            }
            TimePartField("Millisecond", (ms % 1000L).toInt(), 999, Modifier.weight(1.2f)) {
                vm.updateSkipCustom(ms - ms % 1000L + it)
            }
        }
    }
    Text(
        "Used by the Rewind and Fast Forward buttons everywhere in the app.",
        style = MaterialTheme.typography.bodySmall
    )

    // ---------------- history ----------------
    HorizontalDivider()
    SectionTitle("History")
    CheckRow("Remember history", vm.historyEnabled) { vm.updateHistoryEnabled(it) }
    if (vm.historyEnabled) {
        val idx = if (vm.historyCustom) -1 else HISTORY_PRESETS.indexOfFirst { it.first == vm.historyDays }
        val hl = HISTORY_PRESETS.map { it.second } + "Custom"
        val hs = if (idx >= 0) idx else HISTORY_PRESETS.size
        SimpleCombo(
            "Remember for", hl, hs,
            { i ->
                if (i < HISTORY_PRESETS.size) vm.updateHistoryPreset(HISTORY_PRESETS[i].first)
                else vm.updateHistoryCustom(vm.historyDays)
            },
            Modifier.fillMaxWidth()
        )
        if (vm.historyCustom) {
            TimePartField("Days (1 to 365)", vm.historyDays, 365, Modifier.fillMaxWidth()) { vm.updateHistoryCustom(it) }
        }
        Text(
            "Imported audios, their effects, positions and actions are kept in a private folder of this app " +
                "(they are not shown in other apps or in your file manager) for ${vm.historyDays} day(s). " +
                "When you open the app again you can recover or discard them.",
            style = MaterialTheme.typography.bodySmall
        )
    } else {
        Text("History is off. Nothing is kept after the app is closed.", style = MaterialTheme.typography.bodySmall)
    }

    // ---------------- recent files ----------------
    HorizontalDivider()
    CheckRow("View Recent Files", vm.viewRecent) { vm.updateViewRecent(it) }
    Text(
        "With this on, a Recent Files button appears on the Home screen, and a View Recent Files button appears in Convert and Merge (each shows only its own audios). The Home list shows the audios that were edited, imported without edits, or discarded before recovery, exactly as they were kept. Clear All is on top of every list.",
        style = MaterialTheme.typography.bodySmall
    )

    HorizontalDivider()
    CheckRow("Require hands-free during live recording", vm.requireHandsFree) { vm.updateRequireHandsFree(it) }
    Text(
        if (vm.requireHandsFree) "On: live recording starts only when a headset is connected."
        else "Off: live recording also works without a headset. The music and your voice are then not played aloud, " +
            "only recorded, so the microphone never picks up the music twice.",
        style = MaterialTheme.typography.bodySmall
    )
}

/** A small number box (hour / minute / second / millisecond / days). */
@Composable
private fun TimePartField(label: String, value: Int, max: Int, modifier: Modifier, onValue: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            val clean = t.filter { it.isDigit() }.take(4)
            text = clean
            val v = clean.toIntOrNull() ?: 0
            onValue(v.coerceIn(0, max))
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier.semantics { contentDescription = label }
    )

}
