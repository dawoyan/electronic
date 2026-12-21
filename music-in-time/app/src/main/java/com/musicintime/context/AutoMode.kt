package com.musicintime.context

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Master switch for GPS place/speed auto-context (see [com.musicintime.data.PlaceRule]).
 * Off by default — it needs location permissions and shouldn't silently start using
 * them. Toggled on from the main menu, which also (re)registers geofences/speed
 * monitoring via [ContextMonitor]. A manual genre/artist pick turns it back off,
 * since that's the user overriding whatever auto-context chose — pick "Auto" from
 * the menu again to resume.
 */
object AutoMode {
    private const val PREFS = "auto_mode"
    private const val KEY_ENABLED = "enabled"

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun init(context: Context) {
        _enabled.value = prefs(context).getBoolean(KEY_ENABLED, false)
    }

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply()
        _enabled.value = on
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
