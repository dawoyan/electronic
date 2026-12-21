package com.musicintime.context

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import android.location.Location
import com.musicintime.data.AppDatabase
import com.musicintime.data.PlaceRule
import com.musicintime.service.DebugLog
import com.musicintime.service.PlaybackService
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * (Re)registers geofences (for `type == "place"` rules) and a low-frequency,
 * speed-aware location request (for `type == "speed"` rules) to match whatever's
 * currently in [com.musicintime.data.PlaceRule] and enabled — see
 * [ContextTriggerReceiver] for what happens when one fires.
 *
 * Call whenever rules change, [AutoMode] is toggled, or on app start. Always
 * clears prior registrations first, so it's safe (and cheap when there's nothing
 * to do) to call unconditionally. Silently does nothing without the needed
 * permissions — the caller is expected to have asked before enabling [AutoMode].
 */
object ContextMonitor {
    private const val GEOFENCE_REQUEST_CODE = 9001
    private const val LOCATION_REQUEST_CODE = 9002

    private const val PREFS = "context_trigger"

    /** "While using the app" is enough for Auto: places are then checked whenever the app is opened. */
    fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** "Allow all the time" — needed for geofences / speed to fire with the app closed. */
    fun hasBackgroundLocation(context: Context): Boolean =
        hasLocationPermission(context) && (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            )

    /** Where the phone is now, against the saved places. */
    data class Here(val place: PlaceRule?, val accuracyM: Float, val distanceM: Float?)

    /**
     * Gets one fresh location fix (works with "while using the app") and checks it
     * against the place rules. Arriving at a place (was outside, now inside) plays
     * its genre, the same as a geofence would. Returns null when there's no fix.
     */
    suspend fun checkNow(context: Context, trigger: Boolean = true, force: Boolean = false): Here? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        if (!hasLocationPermission(app)) return@withContext null
        val rules = AppDatabase.get(app).placeRuleDao().enabled()
        val places = rules.filter { it.type == "place" && it.lat != null && it.lng != null && it.radiusMeters != null }
        val fused = LocationServices.getFusedLocationProviderClient(app)
        val loc: Location = try {
            withTimeoutOrNull(20_000L) {
                fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await()
            } ?: fused.lastLocation.await()
        } catch (e: SecurityException) {
            null
        } catch (e: Exception) {
            DebugLog.log(app, "Place check: no location (${e.message})")
            null
        } ?: run {
            DebugLog.log(app, "Place check: no location fix")
            return@withContext null
        }
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        var here: PlaceRule? = null
        var nearest: Float? = null
        for (r in places) {
            val d = FloatArray(1)
            Location.distanceBetween(loc.latitude, loc.longitude, r.lat!!, r.lng!!, d)
            // Allow the fix's own error, up to 100 m, so a fuzzy indoor fix still counts.
            val inside = d[0] <= r.radiusMeters!! + minOf(loc.accuracy, 100f)
            if (nearest == null || d[0] < nearest) {
                nearest = d[0]
                here = if (inside) r else null
            }
            val key = "inside_${r.id}"
            val was = prefs.getBoolean(key, false)
            if (inside != was) edit.putBoolean(key, inside)
            if (trigger && inside && (!was || force) && AutoMode.isEnabled(app)) {
                DebugLog.log(app, "Place check: arrived at '${r.name}' -> '${r.category}'")
                PlaybackService.autoContextTrigger(app, r.category, r.id)
            }
        }
        edit.apply()
        DebugLog.log(
            app,
            "Place check: ${here?.name ?: "no saved place"} " +
                "(fix ±${loc.accuracy.toInt()} m, nearest ${nearest?.toInt() ?: "-"} m)",
        )
        Here(here, loc.accuracy, nearest)
    }

    /** Remembers a geofence entry so opening the app right after doesn't fire it twice. */
    fun markInside(context: Context, ruleId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("inside_$ruleId", true).apply()
    }

    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val geofencing = LocationServices.getGeofencingClient(app)
        val fused = LocationServices.getFusedLocationProviderClient(app)
        runCatching { geofencing.removeGeofences(geofencePendingIntent(app)) }
        runCatching { fused.removeLocationUpdates(locationPendingIntent(app)) }

        // Geofences and background location updates need "Allow all the time";
        // with "while using the app" only, checkNow() covers it when the app opens.
        if (!AutoMode.isEnabled(app) || !hasBackgroundLocation(app)) return@withContext

        val rules = AppDatabase.get(app).placeRuleDao().enabled()
        val places = rules.filter {
            it.type == "place" && it.lat != null && it.lng != null && it.radiusMeters != null
        }
        val hasSpeedRules = rules.any { it.type == "speed" && it.minSpeedKmh != null }

        if (places.isNotEmpty()) {
            val geofences = places.map { r ->
                Geofence.Builder()
                    .setRequestId(r.id.toString())
                    .setCircularRegion(r.lat!!, r.lng!!, r.radiusMeters!!)
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                    .build()
            }
            val request = GeofencingRequest.Builder()
                .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
                .addGeofences(geofences)
                .build()
            runCatching { geofencing.addGeofences(request, geofencePendingIntent(app)) }
        }

        if (hasSpeedRules) {
            // Balanced power/accuracy, ~1/min: enough to catch "started driving" within
            // a minute or so without material battery cost while backgrounded.
            val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 60_000L)
                .setMinUpdateIntervalMillis(30_000L)
                .build()
            runCatching { fused.requestLocationUpdates(request, locationPendingIntent(app)) }
        }
    }

    private fun geofencePendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ContextTriggerReceiver::class.java).apply {
            action = ContextTriggerReceiver.ACTION_GEOFENCE
        }
        return PendingIntent.getBroadcast(
            context, GEOFENCE_REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }

    private fun locationPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ContextTriggerReceiver::class.java).apply {
            action = ContextTriggerReceiver.ACTION_LOCATION
        }
        return PendingIntent.getBroadcast(
            context, LOCATION_REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }
}
