package com.osteradamapps.clockin.auth

import android.accounts.Account
import android.app.Activity
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.osteradamapps.clockin.sheets.AuthRequiredException
import com.osteradamapps.clockin.sheets.TokenProvider
import kotlinx.coroutines.tasks.await
import java.io.IOException

/**
 * Google authorization through Play services' AuthorizationClient.
 *
 * Least privilege: the only scope is `drive.file`, which lets the app create a spreadsheet
 * and read, edit and share **only the files it created** — nothing else in the user's
 * Drive. Access tokens are fetched from Play services on demand and never written to disk.
 */
class GoogleAuth(private val context: Context) {

    fun request(email: String?): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
            .apply { if (email != null) setAccount(Account(email, ACCOUNT_TYPE)) }
            .build()

    /** Starts the interactive flow. If [AuthorizationResult.hasResolution], launch its PendingIntent. */
    suspend fun authorize(activity: Activity, email: String?): AuthorizationResult =
        Identity.getAuthorizationClient(activity).authorize(request(email)).await()

    fun resultFromIntent(activity: Activity, data: Intent?): AuthorizationResult =
        Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)

    /**
     * Silent token for background work. Throws [AuthRequiredException] only when the user
     * really has to act (consent / sign-in); connectivity problems surface as [IOException]
     * so callers retry instead of showing "access expired".
     */
    suspend fun silentToken(email: String): String {
        val result = try {
            Identity.getAuthorizationClient(context).authorize(request(email)).await()
        } catch (e: ApiException) {
            if (e.statusCode in TRANSIENT_CODES) throw IOException("Play services: ${e.statusCode}", e)
            throw AuthRequiredException("Authorization failed: ${e.statusCode}", e)
        } catch (e: IOException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Authorization unavailable: ${e.javaClass.simpleName}", e)
        }
        if (result.hasResolution()) throw AuthRequiredException()
        if (!hasDriveScope(result)) throw AuthRequiredException("Sheet access was not granted")
        return result.accessToken ?: throw AuthRequiredException("No access token")
    }

    suspend fun clearToken(token: String) {
        runCatching {
            Identity.getAuthorizationClient(context)
                .clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
        }
    }

    /** Revokes the app's grant for [email] (optional on sign-out). */
    suspend fun revoke(email: String) {
        runCatching {
            Identity.getAuthorizationClient(context).revokeAccess(
                RevokeAccessRequest.builder()
                    .setAccount(Account(email, ACCOUNT_TYPE))
                    .setScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
                    .build(),
            ).await()
        }
    }

    fun tokenProvider(email: String): TokenProvider = object : TokenProvider {
        override suspend fun token(): String = silentToken(email)
        override suspend fun invalidate(token: String) = clearToken(token)
    }

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val ACCOUNT_TYPE = "com.google"
        private val TRANSIENT_CODES = setOf(
            CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT, CommonStatusCodes.INTERNAL_ERROR,
            CommonStatusCodes.INTERRUPTED, CommonStatusCodes.API_NOT_CONNECTED,
        )

        fun hasDriveScope(result: AuthorizationResult): Boolean =
            result.grantedScopes.any { it == DRIVE_FILE_SCOPE }
    }
}

/** Uses a token obtained from the interactive flow first, then falls back to silent refresh. */
class BootstrapTokenProvider(
    private var current: String?,
    private val refresh: suspend () -> String,
    private val clear: suspend (String) -> Unit,
) : TokenProvider {
    override suspend fun token(): String = current ?: refresh().also { current = it }
    override suspend fun invalidate(token: String) {
        clear(token)
        current = null
    }
}
