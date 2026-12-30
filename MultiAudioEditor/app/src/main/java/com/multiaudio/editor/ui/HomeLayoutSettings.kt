package com.multiaudio.editor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.multiaudio.editor.HomeLayout
import com.multiaudio.editor.MainViewModel

/** Settings > Home Screen: every button can be switched on or off; Move changes its position. */
@Composable
fun HomeSettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
    ScreenScaffold("Home Screen Settings", vm, onBack) { HomeLayoutSettings(vm) }
}

@Composable
fun HomeLayoutSettings(vm: MainViewModel) {
    Text(
        "Switch a button off to hide it from the Home screen. To change the position of a button, press Move here, or " +
            "long press the button on the Home screen (with a screen reader: open its Actions menu and choose Move), " +
            "then choose Move to Position 1, 2, 3 ... The other buttons shift on. Settings is always shown.",
        style = MaterialTheme.typography.bodySmall
    )
    var moveFor by remember { mutableStateOf<String?>(null) }

    fun isOn(id: String): Boolean = if (id == "recent") vm.viewRecent else id !in vm.homeHidden
    val shown = vm.homeOrder.filter { id ->
        id == HomeLayout.SETTINGS || (isOn(id) && (id != "save" || vm.showSave))
    }

    vm.homeOrder.forEach { id ->
        val item = HomeLayout.item(id) ?: return@forEach
        val on = isOn(id) || id == HomeLayout.SETTINGS
        val pos = shown.indexOf(id) + 1
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).toggleable(
                    value = on, enabled = id != HomeLayout.SETTINGS, role = Role.Checkbox,
                    onValueChange = { v -> if (id == "recent") vm.updateViewRecent(v) else vm.setHomeItemShown(id, v) }
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = on, onCheckedChange = null, enabled = id != HomeLayout.SETTINGS)
                Text(
                    item.label + when {
                        id == HomeLayout.SETTINGS -> " (always shown)"
                        on && pos > 0 -> " (position $pos)"
                        on -> " (appears when an audio is open)"
                        else -> ""
                    },
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            if (pos > 0) {
                OutlinedButton(
                    onClick = { moveFor = id },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Move ${item.label}" }
                ) { Text("Move") }
            }
        }
    }
    OutlinedButton(
        onClick = { vm.resetHomeLayout() },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) { Text("Show All Buttons and Reset Order") }

    moveFor?.let { id ->
        val item = HomeLayout.item(id)
        if (item != null && id in shown) {
            MovePositionDialog(
                title = "Move ${item.label}", count = shown.size, current = shown.indexOf(id) + 1,
                onPick = { p -> moveFor = null; vm.moveHomeItem(id, shown, p) },
                onDismiss = { moveFor = null }
            )
        } else moveFor = null
    }
}
