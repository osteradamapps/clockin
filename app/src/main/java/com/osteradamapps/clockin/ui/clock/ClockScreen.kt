package com.osteradamapps.clockin.ui.clock

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.osteradamapps.clockin.R
import com.osteradamapps.clockin.data.AccountState
import com.osteradamapps.clockin.data.SyncProblem
import com.osteradamapps.clockin.domain.AccountSetup
import com.osteradamapps.clockin.domain.ActionResult
import com.osteradamapps.clockin.model.Session
import com.osteradamapps.clockin.ui.appContainer
import com.osteradamapps.clockin.ui.components.LocationToggle
import com.osteradamapps.clockin.ui.components.TimePickerDialog
import com.osteradamapps.clockin.ui.components.rememberIs24Hour
import com.osteradamapps.clockin.ui.components.locationLabel
import com.osteradamapps.clockin.ui.onboarding.describeError
import com.osteradamapps.clockin.ui.rememberGoogleAuthFlow
import com.osteradamapps.clockin.ui.theme.ClockDigits
import com.osteradamapps.clockin.util.TimeFormat
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClockScreen(account: AccountState) {
    val container = appContainer()
    val vm: ClockViewModel = viewModel(factory = viewModelFactory { initializer { ClockViewModel(container) } })
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var picker by rememberSaveable { mutableStateOf<String?>(null) } // "in" | "out"
    val is24 = rememberIs24Hour()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    LaunchedEffect(vm) {
        vm.events.collect { m ->
            val text = when (m) {
                is ClockMessage.ClockedIn -> context.getString(R.string.msg_clocked_in, TimeFormat.display(m.minutes, is24))
                is ClockMessage.ClockedOut -> context.getString(R.string.msg_clocked_out, TimeFormat.display(m.minutes, is24), TimeFormat.duration(m.durationMinutes))
                is ClockMessage.Rejected -> context.getString(when (m.reason) {
                    ActionResult.Reason.ALREADY_CLOCKED_IN -> R.string.msg_already_clocked_in
                    ActionResult.Reason.NOT_CLOCKED_IN -> R.string.msg_not_clocked_in
                    ActionResult.Reason.OUT_BEFORE_IN -> R.string.msg_out_before_in
                    ActionResult.Reason.ALREADY_LOGGED -> R.string.eod_already_logged
                })
            }
            snackbar.showSnackbar(text)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { inner ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(inner)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(state, account)
            if (state.sync.problem == SyncProblem.AUTH || state.sync.problem == SyncProblem.SHEET_MISSING) {
                SyncProblemBanner(state.sync.problem, account)
            }
            if (state.failedCount > 0) FailedBanner(state.failedCount, state.sync.message, onRetry = vm::retryFailed, onDiscard = vm::discardFailed)
            StatusLine(state, is24)

            val open = state.openSession
            BigClockCard(
                label = stringResource(R.string.time_in),
                minutes = state.timeInShown,
                caption = when {
                    open != null -> stringResource(R.string.caption_clocked_in)
                    state.editedIn != null -> stringResource(R.string.caption_edited)
                    else -> stringResource(R.string.caption_now)
                },
                editable = open == null,
                isEdited = state.editedIn != null && open == null,
                onEdit = { picker = "in" },
                onReset = { vm.editIn(null) },
                tag = "time_in",
                is24 = is24,
            ) {
                Button(
                    onClick = { vm.clockIn() },
                    enabled = open == null,
                    modifier = Modifier.fillMaxWidth().height(56.dp).testTag("clock_in_button"),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Login, contentDescription = null)
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.clock_in), style = MaterialTheme.typography.titleMedium)
                }
            }

            BigClockCard(
                label = stringResource(R.string.time_out),
                minutes = state.timeOutShown,
                caption = if (state.editedOut != null) stringResource(R.string.caption_edited) else stringResource(R.string.caption_now),
                editable = true,
                isEdited = state.editedOut != null,
                onEdit = { picker = "out" },
                onReset = { vm.editOut(null) },
                tag = "time_out",
                is24 = is24,
            ) {
                FilledTonalButton(
                    onClick = { vm.clockOut() },
                    enabled = open != null,
                    modifier = Modifier.fillMaxWidth().height(56.dp).testTag("clock_out_button"),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null)
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.clock_out), style = MaterialTheme.typography.titleMedium)
                }
            }

            LocationToggle(selected = state.location, onSelect = vm::setLocation)

            OutlinedTextField(
                value = state.note,
                onValueChange = vm::setNote,
                modifier = Modifier.fillMaxWidth().testTag("note_field"),
                label = { Text(stringResource(R.string.note_optional)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Notes, contentDescription = null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            )

            TodayList(state.sessions, is24)
            Spacer(Modifier.height(8.dp))
        }
    }

    when (picker) {
        "in" -> TimePickerDialog(
            title = stringResource(R.string.set_time_in),
            initialMinutes = state.timeInShown,
            onDismiss = { picker = null },
            onConfirm = { vm.editIn(it); picker = null },
        )
        "out" -> TimePickerDialog(
            title = stringResource(R.string.set_time_out),
            initialMinutes = state.timeOutShown,
            onDismiss = { picker = null },
            onConfirm = { vm.editOut(it); picker = null },
        )
    }
}

@Composable
private fun Header(state: ClockUiState, account: AccountState) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(TimeFormat.longDate(state.today), style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("today_label"))
            if (account.demoMode) {
                Text(stringResource(R.string.demo_badge), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
            }
        }
        val (icon, label) = when {
            state.sync.problem != SyncProblem.NONE -> Icons.Outlined.CloudOff to stringResource(R.string.sync_problem)
            state.pendingCount > 0 -> Icons.Outlined.CloudUpload to stringResource(R.string.sync_pending, state.pendingCount)
            else -> Icons.Outlined.CloudDone to stringResource(R.string.sync_ok)
        }
        AssistChip(
            onClick = {},
            label = { Text(label) },
            leadingIcon = { Icon(icon, contentDescription = null, Modifier.size(18.dp)) },
            modifier = Modifier.testTag("sync_chip"),
        )
    }
}

@Composable
private fun SyncProblemBanner(problem: SyncProblem, account: AccountState) {
    val container = appContainer()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var error by remember { mutableStateOf<Throwable?>(null) }
    val setup = remember { AccountSetup(container) }
    val reconnect = rememberGoogleAuthFlow(
        onResult = { r -> scope.launch { runCatching { setup.complete(r) }.onFailure { error = it } } },
        onError = { error = it },
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().testTag("sync_banner"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(when (problem) {
                    SyncProblem.AUTH -> R.string.banner_auth
                    SyncProblem.SHEET_MISSING -> R.string.banner_sheet_missing
                    else -> R.string.banner_other
                }),
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            error?.let { Text(describeError(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            when (problem) {
                SyncProblem.AUTH -> Button(onClick = { reconnect(account.email) }, modifier = Modifier.testTag("reconnect_button")) {
                    Text(stringResource(R.string.reconnect))
                }
                SyncProblem.SHEET_MISSING -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { scope.launch { container.repository.refreshFromSheet() } },
                        modifier = Modifier.testTag("check_sheet_again"),
                    ) { Text(stringResource(R.string.check_again)) }
                    Button(
                        onClick = { scope.launch { runCatching { setup.recreateSheet() }.onFailure { error = it } } },
                        modifier = Modifier.testTag("recreate_sheet_button"),
                    ) { Text(stringResource(R.string.recreate_sheet)) }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun FailedBanner(count: Int, message: String?, onRetry: () -> Unit, onDiscard: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().testTag("failed_banner"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.banner_failed, count), color = MaterialTheme.colorScheme.onErrorContainer)
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRetry, modifier = Modifier.testTag("retry_failed")) { Text(stringResource(R.string.retry)) }
                TextButton(onClick = onDiscard, modifier = Modifier.testTag("discard_failed")) { Text(stringResource(R.string.discard)) }
            }
        }
    }
}

@Composable
private fun StatusLine(state: ClockUiState, is24: Boolean) {
    val open = state.openSession
    val text = when {
        open != null && state.openSinceEarlierDay -> stringResource(
            R.string.status_clocked_in_since,
            TimeFormat.shortDate(java.time.LocalDate.parse(open.date)),
            TimeFormat.display(open.timeIn!!, is24),
            locationLabel(open.location),
        )
        open != null -> {
            val elapsed = Math.floorMod(state.nowMinutes - open.timeIn!!, 24 * 60)
            stringResource(R.string.status_clocked_in, TimeFormat.display(open.timeIn, is24), locationLabel(open.location), TimeFormat.duration(elapsed))
        }
        state.loggedTodayMinutes > 0 -> stringResource(R.string.status_logged_today, TimeFormat.duration(state.loggedTodayMinutes))
        else -> stringResource(R.string.status_not_clocked_in)
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (state.openSinceEarlierDay) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("status_line"),
    )
}

@Composable
private fun BigClockCard(
    label: String,
    minutes: Int,
    caption: String,
    editable: Boolean,
    isEdited: Boolean,
    onEdit: () -> Unit,
    onReset: () -> Unit,
    tag: String,
    is24: Boolean,
    action: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("${tag}_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                    Text(caption, style = MaterialTheme.typography.labelMedium, color = if (isEdited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (editable) {
                    if (isEdited) {
                        TextButton(onClick = onReset, modifier = Modifier.testTag("${tag}_reset")) {
                            Icon(Icons.Outlined.Restore, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(stringResource(R.string.now))
                        }
                    } else {
                        TextButton(onClick = onEdit, modifier = Modifier.testTag("${tag}_edit")) {
                            Icon(Icons.Outlined.Edit, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(stringResource(R.string.edit))
                        }
                    }
                }
            }
            val editLabel = stringResource(R.string.edit_time, label)
            val (digits, suffix) = TimeFormat.clockParts(minutes, is24)
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(if (editable) Modifier.clickable(onClickLabel = editLabel, onClick = onEdit) else Modifier)
                    .testTag("${tag}_clock"),
            ) {
                Text(
                    buildAnnotatedString {
                        append(digits)
                        if (suffix != null) withStyle(SpanStyle(fontSize = 28.sp)) { append(" $suffix") }
                    },
                    style = ClockDigits,
                    maxLines = 1,
                    softWrap = false,
                    color = if (editable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("${tag}_value"),
                )
            }
            Spacer(Modifier.height(4.dp))
            action()
        }
    }
}

@Composable
private fun TodayList(sessions: List<Session>, is24: Boolean) {
    if (sessions.isEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth().testTag("today_list"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(stringResource(R.string.today), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            sessions.forEachIndexed { i, s ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${s.timeIn?.let { TimeFormat.display(it, is24) } ?: "—"} – ${s.timeOut?.let { TimeFormat.display(it, is24) } ?: "…"}",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        val sub = listOfNotNull(locationLabel(s.location), s.note.takeIf { it.isNotBlank() }, s.source.takeIf { it.isNotBlank() }).joinToString(" · ")
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    s.durationMinutes?.let { Text(TimeFormat.duration(it), style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
    }
}
