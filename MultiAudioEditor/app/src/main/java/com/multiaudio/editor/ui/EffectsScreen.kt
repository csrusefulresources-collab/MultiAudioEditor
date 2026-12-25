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
        MenuBtn("Echo") { onOpen(Screen.ECHO) }
        MenuBtn("Reverb") { onOpen(Screen.REVERB) }
        MenuBtn("Sensor") { onOpen(Screen.SENSOR) }
        MenuBtn("Stereo Converter") { onOpen(Screen.STEREO) }
        MenuBtn("Add to Split") { vm.addToSplit() }
        if (vm.splitParts.isNotEmpty()) {
            MenuBtn("Clear Split List (${vm.splitParts.size} parts)") { vm.clearSplit() }
        }
        MenuBtn("Playback Speed") { onOpen(Screen.SPEED) }
        MenuBtn("Volume") { onOpen(Screen.VOLUME) }
        MenuBtn("Add Loop in Audio") { onOpen(Screen.LOOP) }
        MenuBtn("Telephonic Effect") { onOpen(Screen.TELEPHONE) }
        MenuBtn("Fade In") { onOpen(Screen.FADE_IN) }
        MenuBtn("Fade Out") { onOpen(Screen.FADE_OUT) }
        MenuBtn("Audio Ducking") { if (vm.openMix()) onOpen(Screen.DUCKING) }
        MenuBtn("Mix") { if (vm.openMix()) onOpen(Screen.MIX) }
    }
}

@Composable
private fun MenuBtn(text: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(text) }
}
