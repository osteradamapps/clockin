package com.osteradamapps.clockin.sheets

import com.osteradamapps.clockin.domain.TabPolicy
import com.osteradamapps.clockin.model.WorkLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * Debug-only stand-in for the Google sheet (no account, no network). Rows live in a JSON
 * file in app-private storage so QA can see exactly what would have been written.
 */
class DemoSheetBackend(
    private val file: File,
    private val tabPolicy: suspend () -> TabPolicy = { TabPolicy.SingleLog },
) : SheetBackend, SheetSharing {

    @Serializable
    data class DemoRow(
        val date: String,
        val timeIn: Int? = null,
        val timeOut: Int? = null,
        val location: WorkLocation? = null,
        val note: String = "",
        val source: String = "",
        val tab: String = "Log",
    )

    @Serializable
    private data class DemoData(val rows: List<DemoRow> = emptyList(), val viewers: List<Viewer2> = emptyList())

    @Serializable
    private data class Viewer2(val id: String, val email: String)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val _rows = MutableStateFlow<List<DemoRow>>(emptyList())
    val rows: StateFlow<List<DemoRow>> get() = _rows

    private suspend fun load(): DemoData = withContext(Dispatchers.IO) {
        if (!file.exists()) DemoData() else runCatching { json.decodeFromString<DemoData>(file.readText()) }.getOrDefault(DemoData())
    }.also { _rows.value = it.rows }

    private suspend fun save(data: DemoData) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(data))
        _rows.value = data.rows
    }

    suspend fun refresh() { mutex.withLock { load() } }

    suspend fun clear() = mutex.withLock { save(DemoData()) }

    private suspend fun tabFor(date: LocalDate): String = tabPolicy().targetFor(date).title

    /** Indexes (into all rows) of the rows in [tab], in sheet order; row number = position + 2. */
    private fun indexesIn(d: DemoData, tab: String) = d.rows.indices.filter { d.rows[it].tab == tab }

    override suspend fun readRows(date: LocalDate): List<SheetRow> {
        val tab = tabFor(date)
        return mutex.withLock {
            val d = load()
            indexesIn(d, tab).mapIndexed { i, idx ->
                val r = d.rows[idx]
                SheetRow(i + 2, runCatching { LocalDate.parse(r.date) }.getOrNull(), r.timeIn, r.timeOut, r.location, r.note, r.source)
            }
        }
    }

    override suspend fun appendRow(row: RowWrite) {
        val tab = tabFor(row.date)
        mutex.withLock {
            val d = load()
            save(d.copy(rows = d.rows + DemoRow(row.date.toString(), row.timeIn, row.timeOut, row.location, row.note, row.source, tab)))
        }
    }

    override suspend fun updateRow(date: LocalDate, rowNumber: Int, update: RowUpdate) {
        val tab = tabFor(date)
        mutex.withLock { updateLocked(tab, rowNumber, update) }
    }

    private suspend fun updateLocked(tab: String, rowNumber: Int, update: RowUpdate) {
        val d = load()
        val idx = indexesIn(d, tab).getOrNull(rowNumber - 2) ?: error("No row $rowNumber in $tab")
        val r = d.rows[idx]
        val updated = r.copy(
            timeOut = update.timeOut ?: r.timeOut,
            location = update.location ?: r.location,
            note = update.note ?: r.note,
            source = update.source ?: r.source,
        )
        save(d.copy(rows = d.rows.toMutableList().also { it[idx] = updated }))
    }

    override suspend fun listViewers(): List<Viewer> = mutex.withLock {
        load().viewers.map { Viewer(it.id, it.email, null) }
    }

    override suspend fun addViewer(email: String) = mutex.withLock {
        val d = load()
        if (d.viewers.none { it.email.equals(email, ignoreCase = true) }) {
            save(d.copy(viewers = d.viewers + Viewer2(UUID.randomUUID().toString(), email)))
        }
    }

    override suspend fun removeViewer(permissionId: String) = mutex.withLock {
        val d = load()
        save(d.copy(viewers = d.viewers.filterNot { it.id == permissionId }))
    }
}
