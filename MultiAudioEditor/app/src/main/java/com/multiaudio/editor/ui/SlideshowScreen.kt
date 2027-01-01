package com.multiaudio.editor.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.audio.SlideshowEngine
import com.multiaudio.editor.formatDuration

/** Video Mode > Create Slideshow: Choose Audio, Choose Images, Set Seconds, Save. */
@Composable
fun SlideshowScreen(vm: MainViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            vm.slideChooseAudio(uri)
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { try { ctx.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {} }
        vm.slideChooseImages(uris)
    }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        if (uri != null) vm.createSlideshow(uri)
    }

    ScreenScaffold("Create Slideshow", vm, onBack) {
        val audio = vm.slideAudio
        val busy = vm.slideSaving

        Button(onClick = { audioPicker.launch(arrayOf("audio/*", "application/ogg")) }, enabled = !busy && !vm.slideAudioLoading, modifier = Modifier.fillMaxWidth()) {
            Text("Choose Audio")
        }
        if (vm.slideAudioLoading) Text("Loading the audio...")
        else if (audio != null) {
            Text("${vm.slideAudioName}  (${formatDuration(audio.durationMs)})", fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { vm.slideTogglePlay() }, modifier = Modifier.fillMaxWidth()) {
                Text(if (vm.slidePlaying) "Stop Audio" else "Play Audio")
            }
        } else Text("No audio chosen. The audio is the sound of the video and sets its length.", style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()
        Button(onClick = { imagePicker.launch(arrayOf("image/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text("Choose Images")
        }
        if (vm.slideImages.isEmpty()) Text("No images chosen. You can choose one or many.", style = MaterialTheme.typography.bodySmall)
        else {
            Text("${vm.slideImages.size} image(s) chosen", fontWeight = FontWeight.Bold)
            vm.slideImageNames.take(12).forEachIndexed { i, n -> Text("${i + 1}. $n", style = MaterialTheme.typography.bodySmall) }
            if (vm.slideImageNames.size > 12) Text("... and ${vm.slideImageNames.size - 12} more", style = MaterialTheme.typography.bodySmall)
        }

        HorizontalDivider()
        SimpleCombo("Time of each image", listOf("Automatic (fit to the audio length)", "Set Seconds"), if (vm.slideSecondsManual) 1 else 0, { vm.slideSecondsManual = it == 1 })
        if (vm.slideSecondsManual) {
            StepField("Seconds per image", "s", vm.slideSeconds, 0.1f..600f, 0.5f, 1, listOf(0.1f, 0.25f, 0.5f, 1f, 1.5f, 2f, 3f, 4f, 5f, 7f, 10f, 15f, 20f, 30f, 60f)) { vm.slideSeconds = it }
        }
        if (audio != null && vm.slideImages.isNotEmpty()) {
            val per = SlideshowEngine.secondsFor(audio.durationMs, vm.slideImages.size, if (vm.slideSecondsManual) vm.slideSeconds else 0f)
            val total = per * vm.slideImages.size
            Text(
                "Video length: ${formatDuration(audio.durationMs)}. Each image is shown for ${"%.2f".format(per)} seconds." +
                    (if (total < audio.durationMs / 1000f - 0.05f) " The images start again from the first one until the audio ends."
                    else if (total > audio.durationMs / 1000f + 0.05f) " The video ends with the audio, so the last images are not shown." else ""),
                style = MaterialTheme.typography.bodySmall
            )
        }

        HorizontalDivider()
        if (busy) {
            val p = vm.exportProgress.coerceIn(0f, 1f)
            Text("${vm.exportStatus} ${(p * 100).toInt()}%")
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { vm.cancelExport() }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        } else {
            Button(
                onClick = { saveLauncher.launch("slideshow.mp4") },
                enabled = audio != null && vm.slideImages.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save") }
            Text("Save makes the slideshow video: your images run one by one with the chosen audio. Format: MP4 (H.264 + AAC), 1280x720.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Home screen of Video Mode: the app works as a video editor. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun VideoHomeScreen(vm: MainViewModel, onOpen: (Screen) -> Unit) {
    val snackbar = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }
    MessageEffect(vm, snackbar)
    androidx.compose.material3.Scaffold(
        topBar = {
            androidx.compose.material3.CenterAlignedTopAppBar(title = {
                Text("Multi Video Editor", fontWeight = FontWeight.Bold)
            })
        },
        snackbarHost = { androidx.compose.material3.SnackbarHost(snackbar) }
    ) { pad ->
        androidx.compose.foundation.layout.Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(onClick = { onOpen(Screen.VIDEO_SLIDESHOW) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Create Slideshow") }
            Button(onClick = {
                com.multiaudio.editor.ConvertEngine.videoMode = true
                com.multiaudio.editor.ConvertEngine.clearAll()
                onOpen(Screen.CONVERT)
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Switch Video to Audio") }
            Button(onClick = { onOpen(Screen.SETTINGS) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Settings") }
            OutlinedButton(onClick = { vm.switchVideoMode(false) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Switch to Audio Mode") }
        }
    }
}
