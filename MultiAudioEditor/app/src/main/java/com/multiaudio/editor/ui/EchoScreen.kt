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
import com.multiaudio.editor.audio.EchoEffect
import com.multiaudio.editor.audio.EchoParams
import com.multiaudio.editor.audio.EchoPresets

private val MODES = listOf("Short Echo", "Medium Echo", "Stereo Echo", "Custom Echo")

private fun presetOf(i: Int): EchoParams = when (i) {
    0 -> EchoPresets.SHORT
    1 -> EchoPresets.MEDIUM
    2 -> EchoPresets.STEREO
    else -> EchoParams(300, 330, 0.4f, 0.6f, false)
}

/** The echo modes are in one combo box. Only the chosen mode's settings (and Preview / Save) are shown. */
@Composable
fun EchoScreen(vm: MainViewModel, onBack: () -> Unit) {
    val start = remember { presetOf(0) }
    var mode by remember { mutableIntStateOf(0) }
    var delay by remember { mutableFloatStateOf(start.delayLeftMs.toFloat()) }
    var feedback by remember { mutableFloatStateOf(start.feedback) }
    var volume by remember { mutableFloatStateOf(start.mix) }
    var spread by remember { mutableFloatStateOf((start.delayRightMs - start.delayLeftMs).toFloat()) }
    var pingPong by remember { mutableStateOf(start.pingPong) }

    fun load() {
        val p = presetOf(mode)
        delay = p.delayLeftMs.toFloat()
        feedback = p.feedback
        volume = p.mix
        spread = (p.delayRightMs - p.delayLeftMs).toFloat()
        pingPong = p.pingPong
    }

    LaunchedEffect(mode, delay, feedback, volume, spread, pingPong) {
        val p = EchoParams(delay.toInt(), (delay + spread).toInt(), feedback, volume, pingPong)
        vm.selectEffect(PendingEffect(MODES[mode], p.toString()) { EchoEffect.process(it, p) })
    }

    ScreenScaffold("Echo", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Echo mode", MODES, mode, { mode = it; load() })

        SectionTitle("${MODES[mode]} settings")
        LabeledSlider("Delay", "${delay.toInt()} ms", delay, 20f..1000f) { delay = it }
        LabeledSlider("Feedback (repeats)", "${(feedback * 100).toInt()}%", feedback, 0f..0.9f) { feedback = it }
        LabeledSlider("Echo volume", "${(volume * 100).toInt()}%", volume, 0f..1f) { volume = it }
        if (mode == 2 || mode == 3) {
            LabeledSlider("Stereo spread", "${spread.toInt()} ms", spread, 0f..200f) { spread = it }
        }
        if (mode == 3) {
            SwitchRow("Ping-pong (left and right)", pingPong) { pingPong = it }
        }
        Text("Slider changes are heard live while Preview is playing.")
        EffectActions(vm)
    }
}
