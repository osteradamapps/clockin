package com.osteradamapps.clockin.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.osteradamapps.clockin.MainActivity
import com.osteradamapps.clockin.R
import com.osteradamapps.clockin.model.EndOfDayPlan
import com.osteradamapps.clockin.model.WorkLocation
import com.osteradamapps.clockin.util.TimeFormat
import java.time.LocalDate

/** Builds and posts the app's notifications. Action buttons are handled in the background
 *  by [NotificationActionReceiver], so acting on them never opens the app. */
object Notifications {
    const val CHANNEL_REMINDERS = "eod_reminders"
    const val CHANNEL_ARRIVAL = "arrival"
    const val CHANNEL_SYNC = "sync"

    const val ID_END_OF_DAY = 1001
    const val ID_ARRIVAL = 1002
    const val ID_RECONNECT = 1003
    const val ID_SYNC_FOREGROUND = 1004
    const val ID_SYNC_FAILED = 1005

    private const val CONFIRMATION_TIMEOUT_MS = 8_000L

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(listOf(
            NotificationChannel(CHANNEL_REMINDERS, context.getString(R.string.channel_reminders), NotificationManager.IMPORTANCE_HIGH)
                .apply { description = context.getString(R.string.channel_reminders_desc) },
            NotificationChannel(CHANNEL_ARRIVAL, context.getString(R.string.channel_arrival), NotificationManager.IMPORTANCE_HIGH)
                .apply { description = context.getString(R.string.channel_arrival_desc) },
            NotificationChannel(CHANNEL_SYNC, context.getString(R.string.channel_sync), NotificationManager.IMPORTANCE_LOW)
                .apply { description = context.getString(R.string.channel_sync_desc) },
        ))
    }

    fun canPost(context: Context): Boolean {
        val granted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    // ---- end of day -------------------------------------------------------------------

    fun showEndOfDay(context: Context, plan: EndOfDayPlan) {
        val text = describe(context, plan.localDate, plan.timeIn, plan.timeOut, plan.location)
        val detail = if (plan.usesClockIn) context.getString(R.string.eod_detail_clock_in, time(context, plan.timeIn)) else context.getString(R.string.eod_detail_schedule)
        val n = base(context, CHANNEL_REMINDERS)
            .setContentTitle(context.getString(R.string.eod_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n$detail"))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(R.drawable.ic_stat_shaot, context.getString(R.string.eod_action_log),
                NotificationActionReceiver.logPlanIntent(context, plan))
            .addAction(R.drawable.ic_stat_shaot, context.getString(R.string.action_not_today),
                NotificationActionReceiver.dismissIntent(context, ID_END_OF_DAY))
            .build()
        post(context, ID_END_OF_DAY, n)
    }

    // ---- arrival ----------------------------------------------------------------------

    fun showArrival(context: Context, date: LocalDate, timeIn: Int, signal: String) {
        val n = base(context, CHANNEL_ARRIVAL)
            .setContentTitle(context.getString(R.string.arrival_title))
            .setContentText(context.getString(R.string.arrival_text, time(context, timeIn), context.getString(R.string.location_office), signal))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(R.drawable.ic_stat_shaot, context.getString(R.string.arrival_action_clock_in, time(context, timeIn)),
                NotificationActionReceiver.clockInIntent(context, date, timeIn))
            .addAction(R.drawable.ic_stat_shaot, context.getString(R.string.action_not_now),
                NotificationActionReceiver.dismissIntent(context, ID_ARRIVAL))
            .build()
        post(context, ID_ARRIVAL, n)
    }

    /** Replaces an actionable notification with a short-lived confirmation. */
    fun showConfirmation(context: Context, id: Int, title: String, text: String) {
        val n = base(context, CHANNEL_SYNC)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setTimeoutAfter(CONFIRMATION_TIMEOUT_MS)
            .build()
        post(context, id, n)
    }

    // ---- sync problems ----------------------------------------------------------------

    fun showReconnect(context: Context) {
        val n = base(context, CHANNEL_SYNC)
            .setContentTitle(context.getString(R.string.reconnect_title))
            .setContentText(context.getString(R.string.reconnect_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.reconnect_text)))
            .setOnlyAlertOnce(true)
            .build()
        post(context, ID_RECONNECT, n)
    }

    fun showSyncFailed(context: Context) {
        val n = base(context, CHANNEL_SYNC)
            .setContentTitle(context.getString(R.string.sync_failed_title))
            .setContentText(context.getString(R.string.sync_failed_text))
            .setOnlyAlertOnce(true)
            .build()
        post(context, ID_SYNC_FAILED, n)
    }

    fun cancelSyncProblem(context: Context) {
        NotificationManagerCompat.from(context).apply { cancel(ID_RECONNECT); cancel(ID_SYNC_FAILED) }
    }

    fun syncingNotification(context: Context) = base(context, CHANNEL_SYNC)
        .setContentTitle(context.getString(R.string.syncing))
        .setSilent(true)
        .build()

    fun cancel(context: Context, id: Int) = NotificationManagerCompat.from(context).cancel(id)

    // ---- helpers ----------------------------------------------------------------------

    fun time(context: Context, minutes: Int): String =
        TimeFormat.display(minutes, android.text.format.DateFormat.is24HourFormat(context))

    fun describe(context: Context, date: LocalDate, timeIn: Int, timeOut: Int, location: WorkLocation): String =
        context.getString(
            R.string.eod_text,
            TimeFormat.shortDate(date),
            time(context, timeIn),
            time(context, timeOut),
            context.getString(if (location == WorkLocation.OFFICE) R.string.location_office else R.string.location_away),
        )

    private fun base(context: Context, channel: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_stat_shaot)
        .setColor(ContextCompat.getColor(context, R.color.brand_gold))
        .setContentIntent(openAppIntent(context))
        .setAutoCancel(true)

    private fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun post(context: Context, id: Int, notification: android.app.Notification) {
        if (!canPost(context)) return
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call.
        }
    }
}
