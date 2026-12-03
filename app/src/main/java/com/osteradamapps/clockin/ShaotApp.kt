package com.osteradamapps.clockin

import android.app.Application
import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.osteradamapps.clockin.auth.GoogleAuth
import com.osteradamapps.clockin.data.AppStore
import com.osteradamapps.clockin.detect.WorkDetection
import com.osteradamapps.clockin.domain.BackendProvider
import com.osteradamapps.clockin.domain.TimeLogRepository
import com.osteradamapps.clockin.notify.EndOfDayScheduler
import com.osteradamapps.clockin.notify.EndOfDayWorker
import com.osteradamapps.clockin.notify.Notifications
import com.osteradamapps.clockin.sheets.DemoSheetBackend
import com.osteradamapps.clockin.sheets.GoogleApi
import com.osteradamapps.clockin.sheets.GoogleSheetBackend
import com.osteradamapps.clockin.sheets.SheetSharing
import com.osteradamapps.clockin.sync.SyncWorker
import com.osteradamapps.clockin.util.SystemZoneClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.time.Clock
import java.util.concurrent.TimeUnit

// A corrupted file would otherwise crash the app on every start.
private val Context.dataStore by preferencesDataStore(
    name = "shaot",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Manual dependency container — small app, no DI framework needed. */
class AppContainer(val context: Context, val clock: Clock = SystemZoneClock) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = AppStore(context.dataStore, clock)
    val auth = GoogleAuth(context)

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    val demoSheet = DemoSheetBackend(File(context.filesDir, "demo_sheet.json")) { store.settings.first().tabPolicy }

    private suspend fun googleBackend(): GoogleSheetBackend? {
        val account = store.account.first()
        val email = account.email ?: return null
        val sheetId = account.sheetId ?: return null
        return GoogleSheetBackend(GoogleApi(http, auth.tokenProvider(email)), sheetId, store.settings.first().tabPolicy)
    }

    val backends = BackendProvider {
        val account = store.account.first()
        when {
            account.demoMode && BuildConfig.DEMO_MODE_AVAILABLE -> demoSheet
            else -> googleBackend()
        }
    }

    suspend fun sharing(): SheetSharing? {
        val account = store.account.first()
        return if (account.demoMode && BuildConfig.DEMO_MODE_AVAILABLE) demoSheet else googleBackend()
    }

    val repository = TimeLogRepository(store, backends, SyncWorker.scheduler(context), clock)

    /**
     * Re-arm the daily reminder and the work triggers from current settings, and run today's
     * end-of-day check now if its time already passed without one (phone off, time changed).
     */
    suspend fun rearm(force: Boolean = false) {
        val settings = store.settings.first()
        EndOfDayScheduler.schedule(context, settings, clock)
        if (EndOfDayScheduler.needsCatchUp(clock, settings, store.reminderHandledDate())) {
            EndOfDayWorker.enqueue(context, java.time.LocalDate.now(clock).toString())
        }
        runCatching { WorkDetection.apply(context, settings, force) }
    }
}

class ShaotApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifications.createChannels(this)
        container.appScope.launch {
            container.rearm(force = true)
            if (container.store.pendingOps().isNotEmpty()) SyncWorker.scheduler(this@ShaotApp).requestSync()
        }
    }
}
