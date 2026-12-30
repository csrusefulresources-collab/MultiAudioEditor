package com.multiaudio.editor.ui

import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.StereoEffect

/** Stereo Converter: audio name, time, then the combo box (Low, Medium, High, Custom), Preview and Save. */
@Composable
fun StereoScreen(vm: MainViewModel, onBack: () -> Unit) {
    val names = StereoEffect.PRESETS.map { it.first } + "Custom level"
    var idx by remember { mutableIntStateOf(1) }
    var custom by remember { mutableFloatStateOf(50f) }
    val level = if (idx < StereoEffect.PRESETS.size) StereoEffect.PRESETS[idx].second else custom / 100f

    LaunchedEffect(idx, custom) {
        vm.selectEffect(PendingEffect("Stereo Converter: ${names[idx]}", "level=${"%.0f".format(level * 100)}%") {
            StereoEffect.process(it, level)
        })
    }

    ScreenScaffold("Stereo Converter", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Stereo level", names, idx, { idx = it })
        Text(
            when (idx) {
                0 -> "Low: mostly centered, a little stereo with gaps between the channels."
                1 -> "Medium: balanced stereo."
                2 -> "High: wide, complete left and right stereo."
                else -> "Custom: choose the stereo level yourself."
            }
        )
        if (idx == names.size - 1) {
            StepField("Stereo level", "%", custom, 0f..100f, 5f, 0, (1..20).map { it * 5f }) { custom = it }
            Slider(
                value = custom, onValueChange = { custom = Math.round(it / 5f) * 5f }, valueRange = 0f..100f,
                modifier = Modifier.semantics { contentDescription = "Stereo level slider, ${custom.toInt()} percent" }
            )
        }
        Text("Save makes the selected part (or the whole audio when it is all selected) stereo.")
        EffectActions(vm)
    }
}
