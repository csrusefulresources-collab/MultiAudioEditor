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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.ConvertEngine
import com.multiaudio.editor.audio.ExportFormat
import com.multiaudio.editor.MarkerMode
import com.multiaudio.editor.SelectionMode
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
        ActivityResultContracts.CreateDocument(vm.recFormat.mime)
    ) { uri ->
        if (uri != null) vm.saveRecordingTo(uri) else vm.cancelRecAutoSave()
    }
    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) vm.beginRecording(r.resultCode, r.data)
        else vm.showMessage("Permission to record internal audio was not given.")
    }

    fun afterPermission() {
        if (RecorderEngine.needsProjection(vm.recSource, vm.recSource == RecSource.BOTH && vm.recLive)) {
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
        if (RecorderEngine.needsProjection(vm.recSource, live) && Build.VERSION.SDK_INT < 29) {
            vm.showMessage("Internal Recording needs Android 10 or newer.")
            return
        }
        val withMusic = live && vm.recLiveMode != LiveMode.OFF
        if (withMusic) {
            if (vm.recMusicName == null) {
                vm.showMessage("Choose the background music first.")
                return
            }
            // Settings > "Require hands-free during live recording": ON = a headset must be connected,
            // OFF = it records without one, and then the music is not played aloud (no doubling / echo)
            if (vm.requireHandsFree && !isHeadsetConnected(ctx)) {
                showHeadsetDialog = true
                vm.showMessage("Please connect a headset before starting the live recording.")
                return
            }
            if (!vm.requireHandsFree && !isHeadsetConnected(ctx)) {
                vm.showMessage("No headset: the music and your voice will not be played aloud, only recorded, so there is no echo.")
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

    // Pause / Resume and Stop (and the three effect toggles) are pinned at the bottom: they can never scroll away
    val quickBar: (@Composable () -> Unit)? =
        if (state != RecState.IDLE) ({
            androidx.compose.material3.Surface(tonalElevation = 3.dp, modifier = Modifier.navigationBarsPadding()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (vm.fxRunning()) LiveFxQuickToggles(vm)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state == RecState.PAUSED) {
                            Button(onClick = { vm.resumeRecording() }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Resume") }
                        } else {
                            OutlinedButton(onClick = { vm.pauseRecording() }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Pause") }
                        }
                        Button(onClick = { vm.stopRecording() }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Stop") }
                    }
                }
            }
        }) else null

    ScreenScaffold("Recorder", vm, onBack, bottomBar = quickBar) {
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
                Text("Pause, Resume and Stop are at the bottom of the screen.", style = MaterialTheme.typography.bodySmall)
                if (state == RecState.PAUSED) {
                    // listen to the part recorded so far (with its music) before going on; Resume attaches the next part
                    Button(
                        onClick = { vm.previewPausedRecording(0) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text(if (vm.isPreviewPlaying) "Stop Preview" else "Preview Recording So Far") }
                    OutlinedButton(
                        onClick = { vm.previewPausedRecording(10) },
                        enabled = !vm.isPreviewPlaying,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Preview Last 10 Seconds") }
                    Text(
                        "The earlier part stays attached: after Resume the recording and the music go on from this point.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (RecorderEngine.leadInLeftMs > 0L) {
                    Text(
                        "Music only: your voice is recorded from the Start Marker, in about ${(RecorderEngine.leadInLeftMs + 999L) / 1000L} seconds.",
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                if (live && vm.recLiveMode != LiveMode.OFF) {
                    HorizontalDivider()
                    SectionTitle("Live levels")
                    if (vm.recLiveMode == LiveMode.MIXING) {
                        VolumeControl("Voice volume", vm.recVoiceVol) { vm.updateRecVoiceVol(it) }
                    }
                    VolumeControl("Music volume", vm.recMusicVol) { vm.updateRecMusicVol(it) }
                    SwitchRow("Listen Your Audio During Recording", vm.recListenVoice) { vm.updateRecListenVoice(it) }
                }
                if (vm.fxRunning()) {
                    HorizontalDivider()
                    LiveFxControls(vm)
                } else if (vm.recSource == RecSource.MIC) {
                    Text("No live effect was on when this recording started, so effects cannot be added now.", style = MaterialTheme.typography.bodySmall)
                }
            }

            // ---------------- finished: Preview / Save / Discard ----------------
            take != null -> {
                SectionTitle("Recording finished")
                Text("Duration: ${formatDuration(take.durationMs)}")
                Text(
                    "It will be saved as ${vm.recFormat.label}, ${vm.recRate} Hz, " +
                        if (vm.recChannels == 1) "Mono." else "Stereo.",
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
                var showQuality by remember { mutableStateOf(false) }
                OutlinedButton(
                    onClick = { showQuality = !showQuality },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Set Quality for Recording") }
                Text(
                    "Now: ${vm.recFormat.label}, ${vm.recRate} Hz, " + (if (vm.recChannels == 1) "Mono" else "Stereo") +
                        (if (vm.recFormat == ExportFormat.WAV || vm.recFormat == ExportFormat.FLAC) "" else ", ${vm.recBitrate} kbps"),
                    style = MaterialTheme.typography.bodySmall
                )
                if (showQuality) {
                    val fmts = ExportFormat.values()
                    val lossless = vm.recFormat == ExportFormat.WAV || vm.recFormat == ExportFormat.FLAC
                    val rates = ConvertEngine.rateOptions(vm.recFormat)
                    val bitrates = ConvertEngine.bitrateOptions(vm.recFormat, vm.recRate)
                    SimpleCombo("Format", fmts.map { it.label }, vm.recFormat.ordinal, { vm.updateRecFormat(fmts[it]) }, Modifier.fillMaxWidth())
                    if (!lossless) SimpleCombo(
                        "Bitrate", bitrates.map { "$it kbps" }, bitrates.indexOf(vm.recBitrate).coerceAtLeast(0),
                        { vm.updateRecBitrate(bitrates[it]) }, Modifier.fillMaxWidth()
                    )
                    SimpleCombo(
                        "Sample Rate", rates.map { "$it Hz" }, rates.indexOf(vm.recRate).coerceAtLeast(0),
                        { vm.updateRecRate(rates[it]) }, Modifier.fillMaxWidth()
                    )
                    SimpleCombo(
                        "Channel", listOf("Mono", "Stereo"), if (vm.recChannels == 1) 0 else 1,
                        { vm.updateRecChannels(if (it == 0) 1 else 2) }, Modifier.fillMaxWidth()
                    )
                    Text(
                        "These settings are used for the recording (microphone, phone sound, both and live recording). " +
                            "Music import and playback keep their own quality.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (vm.recSource == RecSource.BOTH) {
                    SwitchRow("Use Live Recording", vm.recLive) { vm.updateRecLive(it) }
                }

                if (live) {
                    HorizontalDivider()
                    // ---- same layout as the Effects menu (Audio Ducking / Mix), without Preview / Stop / Apply ----
                    SectionTitle("Choose Music Mode")
                    val modes = LiveMode.values()
                    SimpleCombo(
                        "Music mode", modes.map { it.label }, vm.recLiveMode.ordinal,
                        { vm.updateRecLiveMode(modes[it]) }, Modifier.fillMaxWidth()
                    )

                    if (vm.recLiveMode == LiveMode.OFF) {
                        Text(
                            "Music is off: no background music is used. Switch Echo, Reverb or Telephonic on below to record " +
                                "your voice with a live effect.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                    SectionTitle("Choose Background Music")
                    Button(
                        onClick = { musicPicker.launch(arrayOf("audio/*", "video/*")) },
                        enabled = !vm.isBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Choose") }
                    if (vm.recMusicLoading) {
                        // progress area: the music name first, then the progress with its percentage, then Cancel
                        Text(
                            "Importing music: " + vm.recMusicLoadName.ifBlank { "..." },
                            fontWeight = FontWeight.Bold
                        )
                        ProgressCard("Importing music", vm.recMusicLoadProgress)
                        OutlinedButton(
                            onClick = { vm.cancelRecMusicImport() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("Cancel") }
                    } else {
                        Text(
                            vm.recMusicName?.let { "Music: $it (${formatDuration(vm.recMusicDurationMs)})" }
                                ?: "No music chosen yet.",
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        )
                    }

                    if (vm.recLiveMode == LiveMode.DUCKING) {
                        SimpleCombo(
                            "Ducking preset", DuckPresets.ALL.map { it.name }, vm.recDuckPreset,
                            { vm.updateRecDuckPreset(it) }, Modifier.fillMaxWidth()
                        )
                        // same controls as Effects > Audio Ducking
                        StepField("Fade out", "s", vm.recDuckFadeOutMs / 1000f, 0.01f..3f, 0.05f, 2, stepChoices(3f, 0.05f)) {
                            vm.updateRecDuckFadeOut((it * 1000f).roundToInt())
                        }
                        StepField("Fade in", "s", vm.recDuckFadeInMs / 1000f, 0.01f..3f, 0.05f, 2, stepChoices(3f, 0.05f)) {
                            vm.updateRecDuckFadeIn((it * 1000f).roundToInt())
                        }
                        StepField("Silence level", "dB", vm.recDuckSilenceDb, -80f..-6f, 1f, 2, dbChoices()) { vm.updateRecDuckSilenceDb(it) }
                        StepField("Silence allowed", "s", vm.recDuckHoldMs / 1000f, 0f..5f, 0.05f, 2, stepChoices(5f, 0.1f, withZero = true)) {
                            vm.updateRecDuckHoldMs((it * 1000f).roundToInt())
                        }
                        Text(
                            "Silence level is the voice level below which it counts as silence. Silence allowed is how long a pause " +
                                "must last, on top of the fade times, before the music fades back in. The music depth comes from the preset. " +
                                "Live ducking cannot look ahead, so the music starts going down when your voice starts.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        SectionTitle("Volume")
                        VolumeControl("Music volume", vm.recMusicVol) { vm.updateRecMusicVol(it) }
                    } else {
                        SectionTitle("Volume")
                        Text(
                            "-50 is mute and 50 is the balanced default. Double-tap a slider to return to 50. 100 is the loudest.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        VolumeControl("Audio volume", vm.recVoiceVol) { vm.updateRecVoiceVol(it) }
                        VolumeControl("Music volume", vm.recMusicVol) { vm.updateRecMusicVol(it) }
                    }

                    SwitchRow("Listen Your Audio During Recording", vm.recListenVoice) { vm.updateRecListenVoice(it) }
                    Text(
                        if (!isHeadsetConnected(LocalContext.current)) "No headset: only the music is played aloud. Your own voice (and its echo / reverb) is never played on the speaker, because the microphone would record it again."
                        else if (vm.recListenVoice) "On: in the headset you hear your own voice and the music."
                        else "Off: in the headset you hear only the music, at its ducking / mixing level. Your voice is still recorded.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!isHeadsetConnected(LocalContext.current)) {
                        SwitchRow("Phone echo canceller (no headset)", vm.recPhoneAec) { vm.updateRecPhoneAec(it) }
                        Text(
                            if (vm.recPhoneAec) "On: the phone cancels the speaker music from the microphone, but it can make your voice level dip and rise while music plays."
                            else "Off (recommended): stable voice level. The microphone is not processed by the phone. At a high speaker volume the music may be heard a little in the recording.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    if (vm.recMusicName != null) {
                        HorizontalDivider()
                        SectionTitle("Music timeline")
                        Text("Music Duration: ${formatDuration(vm.recMusicDurationMs)}")
                        RecMusicPlayhead(vm)
                        RecMusicControls(vm)
                        Text("Music starts from: ${formatDuration(vm.recMusicStartMs)}", fontWeight = FontWeight.Bold)
                        SectionTitle("Start marker mode")
                        val modes = MarkerMode.values()
                        SimpleCombo(
                            "Start marker mode", modes.map { it.label }, vm.recMarkerMode.ordinal,
                            { vm.updateRecMarkerMode(modes[it]) }, Modifier.fillMaxWidth()
                        )
                        Text(
                            if (vm.recMarkerMode == MarkerMode.CUT_PREVIOUS)
                                "The music before the Start Marker is cut. The music starts from the Start Marker, together with the recording."
                            else
                                "Only the music from the Start Marker is played live (the earlier part is not played and is never ducked). In Preview and in the saved audio the earlier part is attached in front.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (vm.selectionMode == SelectionMode.MARKER) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { vm.setRecMusicStartFromPlayhead() },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                ) { Text("Set Start Marker", fontSize = 13.sp, textAlign = TextAlign.Center) }
                                OutlinedButton(
                                    onClick = { vm.moveRecMusicStartToBeginning() },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                ) { Text("Move Start to Beginning", fontSize = 12.sp, textAlign = TextAlign.Center) }
                            }
                        } else {
                            Button(
                                onClick = { timeDialog = "start" },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) { Text("Enter Start Duration") }
                        }
                        Text(
                            "Music is cut at: " +
                                if (vm.recMusicEndMs <= 0L) "the end of the music" else formatDuration(vm.recMusicEndMs)
                        )
                        OutlinedButton(
                            onClick = { timeDialog = "end" },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("Set Music Cut Point") }
                        SwitchRow("Loop music (repeat if the music is shorter)", vm.recMusicLoop) { vm.updateRecLoop(it) }
                    }
                    Text(
                        "The music is always heard while recording. Use a headset for the best result; without one the phone cancels the echo so the music is not recorded twice.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    }
                    HorizontalDivider()
                    LiveFxControls(vm)
                }
                if (vm.recSource == RecSource.MIC) {
                    HorizontalDivider()
                    LiveFxControls(vm)
                    Text(
                        "An effect that is on when you press Start records in stereo and can be switched while recording. " +
                            "Use a headset to hear it; on the speaker it would feed back.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    "If a screen reader (TalkBack, Jieshuo) is on, its voice is kept out of the recording.",
                    style = MaterialTheme.typography.bodySmall
                )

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
            text = { Text("Please connect a headset (wired, USB or Bluetooth) and press Start again. You can switch this requirement off in Settings > Require hands-free during live recording.") },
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

@Composable
private fun RecMusicPlayhead(vm: MainViewModel) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val shown = if (dragging) dragValue.toLong() else vm.recMusicPosMs
    Column {
        Text("Music Position: ${formatDuration(shown)}", fontWeight = FontWeight.Bold)
        Slider(
            value = if (dragging) dragValue else vm.recMusicPosMs.toFloat(),
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = { dragging = false; vm.seekRecMusic(dragValue.toLong()) },
            valueRange = 0f..vm.recMusicDurationMs.toFloat().coerceAtLeast(1f),
            modifier = Modifier.semantics {
                contentDescription = "Music position"
                stateDescription = formatDuration(shown)
            }
        )
    }
}

@Composable
private fun RecMusicControls(vm: MainViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { vm.recMusicRewind() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 4.dp)
        ) { Text("Rewind\n${com.multiaudio.editor.formatSkip(vm.skipMs)}", fontSize = 12.sp, textAlign = TextAlign.Center) }
        Button(
            onClick = { vm.toggleRecMusicPreview() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 4.dp)
        ) { Text(if (vm.isMusicPlaying) "Pause" else "Play Music", fontSize = 13.sp) }
        OutlinedButton(
            onClick = { vm.recMusicForward() },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 4.dp)
        ) { Text("Fast Forward\n${com.multiaudio.editor.formatSkip(vm.skipMs)}", fontSize = 12.sp, textAlign = TextAlign.Center) }
    }
}


/**
 * Live Echo / Reverb / Telephonic controls. The level controls look and work like the Mixing and Ducking level
 * controls; every value can be changed while the recording runs.
 */
@Composable
fun LiveFxControls(vm: MainViewModel) {
    SectionTitle("Live voice effects")
    Text(
        "Applied to your voice in real time, together with Mixing or Ducking. Echo is switched off when Reverb or " +
            "Telephonic is switched on.",
        style = MaterialTheme.typography.bodySmall
    )
    SwitchRow("Echo", vm.recEchoOn) { vm.setRecEcho(it) }
    if (vm.recEchoOn) {
        // the very same layout as Effects > Echo
        SimpleCombo("Echo preset", com.multiaudio.editor.audio.EchoPresets.LIST.map { it.name }, vm.recEchoPreset, { vm.updateRecEchoPreset(it) })
        SectionTitle("${com.multiaudio.editor.audio.EchoPresets.LIST[vm.recEchoPreset].name} settings")
        StepField("Echoes", "count", vm.recEchoCount, 1f..50f, 1f, 0, (1..10).map { it.toFloat() }) { vm.updateRecEchoCount(it) }
        StepField("Delay", "s", vm.recEchoDelay, 0.01f..10f, 0.01f, 4, stepChoices(10f, 0.1f)) { vm.updateRecEchoDelay(it) }
        StepField("Volume", "dB", vm.recEchoVolDb, -100f..0f, 0.5f, 1, dbChoices(0f, -100f, 2f)) { vm.updateRecEchoVolDb(it) }
        StepField("Feedback", "dB", vm.recEchoFbDb, -100f..-1f, 1f, 1, dbChoices(-1f, -100f, 3f)) { vm.updateRecEchoFbDb(it) }
        SwitchRow("Stereo (echoes alternate left and right)", vm.recEchoStereo) { vm.updateRecEchoStereo(it) }
    }
    SwitchRow("Reverb", vm.recReverbOn) { vm.setRecReverb(it) }
    if (vm.recReverbOn) {
        SimpleCombo("Reverb type", com.multiaudio.editor.audio.ReverbPresets.LIVE.map { it.first }, vm.recReverbIdx, { vm.updateRecReverbIdx(it) })
        VolumeControl("Reverb level", vm.recReverbVol) { vm.updateRecReverbVol(it) }
    }
    SwitchRow("Telephonic effect", vm.recPhoneOn) { vm.setRecPhone(it) }
    if (vm.recPhoneOn) {
        SimpleCombo("Telephonic type", com.multiaudio.editor.audio.PhonePresets.NAMES, vm.recPhoneIdx, { vm.updateRecPhoneIdx(it) })
    }
}

/**
 * Three quick toggles at the bottom of the running recording, in the order of the Android navigation bar
 * under them: Reverb above Back, Echo above Home, Telephonic above Overview.
 */
@Composable
fun LiveFxQuickToggles(vm: MainViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        FxToggle("Reverb", vm.recReverbOn, Modifier.weight(1f)) { vm.setRecReverb(!vm.recReverbOn) }
        FxToggle("Echo", vm.recEchoOn, Modifier.weight(1f)) { vm.setRecEcho(!vm.recEchoOn) }
        FxToggle("Telephonic", vm.recPhoneOn, Modifier.weight(1f)) { vm.setRecPhone(!vm.recPhoneOn) }
    }
}

@Composable
private fun FxToggle(name: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val label = (if (on) "On " else "Off ") + name
    val b = modifier.heightIn(min = 56.dp)
    if (on) Button(onClick = onClick, modifier = b, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text(label, fontSize = 13.sp, textAlign = TextAlign.Center)
    } else OutlinedButton(onClick = onClick, modifier = b, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text(label, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}
