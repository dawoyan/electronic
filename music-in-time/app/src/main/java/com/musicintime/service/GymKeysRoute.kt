package com.musicintime.service

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaRoute2Info
import android.media.MediaRoute2ProviderService
import android.media.MediaRouter2
import android.media.RouteDiscoveryPreference
import android.media.RoutingSessionInfo
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * Why this exists: since Android 14 the system hands the hardware volume keys to a
 * media session with *remote* volume (see [VolumeKeyPlayer]) only if the app also
 * has an active MediaRouter2 routing session of its own (AOSP b/228021646, logcat:
 * "has a remote media session but no associated routing session"). So while Volume
 * Button Control is on, the app publishes one logical route — "Gym timer keys" —
 * and selects it. Audio is not affected (it keeps playing on the phone / Bluetooth as
 * before); the route only tells Android which app the volume keys belong to. Its
 * volume mirrors and sets the real music volume.
 */
@RequiresApi(Build.VERSION_CODES.R)
class GymKeysRouteProvider : MediaRoute2ProviderService() {
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var sessionId: String? = null

    private fun route(): MediaRoute2Info =
        MediaRoute2Info.Builder(ROUTE_ID, "Gym timer keys")
            .addFeature(FEATURE)
            .setDescription("Volume keys control the gym timer")
            .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
            .setVolumeMax(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            .setVolume(audio.getStreamVolume(AudioManager.STREAM_MUSIC))
            .build()

    private fun session(id: String) =
        RoutingSessionInfo.Builder(id, packageName)
            .addSelectedRoute(ROUTE_ID)
            .setName("Gym timer keys")
            .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
            .setVolumeMax(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            .setVolume(audio.getStreamVolume(AudioManager.STREAM_MUSIC))
            .build()

    override fun onDiscoveryPreferenceChanged(preference: RouteDiscoveryPreference) {
        notifyRoutes(listOf(route()))
    }

    override fun onCreateSession(requestId: Long, packageName: String, routeId: String, sessionHints: Bundle?) {
        // Only ever for this app itself.
        if (packageName != this.packageName || routeId != ROUTE_ID) {
            notifyRequestFailed(requestId, REASON_REJECTED)
            return
        }
        val id = "gym-keys"
        sessionId = id
        notifySessionCreated(requestId, session(id))
    }

    override fun onReleaseSession(requestId: Long, sessionId: String) {
        if (sessionId == this.sessionId) this.sessionId = null
        notifySessionReleased(sessionId)
    }

    override fun onSetRouteVolume(requestId: Long, routeId: String, volume: Int) = setVolume(volume)

    override fun onSetSessionVolume(requestId: Long, sessionId: String, volume: Int) = setVolume(volume)

    private fun setVolume(volume: Int) {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
        notifyRoutes(listOf(route()))
        sessionId?.let { notifySessionUpdated(session(it)) }
    }

    override fun onSelectRoute(requestId: Long, sessionId: String, routeId: String) {}
    override fun onDeselectRoute(requestId: Long, sessionId: String, routeId: String) {}
    override fun onTransferToRoute(requestId: Long, sessionId: String, routeId: String) {}

    companion object {
        const val ROUTE_ID = "gym_timer_keys"
        const val FEATURE = "com.musicintime.feature.GYM_TIMER_KEYS"
    }
}

/** Selects / releases the app's own [GymKeysRouteProvider] route. No-op below Android 11. */
object GymKeysRoute {
    private var router: Any? = null
    private var callback: Any? = null
    @Volatile private var wanted = false

    fun set(context: Context, on: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        wanted = on
        runCatching { if (on) connect(context.applicationContext) else disconnect() }
            .onFailure { DebugLog.log(context, "Gym keys route ${if (on) "on" else "off"} failed: ${it.message}") }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun connect(ctx: Context) {
        val r = MediaRouter2.getInstance(ctx)
        router = r
        if (callback == null) {
            val cb = object : MediaRouter2.RouteCallback() {
                override fun onRoutesAdded(routes: List<MediaRoute2Info>) = select(ctx, r)
                override fun onRoutesChanged(routes: List<MediaRoute2Info>) = select(ctx, r)
            }
            callback = cb
            r.registerRouteCallback(
                ContextCompat.getMainExecutor(ctx),
                cb,
                RouteDiscoveryPreference.Builder(listOf(GymKeysRouteProvider.FEATURE), true).build(),
            )
        }
        select(ctx, r)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun select(ctx: Context, r: MediaRouter2) {
        if (!wanted) return
        val route = r.routes.firstOrNull { it.id.endsWith(GymKeysRouteProvider.ROUTE_ID) } ?: return
        val already = r.controllers.any { c -> c != r.systemController && c.selectedRoutes.any { it.id == route.id } }
        if (already) return
        DebugLog.log(ctx, "Gym keys route selected (volume keys → app on the lock screen)")
        r.transferTo(route)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun disconnect() {
        val r = router as? MediaRouter2 ?: return
        (callback as? MediaRouter2.RouteCallback)?.let { r.unregisterRouteCallback(it) }
        callback = null
        r.stop() // back to the phone's own route
    }
}
