package com.osteradamapps.clockin.domain

import com.osteradamapps.clockin.data.AppStore
import com.osteradamapps.clockin.data.SyncProblem
import com.osteradamapps.clockin.model.EndOfDayPlan
import com.osteradamapps.clockin.model.PendingOp
import com.osteradamapps.clockin.model.Session
import com.osteradamapps.clockin.model.Sources
import com.osteradamapps.clockin.model.WorkLocation
import com.osteradamapps.clockin.sheets.AuthRequiredException
import com.osteradamapps.clockin.sheets.GoogleApiException
import com.osteradamapps.clockin.sheets.SheetBackend
import com.osteradamapps.clockin.sheets.SheetHealth
import com.osteradamapps.clockin.sheets.SheetMissingException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** Provides the sheet for the signed-in account (or the demo sheet). */
fun interface BackendProvider {
    suspend fun backend(): SheetBackend?
}

/** Schedules a background sync (WorkManager in the app, a fake in tests). */
fun interface SyncScheduler {
    fun requestSync()
}

sealed interface ActionResult {
    data object Ok : ActionResult
    data class Rejected(val reason: Reason) : ActionResult

    enum class Reason { ALREADY_CLOCKED_IN, NOT_CLOCKED_IN, OUT_BEFORE_IN, ALREADY_LOGGED }
}

enum class SyncOutcome { DONE, NOTHING_TO_DO, NOT_SIGNED_IN, RETRY, AUTH_REQUIRED, SHEET_MISSING, FAILED }

/**
 * Single entry point for every change to the hours log. Each change updates local state
 * and queues the sheet write in one atomic step, so the UI and notifications reflect it
 * immediately and it reaches the sheet as soon as there's a connection.
 */
class TimeLogRepository(
    private val store: AppStore,
    private val backends: BackendProvider,
    private val sync: SyncScheduler,
    private val clock: Clock,
) {
    private val syncMutex = Mutex()

    fun today(): LocalDate = LocalDate.now(clock)
    fun nowMinutes(): Int = LocalTime.now(clock).let { it.hour * 60 + it.minute }

    fun sessionsFor(date: LocalDate): Flow<List<Session>> =
        store.sessions.map { all -> all.filter { it.date == date.toString() } }

    /**
     * The session the user is currently clocked into, whatever its date — so a session that
     * runs past midnight, or one where the user forgot to clock out, can still be closed.
     */
    val openSession: Flow<Session?> = store.sessions.map { latestOpen(it) }

    private fun latestOpen(sessions: List<Session>): Session? =
        sessions.filter { it.isOpen }.maxWithOrNull(compareBy<Session>({ it.date }, { it.timeIn }))

    suspend fun clockIn(timeIn: Int, location: WorkLocation, note: String, date: LocalDate = today()): ActionResult {
        val result = store.updateLog { sessions, queue ->
            if (latestOpen(sessions) != null) {
                AppStore.LogUpdate(sessions, queue, ActionResult.Rejected(ActionResult.Reason.ALREADY_CLOCKED_IN) as ActionResult)
            } else {
                val trimmed = note.trim()
                AppStore.LogUpdate(
                    sessions + Session(date.toString(), timeIn, null, location, trimmed, Sources.APP),
                    queue + PendingOp.ClockIn(newId(), date.toString(), timeIn, location, trimmed),
                    ActionResult.Ok,
                )
            }
        }
        if (result == ActionResult.Ok) sync.requestSync()
        return result
    }

    /**
     * Closes the open session. If it started on an earlier day, a Time out that's earlier
     * than its Time in means "the next day" (the sheet's Hours formula uses MOD 24h).
     */
    suspend fun clockOut(timeOut: Int, location: WorkLocation, note: String): ActionResult {
        val today = today().toString()
        val result = store.updateLog { sessions, queue ->
            val open = latestOpen(sessions)
            when {
                open == null -> AppStore.LogUpdate(sessions, queue, ActionResult.Rejected(ActionResult.Reason.NOT_CLOCKED_IN) as ActionResult)
                open.date == today && timeOut < open.timeIn!! ->
                    AppStore.LogUpdate(sessions, queue, ActionResult.Rejected(ActionResult.Reason.OUT_BEFORE_IN) as ActionResult)
                else -> {
                    val trimmed = note.trim()
                    val closed = open.copy(timeOut = timeOut, location = location, note = trimmed.ifBlank { open.note })
                    AppStore.LogUpdate(
                        sessions.map { if (it === open) closed else it },
                        queue + PendingOp.ClockOut(newId(), open.date, open.timeIn!!, timeOut, location, trimmed),
                        ActionResult.Ok,
                    )
                }
            }
        }
        if (result == ActionResult.Ok) sync.requestSync()
        return result
    }

    /** Logs the scheduled hours offered by the end-of-day reminder. */
    suspend fun logPlan(plan: EndOfDayPlan, note: String = ""): ActionResult {
        val result = store.updateLog { sessions, queue ->
            val day = sessions.filter { it.date == plan.date }
            val open = if (plan.usesClockIn) day.lastOrNull { it.isOpen && it.timeIn == plan.timeIn } else null
            // Stale notification: the session it wanted to close is gone, or the day was
            // logged some other way in the meantime.
            if ((plan.usesClockIn && open == null) || (!plan.usesClockIn && day.isNotEmpty())) {
                return@updateLog AppStore.LogUpdate(sessions, queue, ActionResult.Rejected(ActionResult.Reason.ALREADY_LOGGED) as ActionResult)
            }
            val source = if (open != null) Sources.APP_AND_SCHEDULE else Sources.SCHEDULE
            val newSessions = if (open != null) {
                sessions.map { if (it === open) it.copy(timeOut = plan.timeOut, location = plan.location, source = source) else it }
            } else {
                sessions + Session(plan.date, plan.timeIn, plan.timeOut, plan.location, note, source)
            }
            AppStore.LogUpdate(
                newSessions,
                queue + PendingOp.LogDay(newId(), plan.date, plan.timeIn, plan.timeOut, plan.location, note, open != null),
                ActionResult.Ok,
            )
        }
        if (result == ActionResult.Ok) sync.requestSync()
        return result
    }

    /**
     * Pulls [date]'s rows from the sheet so manual edits (or another phone) are reflected.
     * Skipped while local changes are still waiting to be written, so they aren't overwritten.
     */
    suspend fun refreshFromSheet(date: LocalDate = today()): Boolean = syncMutex.withLock {
        if (store.pendingOps().isNotEmpty()) return false
        val backend = backends.backend() ?: return false
        val rows = try {
            if (backend is SheetHealth && backend.isTrashed()) throw SheetMissingException("The sheet is in the Drive trash")
            backend.readRows(date)
        } catch (e: AuthRequiredException) {
            store.setSyncProblem(SyncProblem.AUTH, null); return false
        } catch (e: SheetMissingException) {
            store.setSyncProblem(SyncProblem.SHEET_MISSING, e.message); return false
        } catch (e: IOException) {
            return false
        } catch (e: GoogleApiException) {
            return false
        }
        // Reaching the sheet proves access works again (e.g. after a transient network error).
        store.clearSyncProblem(SyncProblem.AUTH)
        store.clearSyncProblem(SyncProblem.SHEET_MISSING)
        return store.replaceSessionsForDateIfIdle(date, OpApplier.toSessions(rows, date))
    }

    /** Writes queued operations to the sheet, oldest first. Called by the sync worker. */
    suspend fun syncPending(): SyncOutcome = syncMutex.withLock {
        if (store.pendingOps().isEmpty()) return SyncOutcome.NOTHING_TO_DO
        val backend = backends.backend() ?: return SyncOutcome.NOT_SIGNED_IN
        var failedMessage: String? = null
        while (true) {
            val op = store.pendingOps().firstOrNull() ?: break
            try {
                OpApplier.apply(op, backend)
            } catch (e: AuthRequiredException) {
                store.setSyncProblem(SyncProblem.AUTH, e.message)
                return SyncOutcome.AUTH_REQUIRED
            } catch (e: SheetMissingException) {
                store.setSyncProblem(SyncProblem.SHEET_MISSING, e.message)
                return SyncOutcome.SHEET_MISSING
            } catch (e: IOException) {
                return SyncOutcome.RETRY
            } catch (e: GoogleApiException) {
                if (e.isRetryable) return SyncOutcome.RETRY
                // Don't let one bad write block everything behind it: set it aside for the
                // user to retry or discard, and keep going.
                store.quarantineOp(op)
                failedMessage = e.message
                continue
            }
            store.removeOp(op.id)
        }
        if (failedMessage != null) {
            store.setSyncProblem(SyncProblem.OTHER, failedMessage)
            return SyncOutcome.FAILED
        }
        store.markSynced(clock.millis())
        return SyncOutcome.DONE
    }

    /** Ask the sync worker to run (e.g. after reconnecting the Google account). */
    fun kickSync() = sync.requestSync()

    suspend fun retryFailed() { store.retryFailed(); sync.requestSync() }
    suspend fun discardFailed() = store.discardFailed()

    private fun newId() = UUID.randomUUID().toString()
}
