package com.multiaudio.editor.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.SelectionMode
import com.multiaudio.editor.audio.ExportFormat
import com.multiaudio.editor.audio.ExportOptions

@Composable
fun SettingsScreen(vm: MainViewModel, onOpenRecent: () -> Unit, onOpenHome: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            vm.updateDefaultFolder(uri.toString())
        }
    }

    ScreenScaffold("Settings", vm, onBack) {
        SectionTitle("Selection By")
        val modes = SelectionMode.values()
        SimpleCombo(
            "Selection By", modes.map { it.label }, vm.selectionMode.ordinal,
            { vm.updateSelectionMode(modes[it]) }, Modifier.fillMaxWidth()
        )

        SkipAndHistorySettings(vm, onOpenRecent)

        HorizontalDivider()
        // every setting of the Home screen buttons (show / hide / move) lives inside this one button
        Button(
            onClick = onOpenHome,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Home Screen Settings") }

        HorizontalDivider()
        SectionTitle("Audio Export Settings")
        val formats = ExportFormat.values()
        SimpleCombo(
            "Format", formats.map { it.label }, vm.exportFormat.ordinal,
            { vm.updateExportFormat(formats[it]) }, Modifier.fillMaxWidth()
        )
        if (vm.exportFormat == ExportFormat.MP3 && vm.exportSampleRate <= 24000) {
            Text(
                "At 24000 Hz and below, MP3 supports a maximum of 160 kbps, so higher bitrates are lowered to 160.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (vm.exportFormat == ExportFormat.OGG || vm.exportFormat == ExportFormat.OPUS) {
            Text("OGG and Opus are saved as Opus audio and need Android 10 or newer.", style = MaterialTheme.typography.bodySmall)
        }
        SimpleCombo(
            "Bitrate", ExportOptions.BITRATES.map { "$it kbps" },
            ExportOptions.BITRATES.indexOf(vm.exportBitrate).coerceAtLeast(0),
            { vm.updateExportBitrate(ExportOptions.BITRATES[it]) }, Modifier.fillMaxWidth()
        )
        Text("Bitrate is used by the lossy formats. WAV and FLAC are lossless.", style = MaterialTheme.typography.bodySmall)
        SimpleCombo(
            "Sample Rate", ExportOptions.SAMPLE_RATES.map { "$it Hz" },
            ExportOptions.SAMPLE_RATES.indexOf(vm.exportSampleRate).coerceAtLeast(0),
            { vm.updateExportSampleRate(ExportOptions.SAMPLE_RATES[it]) }, Modifier.fillMaxWidth()
        )
        SimpleCombo(
            "Channels", listOf("Mono", "Stereo"), (vm.exportChannels - 1).coerceIn(0, 1),
            { vm.updateExportChannels(it + 1) }, Modifier.fillMaxWidth()
        )
        Text(
            "The saved file uses exactly these settings. For example, Stereo keeps stereo echo and reverb in stereo.",
            style = MaterialTheme.typography.bodySmall
        )

        CheckRow("Ask before saving", vm.askBeforeSaving) { vm.updateAskBeforeSaving(it) }
        if (!vm.askBeforeSaving) {
            Text("Default Storage Location: ${vm.defaultFolderName}")
            Button(
                onClick = { folderPicker.launch(null) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Choose Default Folder") }
        }

        HorizontalDivider()
        SectionTitle("APK Error Log")
        CheckRow("APK Error Log", vm.errorLogEnabled) { vm.updateErrorLogEnabled(it) }
        if (vm.errorLogEnabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.copyErrorLog() },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text("Copy") }
                OutlinedButton(
                    onClick = {
                        val text = vm.errorLogShareText()
                        if (text.isBlank()) {
                            vm.showMessage("The error log is empty.")
                        } else {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Multi Audio Editor log")
                                putExtra(Intent.EXTRA_TEXT, text)
                            }
                            ctx.startActivity(Intent.createChooser(send, "Share log"))
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text("Share") }
                OutlinedButton(
                    onClick = { vm.clearErrorLog() },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text("Clear") }
            }
            Text(
                "The log records errors and also every editing action and effect (audio, selection and all settings) " +
                    "with its result, so it can be shared and analysed.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
