package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel

/** Effects menu: each entry opens its own dedicated window. */
@Composable
fun EffectsScreen(vm: MainViewModel, onOpen: (Screen) -> Unit, onBack: () -> Unit) {
    ScreenScaffold("Effects", vm, onBack) {
        val a = vm.selectedAudio
        Text(if (a == null) "No audio selected." else "Audio: ${a.name}")
        // all effects in alphabetical order
        MenuBtn(if (vm.videoMode) "Add Loop in Video" else "Add Loop in Audio") { onOpen(Screen.LOOP) }
        MenuBtn("Add to Save Selection") { vm.addToSplit() }
        MenuBtn(if (vm.videoMode) "Video Ducking" else "Audio Ducking") { if (vm.openMix()) onOpen(Screen.DUCKING) }
        MenuBtn("Chorus") { onOpen(Screen.CHORUS) }
        if (vm.splitParts.isNotEmpty()) {
            MenuBtn("Clear All Save Selection Parts (${vm.splitParts.size} parts)") { vm.clearSplit() }
        }
        MenuBtn("Crystallize Audio") { onOpen(Screen.CRYSTALLIZE) }
        MenuBtn("Echo") { onOpen(Screen.ECHO) }
        MenuBtn("Fade In") { onOpen(Screen.FADE_IN) }
        MenuBtn("Fade Out") { onOpen(Screen.FADE_OUT) }
        MenuBtn("Flanger") { onOpen(Screen.FLANGER) }
        MenuBtn("Audio Video Mixer") { if (vm.openMix()) onOpen(Screen.MIX) }
        MenuBtn("Pitch Control") { onOpen(Screen.PITCH) }
        MenuBtn("Playback Speed") { onOpen(Screen.SPEED) }
        MenuBtn("Reverb") { onOpen(Screen.REVERB) }
        MenuBtn("Sensor") { onOpen(Screen.SENSOR) }
        if (!vm.videoMode) MenuBtn("Sound Effects") { onOpen(Screen.SOUND_FX) }
        MenuBtn("3D Converter") { onOpen(Screen.STEREO) }
        MenuBtn("Telephonic Effect") { onOpen(Screen.TELEPHONE) }
        MenuBtn("Volume") { onOpen(Screen.VOLUME) }
    }
}

@Composable
private fun MenuBtn(text: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(text) }
}
