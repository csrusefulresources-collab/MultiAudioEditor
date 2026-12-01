package com.multiaudio.editor.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiaudio.editor.MainViewModel
import com.multiaudio.editor.StepPresets
import com.multiaudio.editor.stepLabel
import kotlinx.coroutines.delay

@Composable
fun MessageEffect(vm: MainViewModel, snackbar: SnackbarHostState) {
    LaunchedEffect(vm.message) {
        vm.message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }
}

/** True while a touch-exploration screen reader (TalkBack, Jieshuo...) is running. */
@Composable
fun rememberScreenReaderOn(): Boolean {
    val ctx = LocalContext.current
    val am = remember { ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager }
    var on by remember { mutableStateOf(am.isTouchExplorationEnabled) }
    DisposableEffect(am) {
        val l = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        am.addTouchExplorationStateChangeListener(l)
        onDispose { am.removeTouchExplorationStateChangeListener(l) }
    }
    return on
}

/**
 * Single tap = one step. Long press (or double tap without a screen reader) = keep stepping
 * continuously; tap once to stop. Screen reader users also get a "continuous change" custom action.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RepeatButton(label: String, modifier: Modifier = Modifier, onStep: () -> Boolean) {
    var repeating by remember { mutableStateOf(false) }
    val step by rememberUpdatedState(onStep)
    val reader = rememberScreenReaderOn()

    LaunchedEffect(repeating) {
        if (repeating) {
            while (true) {
                if (!step()) {
                    repeating = false
                    break
                }
                delay(120)
            }
        }
    }

    val plain = label.replace("\n", " ")
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .combinedClickable(
                onClickLabel = if (repeating) "Stop" else "Change once",
                onClick = { if (repeating) repeating = false else step() },
                onLongClickLabel = "Change continuously",
                onLongClick = { repeating = true },
                onDoubleClick = if (reader) null else ({ repeating = true })
            )
            .semantics {
                role = Role.Button
                contentDescription = if (repeating) "$plain. Changing continuously. Tap to stop." else plain
                customActions = listOf(
                    CustomAccessibilityAction("Change continuously") { repeating = true; true },
                    CustomAccessibilityAction("Stop changing") { repeating = false; true }
                )
            },
        shape = RoundedCornerShape(50),
        color = if (repeating) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (repeating) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Box(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
            Text(
                if (repeating) "Running...\nTap to stop" else label,
                fontSize = 12.sp, lineHeight = 14.sp, textAlign = TextAlign.Center
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StepCombo(index: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = stepLabel(StepPresets[index]),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            textStyle = TextStyle(fontSize = 12.sp),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor().semantics {
                contentDescription = "Step size, ${stepLabel(StepPresets[index])}"
            }
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            StepPresets.forEachIndexed { i, ms ->
                DropdownMenuItem(text = { Text(stepLabel(ms)) }, onClick = { onChange(i); expanded = false })
            }
        }
    }
}
