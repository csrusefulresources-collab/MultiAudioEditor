package com.multiaudio.editor.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.PhonePresets
import com.multiaudio.editor.audio.TelephoneEffect

/** Makes the selected part sound like a phone call. Pick a type, fine-tune it, Preview, then Save. */
@Composable
fun TelephoneScreen(vm: MainViewModel, onBack: () -> Unit) {
    val start = remember { PhonePresets.preset(1) }
    var type by remember { mutableIntStateOf(1) }
    var low by remember { mutableFloatStateOf(start.lowCutHz) }
    var high by remember { mutableFloatStateOf(start.highCutHz) }
    var compress by remember { mutableFloatStateOf(start.compress) }
    var drive by remember { mutableFloatStateOf(start.drive) }
    var noise by remember { mutableFloatStateOf(start.noise) }
    var volume by remember { mutableFloatStateOf(0f) }

    fun load() {
        val p = PhonePresets.preset(type)
        low = p.lowCutHz; high = p.highCutHz; compress = p.compress
        drive = p.drive; noise = p.noise; volume = 0f
    }

    LaunchedEffect(type, low, high, compress, drive, noise, volume) {
        val base = PhonePresets.preset(type)
        val p = base.copy(
            lowCutHz = low, highCutHz = maxOf(high, low + 500f), compress = compress,
            drive = drive, noise = noise, volumeDb = volume
        )
        vm.selectEffect(
            PendingEffect("Telephonic Effect - ${PhonePresets.NAMES[type]}", p.toString()) {
                TelephoneEffect.process(it, p)
            }
        )
    }

    ScreenScaffold("Telephonic Effect", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Telephone type", PhonePresets.NAMES, type, { type = it; load() })
        SectionTitle("${PhonePresets.NAMES[type]} settings")
        StepField("Low cut", "Hz", low, 100f..1000f, 10f, 0, (1..10).map { it * 100f }) { low = it }
        StepField("High cut", "Hz", high, 1500f..8000f, 50f, 0, listOf(1500f, 2000f, 2500f, 3000f, 3400f, 4000f, 5000f, 6000f, 7000f, 8000f)) { high = it }
        StepField("Compression", "%", compress * 100f, 0f..100f, 5f, 0, (0..10).map { it * 10f }) { compress = it / 100f }
        StepField("Distortion", "%", drive * 100f, 0f..100f, 5f, 0, (0..10).map { it * 10f }) { drive = it / 100f }
        StepField("Line noise (hiss, hum, crackle)", "%", noise * 100f, 0f..100f, 5f, 0, (0..10).map { it * 10f }) { noise = it / 100f }
        StepField("Volume", "dB", volume, -12f..12f, 0.5f, 1, (-12..12).map { it.toFloat() }) { volume = it }
        Text("Changes are heard live while Preview is playing.")
        EffectActions(vm)
    }
}
