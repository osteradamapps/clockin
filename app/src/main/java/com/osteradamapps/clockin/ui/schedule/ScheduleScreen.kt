package com.osteradamapps.clockin.ui.schedule

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.osteradamapps.clockin.R
import com.osteradamapps.clockin.data.Settings
import com.osteradamapps.clockin.model.ScheduleEntry
import com.osteradamapps.clockin.model.WEEK_ORDER
import com.osteradamapps.clockin.model.WorkLocation
import com.osteradamapps.clockin.ui.appContainer
import com.osteradamapps.clockin.ui.components.LocationToggle
import com.osteradamapps.clockin.ui.components.TimePickerDialog
import com.osteradamapps.clockin.ui.components.locationLabel
import com.osteradamapps.clockin.ui.components.rememberIs24Hour
import com.osteradamapps.clockin.util.TimeFormat
import kotlinx.coroutines.launch
import java.time.DayOfWeek

/** Adds [newEntries], replacing any existing entry on the same weekday (one entry per day). */
fun mergeSchedule(existing: List<ScheduleEntry>, newEntries: List<ScheduleEntry>): List<ScheduleEntry> {
    val days = newEntries.map { it.day }.toSet()
    return (existing.filterNot { it.day in days } + newEntries).sortedBy { WEEK_ORDER.indexOf(it.dayOfWeek) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen() {
    val container = appContainer()
    val schedule by container.store.schedule.collectAsState(initial = emptyList())
    val settings by container.store.settings.collectAsState(initial = Settings())
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<ScheduleEntry?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<ScheduleEntry?>(null) }
    val is24 = rememberIs24Hour()
    val sorted = schedule.sortedBy { WEEK_ORDER.indexOf(it.dayOfWeek) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.schedule_title)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.schedule_add)) },
                modifier = Modifier.testTag("add_schedule"),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { inner ->
        if (sorted.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(inner).padding(32.dp).testTag("schedule_empty"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Outlined.EventRepeat, contentDescription = null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.schedule_empty_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.schedule_empty_body, TimeFormat.display(settings.reminderMinutes, is24)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(inner).testTag("schedule_list")) {
                item {
                    Text(
                        stringResource(R.string.schedule_explainer, TimeFormat.display(settings.reminderMinutes, is24)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(sorted, key = { it.day }) { e ->
                    ListItem(
                        headlineContent = { Text(TimeFormat.dayName(e.dayOfWeek)) },
                        supportingContent = {
                            Text("${TimeFormat.display(e.startMinutes, is24)} – ${TimeFormat.display(e.endMinutes, is24)} · ${locationLabel(e.location)} · ${TimeFormat.hours(e.durationMinutes)}")
                        },
                        trailingContent = {
                            IconButton(onClick = { confirmDelete = e }, modifier = Modifier.testTag("delete_${e.day}")) {
                                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.delete_entry, TimeFormat.dayName(e.dayOfWeek)))
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                        modifier = Modifier
                            .clickable { editing = e }
                            .testTag("schedule_row_${e.day}"),
                    )
                }
                item {
                    val total = sorted.sumOf { it.durationMinutes }
                    Card(
                        Modifier.fillMaxWidth().padding(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Text(
                            stringResource(R.string.schedule_weekly_total, TimeFormat.hours(total)),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(16.dp).testTag("weekly_total"),
                        )
                    }
                    Spacer(Modifier.height(88.dp)) // room for the FAB
                }
            }
        }
    }

    if (adding || editing != null) {
        ScheduleEditorDialog(
            initial = editing,
            existingDays = schedule.map { it.day }.toSet(),
            onDismiss = { adding = false; editing = null },
            onSave = { entries ->
                // Capture before clearing: the coroutine runs after `editing` is reset.
                val old = editing
                val base = old?.let { o -> schedule.filterNot { it.day == o.day } } ?: schedule
                scope.launch { container.store.setSchedule(mergeSchedule(base, entries)) }
                adding = false; editing = null
            },
        )
    }

    confirmDelete?.let { e ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_entry, TimeFormat.dayName(e.dayOfWeek))) },
            text = { Text("${TimeFormat.display(e.startMinutes, is24)} – ${TimeFormat.display(e.endMinutes, is24)} · ${locationLabel(e.location)}") },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch { container.store.setSchedule(schedule.filterNot { it.day == e.day }) }
                        confirmDelete = null
                    },
                    modifier = Modifier.testTag("confirm_delete"),
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ScheduleEditorDialog(
    initial: ScheduleEntry?,
    existingDays: Set<Int>,
    onDismiss: () -> Unit,
    onSave: (List<ScheduleEntry>) -> Unit,
) {
    var days by rememberSaveable { mutableStateOf(initial?.let { listOf(it.day) } ?: emptyList()) }
    var start by rememberSaveable { mutableStateOf(initial?.startMinutes ?: (8 * 60 + 30)) }
    var end by rememberSaveable { mutableStateOf(initial?.endMinutes ?: (17 * 60 + 30)) }
    var location by rememberSaveable { mutableStateOf(initial?.location ?: WorkLocation.OFFICE) }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    val is24 = rememberIs24Hour()
    val valid = days.isNotEmpty() && end > start
    val replacing = days.filter { it in existingDays && it != initial?.day }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("schedule_editor"),
        title = { Text(stringResource(if (initial == null) R.string.schedule_add else R.string.schedule_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.schedule_days), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WEEK_ORDER.forEach { d: DayOfWeek ->
                        val selected = d.value in days
                        FilterChip(
                            selected = selected,
                            onClick = {
                                days = if (initial != null) listOf(d.value)
                                else if (selected) days - d.value else days + d.value
                            },
                            label = { Text(TimeFormat.shortDayName(d)) },
                            modifier = Modifier.testTag("day_chip_${d.value}"),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.schedule_start), style = MaterialTheme.typography.labelLarge)
                        OutlinedButton(onClick = { picker = "start" }, modifier = Modifier.fillMaxWidth().testTag("schedule_start")) {
                            Text(TimeFormat.display(start, is24), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.schedule_end), style = MaterialTheme.typography.labelLarge)
                        OutlinedButton(onClick = { picker = "end" }, modifier = Modifier.fillMaxWidth().testTag("schedule_end")) {
                            Text(TimeFormat.display(end, is24), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                        }
                    }
                }
                LocationToggle(selected = location, onSelect = { location = it })
                when {
                    end <= start -> Text(stringResource(R.string.schedule_end_after_start), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    replacing.isNotEmpty() -> Text(
                        stringResource(R.string.schedule_replaces, replacing.joinToString { TimeFormat.dayName(DayOfWeek.of(it)) }),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = { onSave(days.map { ScheduleEntry(it, start, end, location) }) },
                modifier = Modifier.testTag("schedule_save"),
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("schedule_cancel")) { Text(stringResource(android.R.string.cancel)) } },
    )

    when (picker) {
        "start" -> TimePickerDialog(stringResource(R.string.schedule_start), start, { picker = null }) { start = it; picker = null }
        "end" -> TimePickerDialog(stringResource(R.string.schedule_end), end, { picker = null }) { end = it; picker = null }
    }
}
