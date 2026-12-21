package com.musicintime.playback

import android.content.Context
import com.musicintime.data.DEFAULT_BT_MAC
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide observable playback context shared between [com.musicintime.service.PlaybackService]
 * and the UI. The "active" device is whatever the queue on screen belongs to — a
 * connected BT device, or the last one seen (persisted) when nothing is connected.
 */
object AppState {
    private const val PREFS = "app_state"
    private const val KEY_LAST_MAC = "last_active_mac"
    private const val KEY_LAST_NAME = "last_active_name"
    private const val KEY_RULE_ID = "active_rule_id"

    data class Active(
        val mac: String,
        val name: String,
        val category: String?,
        val connected: Boolean,
        /** Set only when [category] came from playing a Collection — lets the "+" add
         * button also tag newly-added songs into that same collection. Session-only
         * (not persisted): a BT reconnect resumes the genre/artist label fine, but
         * doesn't know it was originally a collection. */
        val collectionId: Long? = null,
        val ruleId: Long? = null,
    )

    private val _active = MutableStateFlow<Active?>(null)
    val active: StateFlow<Active?> = _active.asStateFlow()

    fun init(context: Context) {
        if (_active.value != null) return
        val p = prefs(context)
        val mac = p.getString(KEY_LAST_MAC, null)
        if (mac != null) {
            _active.value = Active(
                mac = mac,
                name = p.getString(KEY_LAST_NAME, mac) ?: mac,
                category = null,
                connected = false,
                ruleId = p.getLong(KEY_RULE_ID, -1L).takeIf { it >= 0 },
            )
        }
    }

    fun setConnected(context: Context, mac: String, name: String, category: String?) =
        setActive(context, mac, name, category, connected = true)

    fun setActive(
        context: Context,
        mac: String,
        name: String,
        category: String?,
        connected: Boolean,
        collectionId: Long? = null,
        ruleId: Long? = null,
    ) {
        _active.value = Active(mac, name, category, connected, collectionId, ruleId)
        prefs(context).edit()
            .putString(KEY_LAST_MAC, mac)
            .putString(KEY_LAST_NAME, name)
            .putLong(KEY_RULE_ID, ruleId ?: -1L)
            .apply()
    }

    fun setDisconnected() {
        _active.value = _active.value?.copy(connected = false)
    }

    /** The MAC the "Add" button should target: the connected device, else the default queue. */
    fun addTargetMac(): String {
        val a = _active.value
        return if (a != null && a.connected) a.mac else DEFAULT_BT_MAC
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
