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
    "Room Reverb", "Concert Hall", "Mountain", "Cave", "Studio and Special Spaces", "Short Stereo Reverb", "Stereo Reverb",
    "Professional Reverb Types", "Reverb Library (Venues and Spaces)"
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
    var specIdx by remember { mutableIntStateOf(0) }
    var proIdx by remember { mutableIntStateOf(0) }
    var libIdx by remember { mutableIntStateOf(0) }

    var size by remember { mutableFloatStateOf(start.size) }
    var decay by remember { mutableFloatStateOf(start.rt60) }
    var damping by remember { mutableFloatStateOf(start.damping) }
    var preDelay by remember { mutableFloatStateOf(start.preDelayMs.toFloat()) }
    var spread by remember { mutableFloatStateOf(start.spread) }
    var late by remember { mutableFloatStateOf(start.mix) }
    var early by remember { mutableFloatStateOf(start.early) }
    var dry by remember { mutableFloatStateOf(start.dry) }
    var echoScale by remember { mutableFloatStateOf(1f) }
    var echoLevel by remember { mutableFloatStateOf(1f) }

    fun preset(): Pair<String, ReverbParams> = when (typeIdx) {
        0 -> {
            val m = ReverbPresets.ROOM_SIZES[roomIdx]
            "Room Reverb $m m" to ReverbPresets.room(m)
        }
        1 -> "Concert Hall - ${ReverbPresets.HALLS[hallIdx]}" to ReverbPresets.hall(hallIdx)
        2 -> "Mountain - ${ReverbPresets.MOUNTAINS[mountIdx]}" to ReverbPresets.mountain(mountIdx)
        3 -> "Cave - ${ReverbPresets.CAVES[caveIdx]}" to ReverbPresets.cave(caveIdx)
        4 -> "Space - ${ReverbPresets.SPECIAL[specIdx]}" to ReverbPresets.special(specIdx)
        5 -> "Short Stereo Reverb" to ReverbPresets.SHORT_STEREO
        7 -> ReverbPresets.PRO[proIdx].let { "Professional - ${it.first}" to it.second }
        8 -> ReverbPresets.LIBRARY[libIdx].let { "Library - ${it.first}" to it.second }
        else -> "Stereo Reverb" to ReverbPresets.STEREO
    }

    /** Puts the preset's own values into the fine-tune controls. */
    fun load() {
        val p = preset().second
        size = p.size; decay = p.rt60; damping = p.damping; preDelay = p.preDelayMs.toFloat()
        spread = p.spread; late = p.mix; early = p.early; dry = p.dry
        echoScale = 1f; echoLevel = 1f
    }

    val hasEchoes = typeIdx == 2 || typeIdx == 3 || preset().second.echoes.isNotEmpty()

    LaunchedEffect(
        typeIdx, roomIdx, hallIdx, mountIdx, caveIdx, specIdx, proIdx, libIdx,
        size, decay, damping, preDelay, spread, late, early, dry, echoScale, echoLevel
    ) {
        val (name, base) = preset()
        val p = base.copy(
            size = size, rt60 = decay, damping = damping, preDelayMs = preDelay.toInt(),
            spread = spread, mix = late, early = early, dry = dry,
            echoScale = echoScale, echoLevel = echoLevel
        )
        vm.selectEffect(PendingEffect(name, p.toString()) { ReverbEffect.process(it, p) })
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
            4 -> SimpleCombo("Space", ReverbPresets.SPECIAL, specIdx, { specIdx = it; load() })
            7 -> SimpleCombo("Professional type", ReverbPresets.PRO.map { it.first }, proIdx, { proIdx = it; load() })
            8 -> SimpleCombo("Library space", ReverbPresets.LIBRARY.map { it.first }, libIdx, { libIdx = it; load() })
            else -> Text("This preset has no extra options. Fine-tune it below.")
        }

        // 3) fine-tune controls for this preset
        SectionTitle("${preset().first} settings")
        StepField("Room size", "x", size, 0.3f..4f, 0.1f, 1, stepChoices(4f, 0.1f, 0.3f)) { size = it }
        StepField("Reverberance (decay time)", "s", decay, 0.1f..10f, 0.1f, 1, stepChoices(10f, 0.1f)) { decay = it }
        StepField("Damping (muffled tone)", "%", damping * 100f, 0f..95f, 1f, 0) { damping = it / 100f }
        StepField("Pre-delay", "ms", preDelay, 0f..150f, 1f, 0, listOf(0f, 5f, 10f, 15f, 20f, 30f, 40f, 50f, 75f, 100f, 125f, 150f)) { preDelay = it }
        StepField("Stereo spread", "%", spread * 100f, 0f..100f, 1f, 0) { spread = it / 100f }
        StepField("Reverb level (late tail)", "%", late * 100f, 0f..60f, 1f, 0) { late = it / 100f }
        StepField("Early reflections", "%", early * 100f, 0f..60f, 1f, 0) { early = it / 100f }
        StepField("Original level (dry)", "%", dry * 100f, 0f..100f, 1f, 0) { dry = it / 100f }
        if (hasEchoes) {
            StepField("Echo distance", "x", echoScale, 0.3f..2.5f, 0.1f, 1) { echoScale = it }
            StepField("Echo level", "%", echoLevel * 100f, 0f..150f, 1f, 0) { echoLevel = it / 100f }
        }
        Text("Changes are heard live while Preview is playing.")

        EffectActions(vm)
    }
}
