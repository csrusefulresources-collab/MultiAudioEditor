package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.GainEffect

private val VOLUME_CHOICES = listOf(-30f, -24f, -18f, -12f, -9f, -6f, -3f, 0f, 3f, 6f, 9f, 12f, 18f, 24f)

/** Volume of the whole audio or of the selected part: combo box, text box with - / + and a slider. */
@Composable
fun VolumeScreen(vm: MainViewModel, onBack: () -> Unit) {
    var scope by remember { mutableIntStateOf(0) }
    var db by remember { mutableFloatStateOf(6f) }

    LaunchedEffect(db) {
        vm.selectEffect(PendingEffect("Volume", "gain=${"%.1f".format(db)}dB") { GainEffect.process(it, db) })
    }

    ScreenScaffold("Volume", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo(
            "Apply to", listOf("Selected part", "Whole audio"), scope,
            { scope = it; if (it == 1) vm.selectAll() }
        )
        SimpleCombo(
            "Choose volume change",
            VOLUME_CHOICES.map { (if (it > 0) "+" else "") + "%.0f dB".format(it) },
            VOLUME_CHOICES.indexOfFirst { kotlin.math.abs(it - db) < 0.01f }.let { if (it >= 0) it else 0 },
            { db = VOLUME_CHOICES[it] }
        )
        StepField("Volume change", "dB", db, -60f..30f, 0.5f, 1, dbChoices(30f, -60f, 3f)) { db = it }
        Slider(
            value = db, onValueChange = { db = Math.round(it * 2f) / 2f }, valueRange = -60f..30f,
            modifier = Modifier.semantics { contentDescription = "Volume change slider, ${"%.1f".format(db)} dB" }
        )
        Text("Negative values make it quieter, positive values louder. Very loud peaks are limited softly to avoid distortion.")
        EffectActions(vm)
    }
}
