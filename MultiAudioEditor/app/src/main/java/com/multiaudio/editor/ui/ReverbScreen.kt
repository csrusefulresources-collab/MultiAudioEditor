package com.multiaudio.editor.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.ReverbEffect
import com.multiaudio.editor.audio.ReverbParams
import com.multiaudio.editor.audio.ReverbPresets

private val TYPES = listOf(
    "Room Reverb", "Concert Hall", "Mountain", "Cave", "Short Stereo Reverb", "Stereo Reverb"
)

/**
 * First combo box = reverb type (Room is selected by default). Then only that type's own combo box
 * and its fine-tune controls are shown. All reverbs are rendered in stereo.
 */
@Composable
fun ReverbScreen(vm: MainViewModel, onBack: () -> Unit) {
    val start = remember { ReverbPresets.room(10) }
    var typeIdx by remember { mutableIntStateOf(0) }
    var roomIdx by remember { mutableIntStateOf(1) }
    var hallIdx by remember { mutableIntStateOf(1) }
    var mountIdx by remember { mutableIntStateOf(0) }
    var caveIdx by remember { mutableIntStateOf(0) }

    var size by remember { mutableFloatStateOf(start.size) }
    var decay by remember { mutableFloatStateOf(start.rt60) }
    var damping by remember { mutableFloatStateOf(start.damping) }
    var preDelay by remember { mutableFloatStateOf(start.preDelayMs.toFloat()) }
    var spread by remember { mutableFloatStateOf(start.spread) }
    var level by remember { mutableFloatStateOf(start.mix) }
    var dry by remember { mutableFloatStateOf(start.dry) }
    var loopDelay by remember { mutableFloatStateOf(1000f) }
    var loopFb by remember { mutableFloatStateOf(0.5f) }
    var loopLevel by remember { mutableFloatStateOf(0.5f) }

    fun preset(): Pair<String, ReverbParams> = when (typeIdx) {
        0 -> {
            val m = ReverbPresets.ROOM_SIZES[roomIdx]
            "Room Reverb $m m" to ReverbPresets.room(m)
        }
        1 -> "Concert Hall - ${ReverbPresets.HALLS[hallIdx]}" to ReverbPresets.hall(hallIdx)
        2 -> "Mountain - ${ReverbPresets.MOUNTAINS[mountIdx]}" to ReverbPresets.mountain(mountIdx)
        3 -> "Cave - ${ReverbPresets.CAVES[caveIdx]}" to ReverbPresets.cave(caveIdx)
        4 -> "Short Stereo Reverb" to ReverbPresets.SHORT_STEREO
        else -> "Stereo Reverb" to ReverbPresets.STEREO
    }

    /** Puts the preset's own values into the fine-tune controls. */
    fun load() {
        val p = preset().second
        size = p.size; decay = p.rt60; damping = p.damping; preDelay = p.preDelayMs.toFloat()
        spread = p.spread; level = p.mix; dry = p.dry
        loopDelay = if (p.loopDelayMs > 0) p.loopDelayMs.toFloat() else 1000f
        loopFb = if (p.loopDelayMs > 0) p.loopFeedback else 0.5f
        loopLevel = if (p.loopDelayMs > 0) p.loopLevel else 0f
    }

    val hasLoop = typeIdx == 2 || typeIdx == 3

    LaunchedEffect(
        typeIdx, roomIdx, hallIdx, mountIdx, caveIdx,
        size, decay, damping, preDelay, spread, level, dry, loopDelay, loopFb, loopLevel
    ) {
        val (name, base) = preset()
        val p = base.copy(
            size = size, rt60 = decay, damping = damping, preDelayMs = preDelay.toInt(),
            spread = spread, mix = level, dry = dry,
            loopDelayMs = if (hasLoop) loopDelay.toInt() else 0,
            loopFeedback = loopFb, loopLevel = if (hasLoop) loopLevel else 0f
        )
        vm.selectEffect(PendingEffect(name) { ReverbEffect.process(it, p) })
    }

    ScreenScaffold("Reverb", vm, onBack) {
        EffectInfo(vm)

        // 1) reverb type (Room by default)
        SimpleCombo("Reverb type", TYPES, typeIdx, { typeIdx = it; load() }, androidx.compose.ui.Modifier)

        // 2) only the chosen type's own options
        when (typeIdx) {
            0 -> SimpleCombo(
                "Room size (meters)", ReverbPresets.ROOM_SIZES.map { "$it meter" },
                roomIdx, { roomIdx = it; load() }
            )
            1 -> SimpleCombo("Hall size", ReverbPresets.HALLS, hallIdx, { hallIdx = it; load() })
            2 -> SimpleCombo("Height and position", ReverbPresets.MOUNTAINS, mountIdx, { mountIdx = it; load() })
            3 -> SimpleCombo("Cave type", ReverbPresets.CAVES, caveIdx, { caveIdx = it; load() })
            else -> Text("This preset has no extra options. Fine-tune it below.")
        }

        // 3) fine-tune controls for this preset
        SectionTitle("${preset().first} settings")
        LabeledSlider("Room size", "%.1f".format(size), size, 0.3f..4f) { size = it }
        LabeledSlider("Reverberance (decay time)", "%.1f s".format(decay), decay, 0.1f..8f) { decay = it }
        LabeledSlider("Damping (muffled tone)", "${(damping * 100).toInt()}%", damping, 0f..0.9f) { damping = it }
        LabeledSlider("Pre-delay", "${preDelay.toInt()} ms", preDelay, 0f..150f) { preDelay = it }
        LabeledSlider("Stereo spread", "${(spread * 100).toInt()}%", spread, 0f..1f) { spread = it }
        LabeledSlider("Reverb level (wet)", "${(level * 100).toInt()}%", level, 0f..1f) { level = it }
        LabeledSlider("Original level (dry)", "${(dry * 100).toInt()}%", dry, 0f..1f) { dry = it }
        if (hasLoop) {
            LabeledSlider("Echo delay", "${loopDelay.toInt()} ms", loopDelay, 100f..2500f) { loopDelay = it }
            LabeledSlider("Echo repeats", "${(loopFb * 100).toInt()}%", loopFb, 0f..0.9f) { loopFb = it }
            LabeledSlider("Echo level", "${(loopLevel * 100).toInt()}%", loopLevel, 0f..1f) { loopLevel = it }
        }
        Text("Slider changes are heard live while Preview is playing.")

        EffectActions(vm)
    }
}
