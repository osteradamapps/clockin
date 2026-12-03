package com.osteradamapps.clockin.domain

import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.osteradamapps.clockin.AppContainer
import com.osteradamapps.clockin.auth.BootstrapTokenProvider
import com.osteradamapps.clockin.auth.GoogleAuth
import com.osteradamapps.clockin.data.SyncProblem
import com.osteradamapps.clockin.sheets.AuthRequiredException
import com.osteradamapps.clockin.sheets.SheetMissingException
import com.osteradamapps.clockin.sheets.GoogleApi
import com.osteradamapps.clockin.sheets.SheetProvisioner
import kotlinx.coroutines.flow.first

/** Finishes Google sign-in: identifies the account and finds (or creates) its sheet. */
class AccountSetup(private val c: AppContainer) {

    class MissingScopeException : Exception("Access to the app's sheet was not granted")

    data class Outcome(val email: String, val sheetTitle: String, val createdNew: Boolean)

    /**
     * Onboarding: use the sheet this app created before for the account (reinstall / new
     * phone), or create one. Reconnect (same account): keep the sheet already in use, and
     * never silently switch to or create another one.
     */
    suspend fun complete(result: AuthorizationResult): Outcome {
        if (!GoogleAuth.hasDriveScope(result)) throw MissingScopeException()
        val firstToken = result.accessToken ?: throw AuthRequiredException("No access token returned")

        // The e-mail isn't known yet, so the first call uses the token we were just given.
        val bootstrap = BootstrapTokenProvider(firstToken, refresh = { throw AuthRequiredException() }, clear = { c.auth.clearToken(it) })
        val email = SheetProvisioner(GoogleApi(c.http, bootstrap)).accountEmail()

        val provisioner = SheetProvisioner(GoogleApi(c.http, BootstrapTokenProvider(firstToken, { c.auth.silentToken(email) }, { c.auth.clearToken(it) })))
        val previous = c.store.account.first()
        if (previous.email.equals(email, ignoreCase = true) && previous.sheetId != null) {
            val current = provisioner.byId(previous.sheetId)
            if (current != null) {
                c.store.setAccount(email, current.id, current.title)
                c.repository.kickSync()
                return Outcome(email, current.title, createdNew = false)
            }
            // Signed back in, but the sheet in use is gone or no longer reachable: let the user decide.
            c.store.setSyncProblem(SyncProblem.SHEET_MISSING, "The sheet in use can't be opened anymore")
            throw SheetMissingException()
        }
        val existing = provisioner.findExisting()
        val sheet = existing ?: provisioner.create(timeZone = c.clock.zone.id)
        c.store.setAccount(email, sheet.id, sheet.title)
        c.repository.kickSync()
        return Outcome(email, sheet.title, createdNew = existing == null)
    }

    /** Creates a fresh sheet when the one in use was deleted (explicit user choice). */
    suspend fun recreateSheet(): String {
        val email = c.store.account.first().email ?: throw AuthRequiredException()
        val provisioner = SheetProvisioner(GoogleApi(c.http, c.auth.tokenProvider(email)))
        val sheet = provisioner.create(timeZone = c.clock.zone.id)
        c.store.setSheet(sheet.id, sheet.title)
        c.repository.kickSync()
        return sheet.title
    }
}
