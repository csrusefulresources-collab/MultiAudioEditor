package com.multiaudio.editor.ui

import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.SpeedEffect

/** Playback speed 0.5 to 4.0 for the selected part, the pitch stays the same. */
@Composable
fun SpeedScreen(vm: MainViewModel, onBack: () -> Unit) {
    var speed by remember { mutableFloatStateOf(1.5f) }
    val choices = listOf(0.5f, 0.6f, 0.75f, 0.8f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 3.5f, 4f)

    LaunchedEffect(speed) {
        vm.selectEffect(PendingEffect("Playback Speed", "speed=${"%.2f".format(speed)}x (pitch kept)", lengthChanging = true) {
            SpeedEffect.process(it, speed)
        })
    }

    ScreenScaffold("Playback Speed", vm, onBack) {
        EffectInfo(vm)
        StepField("Speed", "x", speed, SpeedEffect.MIN..SpeedEffect.MAX, 0.05f, 2, choices, { if (it == 1f) "Normal (1.00x)" else "%.2fx".format(it) }) { speed = it }
        Slider(
            value = speed, onValueChange = { speed = Math.round(it * 20f) / 20f },
            valueRange = SpeedEffect.MIN..SpeedEffect.MAX,
            modifier = Modifier.semantics { contentDescription = "Speed slider, ${"%.2f".format(speed)} times" }
        )
        Text("Only the speed changes, not the pitch. The selected part becomes shorter (faster) or longer (slower). Select the whole audio first with All to change all of it.")
        EffectActions(vm)
    }
}
