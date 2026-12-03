package com.osteradamapps.clockin.ui.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.android.gms.common.api.ApiException
import com.osteradamapps.clockin.BuildConfig
import com.osteradamapps.clockin.R
import com.osteradamapps.clockin.domain.AccountSetup
import com.osteradamapps.clockin.sheets.GoogleApiException
import com.osteradamapps.clockin.ui.AuthCancelledException
import com.osteradamapps.clockin.ui.appContainer
import com.osteradamapps.clockin.ui.rememberGoogleAuthFlow
import kotlinx.coroutines.launch
import java.io.IOException

private sealed interface SignInState {
    data object Idle : SignInState
    data object Working : SignInState
    data class Failed(val error: Throwable) : SignInState
}

@Composable
fun OnboardingScreen() {
    val container = appContainer()
    val account by container.store.account.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<SignInState>(SignInState.Idle) }
    val setup = remember { AccountSetup(container) }

    val startAuth = rememberGoogleAuthFlow(
        onResult = { result ->
            state = SignInState.Working
            scope.launch {
                try {
                    setup.complete(result)
                    state = SignInState.Idle
                } catch (e: Exception) {
                    state = SignInState.Failed(e)
                }
            }
        },
        onError = { e -> state = SignInState.Failed(e) },
    )

    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        scope.launch { container.store.setOnboarded(true); container.rearm() }
    }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Image(painterResource(R.drawable.logo_full), contentDescription = null, modifier = Modifier.size(168.dp))
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.onboarding_tagline),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))

        val a = account
        if (a != null && a.hasSheet) {
            // Step 2: notifications.
            StepCard(
                title = stringResource(R.string.onboarding_ready_title),
                body = stringResource(R.string.onboarding_ready_body, a.sheetTitle ?: ""),
            ) {
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 33) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else scope.launch { container.store.setOnboarded(true); container.rearm() }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("allow_notifications"),
                ) {
                    Icon(Icons.Outlined.Notifications, contentDescription = null)
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.onboarding_allow_notifications))
                }
                TextButton(
                    onClick = { scope.launch { container.store.setOnboarded(true); container.rearm() } },
                    modifier = Modifier.fillMaxWidth().testTag("skip_notifications"),
                ) { Text(stringResource(R.string.onboarding_not_now)) }
            }
        } else {
            // Step 1: mandatory Google sign-in + sheet access.
            StepCard(
                title = stringResource(R.string.onboarding_signin_title),
                body = stringResource(R.string.onboarding_signin_body),
            ) {
                when (val s = state) {
                    SignInState.Working -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        CircularProgressIndicator(Modifier.testTag("signin_progress"))
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.onboarding_setting_up))
                    }
                    else -> {
                        if (s is SignInState.Failed) {
                            Text(describeError(s.error), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("signin_error"))
                        }
                        Button(
                            onClick = { state = SignInState.Working; startAuth(null) },
                            modifier = Modifier.fillMaxWidth().testTag("sign_in"),
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.Login, contentDescription = null)
                            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                            Text(stringResource(R.string.onboarding_sign_in))
                        }
                    }
                }
            }
            if (BuildConfig.DEMO_MODE_AVAILABLE) {
                OutlinedButton(
                    onClick = { scope.launch { container.store.enableDemoMode() } },
                    modifier = Modifier.fillMaxWidth().testTag("demo_mode"),
                ) { Text(stringResource(R.string.onboarding_demo)) }
                Text(
                    stringResource(R.string.onboarding_demo_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun StepCard(title: String, body: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
fun describeError(e: Throwable): String = when (e) {
    is AuthCancelledException -> stringResource(R.string.error_cancelled)
    is AccountSetup.MissingScopeException -> stringResource(R.string.error_missing_scope)
    is IOException -> stringResource(R.string.error_network)
    is GoogleApiException -> if (e.status == "SERVICE_DISABLED") stringResource(R.string.error_api_disabled) else stringResource(R.string.error_google, e.message ?: "")
    is ApiException -> stringResource(R.string.error_play_services, e.statusCode)
    else -> stringResource(R.string.error_generic, e.message ?: e.javaClass.simpleName)
}
