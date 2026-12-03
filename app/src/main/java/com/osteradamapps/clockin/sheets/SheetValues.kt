package com.osteradamapps.clockin.sheets

import com.osteradamapps.clockin.model.MINUTES_PER_DAY
import com.osteradamapps.clockin.model.WorkLocation
import com.osteradamapps.clockin.util.TimeFormat
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.floor
import kotlin.math.roundToInt

/** Conversions between sheet cells and app values. */
object SheetValues {
    /** Google Sheets serial dates count days from 1899-12-30. */
    private val EPOCH: LocalDate = LocalDate.of(1899, 12, 30)

    const val HEADER_DATE = "Date"
    const val HEADER_IN = "Time in"
    const val HEADER_OUT = "Time out"
    const val HEADER_LOCATION = "Location"
    const val HEADER_NOTE = "Note"
    const val HEADER_SOURCE = "Source"

    /**
     * D1: one array formula computes Hours for every row, including rows the user types in
     * by hand. MOD(…,1) handles sessions that cross midnight.
     */
    const val HOURS_FORMULA =
        "={\"Hours\";ARRAYFORMULA(IF((B2:B=\"\")+(C2:C=\"\"),,ROUND(MOD(C2:C-B2:B,1)*24,2)))}"

    val HEADER_ROW: List<String> = listOf(HEADER_DATE, HEADER_IN, HEADER_OUT, HOURS_FORMULA, HEADER_LOCATION, HEADER_NOTE, HEADER_SOURCE)

    private val TEXT_DATE_FORMATS = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("d/M/yyyy"),
        DateTimeFormatter.ofPattern("d.M.yyyy"),
    )
    private val TIME_TEXT = Regex("""^\s*(\d{1,2}):(\d{2})(?::\d{2})?\s*$""")

    // ---- reading (valueRenderOption=UNFORMATTED_VALUE, dateTimeRenderOption=SERIAL_NUMBER) ----

    fun parseDate(cell: JsonElement?): LocalDate? {
        val p = cell as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        p.doubleOrNull?.takeIf { !p.isString }?.let { serial ->
            if (serial < 1 || serial > 200_000) return null
            return EPOCH.plusDays(floor(serial).toLong())
        }
        val text = p.content.trim()
        if (text.isEmpty()) return null
        for (f in TEXT_DATE_FORMATS) {
            runCatching { return LocalDate.parse(text, f) }
        }
        return null
    }

    fun parseTime(cell: JsonElement?): Int? {
        val p = cell as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        p.doubleOrNull?.takeIf { !p.isString }?.let { serial ->
            if (serial < 0) return null
            val fraction = serial - floor(serial)
            return (fraction * MINUTES_PER_DAY).roundToInt() % MINUTES_PER_DAY
        }
        val m = TIME_TEXT.matchEntire(p.content) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        if (h > 23 || min > 59) return null
        return h * 60 + min
    }

    fun parseText(cell: JsonElement?): String {
        val p = cell as? JsonPrimitive ?: return ""
        if (p is JsonNull) return ""
        p.booleanOrNull?.takeIf { !p.isString }?.let { return it.toString() }
        return p.content.trim()
    }

    fun parseRow(rowNumber: Int, cells: JsonArray): SheetRow = SheetRow(
        rowNumber = rowNumber,
        date = parseDate(cells.getOrNull(0)),
        timeIn = parseTime(cells.getOrNull(1)),
        timeOut = parseTime(cells.getOrNull(2)),
        location = WorkLocation.fromSheet(parseText(cells.getOrNull(4))),
        note = parseText(cells.getOrNull(5)),
        source = parseText(cells.getOrNull(6)),
    )

    // ---- writing (valueInputOption=USER_ENTERED) ---------------------------------------

    fun dateCell(date: LocalDate): String = date.toString()               // yyyy-MM-dd parses in every locale
    fun timeCell(minutes: Int): String = TimeFormat.hhmm(minutes)

    /**
     * User-typed text is written with USER_ENTERED, so a note such as "=IMPORTXML(…)" would
     * become a formula (formula/CSV injection, CWE-1236) and "1/2", "TRUE" or "0501234567"
     * would be turned into a date, boolean or number. A leading apostrophe makes Sheets store
     * the text exactly as typed; the apostrophe itself is not shown or returned by the API.
     */
    fun textCell(text: String): String {
        val t = text.replace(Regex("[\\r\\n\\t]+"), " ").trim().take(MAX_TEXT)
        return if (t.isEmpty()) "" else "'$t"
    }

    private const val MAX_TEXT = 500
}
