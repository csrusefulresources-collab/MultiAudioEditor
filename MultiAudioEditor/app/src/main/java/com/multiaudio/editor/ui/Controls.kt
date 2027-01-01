package com.multiaudio.editor.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiaudio.editor.MainViewModel
import kotlin.math.roundToInt

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
}

/**
 * Volume in percent (-40..100). The slider moves in 5% steps, the Decrease / Increase buttons in 1% steps.
 * The value is read live, so it is also applied immediately while a preview is playing.
 */
@Composable
fun VolumeControl(title: String, value: Int, defaultValue: Int = 50, onChange: (Int) -> Unit) {
    val onChangeNow by rememberUpdatedState(onChange)
    val desc = "${if (value > 0) "+" else ""}$value percent"
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$title: ${if (value > 0) "+" else ""}$value%", fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                onClick = { onChange(value - 1) },
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Decrease $title by 1 percent" },
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("Decrease\n-1%", fontSize = 11.sp, lineHeight = 13.sp, textAlign = TextAlign.Center) }

            Slider(
                value = value.toFloat(),
                onValueChange = { onChange(it.roundToInt()) },
                valueRange = MainViewModel.VOL_MIN.toFloat()..MainViewModel.VOL_MAX.toFloat(),
                steps = 29,
                modifier = Modifier
                    .weight(1f)
                    .pointerInput(defaultValue) {
                        detectTapGestures(onDoubleTap = { onChangeNow(defaultValue) })
                    }
                    .semantics {
                        contentDescription = title
                        stateDescription = desc
                        onClick(label = "Reset to $defaultValue") { onChangeNow(defaultValue); true }
                    }
            )

            OutlinedButton(
                onClick = { onChange(value + 1) },
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Increase $title by 1 percent" },
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("Increase\n+1%", fontSize = 11.sp, lineHeight = 13.sp, textAlign = TextAlign.Center) }
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

/**
 * Combo box. It is built as a drop-down list (not a text field), so screen readers announce it as a
 * combo box / drop-down list instead of a text box.
 */
@Composable
fun ComboBox(
    label: String,
    shown: String,
    spoken: String,
    options: List<String>,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                .clickable(role = Role.DropdownList, onClickLabel = "Open list") { expanded = true }
                .semantics { contentDescription = "$label combo box, $spoken" }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall)
                Text(shown, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
            Text("\u25BE")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { i, o ->
                DropdownMenuItem(text = { Text(o) }, onClick = { onPick(i); expanded = false })
            }
        }
    }
}

@Composable
fun SimpleCombo(
    label: String,
    options: List<String>,
    index: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    display: List<String>? = null
) {
    val full = options.getOrElse(index) { "" }
    ComboBox(label, display?.getOrNull(index) ?: full, full, options, onChange, modifier)
}

/** Progress card with a percentage. The screen reader announces every 10%, not every 1%. */
@Composable
fun ProgressCard(title: String, progress: Float) {
    val p = progress.coerceIn(0f, 1f)
    val pct = (p * 100).toInt()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            Text(
                "$pct%",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics {
                    contentDescription = "Progress ${pct / 10 * 10} percent"
                    liveRegion = LiveRegionMode.Polite
                }
            )
        }
    }
}

@Composable
fun ChoiceButton(text: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val m = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
        if (selected) stateDescription = "Selected"
    }
    if (selected) Button(onClick = onClick, enabled = enabled, modifier = m) { Text(text) }
    else OutlinedButton(onClick = onClick, enabled = enabled, modifier = m) { Text(text) }
}

@Composable
fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$label: $valueText", fontWeight = FontWeight.Bold)
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = valueText
            }
        )
    }
}

/** Popup with one button per option; tapping an option picks it and closes the popup. */
@Composable
fun ChoiceDialog(title: String, options: List<String>, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEachIndexed { i, label ->
                    OutlinedButton(
                        onClick = { onPick(i) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text(label, textAlign = TextAlign.Center) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}


/**
 * Number text box with Decrease / Increase step buttons (GoldWave style).
 * The text can be typed; the value is applied when it is a valid number inside [range] and is clamped on focus loss.
 */
@Composable
fun StepField(
    label: String, unit: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float,
    decimals: Int = 2, choices: List<Float>? = null, choiceLabel: ((Float) -> String)? = null, onChange: (Float) -> Unit
) {
    fun fmt(v: Float) = if (decimals <= 0) v.roundToInt().toString() else "%.${decimals}f".format(java.util.Locale.US, v)
    var text by remember { mutableStateOf(fmt(value)) }
    var focused by remember { mutableStateOf(false) }
    // follow outside changes (preset loaded, step buttons) while the user is not typing
    if (!focused && text != fmt(value)) text = fmt(value)
    fun commit(v: Float) {
        val c = v.coerceIn(range.start, range.endInclusive)
        text = fmt(c)
        onChange(c)
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$label ($unit)", fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                onClick = { commit(value - step) },
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Decrease $label" },
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) { Text("-") }
            OutlinedTextField(
                value = text,
                onValueChange = { t ->
                    text = t
                    t.replace(',', '.').toFloatOrNull()?.let { v ->
                        if (v >= range.start && v <= range.endInclusive) onChange(v)
                    }
                },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal
                ),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { f ->
                        focused = f.isFocused
                        if (!f.isFocused) commit(text.replace(',', '.').toFloatOrNull() ?: value)
                    }
                    .semantics { contentDescription = "$label, $unit" }
            )
            OutlinedButton(
                onClick = { commit(value + step) },
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Increase $label" },
                contentPadding = PaddingValues(horizontal = 10.dp)
            ) { Text("+") }
            if (choices != null && choices.isNotEmpty()) {
                var open by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(
                        onClick = { open = true },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Choose $label value from the list" },
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) { Text("\u25BE") }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        choices.forEach { c ->
                            DropdownMenuItem(
                                text = { Text(choiceLabel?.invoke(c) ?: (fmt(c) + " " + unit)) },
                                onClick = { open = false; commit(c) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Numeric list for a StepField dropdown: starts at [first] (0.1 by default) and grows by [step] up to [max]. */
fun stepChoices(max: Float, step: Float, first: Float = 0.1f, withZero: Boolean = false): List<Float> {
    val out = ArrayList<Float>()
    if (withZero) out.add(0f)
    var v = first
    var guard = 0
    while (v <= max + 1e-4f && guard++ < 400) {
        out.add(Math.round(v * 1000f) / 1000f)
        v += step
    }
    return out
}

/** dB list for Silence level: from [from] down to [to] in steps of [step]. */
fun dbChoices(from: Float = -6f, to: Float = -80f, step: Float = 2f): List<Float> {
    val out = ArrayList<Float>()
    var v = from
    while (v >= to - 1e-4f) { out.add(v); v -= step }
    return out
}


/** Plain words for a volume change in dB (louder / quieter than now), used in lists instead of numbers. */
fun volumeChangeLabel(db: Float): String = when {
    db <= -27f -> "Almost Silent"
    db <= -21f -> "Very Low"
    db <= -15f -> "Low"
    db <= -10.5f -> "Medium Low"
    db <= -7.5f -> "Slightly Low"
    db <= -4.5f -> "A Little Lower"
    db < -1.5f -> "Just a Bit Lower"
    db <= 1.5f -> "Normal (No Change)"
    db <= 4.5f -> "Just a Bit Higher"
    db <= 7.5f -> "A Little Higher"
    db <= 10.5f -> "Medium High"
    db <= 15f -> "High"
    db <= 21f -> "Very High"
    else -> "Maximum"
}

/** Plain words for the level of an effect (echo, reverb ...) that is 0 dB (as loud as the sound) or quieter. */
fun effectLevelLabel(db: Float): String = when {
    db >= -1f -> "Full"
    db >= -4f -> "High"
    db >= -8f -> "Medium High"
    db >= -13f -> "Medium"
    db >= -20f -> "Low"
    db >= -30f -> "Very Low"
    else -> "Faint (" + (if (db <= -99f) "almost off" else "very quiet") + ")"
}
