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

/**
 * All reverb presets are rendered in stereo. Only the chosen preset's combo box and its fine-tune
 * controls (level, decay time, pre-delay, damping) are shown.
 */
@Composable
fun ReverbScreen(vm: MainViewModel, onBack: () -> Unit) {
    var choice by remember { mutableStateOf<String?>(null) }
    var roomIdx by remember { mutableIntStateOf(1) }
    var hallIdx by remember { mutableIntStateOf(1) }
    var mountIdx by remember { mutableIntStateOf(0) }
    var caveIdx by remember { mutableIntStateOf(0) }
    var level by remember { mutableFloatStateOf(0.3f) }
    var decay by remember { mutableFloatStateOf(1f) }
    var preDelay by remember { mutableFloatStateOf(10f) }
    var damping by remember { mutableFloatStateOf(0.3f) }

    LaunchedEffect(Unit) { vm.selectEffect(null) }

    fun preset(c: String?): Pair<String, ReverbParams>? = when (c) {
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

    /** Loads the preset's own values into the fine-tune sliders. */
    fun load(c: String?) {
        val p = preset(c)?.second ?: return
        level = p.mix
        decay = p.rt60
        preDelay = p.preDelayMs.toFloat()
        damping = p.damping
    }

    fun choose(c: String) { choice = c; load(c) }

    LaunchedEffect(choice, roomIdx, hallIdx, mountIdx, caveIdx, level, decay, preDelay, damping) {
        val b = preset(choice)
        if (b != null) {
            val p = b.second.copy(mix = level, rt60 = decay, preDelayMs = preDelay.toInt(), damping = damping)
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
            SectionTitle("${preset(c)?.first ?: ""} settings")
            when (c) {
                "room" -> SimpleCombo(
                    "Room size (meters)", ReverbPresets.ROOM_SIZES.map { "$it meter" },
                    roomIdx, { roomIdx = it; load("room") }
                )
                "hall" -> SimpleCombo("Hall size", ReverbPresets.HALLS, hallIdx, { hallIdx = it; load("hall") })
                "mountain" -> SimpleCombo("Height and position", ReverbPresets.MOUNTAINS, mountIdx, { mountIdx = it; load("mountain") })
                "cave" -> SimpleCombo("Cave type", ReverbPresets.CAVES, caveIdx, { caveIdx = it; load("cave") })
            }
            LabeledSlider("Reverb level", "${(level * 100).toInt()}%", level, 0f..1f) { level = it }
            LabeledSlider("Decay time", "%.1f s".format(decay), decay, 0.1f..8f) { decay = it }
            LabeledSlider("Pre-delay", "${preDelay.toInt()} ms", preDelay, 0f..150f) { preDelay = it }
            LabeledSlider("Damping (muffled tone)", "${(damping * 100).toInt()}%", damping, 0f..0.9f) { damping = it }
            EffectActions(vm)
        }
    }
}
