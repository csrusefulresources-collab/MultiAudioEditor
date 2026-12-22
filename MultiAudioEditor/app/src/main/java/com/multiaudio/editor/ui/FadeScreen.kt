package com.multiaudio.editor.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.FadeCurve
import com.multiaudio.editor.audio.FadeEffect
import com.multiaudio.editor.audio.FadePresets
import kotlin.math.roundToInt

/**
 * Fade In or Fade Out on the selected part. A preset fills the sliders; moving a slider switches to "Custom".
 * (Sliders are used instead of text boxes.)
 */
@Composable
fun FadeScreen(vm: MainViewModel, fadeOut: Boolean, onBack: () -> Unit) {
    val presets = if (fadeOut) FadePresets.OUT else FadePresets.IN
    val names = presets.map { it.name } + "Custom"
    val custom = presets.size

    var preset by remember { mutableIntStateOf(0) }
    var levelDb by remember { mutableFloatStateOf(presets[0].levelDb) }
    var curve by remember { mutableIntStateOf(presets[0].curve.ordinal) }

    fun loadPreset(i: Int) {
        preset = i
        if (i < presets.size) {
            levelDb = presets[i].levelDb
            curve = presets[i].curve.ordinal
        }
    }

    val a = vm.selectedAudio
    val totalMs = if (a == null) 0L else (a.endMs - a.startMs)
    val title = if (fadeOut) "Fade Out" else "Fade In"
    val curves = FadeCurve.values()

    LaunchedEffect(fadeOut, levelDb, curve, totalMs) {
        val lvl = levelDb
        val cv = curves[curve]
        vm.selectEffect(
            PendingEffect(
                name = "$title (${"%.2f".format(lvl)} dB, ${cv.label})",
                details = "level=${"%.2f".format(lvl)} dB curve=${cv.label} length=${totalMs} ms",
                previewFromEnd = fadeOut
            ) { FadeEffect.process(it, fadeOut, lvl, cv, totalMs) }
        )
    }

    ScreenScaffold(title, vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("$title preset", names, preset, { loadPreset(it) }, Modifier.fillMaxWidth())

        SectionTitle("$title settings")
        LabeledSlider(
            if (fadeOut) "Final volume (dB)" else "Initial volume (dB)",
            "%.2f".format(levelDb), levelDb, FadePresets.SILENCE_DB..0f
        ) {
            levelDb = (it * 4f).roundToInt() / 4f
            preset = custom
        }
        val dbList = listOf(FadePresets.SILENCE_DB, -80f, -60f, -48f, -40f, -30f, -24f, -18f, -12f, -9f, -6f, -3f, -1f, -0.5f)
        val dbIdx = dbList.indexOfFirst { kotlin.math.abs(it - levelDb) < 0.01f }
        SimpleCombo(
            if (fadeOut) "Choose final volume" else "Choose initial volume",
            dbList.map { if (it <= FadePresets.SILENCE_DB + 0.5f) "Silence (${it.toInt()} dB)" else "%.1f dB".format(it) } + "Other (use the slider)",
            if (dbIdx >= 0) dbIdx else dbList.size,
            { i -> if (i < dbList.size) { levelDb = dbList[i]; preset = custom } },
            Modifier.fillMaxWidth()
        )
        SimpleCombo("Fade curve", curves.map { it.label }, curve, { curve = it; preset = custom }, Modifier.fillMaxWidth())
        Text(
            if (fadeOut) "The volume goes from full volume down to the final volume over the whole selected part. -160 dB is silence."
            else "The volume goes from the initial volume up to full volume over the whole selected part. -160 dB is silence."
        )
        Text("Preview plays ${if (fadeOut) "the last" else "the first"} 10 seconds of the fade. Save applies the fade to the selected part only.")
        EffectActions(vm)
    }
}
