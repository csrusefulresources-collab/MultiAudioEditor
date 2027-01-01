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
import com.multiaudio.editor.audio.ChorusEffect
import com.multiaudio.editor.audio.ChorusPresets
import com.multiaudio.editor.audio.CrystallizeEffect
import com.multiaudio.editor.audio.CrystallizeStyles
import com.multiaudio.editor.audio.FlangerEffect
import com.multiaudio.editor.audio.FlangerPresets

@Composable
fun FlangerScreen(vm: MainViewModel, onBack: () -> Unit) {
    val presets = FlangerPresets.LIST
    var mode by remember { mutableIntStateOf(0) }
    var rate by remember { mutableFloatStateOf(presets[0].rateHz) }
    var delay by remember { mutableFloatStateOf(presets[0].delayMs) }
    var depth by remember { mutableFloatStateOf(presets[0].depthMs) }
    var fb by remember { mutableFloatStateOf(presets[0].feedbackPct) }
    var mix by remember { mutableFloatStateOf(presets[0].mixPct) }
    var stereo by remember { mutableStateOf(presets[0].stereo) }

    fun load() {
        val p = presets[mode]
        rate = p.rateHz; delay = p.delayMs; depth = p.depthMs; fb = p.feedbackPct; mix = p.mixPct; stereo = p.stereo
    }

    LaunchedEffect(mode, rate, delay, depth, fb, mix, stereo) {
        val details = "rate=${"%.2f".format(rate)}Hz delay=${"%.2f".format(delay)}ms depth=${"%.2f".format(depth)}ms " +
            "feedback=${"%.0f".format(fb)}% mix=${"%.0f".format(mix)}% stereo=$stereo"
        vm.selectEffect(PendingEffect("Flanger - " + presets[mode].name, details) {
            FlangerEffect.process(it, rate, delay, depth, fb, mix, stereo)
        })
    }

    ScreenScaffold("Flanger", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Flanger preset", presets.map { it.name }, mode, { mode = it; load() })
        SectionTitle("${presets[mode].name} settings")
        StepField("Rate", "Hz", rate, 0.01f..10f, 0.01f, 2, stepChoices(10f, 0.25f)) { rate = it }
        StepField("Delay", "ms", delay, 0.1f..10f, 0.1f, 1, stepChoices(10f, 0.5f)) { delay = it }
        StepField("Depth", "ms", depth, 0f..10f, 0.1f, 1, stepChoices(10f, 0.5f, 0.5f, true)) { depth = it }
        StepField("Feedback", "%", fb, -95f..95f, 5f, 0, (-19..19).map { it * 5f }) { fb = it }
        StepField("Mix", "%", mix, 0f..100f, 5f, 0, stepChoices(100f, 5f, 5f, true)) { mix = it }
        SwitchRow("Stereo (left and right sweep apart)", stereo) { stereo = it }
        Text("Changes are heard live while Preview is playing.")
        EffectActions(vm)
    }
}

@Composable
fun ChorusScreen(vm: MainViewModel, onBack: () -> Unit) {
    val presets = ChorusPresets.LIST
    var mode by remember { mutableIntStateOf(0) }
    var voices by remember { mutableFloatStateOf(presets[0].voices.toFloat()) }
    var delay by remember { mutableFloatStateOf(presets[0].delayMs) }
    var depth by remember { mutableFloatStateOf(presets[0].depthMs) }
    var rate by remember { mutableFloatStateOf(presets[0].rateHz) }
    var mix by remember { mutableFloatStateOf(presets[0].mixPct) }
    var spread by remember { mutableStateOf(presets[0].spread) }

    fun load() {
        val p = presets[mode]
        voices = p.voices.toFloat(); delay = p.delayMs; depth = p.depthMs; rate = p.rateHz; mix = p.mixPct; spread = p.spread
    }

    LaunchedEffect(mode, voices, delay, depth, rate, mix, spread) {
        val v = voices.toInt()
        val details = "voices=$v delay=${"%.1f".format(delay)}ms depth=${"%.1f".format(depth)}ms " +
            "rate=${"%.2f".format(rate)}Hz mix=${"%.0f".format(mix)}% spread=$spread"
        vm.selectEffect(PendingEffect("Chorus - " + presets[mode].name, details) {
            ChorusEffect.process(it, v, delay, depth, rate, mix, spread)
        })
    }

    ScreenScaffold("Chorus", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Chorus preset", presets.map { it.name }, mode, { mode = it; load() })
        SectionTitle("${presets[mode].name} settings")
        StepField("Voices", "count", voices, 1f..8f, 1f, 0, (1..8).map { it.toFloat() }) { voices = it }
        StepField("Delay", "ms", delay, 5f..60f, 1f, 1, stepChoices(60f, 5f, 5f)) { delay = it }
        StepField("Depth", "ms", depth, 0f..15f, 0.5f, 1, stepChoices(15f, 0.5f, 0.5f, true)) { depth = it }
        StepField("Rate", "Hz", rate, 0.05f..10f, 0.05f, 2, stepChoices(10f, 0.25f)) { rate = it }
        StepField("Mix", "%", mix, 0f..100f, 5f, 0, stepChoices(100f, 5f, 5f, true)) { mix = it }
        SwitchRow("Stereo spread (voices from left to right)", spread) { spread = it }
        Text("Changes are heard live while Preview is playing.")
        EffectActions(vm)
    }
}

@Composable
fun CrystallizeScreen(vm: MainViewModel, onBack: () -> Unit) {
    val styles = CrystallizeStyles.LIST
    var mode by remember { mutableIntStateOf(0) }
    var bass by remember { mutableFloatStateOf(styles[0].bassDb) }
    var midBass by remember { mutableFloatStateOf(styles[0].midBassDb) }
    var mid by remember { mutableFloatStateOf(styles[0].midDb) }
    var treble by remember { mutableFloatStateOf(styles[0].trebleDb) }
    var intensity by remember { mutableFloatStateOf(100f) }
    var noise by remember { mutableFloatStateOf(0f) }
    var sibilance by remember { mutableFloatStateOf(0f) }

    fun load() {
        val p = styles[mode]
        bass = p.bassDb; midBass = p.midBassDb; mid = p.midDb; treble = p.trebleDb
    }

    LaunchedEffect(mode, bass, midBass, mid, treble, intensity, noise, sibilance) {
        val st = styles[mode]
        val details = "style=${st.name} bass=${"%.1f".format(bass)}dB midBass=${"%.1f".format(midBass)}dB mid=${"%.1f".format(mid)}dB " +
            "treble=${"%.1f".format(treble)}dB intensity=${"%.0f".format(intensity)}% " +
            "noiseRemoval=${"%.0f".format(noise)}% sibilanceReduction=${"%.0f".format(sibilance)}%"
        vm.selectEffect(PendingEffect("Crystallize Audio - " + st.name, details) {
            CrystallizeEffect.process(it, bass, midBass, mid, treble, intensity, noise, sibilance, st)
        })
    }

    val pct = listOf(0f, 25f, 50f, 75f, 100f)
    ScreenScaffold("Crystallize Audio", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Style", styles.map { it.name + ": " + it.description }, mode, { mode = it; load() })
        SectionTitle("Tone")
        StepField("Bass", "dB", bass, -12f..12f, 0.5f, 1, dbChoices(12f, -12f, 1f)) { bass = it }
        StepField("Mid Bass", "dB", midBass, -12f..12f, 0.5f, 1, dbChoices(12f, -12f, 1f)) { midBass = it }
        StepField("Mid", "dB", mid, -12f..12f, 0.5f, 1, dbChoices(12f, -12f, 1f)) { mid = it }
        StepField("Treble", "dB", treble, -12f..12f, 0.5f, 1, dbChoices(12f, -12f, 1f)) { treble = it }
        StepField("Style intensity", "%", intensity, 0f..150f, 5f, 0, listOf(0f, 25f, 50f, 75f, 100f, 125f, 150f)) { intensity = it }
        SectionTitle("Cleaning (0 = off)")
        StepField("Background noise removal", "%", noise, 0f..100f, 5f, 0, pct) { noise = it }
        StepField("Whistle / sharp 's' and 'c' reduction", "%", sibilance, 0f..100f, 5f, 0, pct) { sibilance = it }
        Text("Noise removal and sibilance reduction need a moment to process. Use Preview, then Save applies the same style and settings.")
        EffectActions(vm)
    }
}
