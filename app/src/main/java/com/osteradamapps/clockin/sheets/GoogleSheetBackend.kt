package com.osteradamapps.clockin.sheets

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import com.osteradamapps.clockin.domain.TabPolicy
import com.osteradamapps.clockin.domain.TabTarget
import java.time.LocalDate

/**
 * Hours log in a Google spreadsheet the app created (drive.file scope).
 *
 * [tabs] decides which tab holds a given date: the single "Log" tab, or one tab per monthly
 * period ("Nov 2026"). Tabs are found by a stable sheetId, so renaming them in Sheets doesn't
 * break the app; a missing tab is created (or recreated) with header and formatting, and
 * columns/rows the user deleted are re-added before writing.
 */
class GoogleSheetBackend(
    private val api: GoogleApi,
    private val spreadsheetId: String,
    private val tabs: TabPolicy = TabPolicy.SingleLog,
) : SheetBackend, SheetSharing, SheetHealth {

    private data class Tab(val sheetId: Int, val title: String, val rowCount: Int, val columnCount: Int)

    private suspend fun tab(date: LocalDate): Tab {
        val target = tabs.targetFor(date)
        val url = api.sheets("spreadsheets", spreadsheetId)
            .addQueryParameter("fields", "sheets.properties(sheetId,title,gridProperties(rowCount,columnCount))")
            .build()
        val props = api.get(url)["sheets"]?.jsonArray.orEmpty().map { it.jsonObject["properties"]!!.jsonObject }
        val found = props.firstOrNull { it["sheetId"]?.jsonPrimitive?.int == target.sheetId }
            ?: return createTab(target, props.map { it.str("title").orEmpty() }.toSet())
        val grid = found["gridProperties"]?.jsonObject
        return Tab(
            sheetId = target.sheetId,
            title = found.str("title")!!,
            rowCount = grid?.get("rowCount")?.jsonPrimitive?.int ?: 1000,
            columnCount = grid?.get("columnCount")?.jsonPrimitive?.int ?: COLUMNS,
        )
    }

    /**
     * Adds the tab for [target] — a new monthly tab (placed first, so the current month is
     * on top), or the Log tab again if the user deleted it — with header and formatting.
     */
    private suspend fun createTab(target: TabTarget, existingTitles: Set<String>): Tab {
        val title = generateSequence(1) { it + 1 }.map { if (it == 1) target.title else "${target.title} ($it)" }.first { it !in existingTitles }
        batchUpdate(buildJsonArray {
            addJsonObject {
                putJsonObject("addSheet") {
                    putJsonObject("properties") {
                        put("sheetId", target.sheetId)
                        put("title", title)
                        if (target.sheetId != LOG_SHEET_ID) put("index", 0)
                        putJsonObject("gridProperties") { put("rowCount", 1000); put("columnCount", COLUMNS); put("frozenRowCount", 1) }
                    }
                }
            }
        })
        SheetLayout.writeHeaderAndFormat(api, spreadsheetId, title, target.sheetId)
        return Tab(target.sheetId, title, 1000, COLUMNS)
    }

    private suspend fun ensureGrid(tab: Tab, neededRow: Int) {
        val requests = buildJsonArray {
            if (tab.columnCount < COLUMNS) addJsonObject {
                putJsonObject("appendDimension") { put("sheetId", tab.sheetId); put("dimension", "COLUMNS"); put("length", COLUMNS - tab.columnCount) }
            }
            if (neededRow > tab.rowCount) addJsonObject {
                putJsonObject("appendDimension") { put("sheetId", tab.sheetId); put("dimension", "ROWS"); put("length", neededRow - tab.rowCount + 500) }
            }
        }
        if (requests.isNotEmpty()) batchUpdate(requests)
    }

    private fun a1(tabTitle: String, range: String): String = SheetLayout.a1(tabTitle, range)

    private suspend fun readRows(tab: Tab): List<SheetRow> {
        val url = api.sheets("spreadsheets", spreadsheetId, "values", a1(tab.title, "A2:G"))
            .addQueryParameter("valueRenderOption", "UNFORMATTED_VALUE")
            .addQueryParameter("dateTimeRenderOption", "SERIAL_NUMBER")
            .addQueryParameter("majorDimension", "ROWS")
            .build()
        val values = api.get(url)["values"]?.jsonArray ?: return emptyList()
        return values.mapIndexed { i, row -> SheetValues.parseRow(i + 2, row as? JsonArray ?: JsonArray(emptyList())) }
    }

    override suspend fun readRows(date: LocalDate): List<SheetRow> = readRows(tab(date))

    override suspend fun appendRow(row: RowWrite) {
        val tab = tab(row.date)
        val last = readRows(tab).lastOrNull { it.hasData }?.rowNumber ?: 1
        val target = last + 1
        ensureGrid(tab, target)
        val cells = buildJsonArray {
            add(SheetValues.dateCell(row.date))
            add(row.timeIn?.let { SheetValues.timeCell(it) } ?: "")
            add(row.timeOut?.let { SheetValues.timeCell(it) } ?: "")
            add(JsonNull) // D: Hours is the header array formula's output — skipped by the API.
            add(row.location.sheetLabel)
            add(SheetValues.textCell(row.note))
            add(row.source)
        }
        writeValues(listOf(a1(tab.title, "A$target:G$target") to cells))
    }

    override suspend fun updateRow(date: LocalDate, rowNumber: Int, update: RowUpdate) {
        val tab = tab(date)
        ensureGrid(tab, rowNumber)
        val title = tab.title
        val data = buildList {
            update.timeOut?.let { add(a1(title, "C$rowNumber") to single(SheetValues.timeCell(it))) }
            update.location?.let { add(a1(title, "E$rowNumber") to single(it.sheetLabel)) }
            update.note?.let { add(a1(title, "F$rowNumber") to single(SheetValues.textCell(it))) }
            update.source?.let { add(a1(title, "G$rowNumber") to single(it)) }
        }
        if (data.isNotEmpty()) writeValues(data)
    }

    private fun single(value: String) = buildJsonArray { add(value) }

    private suspend fun writeValues(ranges: List<Pair<String, JsonArray>>) {
        val url = api.sheets("spreadsheets", spreadsheetId, "values:batchUpdate").build()
        api.post(url, buildJsonObject {
            put("valueInputOption", "USER_ENTERED")
            putJsonArray("data") {
                ranges.forEach { (range, row) ->
                    addJsonObject {
                        put("range", range)
                        put("majorDimension", "ROWS")
                        putJsonArray("values") { add(row) }
                    }
                }
            }
        })
    }

    private suspend fun batchUpdate(requests: JsonArray) {
        api.post(api.sheets("spreadsheets", "$spreadsheetId:batchUpdate").build(), buildJsonObject { put("requests", requests) })
    }

    override suspend fun isTrashed(): Boolean {
        val file = api.get(api.drive("files", spreadsheetId).addQueryParameter("fields", "trashed").build())
        return file["trashed"]?.jsonPrimitive?.boolean == true
    }

    // ---- sharing (Drive permissions on the app-created file) ----------------------------

    /** Everyone with access except the owner — including link, group and domain shares and editors. */
    override suspend fun listViewers(): List<Viewer> {
        val url = api.drive("files", spreadsheetId, "permissions")
            .addQueryParameter("fields", "permissions(id,type,role,emailAddress,displayName,domain)")
            .build()
        val perms = api.get(url)["permissions"]?.jsonArray ?: return emptyList()
        return perms.map { it.jsonObject }
            .filter { it.str("role") != "owner" }
            .map {
                Viewer(
                    permissionId = it.str("id")!!,
                    email = it.str("emailAddress") ?: "",
                    displayName = it.str("displayName"),
                    type = it.str("type") ?: "user",
                    role = it.str("role") ?: "reader",
                    domain = it.str("domain"),
                )
            }
    }

    override suspend fun addViewer(email: String) {
        val url = api.drive("files", spreadsheetId, "permissions")
            .addQueryParameter("sendNotificationEmail", "true")
            .build()
        api.post(url, buildJsonObject {
            put("type", "user")
            put("role", "reader") // view-only, as requested
            put("emailAddress", email)
        })
    }

    override suspend fun removeViewer(permissionId: String) {
        api.delete(api.drive("files", spreadsheetId, "permissions", permissionId).build())
    }

    companion object {
        const val LOG_SHEET_ID = TabPolicy.LOG_SHEET_ID
        const val COLUMNS = 7
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

/** Header row + formatting of the Log tab; idempotent, so it can be re-run. */
internal object SheetLayout {
    fun a1(tabTitle: String, range: String): String = "'" + tabTitle.replace("'", "''") + "'!" + range

    suspend fun writeHeaderAndFormat(api: GoogleApi, spreadsheetId: String, tabTitle: String, sheetId: Int = GoogleSheetBackend.LOG_SHEET_ID) {
        val range = a1(tabTitle, "A1:G1")
        api.put(
            api.sheets("spreadsheets", spreadsheetId, "values", range).addQueryParameter("valueInputOption", "USER_ENTERED").build(),
            buildJsonObject {
                put("range", range)
                put("majorDimension", "ROWS")
                putJsonArray("values") { add(buildJsonArray { SheetValues.HEADER_ROW.forEach { add(it) } }) }
            },
        )
        api.post(api.sheets("spreadsheets", "$spreadsheetId:batchUpdate").build(), buildJsonObject { put("requests", formattingRequests(sheetId)) })
    }

    private fun formattingRequests(sid: Int): JsonArray = buildJsonArray {
        fun range(r0: Int, r1: Int?, c0: Int, c1: Int) = buildJsonObject {
            put("sheetId", sid); put("startRowIndex", r0); r1?.let { put("endRowIndex", it) }
            put("startColumnIndex", c0); put("endColumnIndex", c1)
        }
        fun numberFormat(c0: Int, c1: Int, type: String, pattern: String) = buildJsonObject {
            putJsonObject("repeatCell") {
                put("range", range(1, null, c0, c1))
                putJsonObject("cell") { putJsonObject("userEnteredFormat") { putJsonObject("numberFormat") { put("type", type); put("pattern", pattern) } } }
                put("fields", "userEnteredFormat.numberFormat")
            }
        }
        // Bold header on the brand cream.
        addJsonObject {
            putJsonObject("repeatCell") {
                put("range", range(0, 1, 0, GoogleSheetBackend.COLUMNS))
                putJsonObject("cell") {
                    putJsonObject("userEnteredFormat") {
                        putJsonObject("textFormat") { put("bold", true) }
                        putJsonObject("backgroundColor") { put("red", 0.949); put("green", 0.925); put("blue", 0.878) }
                    }
                }
                put("fields", "userEnteredFormat(textFormat,backgroundColor)")
            }
        }
        add(numberFormat(0, 1, "DATE", "ddd yyyy-mm-dd"))
        add(numberFormat(1, 3, "TIME", "hh:mm"))
        add(numberFormat(3, 4, "NUMBER", "0.00"))
        // Office / Away dropdown for manual edits (not strict, so other values still work).
        addJsonObject {
            putJsonObject("setDataValidation") {
                put("range", range(1, null, 4, 5))
                putJsonObject("rule") {
                    putJsonObject("condition") {
                        put("type", "ONE_OF_LIST")
                        putJsonArray("values") {
                            addJsonObject { put("userEnteredValue", "Office") }
                            addJsonObject { put("userEnteredValue", "Away") }
                        }
                    }
                    put("strict", false)
                    put("showCustomUi", true)
                }
            }
        }
        listOf(0 to 140, 1 to 80, 2 to 80, 3 to 70, 4 to 90, 5 to 260, 6 to 110).forEach { (col, px) ->
            addJsonObject {
                putJsonObject("updateDimensionProperties") {
                    putJsonObject("range") { put("sheetId", sid); put("dimension", "COLUMNS"); put("startIndex", col); put("endIndex", col + 1) }
                    putJsonObject("properties") { put("pixelSize", px) }
                    put("fields", "pixelSize")
                }
            }
        }
    }
}

/** Finds or creates the app's spreadsheet. */
class SheetProvisioner(private val api: GoogleApi) {

    data class SheetInfo(val id: String, val title: String)

    suspend fun accountEmail(): String {
        val about = api.get(api.drive("about").addQueryParameter("fields", "user(emailAddress)").build())
        return about["user"]?.jsonObject?.str("emailAddress") ?: throw GoogleApiException(200, null, "No e-mail in Drive about()")
    }

    /** The sheet with [id] if the app can still open it and it isn't trashed. */
    suspend fun byId(id: String): SheetInfo? {
        val file = try {
            api.get(api.drive("files", id).addQueryParameter("fields", "id,name,trashed").build())
        } catch (_: SheetMissingException) {
            return null
        }
        if (file["trashed"]?.jsonPrimitive?.boolean == true) return null
        return SheetInfo(id, file.str("name") ?: DEFAULT_TITLE)
    }

    /** Most recently modified spreadsheet previously created by this app, if any. */
    suspend fun findExisting(): SheetInfo? {
        val url = api.drive("files")
            .addQueryParameter("q", "appProperties has { key='$APP_PROPERTY_KEY' and value='$APP_PROPERTY_VALUE' } and trashed=false and mimeType='$SPREADSHEET_MIME'")
            .addQueryParameter("orderBy", "modifiedTime desc")
            .addQueryParameter("pageSize", "5")
            .addQueryParameter("fields", "files(id,name,appProperties)")
            .build()
        val file = api.get(url)["files"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val id = file.str("id")!!
        // A previous attempt was interrupted after the file was created: finish its set-up.
        if (file["appProperties"]?.jsonObject?.str(SETUP_KEY) == SETUP_PENDING) finishSetup(id)
        return SheetInfo(id, file.str("name") ?: DEFAULT_TITLE)
    }

    /**
     * Creates the spreadsheet through Drive so it is tagged (appProperties) in the same call —
     * an interrupted set-up can never leave an untagged duplicate behind.
     */
    suspend fun create(timeZone: String, title: String = DEFAULT_TITLE): SheetInfo {
        val created = api.post(api.drive("files").addQueryParameter("fields", "id,name").build(), buildJsonObject {
            put("name", title)
            put("mimeType", SPREADSHEET_MIME)
            putJsonObject("appProperties") { put(APP_PROPERTY_KEY, APP_PROPERTY_VALUE); put(SETUP_KEY, SETUP_PENDING) }
        })
        val id = created.str("id") ?: throw GoogleApiException(200, null, "Drive did not return an id")
        finishSetup(id, timeZone)
        return SheetInfo(id, created.str("name") ?: title)
    }

    private suspend fun finishSetup(id: String, timeZone: String? = null) {
        // The first tab of a new spreadsheet has sheetId 0: rename it "Log" and freeze the header.
        val sheets = api.get(api.sheets("spreadsheets", id).addQueryParameter("fields", "sheets.properties(sheetId,title)").build())["sheets"]
            ?.jsonArray.orEmpty().map { it.jsonObject["properties"]!!.jsonObject }
        val hasLog = sheets.any { it["sheetId"]?.jsonPrimitive?.int == GoogleSheetBackend.LOG_SHEET_ID }
        val requests = buildJsonArray {
            spreadsheetProps(timeZone)
            if (hasLog) addJsonObject {
                putJsonObject("updateSheetProperties") {
                    putJsonObject("properties") {
                        put("sheetId", GoogleSheetBackend.LOG_SHEET_ID)
                        put("title", "Log")
                        putJsonObject("gridProperties") { put("frozenRowCount", 1) }
                    }
                    put("fields", "title,gridProperties.frozenRowCount")
                }
            } else addJsonObject {
                putJsonObject("addSheet") {
                    putJsonObject("properties") {
                        put("sheetId", GoogleSheetBackend.LOG_SHEET_ID); put("title", "Log")
                        putJsonObject("gridProperties") { put("rowCount", 1000); put("columnCount", GoogleSheetBackend.COLUMNS); put("frozenRowCount", 1) }
                    }
                }
            }
        }
        api.post(api.sheets("spreadsheets", "$id:batchUpdate").build(), buildJsonObject { put("requests", requests) })
        SheetLayout.writeHeaderAndFormat(api, id, "Log")
        api.patch(api.drive("files", id).addQueryParameter("fields", "id").build(), buildJsonObject {
            putJsonObject("appProperties") { put(SETUP_KEY, SETUP_DONE) }
        })
    }

    private fun JsonArrayBuilder.spreadsheetProps(timeZone: String?) {
        addJsonObject {
            putJsonObject("updateSpreadsheetProperties") {
                putJsonObject("properties") {
                    put("locale", "en_GB")
                    timeZone?.let { put("timeZone", it) }
                }
                put("fields", if (timeZone != null) "locale,timeZone" else "locale")
            }
        }
    }

    companion object {
        const val DEFAULT_TITLE = "שעות – Work hours"
        const val APP_PROPERTY_KEY = "shaotLog"
        const val APP_PROPERTY_VALUE = "v1"
        private const val SETUP_KEY = "shaotSetup"
        private const val SETUP_PENDING = "pending"
        private const val SETUP_DONE = "done"
        private const val SPREADSHEET_MIME = "application/vnd.google-apps.spreadsheet"
    }
}
