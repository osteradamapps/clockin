package com.osteradamapps.clockin.sheets

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Supplies OAuth access tokens. Tokens are never persisted by the app. */
interface TokenProvider {
    /** @throws AuthRequiredException when the user has to act first. */
    suspend fun token(): String

    /** Called after a 401 so the next [token] call fetches a fresh one. */
    suspend fun invalidate(token: String)
}

/**
 * Minimal JSON-over-HTTPS client for the Sheets v4 and Drive v3 REST APIs.
 * All URLs are built with [HttpUrl.Builder] so path segments and query values are encoded
 * (no string-concatenated user input in URLs).
 */
class GoogleApi(
    private val http: OkHttpClient,
    private val tokens: TokenProvider,
    private val sheetsBase: HttpUrl = SHEETS_BASE,
    private val driveBase: HttpUrl = DRIVE_BASE,
) {
    fun sheets(vararg segments: String): HttpUrl.Builder = sheetsBase.newBuilder().apply { segments.forEach { addPathSegment(it) } }
    fun drive(vararg segments: String): HttpUrl.Builder = driveBase.newBuilder().apply { segments.forEach { addPathSegment(it) } }

    suspend fun get(url: HttpUrl): JsonObject = call("GET", url, null)
    suspend fun post(url: HttpUrl, body: JsonElement): JsonObject = call("POST", url, body)
    suspend fun put(url: HttpUrl, body: JsonElement): JsonObject = call("PUT", url, body)
    suspend fun patch(url: HttpUrl, body: JsonElement): JsonObject = call("PATCH", url, body)
    suspend fun delete(url: HttpUrl): JsonObject = call("DELETE", url, null)

    private suspend fun call(method: String, url: HttpUrl, body: JsonElement?): JsonObject {
        var token = tokens.token()
        var response = execute(method, url, body, token)
        if (response.code == 401) {
            response.close()
            tokens.invalidate(token)
            token = tokens.token()
            response = execute(method, url, body, token)
        }
        response.use { r ->
            val text = withContext(Dispatchers.IO) { r.body?.string().orEmpty() }
            if (r.isSuccessful) {
                return if (text.isBlank()) JsonObject(emptyMap()) else JSON.parseToJsonElement(text).jsonObject
            }
            throw mapError(r.code, text)
        }
    }

    private suspend fun execute(method: String, url: HttpUrl, body: JsonElement?, token: String): Response {
        val requestBody = body?.let { JSON.encodeToString(JsonElement.serializer(), it).toRequestBody(JSON_MEDIA) }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .method(method, requestBody)
            .build()
        return http.newCall(request).await()
    }

    private fun mapError(code: Int, text: String): Exception {
        val error = runCatching { JSON.parseToJsonElement(text).jsonObject["error"]?.jsonObject }.getOrNull()
        val status = runCatching { error?.get("status")?.jsonPrimitive?.content }.getOrNull()
        val message = runCatching { error?.get("message")?.jsonPrimitive?.content }.getOrNull() ?: "HTTP $code"
        return when {
            code == 401 -> AuthRequiredException("Google rejected the access token")
            code == 404 -> SheetMissingException(message)
            code == 403 && (status == "PERMISSION_DENIED" && message.contains("has not been used", ignoreCase = true) ||
                message.contains("is disabled", ignoreCase = true)) ->
                GoogleApiException(code, "SERVICE_DISABLED", "Google Sheets/Drive API is not enabled in the Cloud project. $message")
            else -> GoogleApiException(code, status, message)
        }
    }

    companion object {
        val JSON = Json { ignoreUnknownKeys = true; explicitNulls = true }
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        val SHEETS_BASE: HttpUrl = HttpUrl.Builder().scheme("https").host("sheets.googleapis.com").addPathSegment("v4").build()
        val DRIVE_BASE: HttpUrl = HttpUrl.Builder().scheme("https").host("www.googleapis.com").addPathSegments("drive/v3").build()
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
