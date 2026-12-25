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

private class EchoPreset(
    val name: String, val echoes: Int, val delay: Float, val volumeDb: Float, val feedbackDb: Float, val stereo: Boolean
)

private val PRESETS = listOf(
    EchoPreset("Stereo echoes", 6, 0.5f, -6f, -60f, true),
    EchoPreset("Short stereo echoes", 8, 0.1f, -3f, -60f, true),
    EchoPreset("Short echo", 3, 0.1f, -6f, -14f, false),
    EchoPreset("Medium echo", 4, 0.35f, -4.4f, -7f, false),
    EchoPreset("Custom echo", 4, 0.3f, -8f, -20f, false)
)

/**
 * Echo presets are in one combo box. Echoes, Delay, Volume and Feedback are text boxes with step buttons.
 */
@Composable
fun EchoScreen(vm: MainViewModel, onBack: () -> Unit) {
    var mode by remember { mutableIntStateOf(0) }
    var echoes by remember { mutableFloatStateOf(PRESETS[0].echoes.toFloat()) }
    var delay by remember { mutableFloatStateOf(PRESETS[0].delay) }
    var volume by remember { mutableFloatStateOf(PRESETS[0].volumeDb) }
    var feedback by remember { mutableFloatStateOf(PRESETS[0].feedbackDb) }
    var stereo by remember { mutableStateOf(PRESETS[0].stereo) }

    fun load() {
        val p = PRESETS[mode]
        echoes = p.echoes.toFloat(); delay = p.delay; volume = p.volumeDb; feedback = p.feedbackDb; stereo = p.stereo
    }

    LaunchedEffect(mode, echoes, delay, volume, feedback, stereo) {
        val n = echoes.toInt()
        val details = "echoes=$n delay=${"%.4f".format(delay)}s volume=${"%.1f".format(volume)}dB " +
            "feedback=${"%.1f".format(feedback)}dB stereo=$stereo"
        vm.selectEffect(PendingEffect(PRESETS[mode].name, details) {
            EchoEffect.processMulti(it, n, delay, volume, feedback, stereo)
        })
    }

    ScreenScaffold("Echo", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Echo preset", PRESETS.map { it.name }, mode, { mode = it; load() })

        SectionTitle("${PRESETS[mode].name} settings")
        StepField("Echoes", "count", echoes, 1f..50f, 1f, 0, (1..10).map { it.toFloat() }) { echoes = it }
        StepField("Delay", "s", delay, 0.01f..10f, 0.01f, 4, stepChoices(10f, 0.1f)) { delay = it }
        StepField("Volume", "dB", volume, -100f..0f, 0.5f, 1, dbChoices(0f, -100f, 2f)) { volume = it }
        StepField("Feedback", "dB", feedback, -100f..-1f, 1f, 1, dbChoices(-1f, -100f, 3f)) { feedback = it }
        SwitchRow("Stereo (echoes alternate left and right)", stereo) { stereo = it }
        Text("Changes are heard live while Preview is playing.")
        EffectActions(vm)
    }
}
