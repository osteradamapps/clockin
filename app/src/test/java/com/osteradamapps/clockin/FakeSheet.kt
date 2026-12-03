package com.osteradamapps.clockin

import com.osteradamapps.clockin.model.WorkLocation
import com.osteradamapps.clockin.sheets.RowUpdate
import com.osteradamapps.clockin.sheets.RowWrite
import com.osteradamapps.clockin.sheets.SheetBackend
import com.osteradamapps.clockin.sheets.SheetRow
import java.io.IOException
import java.time.LocalDate

/** In-memory sheet for tests; rows are numbered from 2 like the real one. */
class FakeSheet : SheetBackend {
    data class Row(
        var date: LocalDate?, var timeIn: Int?, var timeOut: Int?,
        var location: WorkLocation?, var note: String, var source: String,
    )

    val rows = mutableListOf<Row>()
    var failWith: Exception? = null
    var writes = 0

    override suspend fun readRows(date: LocalDate): List<SheetRow> {
        failWith?.let { throw it }
        return rows.mapIndexed { i, r -> SheetRow(i + 2, r.date, r.timeIn, r.timeOut, r.location, r.note, r.source) }
    }

    override suspend fun appendRow(row: RowWrite) {
        failWith?.let { throw it }
        writes++
        rows += Row(row.date, row.timeIn, row.timeOut, row.location, row.note, row.source)
    }

    override suspend fun updateRow(date: LocalDate, rowNumber: Int, update: RowUpdate) {
        failWith?.let { throw it }
        writes++
        val r = rows[rowNumber - 2]
        update.timeOut?.let { r.timeOut = it }
        update.location?.let { r.location = it }
        update.note?.let { r.note = it }
        update.source?.let { r.source = it }
    }

    fun offline() { failWith = IOException("offline") }
    fun online() { failWith = null }
}
