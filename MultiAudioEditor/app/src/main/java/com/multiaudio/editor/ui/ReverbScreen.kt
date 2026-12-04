package com.multiaudio.editor.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.ReverbEffect
import com.multiaudio.editor.audio.ReverbParams
import com.multiaudio.editor.audio.ReverbPresets

/** All reverb presets are rendered in stereo. Only the chosen preset's combo box and volume are shown. */
@Composable
fun ReverbScreen(vm: MainViewModel, onBack: () -> Unit) {
    var choice by remember { mutableStateOf<String?>(null) }
    var roomIdx by remember { mutableIntStateOf(1) }
    var hallIdx by remember { mutableIntStateOf(1) }
    var mountIdx by remember { mutableIntStateOf(0) }
    var caveIdx by remember { mutableIntStateOf(0) }
    var volume by remember { mutableFloatStateOf(0.3f) }

    LaunchedEffect(Unit) { vm.selectEffect(null) }

    fun base(c: String?): Pair<String, ReverbParams>? = when (c) {
        "short" -> "Short Stereo Reverb" to ReverbPresets.SHORT_STEREO
        "stereo" -> "Stereo Reverb" to ReverbPresets.STEREO
        "room" -> {
            val m = ReverbPresets.ROOM_SIZES[roomIdx]
            "Room Reverb $m m" to ReverbPresets.room(m)
        }
        "hall" -> "Concert Hall - ${ReverbPresets.HALLS[hallIdx]}" to ReverbPresets.hall(hallIdx)
        "mountain" -> "Mountain - ${ReverbPresets.MOUNTAINS[mountIdx]}" to ReverbPresets.mountain(mountIdx)
        "cave" -> "Cave - ${ReverbPresets.CAVES[caveIdx]}" to ReverbPresets.cave(caveIdx)
        else -> null
    }

    fun choose(c: String) {
        choice = c
        volume = base(c)?.second?.mix ?: 0.3f
    }

    LaunchedEffect(choice, roomIdx, hallIdx, mountIdx, caveIdx, volume) {
        val b = base(choice)
        if (b != null) {
            val p = b.second.copy(mix = volume)
            vm.selectEffect(PendingEffect(b.first) { ReverbEffect.process(it, p) })
        }
    }

    ScreenScaffold("Reverb", vm, onBack) {
        EffectInfo(vm)
        ChoiceButton("Short Stereo Reverb", choice == "short") { choose("short") }
        ChoiceButton("Stereo Reverb", choice == "stereo") { choose("stereo") }
        ChoiceButton("Room Reverb", choice == "room") { choose("room") }
        ChoiceButton("Concert Hall", choice == "hall") { choose("hall") }
        ChoiceButton("Mountain", choice == "mountain") { choose("mountain") }
        ChoiceButton("Cave", choice == "cave") { choose("cave") }

        val c = choice
        if (c == null) {
            Text("Choose a reverb preset.")
        } else {
            SectionTitle("${base(c)?.first ?: ""} settings")
            when (c) {
                "room" -> SimpleCombo(
                    "Room size (meters)", ReverbPresets.ROOM_SIZES.map { "$it meter" },
                    roomIdx, { roomIdx = it }
                )
                "hall" -> SimpleCombo("Hall size", ReverbPresets.HALLS, hallIdx, { hallIdx = it })
                "mountain" -> SimpleCombo("Height and position", ReverbPresets.MOUNTAINS, mountIdx, { mountIdx = it })
                "cave" -> SimpleCombo("Cave type", ReverbPresets.CAVES, caveIdx, { caveIdx = it })
            }
            LabeledSlider("Reverb volume", "${(volume * 100).toInt()}%", volume, 0f..1f) { volume = it }
            EffectActions(vm)
        }
    }
}
