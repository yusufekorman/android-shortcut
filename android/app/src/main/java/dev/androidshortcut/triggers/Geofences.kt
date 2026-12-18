package dev.androidshortcut.triggers

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Task
import dev.androidshortcut.App
import dev.androidshortcut.data.StoredShortcut
import dev.androidshortcut.engine.ScriptError
import dev.androidshortcut.run.ShortcutRunner
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** `on.location()` triggers via Google Play services geofencing, and `location.current()`. */
object Geofences {
    private const val TAG = "Geofences"
    private const val PREFS = "triggers"

    fun hasPlayServices(context: Context) =
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun canMonitor(context: Context) =
        granted(context, Manifest.permission.ACCESS_FINE_LOCATION) &&
            // Before Android 10 background access comes with the foreground permission.
            (android.os.Build.VERSION.SDK_INT < 29 || granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    private fun pendingIntent(context: Context): PendingIntent =
        // Geofencing fills in the event, so the PendingIntent must be mutable.
        PendingIntent.getBroadcast(
            context, 0, Intent(context, GeofenceReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

    /** Registers the geofences of the enabled shortcuts (only when something changed). */
    @SuppressLint("MissingPermission")
    fun sync(context: Context, shortcuts: List<StoredShortcut>) {
        val fences = shortcuts.flatMap { sc ->
            sc.ir.triggers.mapIndexedNotNull { index, t ->
                if (t.type != "location") return@mapIndexedNotNull null
                val lat = t.num("lat") ?: return@mapIndexedNotNull null
                val lng = t.num("lng") ?: return@mapIndexedNotNull null
                Triple("${sc.id}#$index", doubleArrayOf(lat, lng, t.num("radius") ?: 150.0), t.str("event") ?: "enter")
            }
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ready = fences.isNotEmpty() && canMonitor(context) && hasPlayServices(context)
        // Geofences are cleared on reboot: include the boot time in the signature.
        val bootMinute = (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 60_000
        val signature = if (ready) fences.joinToString("|") { (id, p, e) -> "$id:${p.joinToString(",")}:$e" } + "@$bootMinute" else ""
        if (signature == prefs.getString("geofences", "")) return
        if (!hasPlayServices(context)) return

        val client = LocationServices.getGeofencingClient(context)
        client.removeGeofences(pendingIntent(context))
        if (ready) {
            val request = GeofencingRequest.Builder()
                .setInitialTrigger(0) // don't fire for the area we are already in
                .addGeofences(
                    fences.map { (id, p, event) ->
                        Geofence.Builder()
                            .setRequestId(id)
                            .setCircularRegion(p[0], p[1], p[2].toFloat())
                            .setExpirationDuration(Geofence.NEVER_EXPIRE)
                            .setTransitionTypes(if (event == "exit") Geofence.GEOFENCE_TRANSITION_EXIT else Geofence.GEOFENCE_TRANSITION_ENTER)
                            .setNotificationResponsiveness(60_000)
                            .build()
                    },
                )
                .build()
            client.addGeofences(request, pendingIntent(context))
                .addOnFailureListener { e -> Log.w(TAG, "addGeofences failed", e); prefs.edit().remove("geofences").apply() }
        }
        prefs.edit().putString("geofences", signature).apply()
    }

    /** `location.current()` → { lat, lng, accuracy } or null. */
    @SuppressLint("MissingPermission")
    suspend fun currentLocation(context: Context): Any? {
        if (!granted(context, Manifest.permission.ACCESS_FINE_LOCATION) && !granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            throw ScriptError("Konum izni verilmemiş")
        }
        if (!hasPlayServices(context)) throw ScriptError("location.current() için Google Play Hizmetleri gerekli")
        val client = LocationServices.getFusedLocationProviderClient(context)
        val cts = CancellationTokenSource()
        val loc = try {
            withTimeoutOrNull(30_000) { client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token).await() }
                ?: client.lastLocation.await()
        } finally {
            cts.cancel()
        }
        return loc?.let { linkedMapOf<String, Any?>("lat" to it.latitude, "lng" to it.longitude, "accuracy" to it.accuracy.toDouble()) }
    }

    private suspend fun <T> Task<T>.await(): T? = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
        addOnCanceledListener { cont.resume(null) }
    }
}

/** Receives geofence transitions and runs the matching shortcuts. */
class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            Log.w("GeofenceReceiver", GeofenceStatusCodes.getStatusCodeString(event.errorCode))
            // e.g. location turned off: geofences are dropped, register again later
            if (event.errorCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) {
                context.getSharedPreferences("triggers", Context.MODE_PRIVATE).edit().remove("geofences").apply()
            }
            return
        }
        val transition = if (event.geofenceTransition == Geofence.GEOFENCE_TRANSITION_EXIT) "exit" else "enter"
        for (fence in event.triggeringGeofences.orEmpty()) {
            val (id, index) = fence.requestId.split("#").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
            val t = App.instance.repository.find(id)?.ir?.triggers?.getOrNull(index) ?: continue
            ShortcutRunner.enqueue(
                context, id,
                mapOf("type" to "location", "event" to transition, "name" to t.str("name"), "lat" to t.num("lat"), "lng" to t.num("lng")),
            )
        }
    }
}
