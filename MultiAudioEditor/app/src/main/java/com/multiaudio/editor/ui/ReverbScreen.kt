package com.multiaudio.editor.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.PendingEffect
import com.multiaudio.editor.audio.ReverbEffect
import com.multiaudio.editor.audio.ReverbParams
import com.multiaudio.editor.audio.ReverbPresets

/** All reverb presets are rendered in stereo. Each preset with sizes has its own combo box. */
@Composable
fun ReverbScreen(vm: MainViewModel, onBack: () -> Unit) {
    var roomIdx by remember { mutableIntStateOf(1) }
    var hallIdx by remember { mutableIntStateOf(1) }
    var mountIdx by remember { mutableIntStateOf(0) }
    var caveIdx by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { vm.selectEffect(null) }
    val pending = vm.pendingEffect?.name

    fun pick(name: String, p: ReverbParams) = vm.selectEffect(PendingEffect(name) { ReverbEffect.process(it, p) })
    fun pickRoom(i: Int) {
        val m = ReverbPresets.ROOM_SIZES[i]
        pick("Room Reverb $m m", ReverbPresets.room(m))
    }
    fun pickHall(i: Int) = pick("Concert Hall - ${ReverbPresets.HALLS[i]}", ReverbPresets.hall(i))
    fun pickMountain(i: Int) = pick("Mountain - ${ReverbPresets.MOUNTAINS[i]}", ReverbPresets.mountain(i))
    fun pickCave(i: Int) = pick("Cave - ${ReverbPresets.CAVES[i]}", ReverbPresets.cave(i))

    ScreenScaffold("Reverb", vm, onBack) {
        EffectInfo(vm)
        OptBtn("Short Stereo Reverb", pending == "Short Stereo Reverb") { pick("Short Stereo Reverb", ReverbPresets.SHORT_STEREO) }
        OptBtn("Stereo Reverb", pending == "Stereo Reverb") { pick("Stereo Reverb", ReverbPresets.STEREO) }

        OptBtn("Room Reverb", pending?.startsWith("Room Reverb") == true) { pickRoom(roomIdx) }
        SimpleCombo("Room size (meters)", ReverbPresets.ROOM_SIZES.map { "$it meter" }, roomIdx, { roomIdx = it; pickRoom(it) })

        OptBtn("Concert Hall", pending?.startsWith("Concert Hall") == true) { pickHall(hallIdx) }
        SimpleCombo("Hall size", ReverbPresets.HALLS, hallIdx, { hallIdx = it; pickHall(it) })

        OptBtn("Mountain", pending?.startsWith("Mountain") == true) { pickMountain(mountIdx) }
        SimpleCombo("Height and position", ReverbPresets.MOUNTAINS, mountIdx, { mountIdx = it; pickMountain(it) })

        OptBtn("Cave", pending?.startsWith("Cave") == true) { pickCave(caveIdx) }
        SimpleCombo("Cave type", ReverbPresets.CAVES, caveIdx, { caveIdx = it; pickCave(it) })

        EffectActions(vm)
    }
}
