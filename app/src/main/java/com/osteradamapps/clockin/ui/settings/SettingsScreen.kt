package com.osteradamapps.clockin.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Patterns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.osteradamapps.clockin.BuildConfig
import com.osteradamapps.clockin.R
import com.osteradamapps.clockin.data.AccountState
import com.osteradamapps.clockin.data.Settings
import com.osteradamapps.clockin.data.WorkGeofence
import com.osteradamapps.clockin.detect.DetectionStatus
import com.osteradamapps.clockin.detect.WorkDetection
import com.osteradamapps.clockin.domain.Periods
import com.osteradamapps.clockin.notify.Notifications
import com.osteradamapps.clockin.sheets.Viewer
import com.osteradamapps.clockin.ui.appContainer
import com.osteradamapps.clockin.ui.components.SectionHeader
import com.osteradamapps.clockin.ui.components.TimePickerDialog
import com.osteradamapps.clockin.ui.components.locationLabel
import com.osteradamapps.clockin.ui.components.rememberIs24Hour
import com.osteradamapps.clockin.ui.onboarding.describeError
import com.osteradamapps.clockin.util.TimeFormat
import kotlinx.coroutines.launch
import java.util.Locale

private enum class SettingsDialog { REMINDER_TIME, SHARE, WIFI, LOCATION, SIGN_OUT, DEMO_SHEET, MONTH_START }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(account: AccountState) {
    val container = appContainer()
    val context = LocalContext.current
    val settings by container.store.settings.collectAsState(initial = Settings())
    val pending by container.store.queue.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val is24 = rememberIs24Hour()
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    var status by remember { mutableStateOf(WorkDetection.status(context)) }
    var notificationsOk by remember { mutableStateOf(Notifications.canPost(context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        status = WorkDetection.status(context)
        notificationsOk = Notifications.canPost(context)
        scope.launch { container.rearm() }
    }

    fun update(block: suspend () -> Unit) = scope.launch { block(); container.rearm() }

    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        status = WorkDetection.status(context); scope.launch { container.rearm() }
    }
    val foregroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        status = WorkDetection.status(context)
        if (status.fineLocation && !status.backgroundLocation && Build.VERSION.SDK_INT >= 29) {
            backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else scope.launch { container.rearm() }
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsOk = Notifications.canPost(context)
    }
    val requestLocation: () -> Unit = {
        if (!status.fineLocation) {
            foregroundLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        } else if (!status.backgroundLocation && Build.VERSION.SDK_INT >= 29) {
            backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { inner ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .testTag("settings_list"),
        ) {
            // ---- Sheet ------------------------------------------------------------------
            SectionHeader(stringResource(R.string.settings_sheet))
            Item(
                icon = Icons.Outlined.AccountCircle,
                title = account.email ?: "—",
                subtitle = stringResource(if (account.demoMode) R.string.settings_demo_account else R.string.settings_signed_in),
                tag = "account_row",
            )
            Item(
                icon = Icons.Outlined.TableChart,
                title = account.sheetTitle ?: stringResource(R.string.settings_sheet),
                subtitle = stringResource(R.string.settings_open_sheet),
                tag = "open_sheet",
                onClick = {
                    if (account.demoMode) {
                        dialog = SettingsDialog.DEMO_SHEET
                    } else account.sheetUrl?.let { base ->
                        // Monthly sheets: jump straight to the current period's tab.
                        val url = if (settings.monthlyTabs) {
                            base + "#gid=" + Periods.periodFor(java.time.LocalDate.now(container.clock), settings.monthStartDay).sheetId
                        } else base
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: ActivityNotFoundException) { }
                    }
                },
            )
            Item(
                icon = Icons.Outlined.PersonAdd,
                title = stringResource(R.string.settings_share),
                subtitle = stringResource(R.string.settings_share_sub),
                tag = "share_sheet",
                onClick = { dialog = SettingsDialog.SHARE },
            )

            // ---- Monthly sheets ---------------------------------------------------------
            SectionHeader(stringResource(R.string.settings_monthly))
            SwitchItem(
                icon = Icons.Outlined.CalendarMonth,
                title = stringResource(R.string.settings_monthly_switch),
                subtitle = stringResource(R.string.settings_monthly_sub),
                checked = settings.monthlyTabs,
                onChange = { on -> scope.launch { container.store.setMonthlyTabs(on) } },
                tag = "monthly_switch",
            )
            val period = Periods.periodFor(java.time.LocalDate.now(container.clock), settings.monthStartDay)
            Item(
                icon = Icons.Outlined.Today,
                title = stringResource(R.string.settings_month_start, settings.monthStartDay),
                subtitle = stringResource(
                    R.string.settings_month_current,
                    TimeFormat.dayMonth(period.start), TimeFormat.dayMonth(period.end), period.tabTitle,
                ),
                tag = "month_start",
                enabled = settings.monthlyTabs,
                onClick = { dialog = SettingsDialog.MONTH_START },
            )

            // ---- Reminders --------------------------------------------------------------
            SectionHeader(stringResource(R.string.settings_reminders))
            SwitchItem(
                icon = Icons.Outlined.NotificationsActive,
                title = stringResource(R.string.settings_eod_reminder),
                subtitle = stringResource(R.string.settings_eod_reminder_sub),
                checked = settings.reminderEnabled,
                onChange = { on -> update { container.store.setReminderEnabled(on) } },
                tag = "reminder_switch",
            )
            Item(
                icon = Icons.Outlined.Alarm,
                title = stringResource(R.string.settings_reminder_time),
                subtitle = TimeFormat.display(settings.reminderMinutes, is24),
                tag = "reminder_time",
                enabled = settings.reminderEnabled,
                onClick = { dialog = SettingsDialog.REMINDER_TIME },
            )
            if (!notificationsOk) {
                WarningCard(stringResource(R.string.settings_notifications_off), stringResource(R.string.settings_allow)) {
                    if (Build.VERSION.SDK_INT >= 33) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }

            // ---- Work detection ---------------------------------------------------------
            SectionHeader(stringResource(R.string.settings_detection))
            SwitchItem(
                icon = Icons.Outlined.WorkOutline,
                title = stringResource(R.string.settings_detection_switch),
                subtitle = stringResource(R.string.settings_detection_sub),
                checked = settings.detectionEnabled,
                onChange = { on ->
                    update { container.store.setDetectionEnabled(on) }
                    if (on && !status.canDetectInBackground) requestLocation()
                },
                tag = "detection_switch",
            )
            if (settings.detectionEnabled && !status.canDetectInBackground) {
                WarningCard(
                    stringResource(if (!status.fineLocation) R.string.settings_need_location else R.string.settings_need_background),
                    stringResource(R.string.settings_allow),
                    onClick = requestLocation,
                )
            } else if (settings.detectionEnabled && !status.locationOn) {
                WarningCard(stringResource(R.string.settings_location_off), stringResource(R.string.settings_turn_on)) {
                    runCatching {
                        context.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }
            Item(
                icon = Icons.Outlined.Wifi,
                title = stringResource(R.string.settings_work_wifi),
                subtitle = settings.workSsid ?: stringResource(R.string.not_set),
                tag = "work_wifi",
                onClick = { dialog = SettingsDialog.WIFI },
            )
            Item(
                icon = Icons.Outlined.Place,
                title = stringResource(R.string.settings_work_location),
                subtitle = settings.workGeofence?.let { stringResource(R.string.settings_location_set, it.radiusMeters.toInt()) } ?: stringResource(R.string.not_set),
                tag = "work_location",
                onClick = { dialog = SettingsDialog.LOCATION },
            )
            if (settings.detectionEnabled && !settings.hasWorkSignal) {
                Text(
                    stringResource(R.string.settings_detection_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            // ---- Account ----------------------------------------------------------------
            SectionHeader(stringResource(R.string.settings_account))
            ListItem(
                headlineContent = { Text(stringResource(R.string.sign_out), color = MaterialTheme.colorScheme.error) },
                leadingContent = { Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                modifier = Modifier.clickable { dialog = SettingsDialog.SIGN_OUT }.testTag("sign_out"),
            )
            Text(
                stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp).testTag("version"),
            )
        }
    }

    when (dialog) {
        SettingsDialog.REMINDER_TIME -> TimePickerDialog(
            title = stringResource(R.string.settings_reminder_time),
            initialMinutes = settings.reminderMinutes,
            onDismiss = { dialog = null },
            onConfirm = { m -> update { container.store.setReminderMinutes(m) }; dialog = null },
        )
        SettingsDialog.SHARE -> ShareDialog(onDismiss = { dialog = null })
        SettingsDialog.WIFI -> WifiDialog(settings.workSsid, status, requestLocation, onDismiss = { dialog = null }) { ssid ->
            update { container.store.setWorkSsid(ssid) }; dialog = null
        }
        SettingsDialog.LOCATION -> LocationDialog(settings.workGeofence, status, requestLocation, onDismiss = { dialog = null }) { fence ->
            update { container.store.setWorkGeofence(fence) }; dialog = null
        }
        SettingsDialog.SIGN_OUT -> SignOutDialog(account, pending.size, onDismiss = { dialog = null }) { revoke ->
            dialog = null
            scope.launch {
                val email = account.email
                if (revoke && email != null && !account.demoMode) container.auth.revoke(email)
                if (account.demoMode) container.demoSheet.clear()
                container.store.signOut()
                container.rearm()
            }
        }
        SettingsDialog.DEMO_SHEET -> DemoSheetDialog(onDismiss = { dialog = null })
        SettingsDialog.MONTH_START -> MonthStartDialog(settings.monthStartDay, onDismiss = { dialog = null }) { day ->
            scope.launch { container.store.setMonthStartDay(day) }
            dialog = null
        }
        null -> Unit
    }
}

@Composable
private fun Item(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String?,
    tag: String,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = { Icon(icon, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
        modifier = Modifier
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .testTag(tag),
    )
}

@Composable
private fun SwitchItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    tag: String,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag("${tag}_toggle")) },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
        modifier = Modifier.clickable { onChange(!checked) }.testTag(tag),
    )
}

@Composable
private fun WarningCard(text: String, action: String, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("warning_card"),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Warning, contentDescription = null)
            Spacer(Modifier.size(12.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onClick, modifier = Modifier.testTag("warning_action")) { Text(action) }
        }
    }
}

// ---- dialogs ---------------------------------------------------------------------------

@Composable
private fun ShareDialog(onDismiss: () -> Unit) {
    val container = appContainer()
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var viewers by remember { mutableStateOf<List<Viewer>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val validEmail = Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    val sharedText = stringResource(R.string.share_done)

    suspend fun reload() {
        runCatching { container.sharing()?.listViewers() ?: emptyList() }
            .onSuccess { viewers = it }
            .onFailure { error = it; viewers = emptyList() }
    }
    LaunchedEffect(Unit) { reload() }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("share_dialog"),
        title = { Text(stringResource(R.string.settings_share)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.share_explainer), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it; info = null; error = null },
                    label = { Text(stringResource(R.string.share_email)) },
                    singleLine = true,
                    isError = email.isNotBlank() && !validEmail,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth().testTag("share_email"),
                )
                Button(
                    enabled = validEmail && !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching { container.sharing()?.addViewer(email.trim()) }
                                .onSuccess { info = sharedText; email = ""; reload() }
                                .onFailure { error = it }
                            busy = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("share_submit"),
                ) { Text(stringResource(R.string.share_view_only)) }
                info?.let { Text(it, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("share_info")) }
                error?.let { Text(describeError(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider()
                Text(stringResource(R.string.share_people), style = MaterialTheme.typography.labelLarge)
                when (val v = viewers) {
                    null -> CircularProgressIndicator(Modifier.size(24.dp))
                    else -> if (v.isEmpty()) {
                        Text(stringResource(R.string.share_nobody), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        v.forEach { viewer ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("viewer_row")) {
                                Column(Modifier.weight(1f)) {
                                    val who = when (viewer.type) {
                                        "anyone" -> stringResource(R.string.share_anyone)
                                        "domain" -> stringResource(R.string.share_domain, viewer.domain ?: "")
                                        else -> viewer.displayName ?: viewer.email
                                    }
                                    Text(who, style = MaterialTheme.typography.bodyMedium)
                                    if (viewer.type in setOf("user", "group") && viewer.displayName != null) Text(viewer.email, style = MaterialTheme.typography.bodySmall)
                                    Text(
                                        stringResource(when (viewer.role) {
                                            "writer", "fileOrganizer", "organizer" -> R.string.share_can_edit
                                            "commenter" -> R.string.share_can_comment
                                            else -> R.string.share_can_view
                                        }),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (viewer.role == "reader") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            runCatching { container.sharing()?.removeViewer(viewer.permissionId) }.onFailure { error = it }
                                            reload()
                                        }
                                    },
                                    modifier = Modifier.testTag("remove_viewer"),
                                ) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.share_remove, viewer.email.ifBlank { viewer.type })) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("share_close")) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun WifiDialog(current: String?, status: DetectionStatus, requestLocation: () -> Unit, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    val context = LocalContext.current
    var ssid by rememberSaveable { mutableStateOf(current ?: "") }
    var detected by remember { mutableStateOf<String?>(null) }
    var looked by remember { mutableStateOf(false) }
    LaunchedEffect(status.fineLocation) {
        if (status.fineLocation) { detected = WorkDetection.currentSsid(context); looked = true }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("wifi_dialog"),
        title = { Text(stringResource(R.string.settings_work_wifi)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.wifi_explainer), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = ssid,
                    onValueChange = { ssid = it.take(32) },
                    label = { Text(stringResource(R.string.wifi_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("wifi_name"),
                )
                when {
                    !status.fineLocation -> TextButton(onClick = requestLocation, modifier = Modifier.testTag("wifi_grant")) {
                        Text(stringResource(R.string.wifi_grant_to_detect))
                    }
                    detected != null -> AssistChip(
                        onClick = { ssid = detected!! },
                        label = { Text(stringResource(R.string.wifi_use_current, detected!!)) },
                        leadingIcon = { Icon(Icons.Outlined.Wifi, contentDescription = null, Modifier.size(18.dp)) },
                        modifier = Modifier.testTag("wifi_use_current"),
                    )
                    looked -> Text(stringResource(R.string.wifi_not_connected), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(ssid.trim().ifBlank { null }) }, modifier = Modifier.testTag("wifi_save")) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onSave(null) }, modifier = Modifier.testTag("wifi_clear")) { Text(stringResource(R.string.clear)) }
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun LocationDialog(current: WorkGeofence?, status: DetectionStatus, requestLocation: () -> Unit, onDismiss: () -> Unit, onSave: (WorkGeofence?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lat by remember { mutableStateOf(current?.latitude) }
    var lng by remember { mutableStateOf(current?.longitude) }
    var accuracy by remember { mutableStateOf<Float?>(null) }
    var radius by remember { mutableIntStateOf(current?.radiusMeters?.toInt() ?: Settings.DEFAULT_RADIUS_METERS.toInt()) }
    var locating by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("location_dialog"),
        title = { Text(stringResource(R.string.settings_work_location)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.location_explainer), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(
                    enabled = !locating,
                    onClick = {
                        if (!status.fineLocation) requestLocation() else {
                            locating = true; failed = false
                            scope.launch {
                                val loc = WorkDetection.currentLocation(context)
                                if (loc != null) { lat = loc.latitude; lng = loc.longitude; accuracy = loc.accuracy } else failed = true
                                locating = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("use_current_location"),
                ) {
                    if (locating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.MyLocation, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.location_use_current))
                }
                if (lat != null && lng != null) {
                    Text(
                        String.format(Locale.ROOT, "%.5f, %.5f", lat, lng) + (accuracy?.let { " (±${it.toInt()} m)" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("location_coords"),
                    )
                }
                if (failed) Text(stringResource(R.string.location_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.location_radius, radius), style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = radius.toFloat(),
                    onValueChange = { radius = (it / 50).toInt() * 50 },
                    valueRange = 100f..1000f,
                    steps = 17,
                    modifier = Modifier.testTag("radius_slider"),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = lat != null && lng != null,
                onClick = { onSave(WorkGeofence(lat!!, lng!!, radius.toFloat())) },
                modifier = Modifier.testTag("location_save"),
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            Row {
                if (current != null) TextButton(onClick = { onSave(null) }, modifier = Modifier.testTag("location_clear")) { Text(stringResource(R.string.clear)) }
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun SignOutDialog(account: AccountState, pendingCount: Int, onDismiss: () -> Unit, onConfirm: (revoke: Boolean) -> Unit) {
    var revoke by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("sign_out_dialog"),
        title = { Text(stringResource(R.string.sign_out_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.sign_out_body))
                if (pendingCount > 0) {
                    Text(stringResource(R.string.sign_out_pending, pendingCount), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sign_out_pending"))
                }
                if (!account.demoMode) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { revoke = !revoke }) {
                        Checkbox(checked = revoke, onCheckedChange = { revoke = it }, modifier = Modifier.testTag("revoke_checkbox"))
                        Text(stringResource(R.string.sign_out_revoke), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (revoke) {
                        Text(stringResource(R.string.sign_out_revoke_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("revoke_warning"))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(revoke) }, modifier = Modifier.testTag("sign_out_confirm")) {
                Text(stringResource(R.string.sign_out), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("sign_out_cancel")) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthStartDialog(current: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var day by rememberSaveable { mutableIntStateOf(current) }
    val today = java.time.LocalDate.now()
    val period = Periods.periodFor(today, day)
    val next = Periods.periodFor(period.end.plusDays(1), day)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("month_start_dialog"),
        title = { Text(stringResource(R.string.month_start_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.month_start_explainer), style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    (1..31).forEach { d ->
                        FilterChip(
                            selected = d == day,
                            onClick = { day = d },
                            label = { Text("$d", modifier = Modifier.widthIn(min = 18.dp), textAlign = TextAlign.Center) },
                            modifier = Modifier.testTag("month_day_$d"),
                        )
                    }
                }
                Text(
                    stringResource(R.string.month_start_preview, TimeFormat.dayMonth(period.start), TimeFormat.dayMonth(period.end), period.tabTitle) + "\n" +
                        stringResource(R.string.month_start_preview, TimeFormat.dayMonth(next.start), TimeFormat.dayMonth(next.end), next.tabTitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("month_start_preview"),
                )
                if (day > 28) Text(stringResource(R.string.month_start_short_months), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(day) }, modifier = Modifier.testTag("month_start_save")) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** Debug-only: shows what the demo backend "wrote to the sheet". */
@Composable
private fun DemoSheetDialog(onDismiss: () -> Unit) {
    val container = appContainer()
    val rows by container.demoSheet.rows.collectAsState()
    LaunchedEffect(Unit) { container.demoSheet.refresh() }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("demo_sheet_dialog"),
        title = { Text(stringResource(R.string.demo_sheet_title)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Date · In · Out · Location · Note · Source", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                if (rows.isEmpty()) Text(stringResource(R.string.demo_sheet_empty), style = MaterialTheme.typography.bodySmall)
                rows.groupBy { it.tab }.forEach { (tab, tabRows) ->
                    Text("Tab “$tab”", style = MaterialTheme.typography.labelLarge, modifier = Modifier.testTag("demo_tab"))
                    tabRows.forEachIndexed { i, r ->
                        Text(
                            "${i + 2}. ${r.date} · ${r.timeIn?.let(TimeFormat::hhmm) ?: ""} · ${r.timeOut?.let(TimeFormat::hhmm) ?: ""} · " +
                                "${r.location?.let { locationLabel(it) } ?: ""} · ${r.note} · ${r.source}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("demo_row"),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("demo_sheet_close")) { Text(stringResource(R.string.close)) } },
    )
}
