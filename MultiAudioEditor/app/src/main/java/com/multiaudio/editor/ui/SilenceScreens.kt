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
import com.multiaudio.editor.audio.SilenceEffect

/** Silence Remover: selected part or whole audio, RMS or peak detection, level, minimum length and what is left. */
@Composable
fun SilenceRemoverScreen(vm: MainViewModel, onBack: () -> Unit) {
    var scope by remember { mutableIntStateOf(0) }
    var method by remember { mutableIntStateOf(0) }        // 0 = RMS, 1 = Peak
    var level by remember { mutableFloatStateOf(-45f) }
    var minMs by remember { mutableFloatStateOf(300f) }
    var keepMs by remember { mutableFloatStateOf(100f) }

    LaunchedEffect(method, level, minMs, keepMs) {
        val mode = method
        val m = minMs.toInt()
        val k = keepMs.toInt()
        vm.selectEffect(
            PendingEffect(
                "Remove Silence",
                "method=${listOf("RMS", "peak", "RMS+peak")[mode]} level=${"%.0f".format(level)}dB minSilence=${m}ms keep=${k}ms",
                lengthChanging = true
            ) { SilenceEffect.remove(it, mode, level, m, k) }
        )
    }

    ScreenScaffold("Remove Silence", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo(
            "Remove silence from", listOf("Selected part", "Whole audio"), scope,
            { scope = it; if (it == 1) vm.selectAll() }
        )
        SimpleCombo(
            "Detect silence by",
            listOf("RMS (average loudness, best for speech)", "Peak (highest point, strict)", "RMS + Peak together (deepest removal)"), method,
            { method = it; level = if (it == 1) -40f else -45f }
        )
        StepField("Silence level", "dB", level, -80f..-10f, 1f, 0, dbChoices(-20f, -80f, 5f)) { level = it }
        StepField("Shortest silence to remove", "ms", minMs, 50f..5000f, 50f, 0, listOf(100f, 200f, 300f, 500f, 750f, 1000f, 2000f, 3000f)) { minMs = it }
        StepField("Silence left in each gap", "ms", keepMs, 0f..1000f, 25f, 0, listOf(0f, 50f, 100f, 150f, 200f, 300f, 500f)) { keepMs = it }
        Text(
            "Parts quieter than the silence level for at least the shortest time are cut out. The silence left in each gap keeps " +
                "the speech natural. A lower level (for example -55 dB) removes only real silence; a higher level also removes quiet speech.",
            style = MaterialTheme.typography.bodySmall
        )
        EffectActions(vm)
    }
}

/** Insert Silence (opened from the Edit screen, not from the Effects menu). */
@Composable
fun AddSilenceScreen(vm: MainViewModel, onBack: () -> Unit) {
    var where by remember { mutableIntStateOf(0) }
    var secs by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(where, secs) {
        val ms = (secs * 1000f).toLong()
        val atEnd = where == 1
        vm.selectEffect(
            PendingEffect("Insert Silence", "silence=${"%.2f".format(secs)}s ${if (atEnd) "after" else "before"} the selected part", lengthChanging = true) {
                SilenceEffect.add(it, ms, atEnd)
            }
        )
    }

    ScreenScaffold("Insert Silence", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Put the silence", listOf("Before the selected part (at the Start Marker)", "After the selected part"), where, { where = it })
        StepField("Silence length", "s", secs, 0.1f..60f, 0.1f, 1, stepChoices(10f, 0.5f, 0.5f)) { secs = it }
        Text(
            "Select the whole audio first to add silence at its very beginning or end.",
            style = MaterialTheme.typography.bodySmall
        )
        EffectActions(vm)
    }
}
