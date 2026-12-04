package com.annie.appianway.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.annie.appianway.AppSettings
import com.annie.appianway.location.MyLocation
import com.annie.appianway.map.MapTextSize
import com.annie.appianway.ui.icons.AppIcons
import com.annie.appianway.ui.theme.ThemeMode

//app settings: device location, offline mode, theme, map display settings
@Composable
fun SettingsDialog(
    settings: AppSettings,
    myLocation: MyLocation,
    offlineMode: Boolean?,
    onOfflineModeChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (myLocation.available) {
                    GroupTitle("My location")
                    MyLocationSwitch(myLocation)
                    Spacer(Modifier.height(12.dp))
                }
                if (offlineMode != null) {
                    GroupTitle("Internet")
                    SwitchRow(
                        title = "Offline mode",
                        text = "Use only the base maps that have been downloaded to this device, and switch place search off. " +
                            "No internet access while this is on; downloads are paused.",
                        checked = offlineMode,
                        onCheckedChange = onOfflineModeChange,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                GroupTitle("Theme")
                for (mode in ThemeMode.entries) {
                    Option(
                        title = mode.label,
                        subtitle = mode.description,
                        selected = settings.themeMode == mode,
                        onSelect = { settings.updateThemeMode(mode) },
                    )
                }
                Spacer(Modifier.height(12.dp))
                GroupTitle("Label size")
                Text(
                    "Place names are part of the map imagery. Only applies to app base maps with labels.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                for (size in MapTextSize.entries) {
                    Option(
                        title = size.label,
                        subtitle = size.description,
                        selected = settings.mapTextSize == size,
                        onSelect = { settings.updateMapTextSize(size) },
                    )
                }
                Spacer(Modifier.height(12.dp))
                GroupTitle("Scale bar units")
                Option("Metric", "Meters and kilometers", selected = !settings.imperialUnits) { settings.updateImperialUnits(false) }
                Option("Imperial", "Feet and miles", selected = settings.imperialUnits) { settings.updateImperialUnits(true) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun MyLocationSwitch(myLocation: MyLocation) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(value = myLocation.enabled, role = Role.Switch, onValueChange = myLocation::setEnabled)
            .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Show my location", style = MaterialTheme.typography.bodyLarge)
            Text(
                "A pointer on the map shows device location and heading.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = myLocation.enabled, onCheckedChange = null)
    }
    if (myLocation.blocked) {
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(start = 8.dp, top = 6.dp)) {
            Icon(
                AppIcons.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 1.dp).size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "Appian Way isn't allowed to use this device's location. You can allow it in the system settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        TextButton(onClick = myLocation::openSystemSettings, modifier = Modifier.padding(start = 22.dp)) {
            Text("Open system settings")
        }
    }
}

@Composable
internal fun SwitchRow(title: String, text: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun GroupTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
    )
}

@Composable
internal fun Option(title: String, subtitle: String, selected: Boolean, enabled: Boolean = true, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 4.dp),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
