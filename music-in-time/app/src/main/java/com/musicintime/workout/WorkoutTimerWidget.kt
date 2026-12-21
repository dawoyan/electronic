package com.musicintime.workout

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.musicintime.R
import com.musicintime.ui.MainActivity

/** Home-screen controls for the same process-wide timer used by the app. */
class WorkoutTimerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WorkoutTimer.init(context)
        update(context, WorkoutTimer.state.value, ids)
    }

    companion object {
        const val PLAY = "com.musicintime.widget.PLAY"
        const val RESET = "com.musicintime.widget.RESET"
        const val STOP = "com.musicintime.widget.STOP"

        fun updateAll(context: Context, state: TimerState) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, WorkoutTimerWidget::class.java))
            if (ids.isNotEmpty()) update(context, state, ids)
        }

        private fun update(context: Context, state: TimerState, ids: IntArray) {
            val manager = AppWidgetManager.getInstance(context)
            val views = RemoteViews(context.packageName, R.layout.workout_timer_widget)
            views.setTextViewText(R.id.widget_time, formatRemaining(if (state.enabled) state.remainingMs else state.idleMs))
            val phase = when {
                !state.enabled -> "OFF"
                state.paused -> "PAUSED"
                else -> phaseLabel(state.phase)
            }
            views.setTextViewText(R.id.widget_status, "$phase · ${state.setsDone} ${if (state.setsDone == 1) "set" else "sets"}")
            // Headphone battery: 🎧 NN %; under 30 % red and blinking (a ViewFlipper
            // flipping between the red text and nothing — widgets can't animate otherwise).
            val batt = com.musicintime.service.HeadsetBattery.info.value
            if (batt == null) {
                views.setViewVisibility(R.id.widget_batt, android.view.View.GONE)
            } else {
                val text = "🎧 ${batt.level}%"
                views.setViewVisibility(R.id.widget_batt, android.view.View.VISIBLE)
                views.setTextViewText(R.id.widget_batt_a, text)
                views.setTextViewText(R.id.widget_batt_b, text)
                views.setTextColor(R.id.widget_batt_a, if (batt.low) 0xFFFF1744.toInt() else 0xFFC9CFDA.toInt())
                views.setTextColor(R.id.widget_batt_b, if (batt.low) 0x00000000 else 0xFFC9CFDA.toInt())
                views.setContentDescription(R.id.widget_batt, "Headphones battery ${batt.level} percent" + if (batt.low) ", charge soon" else "")
            }
            val isPlaying = state.enabled && !state.paused
            views.setTextViewText(R.id.widget_play, if (isPlaying) "Ⅱ" else "▶")
            views.setContentDescription(R.id.widget_play, if (isPlaying) "Pause timer" else if (state.enabled) "Resume timer" else "Start timer")
            fun action(action: String, requestCode: Int) = PendingIntent.getBroadcast(
                context, requestCode, Intent(context, WorkoutWidgetActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_play, action(PLAY, 1))
            views.setOnClickPendingIntent(R.id.widget_reset, action(RESET, 2))
            views.setOnClickPendingIntent(R.id.widget_stop, action(STOP, 3))
            views.setOnClickPendingIntent(R.id.widget_details, PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ))
            manager.updateAppWidget(ids, views)
        }
    }
}

/** Explicit, non-exported target for the widget's controls. */
class WorkoutWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WorkoutTimer.init(context)
        when (intent.action) {
            WorkoutTimerWidget.PLAY -> WorkoutTimer.playPauseWithMusic(context)
            WorkoutTimerWidget.RESET -> WorkoutTimer.resetSets()
            WorkoutTimerWidget.STOP -> WorkoutTimer.disable()
            else -> return
        }
        WorkoutTimerWidget.updateAll(context, WorkoutTimer.state.value)
    }
}
