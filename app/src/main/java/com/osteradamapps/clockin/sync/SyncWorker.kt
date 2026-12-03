package com.osteradamapps.clockin.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.osteradamapps.clockin.ShaotApp
import com.osteradamapps.clockin.domain.SyncOutcome
import com.osteradamapps.clockin.domain.SyncScheduler
import com.osteradamapps.clockin.notify.Notifications
import java.util.concurrent.TimeUnit

/** Writes queued clock-ins/outs to the sheet whenever there's a network connection. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as ShaotApp).container
        return when (container.repository.syncPending()) {
            SyncOutcome.DONE, SyncOutcome.NOTHING_TO_DO, SyncOutcome.NOT_SIGNED_IN -> {
                Notifications.cancelSyncProblem(applicationContext)
                Result.success()
            }
            SyncOutcome.RETRY -> Result.retry()
            SyncOutcome.AUTH_REQUIRED -> {
                // Typical in Google's "Testing" mode: grants expire after 7 days.
                Notifications.showReconnect(applicationContext)
                Result.success() // retried after the user reconnects
            }
            SyncOutcome.SHEET_MISSING, SyncOutcome.FAILED -> {
                Notifications.showSyncFailed(applicationContext)
                Result.success()
            }
        }
    }

    /** Only used on Android 11 and older, where expedited work runs as a foreground service. */
    override suspend fun getForegroundInfo(): ForegroundInfo =
        ForegroundInfo(Notifications.ID_SYNC_FOREGROUND, Notifications.syncingNotification(applicationContext))

    companion object {
        private const val UNIQUE_NAME = "sheet-sync"

        fun scheduler(context: Context) = SyncScheduler {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context)
                // REPLACE: a new request must not wait behind one in exponential backoff. Writes are
                // idempotent, so cancelling an in-flight sync is safe.
                .enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
