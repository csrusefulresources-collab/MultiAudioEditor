package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.MainViewModel

/** A dedicated, focused window: only the content of the opened option is shown. Back = one step back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(
    title: String,
    vm: MainViewModel,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    DisposableEffect(Unit) { onDispose { vm.stopAllPlayback() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, modifier = Modifier.semantics { heading() }) },
                navigationIcon = { if (!vm.exclusiveWork) TextButton(onClick = onBack) { Text("Back") } }
            )
        },
        bottomBar = { if (bottomBar != null && !vm.exclusiveWork) bottomBar() },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val only = vm.exclusiveWork
            if (vm.isBusy || only) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(vm.busyText)
            }
            if (only) {
                // the screen is hidden (not removed, so nothing typed or chosen is lost) until the work is complete
                Text(
                    "Please wait. The rest of the screen is hidden until this work is complete.",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                )
                if (vm.recMusicLoading) {
                    Text("Importing music: " + vm.recMusicLoadName.ifBlank { "..." }, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    ProgressCard("Importing music", vm.recMusicLoadProgress)
                    androidx.compose.material3.OutlinedButton(
                        onClick = { vm.cancelRecMusicImport() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Cancel") }
                }
                if (vm.importing) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = { vm.cancelImport() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Cancel") }
                }
            }
            Column(
                modifier = if (only) Modifier.height(0.dp).clipToBounds()
                    .clearAndSetSemantics { } else Modifier,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) { content() }
        }
    }
}
