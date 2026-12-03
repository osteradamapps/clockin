package com.osteradamapps.clockin.sheets

import com.osteradamapps.clockin.model.WorkLocation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder
import java.time.LocalDate

/** Checks the exact Sheets / Drive REST calls the backend makes. */
class GoogleSheetBackendTest {
    private val server = MockWebServer()
    private val requests = mutableListOf<Pair<RecordedRequest, String>>()
    private var tokenCalls = 0
    private var rejectFirstToken = false

    private lateinit var backend: GoogleSheetBackend

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                requests += request to body
                if (rejectFirstToken && request.getHeader("Authorization") == "Bearer t1") return MockResponse().setResponseCode(401)
                val path = URLDecoder.decode(request.path!!, "UTF-8")
                return when {
                    path.startsWith("/v4/spreadsheets/sid?fields=") -> json("""{"sheets":[{"properties":{"sheetId":0,"title":"My log","gridProperties":{"rowCount":1000}}}]}""")
                    path.contains("/values/'My log'!A2:G") -> json("""{"values":[
                        [46359, 0.3541666, 0.75, 9.0, "Office", "", "App"],
                        [46359, 0.4, "", "", "Away", "x", "App"],
                        [],
                        ["", "", "", "", "", "", ""]
                    ]}""")
                    path.contains("values:batchUpdate") -> json("{}")
                    path.contains("/values/'Dec 2026'!A2:G") -> json("{}")
                    path.contains("/values/'Dec 2026'!A1:G1") -> json("{}")
                    path.contains(":batchUpdate") -> json("{}")
                    path.startsWith("/drive/v3/files/sid/permissions?fields") -> json("""{"permissions":[
                        {"id":"p0","type":"user","role":"owner","emailAddress":"me@example.com"},
                        {"id":"p1","type":"user","role":"reader","emailAddress":"boss@example.com","displayName":"Boss"},
                        {"id":"p2","type":"anyone","role":"reader"}
                    ]}""")
                    path.startsWith("/drive/v3/files/sid/permissions") -> json("{}")
                    else -> MockResponse().setResponseCode(404).setBody("""{"error":{"code":404,"message":"nope $path","status":"NOT_FOUND"}}""")
                }
            }
        }
        server.start()
        val tokens = object : TokenProvider {
            override suspend fun token(): String { tokenCalls++; return "t$tokenCalls" }
            override suspend fun invalidate(token: String) {}
        }
        val api = GoogleApi(
            OkHttpClient(), tokens,
            sheetsBase = server.url("/v4/"),
            driveBase = server.url("/drive/v3/"),
        )
        backend = GoogleSheetBackend(api, "sid")
    }

    @After fun tearDown() = server.shutdown()

    private fun json(s: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(s)

    @Test fun `reads rows using serial dates and the tab found by sheetId`() = runBlocking {
        val rows = backend.readRows(LocalDate.of(2026, 12, 3))
        assertEquals(4, rows.size)
        assertEquals(LocalDate.of(2026, 12, 3), rows[0].date)
        assertEquals(510, rows[0].timeIn)
        assertEquals(1080, rows[0].timeOut)
        assertEquals(WorkLocation.OFFICE, rows[0].location)
        assertEquals(null, rows[1].timeOut)
        assertEquals(3, rows[1].rowNumber)
        assertTrue(!rows[3].hasData)
        val read = requests.first { it.first.path!!.contains("values") }.first
        assertTrue(read.path!!.contains("valueRenderOption=UNFORMATTED_VALUE"))
        assertTrue(read.path!!.contains("dateTimeRenderOption=SERIAL_NUMBER"))
    }

    @Test fun `append writes the row after the last data row and skips the Hours formula column`() = runBlocking {
        backend.appendRow(RowWrite(LocalDate.of(2026, 12, 4), 510, null, WorkLocation.AWAY, "=1+1", "App"))
        val (_, body) = requests.last { it.first.path!!.contains("values:batchUpdate") }
        val req = Json.parseToJsonElement(body).jsonObject
        assertEquals("USER_ENTERED", req["valueInputOption"]!!.jsonPrimitive.content)
        val data = req["data"]!!.jsonArray[0].jsonObject
        assertEquals("'My log'!A4:G4", data["range"]!!.jsonPrimitive.content) // rows 2–3 hold data
        val cells = data["values"]!!.jsonArray[0].jsonArray
        assertEquals("2026-12-04", cells[0].jsonPrimitive.content)
        assertEquals("08:30", cells[1].jsonPrimitive.content)
        assertEquals("", cells[2].jsonPrimitive.content)
        assertEquals(JsonNull, cells[3])
        assertEquals("Away", cells[4].jsonPrimitive.content)
        assertEquals("'=1+1", cells[5].jsonPrimitive.content)
    }

    @Test fun `update only touches the changed cells`() = runBlocking {
        backend.updateRow(LocalDate.of(2026, 12, 3), 3, RowUpdate(timeOut = 1050, location = WorkLocation.OFFICE))
        val (_, body) = requests.last { it.first.path!!.contains("values:batchUpdate") }
        val ranges = Json.parseToJsonElement(body).jsonObject["data"]!!.jsonArray.map { it.jsonObject["range"]!!.jsonPrimitive.content }
        assertEquals(listOf("'My log'!C3", "'My log'!E3"), ranges)
    }

    @Test fun `sharing lists everyone but the owner (incl link shares) and adds readers`() = runBlocking {
        val viewers = backend.listViewers()
        assertEquals(listOf("p1", "p2"), viewers.map { it.permissionId })
        assertEquals("boss@example.com", viewers[0].email)
        assertEquals("anyone", viewers[1].type)
        backend.addViewer("friend@example.com")
        val (req, body) = requests.last { it.first.method == "POST" }
        assertTrue(req.path!!.contains("sendNotificationEmail=true"))
        val perm = Json.parseToJsonElement(body).jsonObject
        assertEquals("reader", perm["role"]!!.jsonPrimitive.content)
        assertEquals("user", perm["type"]!!.jsonPrimitive.content)
        backend.removeViewer("p1")
        assertEquals("DELETE", requests.last().first.method)
        assertTrue(requests.last().first.path!!.endsWith("/permissions/p1"))
    }

    @Test fun `monthly mode creates the period tab first with header, then writes into it`() = runBlocking {
        val monthly = GoogleSheetBackend(
            GoogleApi(OkHttpClient(), object : TokenProvider {
                override suspend fun token() = "t"
                override suspend fun invalidate(token: String) {}
            }, server.url("/v4/"), server.url("/drive/v3/")),
            "sid", com.osteradamapps.clockin.domain.TabPolicy.Monthly(24),
        )
        // 3 Dec with periods starting on the 24th → 24 Nov – 23 Dec → "Dec 2026" (sheetId 202612)
        monthly.appendRow(RowWrite(LocalDate.of(2026, 12, 3), 510, null, WorkLocation.OFFICE, "", "App"))
        val bodies = requests.filter { it.first.method == "POST" || it.first.method == "PUT" }.map { it.second }
        val addSheet = Json.parseToJsonElement(bodies.first { it.contains("addSheet") }).jsonObject["requests"]!!.jsonArray[0]
            .jsonObject["addSheet"]!!.jsonObject["properties"]!!.jsonObject
        assertEquals(202612, addSheet["sheetId"]!!.jsonPrimitive.content.toInt())
        assertEquals("Dec 2026", addSheet["title"]!!.jsonPrimitive.content)
        assertEquals(0, addSheet["index"]!!.jsonPrimitive.content.toInt())
        assertTrue(bodies.any { it.contains("'Dec 2026'!A1:G1") && it.contains("ARRAYFORMULA") })
        val write = Json.parseToJsonElement(bodies.last { it.contains("valueInputOption") && it.contains("data") }).jsonObject
        assertEquals("'Dec 2026'!A2:G2", write["data"]!!.jsonArray[0].jsonObject["range"]!!.jsonPrimitive.content)
    }

    @Test fun `a 401 refreshes the token once and retries`() = runBlocking {
        rejectFirstToken = true
        assertEquals(4, backend.readRows(LocalDate.of(2026, 12, 3)).size)
        // First call is rejected with t1, then retried once with a fresh token on the same URL.
        assertEquals("Bearer t1", requests[0].first.getHeader("Authorization"))
        assertEquals("Bearer t2", requests[1].first.getHeader("Authorization"))
        assertEquals(requests[0].first.path, requests[1].first.path)
    }

    @Test(expected = SheetMissingException::class)
    fun `missing spreadsheet maps to SheetMissingException`() = runBlocking<Unit> {
        GoogleSheetBackend(GoogleApi(OkHttpClient(), object : TokenProvider {
            override suspend fun token() = "t"
            override suspend fun invalidate(token: String) {}
        }, server.url("/v4/"), server.url("/drive/v3/")), "gone").readRows(LocalDate.of(2026, 12, 3))
    }
}
