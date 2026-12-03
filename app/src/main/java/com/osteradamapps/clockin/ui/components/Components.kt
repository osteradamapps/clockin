package com.osteradamapps.clockin.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.text.format.DateFormat
import com.osteradamapps.clockin.R
import com.osteradamapps.clockin.model.WorkLocation

/** Material 3 time picker in a dialog; returns minutes after midnight. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(
    title: String,
    initialMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val context = LocalContext.current
    val state = rememberTimePickerState(
        initialHour = initialMinutes / 60,
        initialMinute = initialMinutes % 60,
        is24Hour = DateFormat.is24HourFormat(context),
    )
    var keyboard by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        modifier = Modifier.testTag("time_picker_dialog"),
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, modifier = Modifier.weight(1f))
                IconButton(onClick = { keyboard = !keyboard }, modifier = Modifier.testTag("time_picker_mode")) {
                    Icon(
                        if (keyboard) Icons.Outlined.Schedule else Icons.Outlined.Keyboard,
                        contentDescription = stringResource(if (keyboard) R.string.picker_dial else R.string.picker_keyboard),
                    )
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (keyboard) TimeInput(state) else TimePicker(state)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour * 60 + state.minute) }, modifier = Modifier.testTag("time_picker_ok")) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("time_picker_cancel")) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

/** Whether the device uses 24-hour time (display only; the sheet is always 24h). */
@Composable
fun rememberIs24Hour(): Boolean = DateFormat.is24HourFormat(LocalContext.current)

/** Office / Away segmented toggle. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationToggle(selected: WorkLocation, onSelect: (WorkLocation) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth().testTag("location_toggle")) {
        WorkLocation.entries.forEachIndexed { i, loc ->
            SegmentedButton(
                selected = selected == loc,
                onClick = { onSelect(loc) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(i, WorkLocation.entries.size),
                icon = { Icon(if (loc == WorkLocation.OFFICE) Icons.Outlined.Business else Icons.Outlined.Home, contentDescription = null) },
                modifier = Modifier.testTag("location_${loc.name.lowercase()}"),
            ) { Text(locationLabel(loc)) }
        }
    }
}

@Composable
fun locationLabel(loc: WorkLocation): String =
    stringResource(if (loc == WorkLocation.OFFICE) R.string.location_office else R.string.location_away)

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
fun SpacedColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}
