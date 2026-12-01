package com.multiaudio.editor.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.EchoEffect
import com.multiaudio.editor.audio.EchoParams
import com.multiaudio.editor.audio.EchoPresets

@Composable
fun EchoScreen(vm: MainViewModel, onBack: () -> Unit) {
    var showCustom by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.selectEffect(null) }
    val pending = vm.pendingEffect?.name

    fun pick(name: String, p: EchoParams) = vm.selectEffect(PendingEffect(name) { EchoEffect.process(it, p) })

    ScreenScaffold("Echo", vm, onBack) {
        EffectInfo(vm)
        OptBtn("Short Echo", pending == "Short Echo") { pick("Short Echo", EchoPresets.SHORT) }
        OptBtn("Medium Echo", pending == "Medium Echo") { pick("Medium Echo", EchoPresets.MEDIUM) }
        OptBtn("Stereo Echo", pending == "Stereo Echo") { pick("Stereo Echo", EchoPresets.STEREO) }
        OptBtn("Custom Echo", pending == "Custom Echo") { showCustom = true }
        EffectActions(vm)
    }

    if (showCustom) {
        CustomEchoDialog(
            onDismiss = { showCustom = false },
            onApply = { params -> showCustom = false; pick("Custom Echo", params) }
        )
    }
}
