package com.osteradamapps.clockin.detect

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.osteradamapps.clockin.R
import com.osteradamapps.clockin.ShaotApp
import com.osteradamapps.clockin.data.Settings
import com.osteradamapps.clockin.notify.Notifications
import com.osteradamapps.clockin.notify.launchFinally
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/** Which "I'm at work" signals can currently fire, for the Settings screen. */
data class DetectionStatus(
    val fineLocation: Boolean,
    val backgroundLocation: Boolean,
    /** Device location switch; with it off Android hides Wi-Fi names and drops geofences. */
    val locationOn: Boolean = true,
) {
    val canDetectInBackground: Boolean get() = fineLocation && backgroundLocation
}

object WorkDetection {
    private const val GEOFENCE_ID = "work"
    private const val RC_GEOFENCE = 200
    private const val RC_WIFI = 201
    private const val GMS_TIMEOUT_MS = 10_000L

    fun status(context: Context): DetectionStatus = DetectionStatus(
        fineLocation = granted(context, Manifest.permission.ACCESS_FINE_LOCATION),
        backgroundLocation = Build.VERSION.SDK_INT < 29 || granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION),
        locationOn = context.getSystemService(android.location.LocationManager::class.java)
            ?.let { androidx.core.location.LocationManagerCompat.isLocationEnabled(it) } ?: false,
    )

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** What was last registered in this process; avoids re-registering on every screen resume. */
    @Volatile private var lastApplied: String? = null

    /**
     * Registers or removes the Wi-Fi and geofence triggers to match [settings]. Unless
     * [force] (reboot, app update, location toggled), nothing is re-registered when the
     * settings and permissions are unchanged since the last call in this process.
     */
    suspend fun apply(context: Context, settings: Settings, force: Boolean = false) {
        val status = status(context)
        val active = settings.detectionEnabled && status.canDetectInBackground
        val signature = listOf(active, settings.workSsid, settings.workGeofence, status.locationOn).toString()
        if (!force && signature == lastApplied) return
        applyWifi(context, active && settings.workSsid != null)
        applyGeofence(context, settings.takeIf { active })
        lastApplied = signature
    }

    // ---- Wi-Fi ------------------------------------------------------------------------

    private fun wifiPendingIntent(context: Context, flags: Int): PendingIntent? = PendingIntent.getBroadcast(
        context, RC_WIFI, Intent(context, WifiReceiver::class.java),
        // Mutable so the system can attach the Network extras; the intent is explicit.
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT or flags,
    )

    private fun applyWifi(context: Context, enabled: Boolean) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        wifiPendingIntent(context, PendingIntent.FLAG_NO_CREATE)?.let { pi ->
            runCatching { cm.unregisterNetworkCallback(pi) }
        }
        if (!enabled) return
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        runCatching { cm.registerNetworkCallback(request, wifiPendingIntent(context, 0)!!) }
    }

    /** Current Wi-Fi name, or null. Needs location permission (Android hides SSIDs otherwise). */
    @SuppressLint("MissingPermission")
    suspend fun currentSsid(context: Context): String? {
        if (!granted(context, Manifest.permission.ACCESS_FINE_LOCATION)) return null
        if (Build.VERSION.SDK_INT >= 31) {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val result = CompletableDeferred<String?>()
            val callback = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    result.complete(cleanSsid((caps.transportInfo as? WifiInfo)?.ssid))
                }
            }
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            val fromCallback = try {
                cm.registerNetworkCallback(request, callback)
                withTimeoutOrNull(2_500) { result.await() }
            } catch (_: RuntimeException) {
                null
            } finally {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
            if (fromCallback != null) return fromCallback
        }
        @Suppress("DEPRECATION")
        return cleanSsid(context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid)
    }

    fun cleanSsid(raw: String?): String? {
        val s = raw?.trim()?.removeSurrounding("\"") ?: return null
        return s.takeUnless { it.isEmpty() || it == WifiManager.UNKNOWN_SSID || it == "0x" }
    }

    // ---- geofence ---------------------------------------------------------------------

    private fun geofencePendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, RC_GEOFENCE, Intent(context, GeofenceReceiver::class.java),
        // Geofencing requires a mutable PendingIntent (it adds the event extras); explicit intent.
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @SuppressLint("MissingPermission")
    private suspend fun applyGeofence(context: Context, settings: Settings?) {
        val client = LocationServices.getGeofencingClient(context)
        withTimeoutOrNull(GMS_TIMEOUT_MS) { runCatching { client.removeGeofences(listOf(GEOFENCE_ID)).await() } }
        val fence = settings?.workGeofence ?: return
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
            .addGeofence(
                Geofence.Builder()
                    .setRequestId(GEOFENCE_ID)
                    .setCircularRegion(fence.latitude, fence.longitude, fence.radiusMeters)
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                    .build(),
            ).build()
        withTimeoutOrNull(GMS_TIMEOUT_MS) { runCatching { client.addGeofences(request, geofencePendingIntent(context)).await() } }
    }

    /** One fresh, high-accuracy fix for "Use current location". */
    @SuppressLint("MissingPermission")
    suspend fun currentLocation(context: Context): Location? {
        if (!granted(context, Manifest.permission.ACCESS_FINE_LOCATION)) return null
        val client = LocationServices.getFusedLocationProviderClient(context)
        val cts = CancellationTokenSource()
        return withTimeoutOrNull(20_000) {
            runCatching { client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token).await() }.getOrNull()
        }.also { cts.cancel() }
    }
}

/**
 * Decides whether a "you're at work" signal should become a "Clock in?" notification:
 * at most once per day, and never if the user already logged time today.
 */
object ArrivalHandler {
    suspend fun onWorkSignal(context: Context, signalLabel: String, clock: Clock = Clock.systemDefaultZone()) {
        val container = (context.applicationContext as ShaotApp).container
        val settings = container.store.settings.first()
        if (!settings.detectionEnabled || !container.store.account.first().hasSheet) return
        val today = LocalDate.now(clock)
        if (container.store.arrivalPromptDate() == today.toString()) return
        val sessions = container.repository.sessionsFor(today).first()
        if (sessions.isNotEmpty()) return
        container.store.setArrivalPromptDate(today)
        val now = LocalTime.now(clock).let { it.hour * 60 + it.minute }
        Notifications.showArrival(context, today, now, signalLabel)
    }
}

class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            // e.g. GEOFENCE_NOT_AVAILABLE when location was turned off: geofences are dropped,
            // so re-register them (it succeeds once location is back on).
            com.osteradamapps.clockin.notify.RearmWorker.enqueue(context)
            return
        }
        if (event.geofenceTransition != Geofence.GEOFENCE_TRANSITION_ENTER) return
        val app = context.applicationContext as ShaotApp
        val pending = goAsync()
        app.container.appScope.launchFinally(pending) {
            ArrivalHandler.onWorkSignal(context, context.getString(R.string.signal_location))
        }
    }
}

class WifiReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as ShaotApp
        val pending = goAsync()
        app.container.appScope.launchFinally(pending) {
            val target = app.container.store.settings.first().workSsid ?: return@launchFinally
            val ssid = WorkDetection.currentSsid(context) ?: return@launchFinally
            if (ssid.equals(target, ignoreCase = false)) {
                ArrivalHandler.onWorkSignal(context, context.getString(R.string.signal_wifi, ssid))
            }
        }
    }
}
