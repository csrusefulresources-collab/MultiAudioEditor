package com.multiaudio.editor.ui

import androidx.compose.material3.MaterialTheme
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
import com.multiaudio.editor.audio.LoopEffect

/** Add Loop in Audio: "Choose Loop" combo (1 to 10 or Custom), Preview and Save. */
@Composable
fun LoopScreen(vm: MainViewModel, onBack: () -> Unit) {
    val options = (1..10).map { "$it" } + "Custom"
    var idx by remember { mutableIntStateOf(0) }
    var custom by remember { mutableFloatStateOf(11f) }
    val repeats = if (idx < 10) idx + 1 else custom.toInt()

    LaunchedEffect(repeats) {
        vm.selectEffect(PendingEffect("Add Loop in Audio", "repeats=$repeats (played ${repeats + 1} times in total)", lengthChanging = true) {
            LoopEffect.process(it, repeats)
        })
    }

    ScreenScaffold("Add Loop in Audio", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Choose Loop (number of repeats)", options, idx, { idx = it })
        if (idx == 10) {
            StepField("Custom repeats", "times", custom, 1f..LoopEffect.MAX_REPEATS.toFloat(), 1f, 0) { custom = it }
        }
        Text(
            "The selected part is played once and then repeated $repeats more time(s), so it plays ${repeats + 1} times in total. " +
                "Everything before and after the selection stays in place.",
            style = MaterialTheme.typography.bodySmall
        )
        EffectActions(vm)
    }
}
