package com.osteradamapps.clockin.sheets

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Hours log in a Google spreadsheet the app created (drive.file scope).
 * The log tab is found by its sheetId, so renaming the tab in Sheets doesn't break the app.
 */
class GoogleSheetBackend(
    private val api: GoogleApi,
    private val spreadsheetId: String,
) : SheetBackend, SheetSharing {

    private data class Tab(val title: String, val rowCount: Int)

    private suspend fun tab(): Tab {
        val url = api.sheets("spreadsheets", spreadsheetId)
            .addQueryParameter("fields", "sheets.properties(sheetId,title,gridProperties.rowCount)")
            .build()
        val sheets = api.get(url)["sheets"]?.jsonArray ?: throw SheetMissingException("Spreadsheet has no tabs")
        val props = sheets.map { it.jsonObject["properties"]!!.jsonObject }
        val chosen = props.firstOrNull { it["sheetId"]?.jsonPrimitive?.int == LOG_SHEET_ID } ?: props.first()
        return Tab(
            title = chosen["title"]!!.jsonPrimitive.content,
            rowCount = chosen["gridProperties"]?.jsonObject?.get("rowCount")?.jsonPrimitive?.int ?: 1000,
        )
    }

    private fun a1(tabTitle: String, range: String): String = "'" + tabTitle.replace("'", "''") + "'!" + range

    private suspend fun readRows(tab: Tab): List<SheetRow> {
        val url = api.sheets("spreadsheets", spreadsheetId, "values", a1(tab.title, "A2:G"))
            .addQueryParameter("valueRenderOption", "UNFORMATTED_VALUE")
            .addQueryParameter("dateTimeRenderOption", "SERIAL_NUMBER")
            .addQueryParameter("majorDimension", "ROWS")
            .build()
        val values = api.get(url)["values"]?.jsonArray ?: return emptyList()
        return values.mapIndexed { i, row -> SheetValues.parseRow(i + 2, row as? JsonArray ?: JsonArray(emptyList())) }
    }

    override suspend fun readRows(): List<SheetRow> = readRows(tab())

    override suspend fun appendRow(row: RowWrite) {
        val tab = tab()
        val last = readRows(tab).lastOrNull { it.hasData }?.rowNumber ?: 1
        val target = last + 1
        if (target > tab.rowCount) {
            batchUpdate(buildJsonArray {
                addJsonObject {
                    putJsonObject("appendDimension") {
                        put("sheetId", LOG_SHEET_ID); put("dimension", "ROWS"); put("length", 500)
                    }
                }
            })
        }
        val cells = buildJsonArray {
            add(SheetValues.dateCell(row.date))
            add(row.timeIn?.let { SheetValues.timeCell(it) } ?: "")
            add(row.timeOut?.let { SheetValues.timeCell(it) } ?: "")
            add(JsonNull) // D: Hours is the header array formula's output — skip.
            add(row.location.sheetLabel)
            add(SheetValues.textCell(row.note))
            add(row.source)
        }
        writeValues(listOf(a1(tab.title, "A$target:G$target") to cells))
    }

    override suspend fun updateRow(rowNumber: Int, update: RowUpdate) {
        val title = tab().title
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

    // ---- sharing (Drive permissions on the app-created file) ----------------------------

    override suspend fun listViewers(): List<Viewer> {
        val url = api.drive("files", spreadsheetId, "permissions")
            .addQueryParameter("fields", "permissions(id,type,role,emailAddress,displayName)")
            .build()
        val perms = api.get(url)["permissions"]?.jsonArray ?: return emptyList()
        return perms.map { it.jsonObject }
            .filter { it.str("role") != "owner" && it.str("type") == "user" }
            .map { Viewer(it.str("id")!!, it.str("emailAddress") ?: "", it.str("displayName")) }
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
        const val LOG_SHEET_ID = 0
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

/** Finds or creates the app's spreadsheet. */
class SheetProvisioner(private val api: GoogleApi) {

    data class SheetInfo(val id: String, val title: String)

    suspend fun accountEmail(): String {
        val about = api.get(api.drive("about").addQueryParameter("fields", "user(emailAddress)").build())
        return about["user"]?.jsonObject?.str("emailAddress") ?: throw GoogleApiException(200, null, "No e-mail in Drive about()")
    }

    /** Most recently modified spreadsheet previously created by this app, if any. */
    suspend fun findExisting(): SheetInfo? {
        val url = api.drive("files")
            .addQueryParameter("q", "appProperties has { key='$APP_PROPERTY_KEY' and value='$APP_PROPERTY_VALUE' } and trashed=false and mimeType='application/vnd.google-apps.spreadsheet'")
            .addQueryParameter("orderBy", "modifiedTime desc")
            .addQueryParameter("pageSize", "5")
            .addQueryParameter("fields", "files(id,name)")
            .build()
        val file = api.get(url)["files"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        return SheetInfo(file.str("id")!!, file.str("name") ?: DEFAULT_TITLE)
    }

    suspend fun create(timeZone: String, title: String = DEFAULT_TITLE): SheetInfo {
        val created = api.post(api.sheets("spreadsheets").build(), buildJsonObject {
            putJsonObject("properties") {
                put("title", title)
                put("locale", "en_GB")
                put("timeZone", timeZone)
            }
            putJsonArray("sheets") {
                addJsonObject {
                    putJsonObject("properties") {
                        put("sheetId", GoogleSheetBackend.LOG_SHEET_ID)
                        put("title", "Log")
                        putJsonObject("gridProperties") {
                            put("rowCount", 1000); put("columnCount", 7); put("frozenRowCount", 1)
                        }
                    }
                }
            }
        })
        val id = created.str("spreadsheetId") ?: throw GoogleApiException(200, null, "Sheets did not return an id")

        // Header row (D1 holds the Hours array formula).
        api.put(
            api.sheets("spreadsheets", id, "values", "'Log'!A1:G1").addQueryParameter("valueInputOption", "USER_ENTERED").build(),
            buildJsonObject {
                put("range", "'Log'!A1:G1")
                put("majorDimension", "ROWS")
                putJsonArray("values") { add(buildJsonArray { SheetValues.HEADER_ROW.forEach { add(it) } }) }
            },
        )
        api.post(api.sheets("spreadsheets", "$id:batchUpdate").build(), buildJsonObject { put("requests", formattingRequests()) })

        // Tag the file so a reinstall / new phone finds the same sheet.
        api.patch(api.drive("files", id).addQueryParameter("fields", "id").build(), buildJsonObject {
            putJsonObject("appProperties") { put(APP_PROPERTY_KEY, APP_PROPERTY_VALUE) }
        })
        return SheetInfo(id, title)
    }

    private fun formattingRequests(): JsonArray = buildJsonArray {
        val sid = GoogleSheetBackend.LOG_SHEET_ID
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
                put("range", range(0, 1, 0, 7))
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

    companion object {
        const val DEFAULT_TITLE = "שעות – Work hours"
        const val APP_PROPERTY_KEY = "shaotLog"
        const val APP_PROPERTY_VALUE = "v1"
    }
}
