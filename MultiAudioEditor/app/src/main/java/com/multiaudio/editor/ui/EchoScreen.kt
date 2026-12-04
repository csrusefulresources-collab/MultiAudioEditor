package com.multiaudio.editor.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.EchoEffect
import com.multiaudio.editor.audio.EchoParams
import com.multiaudio.editor.audio.EchoPresets

/** Choose an echo mode; only that mode's settings (and Preview / Save) are shown. */
@Composable
fun EchoScreen(vm: MainViewModel, onBack: () -> Unit) {
    var choice by remember { mutableStateOf<String?>(null) }
    var delay by remember { mutableFloatStateOf(300f) }
    var feedback by remember { mutableFloatStateOf(0.4f) }
    var volume by remember { mutableFloatStateOf(0.6f) }
    var spread by remember { mutableFloatStateOf(30f) }
    var pingPong by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.selectEffect(null) }

    fun choose(name: String, p: EchoParams) {
        choice = name
        delay = p.delayLeftMs.toFloat()
        feedback = p.feedback
        volume = p.mix
        spread = (p.delayRightMs - p.delayLeftMs).toFloat()
        pingPong = p.pingPong
    }

    LaunchedEffect(choice, delay, feedback, volume, spread, pingPong) {
        val name = choice
        if (name != null) {
            val p = EchoParams(delay.toInt(), (delay + spread).toInt(), feedback, volume, pingPong)
            vm.selectEffect(PendingEffect(name) { EchoEffect.process(it, p) })
        }
    }

    ScreenScaffold("Echo", vm, onBack) {
        EffectInfo(vm)
        ChoiceButton("Short Echo", choice == "Short Echo") { choose("Short Echo", EchoPresets.SHORT) }
        ChoiceButton("Medium Echo", choice == "Medium Echo") { choose("Medium Echo", EchoPresets.MEDIUM) }
        ChoiceButton("Stereo Echo", choice == "Stereo Echo") { choose("Stereo Echo", EchoPresets.STEREO) }
        ChoiceButton("Custom Echo", choice == "Custom Echo") { choose("Custom Echo", EchoParams(300, 330, 0.4f, 0.6f, false)) }

        val c = choice
        if (c == null) {
            Text("Choose an echo mode.")
        } else {
            SectionTitle("$c settings")
            LabeledSlider("Delay", "${delay.toInt()} ms", delay, 20f..1000f) { delay = it }
            LabeledSlider("Feedback (repeats)", "${(feedback * 100).toInt()}%", feedback, 0f..0.9f) { feedback = it }
            LabeledSlider("Echo volume", "${(volume * 100).toInt()}%", volume, 0f..1f) { volume = it }
            if (c == "Stereo Echo" || c == "Custom Echo") {
                LabeledSlider("Stereo spread", "${spread.toInt()} ms", spread, 0f..200f) { spread = it }
            }
            if (c == "Custom Echo") {
                SwitchRow("Ping-pong (left and right)", pingPong) { pingPong = it }
            }
            EffectActions(vm)
        }
    }
}
