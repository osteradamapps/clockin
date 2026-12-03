package com.osteradamapps.clockin.sheets

import com.osteradamapps.clockin.model.WorkLocation
import java.time.LocalDate

/**
 * The hours log as stored in the sheet. Columns:
 * A Date · B Time in · C Time out · D Hours (formula) · E Location · F Note · G Source
 */
data class SheetRow(
    val rowNumber: Int,
    val date: LocalDate?,
    val timeIn: Int?,
    val timeOut: Int?,
    val location: WorkLocation?,
    val note: String,
    val source: String,
) {
    val hasData: Boolean
        get() = date != null || timeIn != null || timeOut != null || location != null || note.isNotEmpty() || source.isNotEmpty()
}

data class RowWrite(
    val date: LocalDate,
    val timeIn: Int?,
    val timeOut: Int?,
    val location: WorkLocation,
    val note: String,
    val source: String,
)

/** Fields to change on an existing row; null means "leave as is". */
data class RowUpdate(
    val timeOut: Int? = null,
    val location: WorkLocation? = null,
    val note: String? = null,
    val source: String? = null,
)

/** One Drive permission on the sheet (other than the owner). */
data class Viewer(
    val permissionId: String,
    val email: String,
    val displayName: String?,
    /** Drive permission type: user, group, domain or anyone. */
    val type: String = "user",
    /** Drive role: reader, commenter or writer. */
    val role: String = "reader",
    val domain: String? = null,
)

/**
 * The hours log. Rows live in the tab that holds their date (one "Log" tab, or one tab per
 * monthly period), so reads and updates say which date they're about.
 */
interface SheetBackend {
    /** All rows of the tab that holds [date]. */
    suspend fun readRows(date: LocalDate): List<SheetRow>
    suspend fun appendRow(row: RowWrite)
    /** Updates [rowNumber] in the tab that holds [date]. */
    suspend fun updateRow(date: LocalDate, rowNumber: Int, update: RowUpdate)
}

/** Optional health check: is the spreadsheet in the Drive trash? */
interface SheetHealth {
    suspend fun isTrashed(): Boolean
}

interface SheetSharing {
    suspend fun listViewers(): List<Viewer>
    suspend fun addViewer(email: String)
    suspend fun removeViewer(permissionId: String)
}

/** The user must interact (consent / pick account) before the app can get a token. */
class AuthRequiredException(message: String = "Google sign-in required", cause: Throwable? = null) :
    Exception(message, cause)

/** The spreadsheet was deleted, trashed or is no longer accessible to the app. */
class SheetMissingException(message: String = "Sheet not found") : Exception(message)

/** Non-retryable or unexpected API error. */
class GoogleApiException(val httpCode: Int, val status: String?, message: String) : Exception(message) {
    val isRetryable: Boolean get() = httpCode == 429 || httpCode >= 500
}
