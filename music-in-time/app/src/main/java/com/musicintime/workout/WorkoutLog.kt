package com.musicintime.workout

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Every finished gym timer session, kept in SharedPreferences (newest [MAX] only). */
object WorkoutLog {
    private const val PREFS = "workout_log"
    private const val K_SESSIONS = "sessions"
    private const val MAX = 2000

    private val _sessions = MutableStateFlow<List<WorkoutSession>>(emptyList())
    val sessions: StateFlow<List<WorkoutSession>> = _sessions.asStateFlow()
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val raw = prefs(context).getString(K_SESSIONS, null) ?: return
        _sessions.value = runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { i ->
                a.getJSONObject(i).run {
                    WorkoutSession(
                        startMs = getLong("start"),
                        endMs = getLong("end"),
                        activeMs = getLong("active"),
                        sets = getInt("sets"),
                        workoutSec = optInt("workout"),
                        intervalSec = optInt("interval"),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** Returns false when the session was too short to keep. */
    fun add(context: Context, s: WorkoutSession): Boolean {
        if (!s.worthLogging) return false
        init(context)
        save(context, (_sessions.value + s).takeLast(MAX))
        return true
    }

    fun delete(context: Context, s: WorkoutSession) {
        init(context)
        save(context, _sessions.value - s)
    }

    fun restore(context: Context, s: WorkoutSession) {
        init(context)
        save(context, (_sessions.value + s).sortedBy { it.startMs })
    }

    private fun save(context: Context, list: List<WorkoutSession>) {
        _sessions.value = list
        val a = JSONArray()
        list.forEach {
            a.put(
                JSONObject()
                    .put("start", it.startMs).put("end", it.endMs).put("active", it.activeMs)
                    .put("sets", it.sets).put("workout", it.workoutSec).put("interval", it.intervalSec),
            )
        }
        prefs(context).edit().putString(K_SESSIONS, a.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
