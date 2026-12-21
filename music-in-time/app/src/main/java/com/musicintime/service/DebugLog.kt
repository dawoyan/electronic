package com.musicintime.service

import android.content.Context
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Small persisted ring buffer of service-lifecycle events, surfaced in the in-app
 * Debug Log screen so the user can confirm what the background service is doing
 * without a computer.
 */
object DebugLog {
    private const val PREFS = "debug_log"
    private const val KEY_EVENTS = "events"
    private const val KEY_BT_STATE = "bt_state"
    private const val MAX = 2000

    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    private val buffer = ArrayDeque<String>()
    private var loaded = false

    @Synchronized
    fun log(context: Context, message: String) {
        ensureLoaded(context)
        val line = "${fmt.format(Date())}  $message"
        buffer.addLast(line)
        while (buffer.size > MAX) buffer.removeFirst()
        prefs(context).edit().putString(KEY_EVENTS, buffer.joinToString("\n")).apply()
        android.util.Log.d("MusicInTime", message)
    }

    @Synchronized
    fun events(context: Context): List<String> {
        ensureLoaded(context)
        return buffer.toList().asReversed()
    }

    fun setBtState(context: Context, state: String) {
        prefs(context).edit().putString(KEY_BT_STATE, state).apply()
    }

    fun btState(context: Context): String =
        prefs(context).getString(KEY_BT_STATE, "unknown") ?: "unknown"

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        prefs(context).getString(KEY_EVENTS, null)
            ?.split("\n")
            ?.filter { it.isNotBlank() }
            ?.forEach { buffer.addLast(it) }
        loaded = true
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
