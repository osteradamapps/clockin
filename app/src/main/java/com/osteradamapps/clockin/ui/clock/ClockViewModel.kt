package com.osteradamapps.clockin.ui.clock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.osteradamapps.clockin.AppContainer
import com.osteradamapps.clockin.data.SyncState
import com.osteradamapps.clockin.domain.ActionResult
import com.osteradamapps.clockin.model.Session
import com.osteradamapps.clockin.model.WorkLocation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

data class ClockUiState(
    val today: LocalDate,
    val nowMinutes: Int,
    val sessions: List<Session> = emptyList(),
    val editedIn: Int? = null,
    val editedOut: Int? = null,
    val location: WorkLocation = WorkLocation.OFFICE,
    val note: String = "",
    val pendingCount: Int = 0,
    val sync: SyncState = SyncState(),
) {
    val openSession: Session? get() = sessions.lastOrNull { it.isOpen }
    val timeInShown: Int get() = openSession?.timeIn ?: editedIn ?: nowMinutes
    val timeOutShown: Int get() = editedOut ?: nowMinutes
    val loggedTodayMinutes: Int get() = sessions.sumOf { it.durationMinutes ?: 0 }
}

sealed interface ClockMessage {
    data class ClockedIn(val minutes: Int) : ClockMessage
    data class ClockedOut(val minutes: Int, val durationMinutes: Int) : ClockMessage
    data class Rejected(val reason: ActionResult.Reason) : ClockMessage
}

private data class Draft(val editedIn: Int? = null, val editedOut: Int? = null, val location: WorkLocation? = null, val note: String = "")

@OptIn(ExperimentalCoroutinesApi::class)
class ClockViewModel(private val c: AppContainer) : ViewModel() {

    private val draft = MutableStateFlow(Draft())
    private val messages = Channel<ClockMessage>(Channel.BUFFERED)
    val events = messages.receiveAsFlow()

    /** Emits at every minute boundary so the clocks show the current time. */
    private val ticker = flow {
        while (true) {
            emit(c.repository.today() to c.repository.nowMinutes())
            delay(60_000 - (c.clock.millis() % 60_000) + 50)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, c.repository.today() to c.repository.nowMinutes())

    private val todaySessions = ticker.flatMapLatest { (date, _) -> c.repository.sessionsFor(date) }

    val state: StateFlow<ClockUiState> = combine(ticker, todaySessions, draft, c.store.queue, c.store.syncState) { (date, now), sessions, d, queue, sync ->
        val open = sessions.lastOrNull { it.isOpen }
        ClockUiState(
            today = date,
            nowMinutes = now,
            sessions = sessions,
            editedIn = d.editedIn,
            editedOut = d.editedOut,
            location = d.location ?: open?.location ?: WorkLocation.OFFICE,
            note = d.note,
            pendingCount = queue.size,
            sync = sync,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ClockUiState(c.repository.today(), c.repository.nowMinutes()))

    fun editIn(minutes: Int?) = draft.update { it.copy(editedIn = minutes) }
    fun editOut(minutes: Int?) = draft.update { it.copy(editedOut = minutes) }
    fun setLocation(loc: WorkLocation) = draft.update { it.copy(location = loc) }
    fun setNote(note: String) = draft.update { it.copy(note = note.take(500)) }

    fun clockIn() = viewModelScope.launch {
        val s = state.value
        val time = s.editedIn ?: c.repository.nowMinutes()
        when (val r = c.repository.clockIn(time, s.location, s.note)) {
            ActionResult.Ok -> {
                draft.update { it.copy(editedIn = null, note = "") }
                messages.send(ClockMessage.ClockedIn(time))
            }
            is ActionResult.Rejected -> messages.send(ClockMessage.Rejected(r.reason))
        }
    }

    fun clockOut() = viewModelScope.launch {
        val s = state.value
        val open = s.openSession
        val time = s.editedOut ?: c.repository.nowMinutes()
        when (val r = c.repository.clockOut(time, s.location, s.note)) {
            ActionResult.Ok -> {
                draft.value = Draft()
                val duration = open?.timeIn?.let { time - it } ?: 0
                messages.send(ClockMessage.ClockedOut(time, duration))
            }
            is ActionResult.Rejected -> messages.send(ClockMessage.Rejected(r.reason))
        }
    }

    /** Pull today's rows from the sheet (manual edits) and flush pending writes. */
    fun refresh() = viewModelScope.launch {
        c.repository.kickSync()
        c.repository.refreshFromSheet()
    }
}
