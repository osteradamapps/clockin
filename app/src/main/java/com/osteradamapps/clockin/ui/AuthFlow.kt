package com.osteradamapps.clockin.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.osteradamapps.clockin.ShaotApp
import kotlinx.coroutines.launch

class AuthCancelledException : Exception("Sign-in was cancelled")

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Returns a function that starts Google authorization (account picker + consent when
 * needed). [onResult] gets a result that carries an access token.
 */
@Composable
fun rememberGoogleAuthFlow(
    onResult: (AuthorizationResult) -> Unit,
    onError: (Throwable) -> Unit,
): (email: String?) -> Unit {
    val context = LocalContext.current
    val activity = context.findActivity()
    val auth = (context.applicationContext as ShaotApp).container.auth
    val scope = rememberCoroutineScope()
    val latestResult = rememberUpdatedState(onResult)
    val latestError = rememberUpdatedState(onError)

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (activity == null) return@rememberLauncherForActivityResult
        if (res.resultCode != Activity.RESULT_OK) {
            latestError.value(AuthCancelledException())
            return@rememberLauncherForActivityResult
        }
        try {
            latestResult.value(auth.resultFromIntent(activity, res.data))
        } catch (e: Exception) {
            latestError.value(e)
        }
    }

    return { email ->
        scope.launch {
            try {
                val act = activity ?: error("No activity")
                val result = auth.authorize(act, email)
                val pi = result.pendingIntent
                if (result.hasResolution() && pi != null) {
                    launcher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                } else {
                    latestResult.value(result)
                }
            } catch (e: Exception) {
                latestError.value(e)
            }
        }
    }
}
