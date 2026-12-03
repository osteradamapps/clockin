package com.osteradamapps.clockin.domain

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.osteradamapps.clockin.FakeSheet
import com.osteradamapps.clockin.data.AppStore
import com.osteradamapps.clockin.data.SyncProblem
import com.osteradamapps.clockin.model.EndOfDayPlan
import com.osteradamapps.clockin.model.WorkLocation
import com.osteradamapps.clockin.sheets.AuthRequiredException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class TimeLogRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Jerusalem")
    private val clock = Clock.fixed(Instant.parse("2026-12-03T07:41:00Z"), zone) // 09:41 local
    private val today = LocalDate.of(2026, 12, 3)
    private lateinit var scope: CoroutineScope
    private lateinit var store: AppStore
    private val sheet = FakeSheet()
    private var syncRequests = 0
    private lateinit var repo: TimeLogRepository

    @Before fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = AppStore(PreferenceDataStoreFactory.create(scope = scope) { java.io.File(tmp.root, "test.preferences_pb") }, clock)
        repo = TimeLogRepository(store, { sheet }, { syncRequests++ }, clock)
    }

    @After fun tearDown() = scope.cancel()

    @Test fun `clock in records locally, queues a write and requests a sync`() = runBlocking {
        assertEquals(ActionResult.Ok, repo.clockIn(repo.nowMinutes(), WorkLocation.OFFICE, " note "))
        val sessions = repo.sessionsFor(today).first()
        assertEquals(1, sessions.size)
        assertEquals(9 * 60 + 41, sessions[0].timeIn)
        assertEquals("note", sessions[0].note)
        assertEquals(1, store.pendingOps().size)
        assertEquals(1, syncRequests)
    }

    @Test fun `second clock in while clocked in is rejected`() = runBlocking {
        repo.clockIn(540, WorkLocation.OFFICE, "")
        val r = repo.clockIn(600, WorkLocation.OFFICE, "")
        assertEquals(ActionResult.Rejected(ActionResult.Reason.ALREADY_CLOCKED_IN), r)
        assertEquals(1, store.pendingOps().size)
    }

    @Test fun `clock out before clock in time is rejected, clock out without clock in too`() = runBlocking {
        assertEquals(ActionResult.Rejected(ActionResult.Reason.NOT_CLOCKED_IN), repo.clockOut(600, WorkLocation.OFFICE, ""))
        repo.clockIn(540, WorkLocation.OFFICE, "")
        assertEquals(ActionResult.Rejected(ActionResult.Reason.OUT_BEFORE_IN), repo.clockOut(500, WorkLocation.OFFICE, ""))
        assertEquals(ActionResult.Ok, repo.clockOut(1000, WorkLocation.AWAY, ""))
        val s = repo.sessionsFor(today).first().single()
        assertEquals(1000, s.timeOut)
        assertEquals(WorkLocation.AWAY, s.location)
    }

    @Test fun `offline changes stay queued and sync in order once online`() = runBlocking {
        sheet.offline()
        repo.clockIn(540, WorkLocation.OFFICE, "")
        repo.clockOut(1000, WorkLocation.OFFICE, "done")
        assertEquals(SyncOutcome.RETRY, repo.syncPending())
        assertEquals(2, store.pendingOps().size)

        sheet.online()
        assertEquals(SyncOutcome.DONE, repo.syncPending())
        assertTrue(store.pendingOps().isEmpty())
        assertEquals(1, sheet.rows.size)
        assertEquals(1000, sheet.rows[0].timeOut)
        assertEquals("done", sheet.rows[0].note)
    }

    @Test fun `expired Google access keeps entries and flags a reconnect`() = runBlocking {
        sheet.failWith = AuthRequiredException()
        repo.clockIn(540, WorkLocation.OFFICE, "")
        assertEquals(SyncOutcome.AUTH_REQUIRED, repo.syncPending())
        assertEquals(1, store.pendingOps().size)
        assertEquals(SyncProblem.AUTH, store.syncState.first().problem)

        sheet.online()
        assertEquals(SyncOutcome.DONE, repo.syncPending())
        assertEquals(SyncProblem.NONE, store.syncState.first().problem)
    }

    @Test fun `logging a plan completes an open clock-in and can't be done twice`() = runBlocking {
        repo.clockIn(555, WorkLocation.AWAY, "")
        val plan = EndOfDayPlan(today.toString(), 555, 1080, WorkLocation.AWAY, usesClockIn = true)
        assertEquals(ActionResult.Ok, repo.logPlan(plan))
        assertEquals(ActionResult.Rejected(ActionResult.Reason.ALREADY_LOGGED), repo.logPlan(plan))
        repo.syncPending()
        assertEquals(1, sheet.rows.size)
        assertEquals(1080, sheet.rows[0].timeOut)
    }

    @Test fun `a session from yesterday can be clocked out across midnight`() = runBlocking {
        val yesterday = today.minusDays(1)
        assertEquals(ActionResult.Ok, repo.clockIn(22 * 60, WorkLocation.OFFICE, "", yesterday))
        // Clock-in today is blocked until the open session is closed.
        assertEquals(ActionResult.Rejected(ActionResult.Reason.ALREADY_CLOCKED_IN), repo.clockIn(540, WorkLocation.OFFICE, ""))
        assertEquals(ActionResult.Ok, repo.clockOut(60, WorkLocation.OFFICE, "")) // 01:00 today
        val s = repo.sessionsFor(yesterday).first().single()
        assertEquals(60, s.timeOut)
        assertEquals(180, s.durationMinutes) // 22:00 → 01:00
        repo.syncPending()
        assertEquals(yesterday, sheet.rows.single().date)
        assertEquals(60, sheet.rows.single().timeOut)
    }

    @Test fun `a rejected write is set aside and later entries still sync`() = runBlocking {
        repo.clockIn(540, WorkLocation.OFFICE, "")
        sheet.failWith = com.osteradamapps.clockin.sheets.GoogleApiException(400, "INVALID_ARGUMENT", "Range exceeds grid limits")
        assertEquals(SyncOutcome.FAILED, repo.syncPending())
        assertEquals(1, store.failed.first().size)
        assertTrue(store.pendingOps().isEmpty())

        sheet.online()
        repo.clockOut(1000, WorkLocation.OFFICE, "")
        assertEquals(SyncOutcome.DONE, repo.syncPending()) // not blocked by the failed one
        repo.retryFailed()
        assertEquals(SyncOutcome.DONE, repo.syncPending())
        assertTrue(store.failed.first().isEmpty())
        assertEquals(1, sheet.rows.size) // clock-out appended full row; retried clock-in is idempotent
        assertEquals(1000, sheet.rows[0].timeOut)
    }

    @Test fun `refresh pulls manual sheet edits for the day when nothing is pending`() = runBlocking {
        sheet.rows += FakeSheet.Row(today, 480, 990, WorkLocation.OFFICE, "typed by hand", "")
        assertTrue(repo.refreshFromSheet(today))
        val s = repo.sessionsFor(today).first().single()
        assertEquals(990, s.timeOut)
        assertEquals("typed by hand", s.note)
    }
}
