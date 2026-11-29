package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.EchoEffect
import com.multiaudio.editor.audio.EchoParams
import com.multiaudio.editor.audio.EchoPresets
import com.multiaudio.editor.audio.ReverbEffect
import com.multiaudio.editor.audio.ReverbParams
import com.multiaudio.editor.audio.ReverbPresets
import com.multiaudio.editor.formatDuration

/** Effects menu: Echo, Reverb, Mix. Echo/Reverb are previewed and applied on the SELECTED part only. */
@Composable
fun EffectsPanel(vm: MainViewModel, onOpenMix: () -> Unit) {
    var section by rememberSaveable { mutableStateOf("") } // "", "echo", "reverb"
    var cat by remember { mutableStateOf("") }
    var showCustom by remember { mutableStateOf(false) }
    var roomIdx by remember { mutableIntStateOf(1) }
    var hallIdx by remember { mutableIntStateOf(1) }
    var mountIdx by remember { mutableIntStateOf(0) }
    var caveIdx by remember { mutableIntStateOf(0) }

    val a = vm.selectedAudio
    val enabled = !vm.isBusy
    val pending = vm.pendingEffect?.name

    fun pickEcho(name: String, p: EchoParams) {
        cat = ""
        vm.selectEffect(PendingEffect(name) { EchoEffect.process(it, p) })
    }
    fun pickReverb(name: String, p: ReverbParams) {
        vm.selectEffect(PendingEffect(name) { ReverbEffect.process(it, p) })
    }
    fun pickRoom(i: Int) {
        val m = ReverbPresets.ROOM_SIZES[i]
        pickReverb("Room Reverb $m m", ReverbPresets.room(m))
    }
    fun pickHall(i: Int) = pickReverb("Concert Hall - ${ReverbPresets.HALLS[i]}", ReverbPresets.hall(i))
    fun pickMountain(i: Int) = pickReverb("Mountain - ${ReverbPresets.MOUNTAINS[i]}", ReverbPresets.mountain(i))
    fun pickCave(i: Int) = pickReverb("Cave - ${ReverbPresets.CAVES[i]}", ReverbPresets.cave(i))

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Effects", style = MaterialTheme.typography.titleSmall)
            Text(
                if (a == null) "Audio select nahi hai."
                else "${a.name}\nSelection: ${formatDuration(a.startMs)}  ->  ${formatDuration(a.endMs)}",
                style = MaterialTheme.typography.bodySmall
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecBtn("Echo", section == "echo", enabled) { section = if (section == "echo") "" else "echo" }
                SecBtn("Reverb", section == "reverb", enabled) { section = if (section == "reverb") "" else "reverb" }
                SecBtn("Mix", false, enabled) { onOpenMix() }
            }

            if (section == "echo") {
                Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptBtn("Short Echo", pending == "Short Echo", enabled) { pickEcho("Short Echo", EchoPresets.SHORT) }
                    OptBtn("Medium Echo", pending == "Medium Echo", enabled) { pickEcho("Medium Echo", EchoPresets.MEDIUM) }
                    OptBtn("Stereo Echo", pending == "Stereo Echo", enabled) { pickEcho("Stereo Echo", EchoPresets.STEREO) }
                    OptBtn("Custom Echo", pending == "Custom Echo", enabled) { showCustom = true }
                }
            }

            if (section == "reverb") {
                Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OptBtn("Short Stereo Reverb", pending == "Short Stereo Reverb", enabled) {
                        cat = ""; pickReverb("Short Stereo Reverb", ReverbPresets.SHORT_STEREO)
                    }
                    OptBtn("Stereo Reverb", pending == "Stereo Reverb", enabled) {
                        cat = ""; pickReverb("Stereo Reverb", ReverbPresets.STEREO)
                    }

                    OptBtn("Room Reverb", pending?.startsWith("Room Reverb") == true, enabled) {
                        cat = "room"; pickRoom(roomIdx)
                    }
                    if (cat == "room") {
                        SimpleCombo(
                            "Room size (meters)",
                            ReverbPresets.ROOM_SIZES.map { "$it meter" },
                            roomIdx, { roomIdx = it; pickRoom(it) }
                        )
                    }

                    OptBtn("Concert Hall", pending?.startsWith("Concert Hall") == true, enabled) {
                        cat = "hall"; pickHall(hallIdx)
                    }
                    if (cat == "hall") {
                        SimpleCombo("Hall size", ReverbPresets.HALLS, hallIdx, { hallIdx = it; pickHall(it) })
                    }

                    OptBtn("Mountain", pending?.startsWith("Mountain") == true, enabled) {
                        cat = "mountain"; pickMountain(mountIdx)
                    }
                    if (cat == "mountain") {
                        SimpleCombo("Height / position", ReverbPresets.MOUNTAINS, mountIdx, { mountIdx = it; pickMountain(it) })
                    }

                    OptBtn("Cave", pending?.startsWith("Cave") == true, enabled) {
                        cat = "cave"; pickCave(caveIdx)
                    }
                    if (cat == "cave") {
                        SimpleCombo("Cave type", ReverbPresets.CAVES, caveIdx, { caveIdx = it; pickCave(it) })
                    }
                }
            }

            if (section == "echo" || section == "reverb") {
                Text(
                    if (pending == null) "Ek effect chunein."
                    else "Selected effect: $pending",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { vm.previewEffect() },
                        enabled = enabled && pending != null,
                        modifier = Modifier.weight(1f)
                    ) { Text(if (vm.isPreviewPlaying) "Stop Preview" else "Preview") }
                    Button(
                        onClick = { vm.applyPendingEffect() },
                        enabled = enabled && pending != null,
                        modifier = Modifier.weight(1f)
                    ) { Text("Apply") }
                }
                Text(
                    "Effect sirf selected hisse par lagta hai; baqi audio normal rehti hai.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }

    if (showCustom) {
        CustomEchoDialog(
            onDismiss = { showCustom = false },
            onApply = { params ->
                showCustom = false
                pickEcho("Custom Echo", params)
            }
        )
    }
}

@Composable
private fun RowScope.SecBtn(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick, enabled = enabled, modifier = Modifier.weight(1f)) { Text(text) }
    else OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.weight(1f)) { Text(text) }
}

@Composable
private fun OptBtn(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(text) }
    else OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(text) }
}
