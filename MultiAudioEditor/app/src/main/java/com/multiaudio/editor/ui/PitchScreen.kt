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
import com.multiaudio.editor.audio.PitchEffect

/** Pitch Control: the pitch of the selected part changes, the speed and the length stay the same. Preview, then Save. */
@Composable
fun PitchScreen(vm: MainViewModel, onBack: () -> Unit) {
    var semis by remember { mutableFloatStateOf(2f) }
    val choices = (-24..24).map { it * 0.5f }

    fun label(v: Float): String = when {
        v == 0f -> "Normal (0)"
        v > 0f -> "+%.1f semitones (higher)".format(v)
        else -> "%.1f semitones (lower)".format(v)
    }

    LaunchedEffect(semis) {
        vm.selectEffect(PendingEffect("Pitch Control", "pitch=${"%.1f".format(semis)} semitones (speed kept)") {
            PitchEffect.process(it, semis)
        })
    }

    ScreenScaffold("Pitch Control", vm, onBack) {
        EffectInfo(vm)
        StepField("Pitch", "semitones", semis, PitchEffect.MIN_SEMITONES..PitchEffect.MAX_SEMITONES, 0.5f, 1, choices, ::label) { semis = it }
        Slider(
            value = semis, onValueChange = { semis = Math.round(it * 2f) / 2f },
            valueRange = PitchEffect.MIN_SEMITONES..PitchEffect.MAX_SEMITONES,
            modifier = Modifier.semantics { contentDescription = "Pitch slider, ${"%.1f".format(semis)} semitones" }
        )
        Text("Only the pitch changes, not the speed or the length. Plus = higher (thinner) voice, minus = lower (deeper) voice; 12 semitones = one octave. Use Preview to listen, then Save. Select the whole audio first with All to change all of it.")
        EffectActions(vm)
    }
}
