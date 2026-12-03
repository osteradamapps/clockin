package com.osteradamapps.clockin.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.osteradamapps.clockin.BuildConfig
import com.osteradamapps.clockin.domain.TabPolicy
import com.osteradamapps.clockin.model.PendingOp
import com.osteradamapps.clockin.model.ScheduleEntry
import com.osteradamapps.clockin.model.Session
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.time.Clock
import java.time.LocalDate

data class AccountState(
    val email: String? = null,
    val sheetId: String? = null,
    val sheetTitle: String? = null,
    val demoMode: Boolean = false,
    val onboarded: Boolean = false,
) {
    val hasSheet: Boolean get() = demoMode || (email != null && sheetId != null)
    val sheetUrl: String? get() = sheetId?.let { "https://docs.google.com/spreadsheets/d/$it/edit" }
}

data class WorkGeofence(val latitude: Double, val longitude: Double, val radiusMeters: Float)

data class Settings(
    val reminderEnabled: Boolean = true,
    val reminderMinutes: Int = DEFAULT_REMINDER_MINUTES,
    val detectionEnabled: Boolean = false,
    val workSsid: String? = null,
    val workGeofence: WorkGeofence? = null,
    /** Start a new tab for each monthly period. */
    val monthlyTabs: Boolean = false,
    /** Day of month a period starts on (1–31; clamped to short months). */
    val monthStartDay: Int = 1,
) {
    val tabPolicy: TabPolicy get() = if (monthlyTabs) TabPolicy.Monthly(monthStartDay) else TabPolicy.SingleLog

    val hasWorkSignal: Boolean get() = workSsid != null || workGeofence != null

    companion object {
        const val DEFAULT_REMINDER_MINUTES = 21 * 60
        const val DEFAULT_RADIUS_METERS = 200f
    }
}

enum class SyncProblem { NONE, AUTH, SHEET_MISSING, OTHER }

data class SyncState(
    val problem: SyncProblem = SyncProblem.NONE,
    val message: String? = null,
    val lastSyncedAt: Long? = null,
)

/**
 * All local state in one Preferences DataStore. Multi-key changes (e.g. a session plus its
 * pending sheet write) go through a single [DataStore.edit] so they are atomic.
 */
class CorruptStateException(key: String, cause: Throwable) : IllegalStateException("Stored $key could not be read", cause)

class AppStore(private val ds: DataStore<Preferences>, private val clock: Clock = Clock.systemDefaultZone()) {

    private object K {
        val email = stringPreferencesKey("account_email")
        val sheetId = stringPreferencesKey("sheet_id")
        val sheetTitle = stringPreferencesKey("sheet_title")
        val demo = booleanPreferencesKey("demo_mode")
        val onboarded = booleanPreferencesKey("onboarded")

        val reminderEnabled = booleanPreferencesKey("reminder_enabled")
        val reminderMinutes = intPreferencesKey("reminder_minutes")
        val detectionEnabled = booleanPreferencesKey("detection_enabled")
        val workSsid = stringPreferencesKey("work_ssid")
        val workLat = doublePreferencesKey("work_lat")
        val workLng = doublePreferencesKey("work_lng")
        val workRadius = floatPreferencesKey("work_radius")
        val monthlyTabs = booleanPreferencesKey("monthly_tabs")
        val monthStartDay = intPreferencesKey("month_start_day")

        val schedule = stringPreferencesKey("schedule_json")
        val sessions = stringPreferencesKey("sessions_json")
        val queue = stringPreferencesKey("queue_json")
        val failed = stringPreferencesKey("failed_json")

        val syncProblem = stringPreferencesKey("sync_problem")
        val syncMessage = stringPreferencesKey("sync_message")
        val lastSynced = longPreferencesKey("last_synced")

        val arrivalPromptDate = stringPreferencesKey("arrival_prompt_date")
        val reminderHandledDate = stringPreferencesKey("reminder_handled_date")
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val account: Flow<AccountState> = ds.data.map { p ->
        AccountState(
            email = p[K.email],
            sheetId = p[K.sheetId],
            sheetTitle = p[K.sheetTitle],
            demoMode = (p[K.demo] ?: false) && BuildConfig.DEMO_MODE_AVAILABLE,
            onboarded = p[K.onboarded] ?: false,
        )
    }.distinctUntilChanged()

    val settings: Flow<Settings> = ds.data.map { p ->
        val lat = p[K.workLat]
        val lng = p[K.workLng]
        Settings(
            reminderEnabled = p[K.reminderEnabled] ?: true,
            reminderMinutes = p[K.reminderMinutes] ?: Settings.DEFAULT_REMINDER_MINUTES,
            detectionEnabled = p[K.detectionEnabled] ?: false,
            workSsid = p[K.workSsid],
            workGeofence = if (lat != null && lng != null) {
                WorkGeofence(lat, lng, p[K.workRadius] ?: Settings.DEFAULT_RADIUS_METERS)
            } else null,
            monthlyTabs = p[K.monthlyTabs] ?: false,
            monthStartDay = p[K.monthStartDay] ?: 1,
        )
    }.distinctUntilChanged()

    val schedule: Flow<List<ScheduleEntry>> = ds.data.map { decodeSchedule(it) }.distinctUntilChanged()
    val sessions: Flow<List<Session>> = ds.data.map { decodeSessions(it) }.distinctUntilChanged()
    val queue: Flow<List<PendingOp>> = ds.data.map { decodeQueue(it) }.distinctUntilChanged()

    /** Operations the sheet rejected with a non-retryable error; kept for the user to retry or discard. */
    val failed: Flow<List<PendingOp>> = ds.data.map { decodeOps(it[K.failed]) ?: emptyList() }.distinctUntilChanged()

    val syncState: Flow<SyncState> = ds.data.map { p ->
        SyncState(
            problem = p[K.syncProblem]?.let { runCatching { SyncProblem.valueOf(it) }.getOrNull() } ?: SyncProblem.NONE,
            message = p[K.syncMessage],
            lastSyncedAt = p[K.lastSynced],
        )
    }.distinctUntilChanged()

    // ---- account ---------------------------------------------------------------------

    suspend fun setAccount(email: String, sheetId: String, sheetTitle: String) = ds.edit {
        it[K.email] = email
        it[K.sheetId] = sheetId
        it[K.sheetTitle] = sheetTitle
        it[K.demo] = false
        clearSyncProblem(it)
    }

    suspend fun setSheet(sheetId: String, sheetTitle: String) = ds.edit {
        it[K.sheetId] = sheetId
        it[K.sheetTitle] = sheetTitle
        clearSyncProblem(it)
    }

    suspend fun enableDemoMode() = ds.edit {
        it[K.demo] = true
        it[K.email] = DEMO_EMAIL
        it[K.sheetTitle] = DEMO_SHEET_TITLE
        it.remove(K.sheetId)
    }

    suspend fun setOnboarded(done: Boolean) = ds.edit { it[K.onboarded] = done }

    /** Forget the account and everything tied to its sheet. Schedule and preferences stay. */
    suspend fun signOut() = ds.edit {
        listOf(K.email, K.sheetId, K.sheetTitle, K.demo, K.onboarded, K.sessions, K.queue, K.failed,
            K.syncProblem, K.syncMessage, K.lastSynced, K.arrivalPromptDate).forEach { k -> it.remove(k) }
    }

    // ---- settings --------------------------------------------------------------------

    suspend fun setReminderEnabled(enabled: Boolean) = ds.edit { it[K.reminderEnabled] = enabled }
    suspend fun setReminderMinutes(minutes: Int) = ds.edit { it[K.reminderMinutes] = minutes }
    suspend fun setDetectionEnabled(enabled: Boolean) = ds.edit { it[K.detectionEnabled] = enabled }

    suspend fun setMonthlyTabs(enabled: Boolean) = ds.edit { it[K.monthlyTabs] = enabled }
    suspend fun setMonthStartDay(day: Int) = ds.edit { it[K.monthStartDay] = day.coerceIn(1, 31) }

    suspend fun setWorkSsid(ssid: String?) = ds.edit {
        if (ssid.isNullOrBlank()) it.remove(K.workSsid) else it[K.workSsid] = ssid.trim()
    }

    suspend fun setWorkGeofence(fence: WorkGeofence?) = ds.edit {
        if (fence == null) {
            it.remove(K.workLat); it.remove(K.workLng); it.remove(K.workRadius)
        } else {
            it[K.workLat] = fence.latitude
            it[K.workLng] = fence.longitude
            it[K.workRadius] = fence.radiusMeters
        }
    }

    // ---- schedule --------------------------------------------------------------------

    suspend fun setSchedule(entries: List<ScheduleEntry>) = ds.edit {
        it[K.schedule] = json.encodeToString(entries.sortedBy { e -> e.day % 7 })
    }

    // ---- sessions + queue (atomic) ---------------------------------------------------

    /**
     * Atomically transforms local sessions and the pending-op queue together.
     * [block] receives the current values and returns the new ones (plus a result).
     */
    suspend fun <R> updateLog(block: (sessions: List<Session>, queue: List<PendingOp>) -> LogUpdate<R>): R {
        var result: R? = null
        ds.edit { p ->
            // Strict decode: if stored JSON can't be read, abort rather than overwrite unsynced
            // entries with an empty list (the raw value is preserved for recovery).
            val sessions = strictDecode(p, K.sessions) { json.decodeFromString<List<Session>>(it) }
            val queue = strictDecode(p, K.queue) { json.decodeFromString<List<PendingOp>>(it) }
            val update = block(sessions, queue)
            p[K.sessions] = json.encodeToString(prune(update.sessions))
            p[K.queue] = json.encodeToString(update.queue)
            result = update.result
        }
        @Suppress("UNCHECKED_CAST")
        return result as R
    }

    data class LogUpdate<R>(val sessions: List<Session>, val queue: List<PendingOp>, val result: R)

    /**
     * Replaces [date]'s local sessions with what the sheet says — but only if no local change
     * is waiting to be written (checked in the same transaction, so a concurrent clock-in
     * can't be lost). Returns false when skipped.
     */
    suspend fun replaceSessionsForDateIfIdle(date: LocalDate, fromSheet: List<Session>): Boolean {
        var applied = false
        ds.edit { p ->
            if (decodeQueue(p).isNotEmpty()) return@edit
            val others = strictDecode(p, K.sessions) { json.decodeFromString<List<Session>>(it) }.filter { it.date != date.toString() }
            p[K.sessions] = json.encodeToString(prune(others + fromSheet))
            applied = true
        }
        return applied
    }

    suspend fun removeOp(id: String) = ds.edit { p ->
        p[K.queue] = json.encodeToString(decodeQueue(p).filterNot { it.id == id })
    }

    /** Moves a rejected op out of the queue so the ones behind it can still sync. */
    suspend fun quarantineOp(op: PendingOp) = ds.edit { p ->
        p[K.queue] = json.encodeToString(decodeQueue(p).filterNot { it.id == op.id })
        val failed = decodeOps(p[K.failed]) ?: emptyList()
        p[K.failed] = json.encodeToString(failed + op)
    }

    /** Puts every failed op back at the front of the queue. */
    suspend fun retryFailed() = ds.edit { p ->
        val failed = decodeOps(p[K.failed]) ?: emptyList()
        p[K.queue] = json.encodeToString(failed + decodeQueue(p))
        p.remove(K.failed)
        clearSyncProblem(p)
    }

    suspend fun discardFailed() = ds.edit { p ->
        p.remove(K.failed)
        clearSyncProblem(p)
    }

    suspend fun pendingOps(): List<PendingOp> = queue.first()

    // ---- sync state ------------------------------------------------------------------

    suspend fun setSyncProblem(problem: SyncProblem, message: String?) = ds.edit {
        it[K.syncProblem] = problem.name
        if (message == null) it.remove(K.syncMessage) else it[K.syncMessage] = message
    }

    suspend fun markSynced(at: Long) = ds.edit {
        it[K.lastSynced] = at
        clearSyncProblem(it)
    }

    suspend fun clearSyncProblem(only: SyncProblem? = null) = ds.edit { p ->
        val current = p[K.syncProblem]
        if (only == null || current == only.name) clearSyncProblem(p)
    }

    private fun clearSyncProblem(p: MutablePreferences) {
        p.remove(K.syncProblem)
        p.remove(K.syncMessage)
    }

    // ---- arrival prompts -------------------------------------------------------------

    suspend fun arrivalPromptDate(): String? = ds.data.first()[K.arrivalPromptDate]
    suspend fun setArrivalPromptDate(date: LocalDate) = ds.edit { it[K.arrivalPromptDate] = date.toString() }

    // ---- end-of-day reminder bookkeeping (for catch-up after the phone was off) ----------

    suspend fun reminderHandledDate(): String? = ds.data.first()[K.reminderHandledDate]
    suspend fun setReminderHandledDate(date: LocalDate) = ds.edit { it[K.reminderHandledDate] = date.toString() }

    // ---- helpers ---------------------------------------------------------------------

    private fun decodeSchedule(p: Preferences): List<ScheduleEntry> =
        p[K.schedule]?.let { runCatching { json.decodeFromString<List<ScheduleEntry>>(it) }.getOrNull() } ?: emptyList()

    private fun decodeSessions(p: Preferences): List<Session> =
        p[K.sessions]?.let { runCatching { json.decodeFromString<List<Session>>(it) }.getOrNull() } ?: emptyList()

    private fun decodeQueue(p: Preferences): List<PendingOp> = decodeOps(p[K.queue]) ?: emptyList()

    private fun decodeOps(raw: String?): List<PendingOp>? =
        raw?.let { runCatching { json.decodeFromString<List<PendingOp>>(it) }.getOrNull() }

    private fun <T> strictDecode(p: MutablePreferences, key: Preferences.Key<String>, decode: (String) -> List<T>): List<T> {
        val raw = p[key] ?: return emptyList()
        // Throwing aborts the whole edit, so the unreadable value is left untouched on disk.
        return try {
            decode(raw)
        } catch (e: Exception) {
            throw CorruptStateException(key.name, e)
        }
    }

    /** Keep roughly the last five weeks locally; the sheet is the long-term record. */
    private fun prune(sessions: List<Session>): List<Session> {
        val cutoff = LocalDate.now(clock).minusDays(KEEP_DAYS).toString()
        return sessions.filter { it.date >= cutoff }
    }

    companion object {
        const val DEMO_EMAIL = "demo@example.com"
        const val DEMO_SHEET_TITLE = "שעות – demo sheet"
        private const val KEEP_DAYS = 35L
    }
}
