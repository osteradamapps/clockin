package com.osteradamapps.clockin.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.osteradamapps.clockin.ShaotApp
import com.osteradamapps.clockin.data.Settings
import com.osteradamapps.clockin.domain.EndOfDayPlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Daily end-of-day check (default 21:00). An inexact, Doze-friendly alarm wakes
 * [EndOfDayAlarmReceiver], which hands off to [EndOfDayWorker] and re-arms for tomorrow.
 * No exact-alarm permission is needed; the reminder may arrive a few minutes late.
 */
object EndOfDayScheduler {
    private const val REQUEST_CODE = 100
    const val EXTRA_DATE = "date"

    /** Next trigger strictly after "now" for [minutes] past midnight, in local time. */
    fun nextTrigger(clock: Clock, minutes: Int): ZonedDateTime {
        val now = ZonedDateTime.now(clock)
        val todayAt = now.toLocalDate().atTime(LocalTime.of(minutes / 60, minutes % 60)).atZone(clock.zone)
        return if (todayAt.isAfter(now)) todayAt else now.toLocalDate().plusDays(1).atTime(todayAt.toLocalTime()).atZone(clock.zone)
    }

    /**
     * True when today's reminder time has passed but no check ran for today — the phone was
     * off, or the reminder time was moved earlier. Such a check is run immediately.
     */
    fun needsCatchUp(clock: Clock, settings: Settings, handledDate: String?): Boolean {
        if (!settings.reminderEnabled) return false
        val now = ZonedDateTime.now(clock)
        val minutesNow = now.hour * 60 + now.minute
        return minutesNow >= settings.reminderMinutes && handledDate != now.toLocalDate().toString()
    }

    fun schedule(context: Context, settings: Settings, clock: Clock = Clock.systemDefaultZone()) {
        val am = context.getSystemService(AlarmManager::class.java)
        val existing = pendingIntent(context, null, PendingIntent.FLAG_NO_CREATE)
        if (existing != null) am.cancel(existing)
        if (!settings.reminderEnabled) return
        val at = nextTrigger(clock, settings.reminderMinutes)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), pendingIntent(context, at.toLocalDate(), 0)!!)
    }

    private fun pendingIntent(context: Context, date: LocalDate?, extraFlags: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            context, REQUEST_CODE,
            Intent(context, EndOfDayAlarmReceiver::class.java).apply { date?.let { putExtra(EXTRA_DATE, it.toString()) } },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT or extraFlags,
        )
}

class EndOfDayAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val date = intent.getStringExtra(EndOfDayScheduler.EXTRA_DATE) ?: LocalDate.now().toString()
        EndOfDayWorker.enqueue(context, date)
        val app = context.applicationContext as ShaotApp
        val pending = goAsync()
        app.container.appScope.launchFinally(pending) {
            EndOfDayScheduler.schedule(context, app.container.store.settings.first())
        }
    }
}

class EndOfDayWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as ShaotApp).container
        val date = inputData.getString(KEY_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return Result.success()
        container.store.setReminderHandledDate(date)
        val settings = container.store.settings.first()
        if (!settings.reminderEnabled || !container.store.account.first().hasSheet) return Result.success()
        val schedule = container.store.schedule.first()
        if (schedule.none { it.day == date.dayOfWeek.value }) return Result.success()

        // Pick up manual sheet edits / other devices first, but never block the reminder on it.
        withTimeoutOrNull(15_000) { runCatching { container.repository.refreshFromSheet(date) } }

        val sessions = container.repository.sessionsFor(date).first()
        val plan = EndOfDayPlanner.plan(date, schedule, sessions) ?: return Result.success()
        Notifications.showEndOfDay(applicationContext, plan)
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        ForegroundInfo(Notifications.ID_SYNC_FOREGROUND, Notifications.syncingNotification(applicationContext))

    companion object {
        private const val KEY_DATE = "date"

        fun enqueue(context: Context, date: String) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "end-of-day-$date",
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<EndOfDayWorker>()
                    .setInputData(workDataOf(KEY_DATE to date))
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build(),
            )
        }
    }
}

/**
 * Re-arms the reminder and work detection after reboot, app update, a clock/zone change, or
 * location being switched back on (geofences are dropped while it's off).
 */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED,
            LocationManager.PROVIDERS_CHANGED_ACTION -> RearmWorker.enqueue(context)
        }
    }
}

/**
 * Re-arming can wait on Play services for several seconds, which is too long for a
 * BroadcastReceiver, so receivers hand it to WorkManager.
 */
class RearmWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as ShaotApp).container.rearm(force = true)
        return Result.success()
    }

    companion object {
        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "rearm", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<RearmWorker>().build(),
            )
        }
    }
}

/** Runs [block] for a `goAsync()` receiver and always finishes the broadcast. */
internal fun CoroutineScope.launchFinally(
    pending: BroadcastReceiver.PendingResult,
    block: suspend () -> Unit,
) = launch {
    try { block() } finally { pending.finish() }
}
