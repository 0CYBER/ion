package com.freecyber.ion

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun LiveCardOptions(
    config: LiveCardConfig,
    onChange: (LiveCardConfig) -> Unit,
    switchRow: @Composable (ImageVector, String, Boolean, (Boolean) -> Unit) -> Unit,
) {
    LiveCardItem.entries.forEach { item ->
        val (icon, label) = when (item) {
            LiveCardItem.SPEED -> Icons.Rounded.Speed to R.string.tile_speed
            LiveCardItem.BATTERY -> Icons.Rounded.BatteryChargingFull to R.string.tile_battery
            LiveCardItem.TEMPERATURE -> Icons.Rounded.Thermostat to R.string.live_setting_temperature
            LiveCardItem.RANGE -> Icons.Rounded.Route to R.string.tile_range
            LiveCardItem.TRIP_DISTANCE -> Icons.Rounded.Timeline to R.string.live_setting_distance
            LiveCardItem.MAX_SPEED -> Icons.Rounded.Speed to R.string.trip_max
            LiveCardItem.BATTERY_BAR -> Icons.Rounded.BatteryChargingFull to R.string.live_setting_bar
            LiveCardItem.LIGHT_ACTION -> Icons.Rounded.LightMode to R.string.live_setting_light
            LiveCardItem.DISCONNECT_ACTION -> Icons.Rounded.LinkOff to R.string.live_setting_disconnect
        }
        switchRow(icon, stringResource(label), item in config.items) { onChange(config.withItem(item, it)) }
    }
    LiveChipChoice(config.chip) { onChange(config.copy(chip = it)) }
    TextButton(onClick = { onChange(LiveCardConfig()) }, enabled = config != LiveCardConfig()) {
        Text(stringResource(R.string.live_settings_reset))
    }
}

@Composable
private fun LiveChipChoice(chip: LiveChip, onChange: (LiveChip) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.live_setting_chip), style = MaterialTheme.typography.titleMedium)
        Box {
            TextButton(onClick = { expanded = true }) { Text(stringResource(chip.label)) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                LiveChip.entries.forEach { choice ->
                    DropdownMenuItem(text = { Text(stringResource(choice.label)) }, onClick = {
                        expanded = false
                        onChange(choice)
                    })
                }
            }
        }
    }
}

private val LiveChip.label get() = when (this) {
    LiveChip.AUTO -> R.string.live_setting_chip_auto
    LiveChip.SPEED -> R.string.tile_speed
    LiveChip.BATTERY -> R.string.tile_battery
    LiveChip.OFF -> R.string.live_setting_chip_off
}
