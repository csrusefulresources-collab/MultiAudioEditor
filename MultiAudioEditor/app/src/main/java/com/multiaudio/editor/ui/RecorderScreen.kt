package com.multiaudio.editor.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.audio.DuckPresets
import com.multiaudio.editor.audio.LiveMode
import com.multiaudio.editor.audio.RecSource
import com.multiaudio.editor.audio.RecState
import com.multiaudio.editor.audio.RecorderEngine
import com.multiaudio.editor.formatDuration
import kotlin.math.roundToInt

/** True when a wired / Bluetooth / USB headset (or headphones) is connected to the phone. */
fun isHeadsetConnected(ctx: Context): Boolean {
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val types = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID,
        26 // TYPE_BLE_HEADSET (Android 12+)
    )
    return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
}

@Composable
fun RecorderScreen(vm: MainViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val state = RecorderEngine.state
    val take = vm.recTake
    var showHeadsetDialog by remember { mutableStateOf(false) }
    var timeDialog by remember { mutableStateOf<String?>(null) }

    // ---- show engine errors / notes, and pick up a recording that stopped by itself ----
    LaunchedEffect(RecorderEngine.error) {
        RecorderEngine.error?.let { vm.showMessage(it); RecorderEngine.error = null }
    }
    LaunchedEffect(RecorderEngine.note) {
        RecorderEngine.note?.let { vm.showMessage(it); RecorderEngine.note = null }
    }
    LaunchedEffect(RecorderEngine.hasTake) {
        if (RecorderEngine.hasTake) vm.collectTake()
    }

    // ---- launchers ----
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            vm.importRecMusic(uri)
        }
    }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(vm.exportFormat.mime)
    ) { uri ->
        if (uri != null) vm.saveRecordingTo(uri) else vm.cancelRecAutoSave()
    }
    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) vm.beginRecording(r.resultCode, r.data)
        else vm.showMessage("Permission to record internal audio was not given.")
    }

    fun afterPermission() {
        if (RecorderEngine.needsProjection(vm.recSource)) {
            val mgr = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mgr.createScreenCaptureIntent())
        } else {
            vm.beginRecording(0, null)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) afterPermission()
        else vm.showMessage("Microphone permission is needed to record.")
    }

    fun proceed() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) needed += Manifest.permission.POST_NOTIFICATIONS
        if (needed.isEmpty()) afterPermission() else permissionLauncher.launch(needed.toTypedArray())
    }

    val live = vm.recSource == RecSource.BOTH && vm.recLive

    fun onStart() {
        if (RecorderEngine.needsProjection(vm.recSource) && Build.VERSION.SDK_INT < 29) {
            vm.showMessage("Internal Recording needs Android 10 or newer.")
            return
        }
        if (live) {
            if (vm.recMusicName == null) {
                vm.showMessage("Choose the background music first.")
                return
            }
            // without a headset the speaker sound would go back into the microphone
            if (!isHeadsetConnected(ctx)) {
                showHeadsetDialog = true
                vm.showMessage("Please connect a headset before starting the live recording.")
                return
            }
        }
        proceed()
    }

    // simple recording: after Stop the file is saved straight away (asks for the place only if "Ask before saving" is on)
    LaunchedEffect(vm.recAutoSave, take) {
        if (vm.recAutoSave && take != null) {
            if (vm.askBeforeSaving) saveLauncher.launch(vm.recordingFileName())
            else vm.saveRecordingToDefaultFolder()
        }
    }

    ScreenScaffold("Recorder", vm, onBack) {
        when {
            // ---------------- recording is running ----------------
            state != RecState.IDLE -> {
                SectionTitle(if (state == RecState.PAUSED) "Recording paused" else "Recording")
                Text(
                    formatDuration(RecorderEngine.elapsedMs),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Source: ${vm.recSource.label}" + if (live) " (Live, ${vm.recLiveMode.label})" else "",
                    style = MaterialTheme.typography.bodyMedium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state == RecState.PAUSED) {
                        Button(
                            onClick = { vm.resumeRecording() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Resume") }
                    } else {
                        OutlinedButton(
                            onClick = { vm.pauseRecording() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) { Text("Pause") }
                    }
                    Button(
                        onClick = { vm.stopRecording() },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Stop") }
                }
                if (live) {
                    HorizontalDivider()
                    SectionTitle("Live levels")
                    if (vm.recLiveMode == LiveMode.MIXING) {
                        VolumeControl("Voice volume", vm.recVoiceVol) { vm.updateRecVoiceVol(it) }
                    }
                    VolumeControl("Music volume", vm.recMusicVol) { vm.updateRecMusicVol(it) }
                }
            }

            // ---------------- finished: Preview / Save / Discard ----------------
            take != null -> {
                SectionTitle("Recording finished")
                Text("Duration: ${formatDuration(take.durationMs)}")
                Text(
                    "It will be saved as ${vm.exportFormat.label}, ${vm.exportSampleRate} Hz, " +
                        if (vm.exportChannels == 1) "Mono." else "Stereo.",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = { vm.toggleRecPreview() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(if (vm.isPreviewPlaying) "Stop Preview" else "Play Preview") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (vm.askBeforeSaving) saveLauncher.launch(vm.recordingFileName())
                            else vm.saveRecordingToDefaultFolder()
                        },
                        enabled = !vm.isBusy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Save") }
                    OutlinedButton(
                        onClick = { vm.discardRecording() },
                        enabled = !vm.isBusy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) { Text("Discard") }
                }
            }

            // ---------------- setup ----------------
            else -> {
                SectionTitle("Select Recording Source")
                val sources = RecSource.values()
                SimpleCombo(
                    "Recording source", sources.map { it.label }, vm.recSource.ordinal,
                    { vm.updateRecSource(sources[it]) }, Modifier.fillMaxWidth()
                )
                Text(vm.recSource.help, style = MaterialTheme.typography.bodySmall)
                Text(
                    "Quality (from Settings): ${vm.exportFormat.label}, ${vm.exportSampleRate} Hz, " +
                        if (vm.exportChannels == 1) "Mono" else "Stereo",
                    style = MaterialTheme.typography.bodySmall
                )

                if (vm.recSource == RecSource.BOTH) {
                    SwitchRow("Use Live Recording", vm.recLive) { vm.updateRecLive(it) }
                }

                if (live) {
                    HorizontalDivider()
                    SectionTitle("Choose Background Music")
                    Button(
                        onClick = { musicPicker.launch(arrayOf("audio/*")) },
                        enabled = !vm.isBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Choose") }
                    Text(
                        vm.recMusicName?.let { "Music: $it (${formatDuration(vm.recMusicDurationMs)})" }
                            ?: "No music chosen yet.",
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )

                    SectionTitle("Choose Music Mode")
                    val modes = LiveMode.values()
                    SimpleCombo(
                        "Music mode", modes.map { it.label }, vm.recLiveMode.ordinal,
                        { vm.updateRecLiveMode(modes[it]) }, Modifier.fillMaxWidth()
                    )

                    if (vm.recLiveMode == LiveMode.DUCKING) {
                        // no voice-volume control here: only the music level and the ducking controls
                        SimpleCombo(
                            "Ducking effect", DuckPresets.ALL.map { it.name }, vm.recDuckPreset,
                            { vm.updateRecDuckPreset(it) }, Modifier.fillMaxWidth()
                        )
                        LabeledSlider("Silence level", "${vm.recDuckSilence}%", vm.recDuckSilence.toFloat(), 0f..100f) {
                            vm.updateRecDuckSilence(it.roundToInt())
                        }
                        LabeledSlider("Music lowered by", "${vm.recDuckAmount}%", vm.recDuckAmount.toFloat(), 10f..90f) {
                            vm.updateRecDuckAmount(it.roundToInt())
                        }
                        VolumeControl("Music volume", vm.recMusicVol) { vm.updateRecMusicVol(it) }
                    } else {
                        VolumeControl("Voice volume", vm.recVoiceVol) { vm.updateRecVoiceVol(it) }
                        VolumeControl("Music volume", vm.recMusicVol) { vm.updateRecMusicVol(it) }
                    }

                    if (vm.recMusicName != null) {
                        SectionTitle("Music timeline")
                        Text("Music starts from: ${formatDuration(vm.recMusicStartMs)}")
                        OutlinedButton(
                            onClick = { timeDialog = "start" },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("Set Music Start") }
                        Text(
                            "Music is cut at: " +
                                if (vm.recMusicEndMs <= 0L) "the end of the music" else formatDuration(vm.recMusicEndMs)
                        )
                        OutlinedButton(
                            onClick = { timeDialog = "end" },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("Set Music Cut Point") }
                        SwitchRow("Repeat the music if it ends before the recording", vm.recMusicLoop) { vm.updateRecLoop(it) }
                    }
                    Text(
                        "Use a headset: your voice, the music and the ducking are played in it while recording.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                HorizontalDivider()
                Button(
                    onClick = { onStart() },
                    enabled = !vm.isBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                ) { Text("Start") }
            }
        }
    }

    if (showHeadsetDialog) {
        AlertDialog(
            onDismissRequest = { showHeadsetDialog = false },
            title = { Text("Headset needed") },
            text = { Text("Please connect a headset (wired, USB or Bluetooth) and press Start again.") },
            confirmButton = { TextButton(onClick = { showHeadsetDialog = false }) { Text("OK") } }
        )
    }

    when (timeDialog) {
        "start" -> TimeInputDialog(
            title = "Music start time",
            durationMs = vm.recMusicDurationMs,
            initialMs = vm.recMusicStartMs,
            onDismiss = { timeDialog = null },
            onOk = { vm.setRecMusicStart(it); timeDialog = null }
        )
        "end" -> TimeInputDialog(
            title = "Music cut time (0 = play to the end)",
            durationMs = vm.recMusicDurationMs,
            initialMs = vm.recMusicEndMs,
            onDismiss = { timeDialog = null },
            onOk = { vm.setRecMusicEnd(it); timeDialog = null }
        )
    }
}
