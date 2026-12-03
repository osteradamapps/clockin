package com.osteradamapps.clockin.notify

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.osteradamapps.clockin.R
import com.osteradamapps.clockin.ShaotApp
import com.osteradamapps.clockin.domain.ActionResult
import com.osteradamapps.clockin.model.EndOfDayPlan
import com.osteradamapps.clockin.model.WorkLocation
import com.osteradamapps.clockin.util.TimeFormat
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Handles notification action buttons without opening the app. Not exported: it only
 * receives this app's own explicit, immutable PendingIntents.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as ShaotApp
        val pending = goAsync()
        app.container.appScope.launch {
            try {
                handle(app, intent)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun handle(context: Context, intent: Intent) {
        val container = (context.applicationContext as ShaotApp).container
        when (intent.action) {
            ACTION_LOG_PLAN -> {
                val plan = EndOfDayPlan(
                    date = intent.getStringExtra(EXTRA_DATE) ?: return,
                    timeIn = intent.getIntExtra(EXTRA_IN, -1).takeIf { it in 0 until 1440 } ?: return,
                    timeOut = intent.getIntExtra(EXTRA_OUT, -1).takeIf { it in 0 until 1440 } ?: return,
                    location = WorkLocation.entries.getOrNull(intent.getIntExtra(EXTRA_LOCATION, 0)) ?: WorkLocation.OFFICE,
                    usesClockIn = intent.getBooleanExtra(EXTRA_USES_CLOCK_IN, false),
                )
                val result = container.repository.logPlan(plan)
                val text = Notifications.describe(context, plan.localDate, plan.timeIn, plan.timeOut, plan.location)
                val title = when (result) {
                    ActionResult.Ok -> context.getString(R.string.eod_logged)
                    else -> context.getString(R.string.eod_already_logged)
                }
                Notifications.showConfirmation(context, Notifications.ID_END_OF_DAY, title, text)
            }

            ACTION_CLOCK_IN -> {
                val date = intent.getStringExtra(EXTRA_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return
                val time = intent.getIntExtra(EXTRA_IN, -1).takeIf { it in 0 until 1440 } ?: return
                val result = container.repository.clockIn(time, WorkLocation.OFFICE, "", date)
                val title = when (result) {
                    ActionResult.Ok -> context.getString(R.string.arrival_clocked_in, Notifications.time(context, time))
                    else -> context.getString(R.string.arrival_already_clocked_in)
                }
                Notifications.showConfirmation(context, Notifications.ID_ARRIVAL, title, context.getString(R.string.location_office))
            }

            ACTION_DISMISS -> Notifications.cancel(context, intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0))
        }
    }

    companion object {
        const val ACTION_LOG_PLAN = "com.osteradamapps.clockin.action.LOG_PLAN"
        const val ACTION_CLOCK_IN = "com.osteradamapps.clockin.action.CLOCK_IN"
        const val ACTION_DISMISS = "com.osteradamapps.clockin.action.DISMISS"

        const val EXTRA_DATE = "date"
        const val EXTRA_IN = "time_in"
        const val EXTRA_OUT = "time_out"
        const val EXTRA_LOCATION = "location"
        const val EXTRA_USES_CLOCK_IN = "uses_clock_in"
        const val EXTRA_NOTIFICATION_ID = "notification_id"

        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        fun logPlanIntent(context: Context, plan: EndOfDayPlan): PendingIntent =
            PendingIntent.getBroadcast(context, 10, Intent(context, NotificationActionReceiver::class.java)
                .setAction(ACTION_LOG_PLAN)
                .putExtra(EXTRA_DATE, plan.date)
                .putExtra(EXTRA_IN, plan.timeIn)
                .putExtra(EXTRA_OUT, plan.timeOut)
                .putExtra(EXTRA_LOCATION, plan.location.ordinal)
                .putExtra(EXTRA_USES_CLOCK_IN, plan.usesClockIn), FLAGS)

        fun clockInIntent(context: Context, date: LocalDate, timeIn: Int): PendingIntent =
            PendingIntent.getBroadcast(context, 20, Intent(context, NotificationActionReceiver::class.java)
                .setAction(ACTION_CLOCK_IN)
                .putExtra(EXTRA_DATE, date.toString())
                .putExtra(EXTRA_IN, timeIn), FLAGS)

        fun dismissIntent(context: Context, notificationId: Int): PendingIntent =
            PendingIntent.getBroadcast(context, 30 + notificationId, Intent(context, NotificationActionReceiver::class.java)
                .setAction(ACTION_DISMISS)
                .putExtra(EXTRA_NOTIFICATION_ID, notificationId), FLAGS)
    }
}
