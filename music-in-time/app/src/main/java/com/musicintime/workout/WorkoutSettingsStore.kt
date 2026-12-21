package com.musicintime.workout

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Persists [WorkoutSettings] in SharedPreferences; [settings] is the live value everyone reads. */
object WorkoutSettingsStore {
    private const val PREFS = "workout_timer"
    private const val K_INTERVAL = "interval_sec"
    private const val K_WORKOUT = "workout_sec"
    private const val K_PREPARATION = "preparation_sec"
    private const val K_START_BELL = "start_bell_sec"
    private const val K_FINISH_BELL = "finish_bell_sec"
    private const val K_VOLUME = "bell_volume_pct"
    private const val K_BUTTONS = "volume_buttons"
    private const val K_COUNTDOWN = "countdown_beeps"
    private const val K_PAUSE_WITH_MUSIC = "pause_with_music"
    private const val K_WAKE = "wake_for_countdown"
    private const val K_KEEP_ON = "keep_screen_on"
    private const val K_WORKOUT_MUSIC = "workout_music_pct"
    private const val K_REST_MUSIC = "rest_music_pct"

    private val _settings = MutableStateFlow(WorkoutSettings())
    val settings: StateFlow<WorkoutSettings> = _settings.asStateFlow()
    val current: WorkoutSettings get() = _settings.value

    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        val d = WorkoutSettings()
        _settings.value = WorkoutSettings(
            intervalSec = p.getInt(K_INTERVAL, d.intervalSec),
            workoutSec = p.getInt(K_WORKOUT, d.workoutSec),
            preparationSec = p.getInt(K_PREPARATION, d.preparationSec),
            startBellSec = p.getInt(K_START_BELL, d.startBellSec),
            finishBellSec = p.getInt(K_FINISH_BELL, d.finishBellSec),
            bellVolumePct = p.getInt(K_VOLUME, d.bellVolumePct),
            volumeButtons = p.getBoolean(K_BUTTONS, d.volumeButtons),
            countdownBeeps = p.getInt(K_COUNTDOWN, d.countdownBeeps),
            pauseWithMusic = p.getBoolean(K_PAUSE_WITH_MUSIC, d.pauseWithMusic),
            wakeForCountdown = p.getBoolean(K_WAKE, d.wakeForCountdown),
            keepScreenOn = p.getBoolean(K_KEEP_ON, d.keepScreenOn),
            workoutMusicPct = p.getInt(K_WORKOUT_MUSIC, d.workoutMusicPct),
            restMusicPct = p.getInt(K_REST_MUSIC, d.restMusicPct),
        ).validated()
    }

    fun update(context: Context, change: (WorkoutSettings) -> WorkoutSettings) {
        init(context)
        val s = change(_settings.value).validated()
        if (s == _settings.value) return
        _settings.value = s
        prefs(context).edit()
            .putInt(K_INTERVAL, s.intervalSec)
            .putInt(K_WORKOUT, s.workoutSec)
            .putInt(K_PREPARATION, s.preparationSec)
            .putInt(K_START_BELL, s.startBellSec)
            .putInt(K_FINISH_BELL, s.finishBellSec)
            .putInt(K_VOLUME, s.bellVolumePct)
            .putBoolean(K_BUTTONS, s.volumeButtons)
            .putInt(K_COUNTDOWN, s.countdownBeeps)
            .putBoolean(K_PAUSE_WITH_MUSIC, s.pauseWithMusic)
            .putBoolean(K_WAKE, s.wakeForCountdown)
            .putBoolean(K_KEEP_ON, s.keepScreenOn)
            .putInt(K_WORKOUT_MUSIC, s.workoutMusicPct)
            .putInt(K_REST_MUSIC, s.restMusicPct)
            .apply()
        WorkoutTimer.onSettingsChanged()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
