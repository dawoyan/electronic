package com.musicintime.context

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.LocationResult
import com.musicintime.data.AppDatabase
import com.musicintime.service.PlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Receives geofence ENTER events and periodic speed-aware location updates from
 * [ContextMonitor]'s registrations, matches them against [com.musicintime.data.PlaceRule]s,
 * and forwards a hit to [PlaybackService.autoContextTrigger] (which itself checks
 * [AutoMode] and whether a BT device is connected before acting — this receiver
 * doesn't need to duplicate those checks).
 */
class ContextTriggerReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_GEOFENCE -> handleGeofence(app, intent)
                    ACTION_LOCATION -> handleLocation(app, intent)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun handleGeofence(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError() || event.geofenceTransition != Geofence.GEOFENCE_TRANSITION_ENTER) return
        val rulesById = AppDatabase.get(context).placeRuleDao().enabled().associateBy { it.id.toString() }
        for (g in event.triggeringGeofences.orEmpty()) {
            val rule = rulesById[g.requestId] ?: continue
            ContextMonitor.markInside(context, g.requestId)
            PlaybackService.autoContextTrigger(context, rule.category, rule.id)
        }
    }

    /**
     * Speed rules have no OS-level "transition" event like geofences do, so this
     * tracks each rule's above/below-threshold state itself (in SharedPreferences,
     * to survive process death between updates) and only fires on the
     * below→above edge — not on every update while already above it.
     */
    private suspend fun handleLocation(context: Context, intent: Intent) {
        val result = LocationResult.extractResult(intent) ?: return
        val location = result.lastLocation ?: return
        if (!location.hasSpeed()) return
        val speedKmh = location.speed * 3.6f

        val speedRules = AppDatabase.get(context).placeRuleDao().enabled()
            .filter { it.type == "speed" && it.minSpeedKmh != null }
        if (speedRules.isEmpty()) return

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        for (rule in speedRules) {
            val key = "above_${rule.id}"
            val wasAbove = prefs.getBoolean(key, false)
            val isAbove = speedKmh >= rule.minSpeedKmh!!
            if (isAbove && !wasAbove) {
                PlaybackService.autoContextTrigger(context, rule.category, rule.id)
            }
            if (isAbove != wasAbove) edit.putBoolean(key, isAbove)
        }
        edit.apply()
    }

    companion object {
        const val ACTION_GEOFENCE = "com.musicintime.context.ACTION_GEOFENCE"
        const val ACTION_LOCATION = "com.musicintime.context.ACTION_LOCATION"
        private const val PREFS = "context_trigger"
    }
}
