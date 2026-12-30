package com.multiaudio.editor.ui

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
import com.multiaudio.editor.audio.SensorEffect
import com.multiaudio.editor.audio.SensorType

private class SensorPreset(val name: String, val type: SensorType, val effectDb: Float, val originalDb: Float, val freq: Float, val crossMs: Int)

/** Beep quality (pitch): Low, Medium, High. */
private val BEEP_QUALITY = listOf("Low" to 500f, "Medium" to 1000f, "High" to 2000f)

/** To add more censor presets later, just append a SensorPreset here (type, volume dB, original dB, Hz, crossfade ms). */
private val PRESETS: List<SensorPreset> = listOf(
    SensorPreset("Beep", SensorType.BEEP, -6f, -80f, 1000f, 10),
    SensorPreset("Beep: Classic TV Bleep (1 kHz, loud)", SensorType.BEEP, 0f, -80f, 1000f, 5),
    SensorPreset("Beep: Deep Beep (500 Hz)", SensorType.BEEP, -6f, -80f, 500f, 10),
    SensorPreset("Beep: High Beep (2 kHz)", SensorType.BEEP, -9f, -80f, 2000f, 10),
    SensorPreset("Beep: Soft Beep over Quiet Original", SensorType.BEEP, -12f, -30f, 1000f, 15),
    SensorPreset("Clipboard", SensorType.CLIPBOARD, 0f, -6f, 1000f, 10),
    SensorPreset("Gibberish", SensorType.GIBBERISH, 0f, -80f, 1000f, 20),
    SensorPreset("Mute", SensorType.MUTE, 0f, -80f, 1000f, 10),
    SensorPreset("Overwrite", SensorType.OVERWRITE, 0f, -80f, 1000f, 10),
    SensorPreset("Quiet Buzz", SensorType.QUIET_BUZZ, -12f, -80f, 120f, 10),
    SensorPreset("Quiet Buzz: Bee Hum (180 Hz)", SensorType.QUIET_BUZZ, -14f, -80f, 180f, 10),
    SensorPreset("Quiet Buzz: Deep Hum (80 Hz)", SensorType.QUIET_BUZZ, -10f, -80f, 80f, 10),
    SensorPreset("Quiet Buzz: Mosquito (320 Hz)", SensorType.QUIET_BUZZ, -16f, -80f, 320f, 10),
    SensorPreset("Siren", SensorType.SIREN, -9f, -80f, 900f, 10),
    SensorPreset("Static", SensorType.STATIC, -12f, -80f, 1000f, 10),
    SensorPreset("Tune (Tone)", SensorType.TONE, -6f, -80f, 800f, 10),
    SensorPreset("Tune: Doorbell Tone (660 Hz)", SensorType.TONE, -9f, -80f, 660f, 20),
    SensorPreset("Tune: High Chime (1760 Hz)", SensorType.TONE, -12f, -80f, 1760f, 20),
    SensorPreset("Tune: Low Tone (330 Hz)", SensorType.TONE, -6f, -80f, 330f, 15),
    SensorPreset("Tune: Phone Tone (440 Hz)", SensorType.TONE, -9f, -80f, 440f, 10)
).sortedBy { it.name.lowercase() }

/** Sensor: same layout as Echo and Reverb (preset menu, text boxes with step buttons, Preview, Save). */
@Composable
fun SensorScreen(vm: MainViewModel, onBack: () -> Unit) {
    var typeIdx by remember { mutableIntStateOf(0) }
    var effectDb by remember { mutableFloatStateOf(PRESETS[0].effectDb) }
    var originalDb by remember { mutableFloatStateOf(PRESETS[0].originalDb) }
    var freq by remember { mutableFloatStateOf(PRESETS[0].freq) }
    var crossMs by remember { mutableFloatStateOf(PRESETS[0].crossMs.toFloat()) }
    var beepQ by remember { mutableIntStateOf(1) }

    fun load() {
        val p = PRESETS[typeIdx]
        effectDb = p.effectDb; originalDb = p.originalDb; freq = p.freq; crossMs = p.crossMs.toFloat()
        if (p.type == SensorType.BEEP) { beepQ = BEEP_QUALITY.indices.minByOrNull { Math.abs(BEEP_QUALITY[it].second - p.freq) } ?: 1 }
    }

    LaunchedEffect(typeIdx, effectDb, originalDb, freq, crossMs, beepQ) {
        val type = PRESETS[typeIdx].type
        val clip = vm.clipboard
        val cross = crossMs.toInt()
        val details = "type=${type.label} volume=${"%.1f".format(effectDb)}dB original=${"%.1f".format(originalDb)}dB " +
            "frequency=${freq.toInt()}Hz crossfade=${cross}ms"
        vm.selectEffect(PendingEffect("Sensor: ${type.label}", details) {
            SensorEffect.process(it, type, clip, freq, effectDb, originalDb, cross)
        })
    }

    ScreenScaffold("Sensor", vm, onBack) {
        EffectInfo(vm)
        SimpleCombo("Sensor type and preset", PRESETS.map { it.name }, typeIdx, { typeIdx = it; load() })

        val type = PRESETS[typeIdx].type
        SectionTitle("${PRESETS[typeIdx].name} settings")
        if (type == SensorType.CLIPBOARD || type == SensorType.OVERWRITE) {
            Text(
                if (vm.clipboard == null) "The clipboard is empty. Copy or cut audio first."
                else "The clipboard audio replaces the selected part.",
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall
            )
        }
        if (type == SensorType.BEEP) {
            SimpleCombo("Beep quality", BEEP_QUALITY.map { "${it.first} (${it.second.toInt()} Hz)" }, beepQ, { beepQ = it; freq = BEEP_QUALITY[it].second })
        }
        StepField("Volume", "dB", effectDb, -80f..12f, 0.5f, 1) { effectDb = it }
        StepField("Original volume", "dB", originalDb, -80f..0f, 1f, 1) { originalDb = it }
        if (type == SensorType.TONE || type == SensorType.QUIET_BUZZ || type == SensorType.SIREN) {
            StepField("Frequency", "Hz", freq, 50f..8000f, 10f, 0) { freq = it }
        }
        StepField("Crossfade", "ms", crossMs, 0f..1000f, 5f, 0) { crossMs = it }
        Text("-80 dB removes the sound completely. Changes are heard live while Preview is playing.")
        EffectActions(vm)
    }
}
