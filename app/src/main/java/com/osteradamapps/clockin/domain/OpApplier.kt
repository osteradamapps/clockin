package com.osteradamapps.clockin.domain

import com.osteradamapps.clockin.model.PendingOp
import com.osteradamapps.clockin.model.Sources
import com.osteradamapps.clockin.sheets.RowUpdate
import com.osteradamapps.clockin.sheets.RowWrite
import com.osteradamapps.clockin.sheets.SheetBackend
import com.osteradamapps.clockin.sheets.SheetRow
import java.time.LocalDate

/**
 * Writes one queued operation to the sheet. Rows are matched by (date, time in) rather
 * than row number, so manual edits, sorting or inserted rows in the sheet don't break
 * syncing. Every operation is idempotent: re-applying one after a crash or retry does not
 * create a duplicate row.
 */
object OpApplier {

    suspend fun apply(op: PendingOp, sheet: SheetBackend) {
        val date = LocalDate.parse(op.date)
        val rows = sheet.readRows(date).filter { it.date == date }
        when (op) {
            is PendingOp.ClockIn -> {
                val alreadyThere = rows.any { it.timeIn == op.timeIn }
                if (!alreadyThere) {
                    sheet.appendRow(RowWrite(date, op.timeIn, null, op.location, op.note, Sources.APP))
                }
            }

            is PendingOp.ClockOut -> {
                val open = rows.lastOrNull { it.timeIn == op.timeIn && it.timeOut == null }
                when {
                    open != null -> sheet.updateRow(date, open.rowNumber, RowUpdate(
                        timeOut = op.timeOut,
                        location = op.location,
                        note = op.note.takeIf { it.isNotBlank() },
                    ))
                    rows.any { it.timeIn == op.timeIn && it.timeOut == op.timeOut } -> Unit // already applied
                    // The open row is gone (deleted/edited by hand): record the full session.
                    else -> sheet.appendRow(RowWrite(date, op.timeIn, op.timeOut, op.location, op.note, Sources.APP))
                }
            }

            is PendingOp.LogDay -> {
                val open = if (op.completesOpenSession) rows.lastOrNull { it.timeIn == op.timeIn && it.timeOut == null } else null
                when {
                    open != null -> sheet.updateRow(date, open.rowNumber, RowUpdate(
                        timeOut = op.timeOut,
                        location = op.location,
                        source = Sources.APP_AND_SCHEDULE,
                    ))
                    rows.any { it.timeIn == op.timeIn && it.timeOut == op.timeOut } -> Unit
                    else -> sheet.appendRow(RowWrite(
                        date, op.timeIn, op.timeOut, op.location, op.note,
                        if (op.completesOpenSession) Sources.APP_AND_SCHEDULE else Sources.SCHEDULE,
                    ))
                }
            }
        }
    }

    /** Sheet rows → local sessions for one day (used when refreshing from the sheet). */
    fun toSessions(rows: List<SheetRow>, date: LocalDate) = rows
        .filter { it.date == date && (it.timeIn != null || it.timeOut != null) }
        .map {
            com.osteradamapps.clockin.model.Session(
                date = date.toString(),
                timeIn = it.timeIn,
                timeOut = it.timeOut,
                location = it.location ?: com.osteradamapps.clockin.model.WorkLocation.OFFICE,
                note = it.note,
                source = it.source.ifBlank { "Sheet" },
            )
        }
}
