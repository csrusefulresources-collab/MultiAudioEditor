package com.multiaudio.editor.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import com.multiaudio.editor.MainViewModel

enum class Screen {
    HOME, SELECTION, EDIT, EFFECTS, ECHO, REVERB, SENSOR, LOOP, STEREO, SOUND_FX, SPEED, VOLUME, RECENT_FILES, TELEPHONE, FADE_IN, FADE_OUT, DUCKING, MIX, RECORDER, SETTINGS,
    CONVERT, CONVERT_BROWSER, CONVERT_LIST, MERGE, MERGE_LIST, CONVERT_RECENT, MERGE_RECENT,
    FLANGER, CHORUS, CRYSTALLIZE, HOME_SETTINGS, SILENCE_REMOVE, ADD_SILENCE, SPLIT_AUDIOS, PITCH, VIDEO_SLIDESHOW
}

/** Simple back stack: every Back goes exactly one step back (Echo -> Effects -> Home). */
@Composable
fun AppRoot(vm: MainViewModel) {
    var stackStr by rememberSaveable { mutableStateOf("HOME") }
    val stack = stackStr.split(",")
        .mapNotNull { runCatching { Screen.valueOf(it) }.getOrNull() }
        .ifEmpty { listOf(Screen.HOME) }
    val current = stack.last()

    // After Apply / Cut / Copy / Paste / Trim / Mix ... finished, go straight back to the Home screen
    var handledHome by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(vm.homeRequest) {
        if (vm.homeRequest != handledHome) {
            handledHome = vm.homeRequest
            stackStr = "HOME"
        }
    }

    // keep the private library up to date (selection, edits) a moment after every change
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { vm.audios }.collectLatest {
            delay(1500)
            vm.persistNow()
        }
    }
    ImportAndRecoveryDialogs(vm)
    androidx.compose.runtime.LaunchedEffect(vm.goHomeTick) { if (vm.goHomeTick > 0) stackStr = Screen.HOME.name }

    fun push(s: Screen) { stackStr = (stack + s).joinToString(",") { it.name } }
    fun pop() { if (stack.size > 1) stackStr = stack.dropLast(1).joinToString(",") { it.name } }

    BackHandler(enabled = stack.size > 1) { pop() }

    when (current) {
        Screen.HOME -> if (vm.videoMode) VideoHomeScreen(vm, onOpen = { push(it) }) else HomeScreen(
            vm = vm,
            onOpen = { push(it) }
        )
        Screen.SELECTION -> SelectionScreen(vm) { pop() }
        Screen.EDIT -> EditScreen(vm, onOpen = { push(it) }) { pop() }
        Screen.EFFECTS -> EffectsScreen(vm, onOpen = { push(it) }, onBack = { pop() })
        Screen.ECHO -> EchoScreen(vm) { pop() }
        Screen.REVERB -> ReverbScreen(vm) { pop() }
        Screen.SENSOR -> SensorScreen(vm) { pop() }
        Screen.STEREO -> StereoScreen(vm) { pop() }
        Screen.SOUND_FX -> SoundFxScreen(vm) { pop() }
        Screen.SPEED -> SpeedScreen(vm) { pop() }
        Screen.VOLUME -> VolumeScreen(vm) { pop() }
        Screen.LOOP -> LoopScreen(vm) { pop() }
        Screen.RECENT_FILES -> RecentFilesScreen(vm) { pop() }
        Screen.TELEPHONE -> TelephoneScreen(vm) { pop() }
        Screen.FADE_IN -> FadeScreen(vm, fadeOut = false) { pop() }
        Screen.FADE_OUT -> FadeScreen(vm, fadeOut = true) { pop() }
        Screen.DUCKING -> MixScreen(vm, ducking = true) { pop() }
        Screen.MIX -> MixScreen(vm, ducking = false) { pop() }
        Screen.RECORDER -> RecorderScreen(vm) { pop() }
        Screen.SETTINGS -> SettingsScreen(vm, onOpenRecent = { push(Screen.RECENT_FILES) }, onOpenHome = { push(Screen.HOME_SETTINGS) }) { pop() }
        Screen.HOME_SETTINGS -> HomeSettingsScreen(vm) { pop() }
        Screen.FLANGER -> FlangerScreen(vm) { pop() }
        Screen.CHORUS -> ChorusScreen(vm) { pop() }
        Screen.CRYSTALLIZE -> CrystallizeScreen(vm) { pop() }
        Screen.SILENCE_REMOVE -> SilenceRemoverScreen(vm) { pop() }
        Screen.PITCH -> PitchScreen(vm) { pop() }
        Screen.VIDEO_SLIDESHOW -> SlideshowScreen(vm) { pop() }
        Screen.SPLIT_AUDIOS -> SplitAudiosScreen(vm) { pop() }
        Screen.ADD_SILENCE -> AddSilenceScreen(vm) { pop() }
        Screen.CONVERT -> ConvertScreen(vm, onOpen = { push(it) }) { pop() }
        Screen.CONVERT_BROWSER -> ConvertBrowserScreen(vm) { com.multiaudio.editor.ConvertEngine.endPick(); pop() }
        Screen.CONVERT_LIST -> ConvertListScreen(vm) { pop() }
        Screen.MERGE -> MergeScreen(vm, onOpen = { push(it) }) { pop() }
        Screen.MERGE_LIST -> MergeListScreen(vm) { pop() }
        Screen.CONVERT_RECENT -> ToolRecentScreen(vm, com.multiaudio.editor.ToolRecents.CONVERT) { pop() }
        Screen.MERGE_RECENT -> ToolRecentScreen(vm, com.multiaudio.editor.ToolRecents.MERGE) { pop() }
    }
}
