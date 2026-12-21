package com.musicintime.workout

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.musicintime.R
import com.musicintime.service.DebugLog
import com.musicintime.ui.MainActivity
import kotlinx.coroutines.launch

/**
 * Keeps the workout timer alive in the background: a foreground service (type
 * mediaPlayback — it plays the bells) plus a partial wake lock, both only while the
 * timer is on. Independent of PlaybackService, so pausing/stopping/changing music or
 * Bluetooth connects/disconnects never touch it. Holds no timer logic itself — it
 * mirrors [WorkoutTimer.state] into its notification and stops when the timer stops.
 */
class WorkoutTimerService : LifecycleService() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var shown: List<Any?>? = null

    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SCREEN_OFF) return
            if (!WorkoutTimer.isEnabled || !WorkoutSettingsStore.current.keepScreenOn) return
            // Power button over the big screen = the user's choice: it is still there on wake.
            if (CountdownActivity.onTopOverLock) return
            WorkoutTimer.showTimerScreen()
        }
    }

    override fun onCreate() {
        super.onCreate()
        androidx.core.content.ContextCompat.registerReceiver(
            this, screenOff, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        WorkoutTimer.init(this)
        createChannel()
        goForeground(WorkoutTimer.state.value)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MusicInTime:workoutTimer")
            .apply { setReferenceCounted(false); acquire(WAKE_LOCK_MAX_MS) }
        lifecycleScope.launch {
            WorkoutTimer.state.collect { st ->
                if (!st.enabled) {
                    ServiceCompat.stopForeground(this@WorkoutTimerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                // No wake lock needed while frozen; take it again on resume.
                wakeLock?.let { wl ->
                    if (st.paused && wl.isHeld) wl.release()
                    if (!st.paused && !wl.isHeld) wl.acquire(WAKE_LOCK_MAX_MS)
                }
                // The chronometer counts down by itself; re-post only on a phase/pause change.
                val key = listOf(st.phase, st.cycle, st.paused, st.setsDone)
                if (shown != key) {
                    shown = key
                    getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(st))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        goForeground(WorkoutTimer.state.value) // must happen for every startForegroundService call
        when (intent?.action) {
            ACTION_STOP -> WorkoutTimer.disable()
            ACTION_PAUSE -> WorkoutTimer.playPauseWithMusic(this)
            ACTION_RESTART -> WorkoutTimer.resetSets() // dings; sets 0, preparation countdown
        }
        if (!WorkoutTimer.isEnabled) stopSelf()
        return START_NOT_STICKY // after a kill the timer must not come back on by itself
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOff) }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    private fun goForeground(st: TimerState) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        runCatching { ServiceCompat.startForeground(this, NOTIF_ID, build(st), type) }
            .onFailure { DebugLog.log(this, "Workout timer foreground failed: ${it.message}") }
    }

    private fun build(st: TimerState): android.app.Notification {
        // Tap → the big timer screen (works from the lock screen too); setting off → the app.
        val openIntent = if (WorkoutSettingsStore.current.keepScreenOn && st.enabled) {
            Intent(this, CountdownActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val open = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, WorkoutTimerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val running = st.enabled && !st.paused
        val pause = PendingIntent.getService(
            this, 2, Intent(this, WorkoutTimerService::class.java).setAction(ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val restart = PendingIntent.getService(
            this, 4, Intent(this, WorkoutTimerService::class.java).setAction(ACTION_RESTART),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Big countdown in the notification itself (lock screen included): a Chronometer
        // counting down on its own, so the notification is re-posted only on phase changes.
        val phaseText = phaseLabel(st.phase) + if (st.paused) " · PAUSED" else ""
        val base = android.os.SystemClock.elapsedRealtime() + st.remainingMs
        fun views(layout: Int) = android.widget.RemoteViews(packageName, layout).apply {
            setTextViewText(R.id.n_phase, phaseText)
            setTextViewText(R.id.n_sets, CountdownActivity.setsText(st.setsDone))
            setChronometer(R.id.n_time, base, null, running)
            setChronometerCountDown(R.id.n_time, true)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(views(R.layout.notification_timer_small))
            .setCustomBigContentView(views(R.layout.notification_timer_big))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Gym timer · ${phaseLabel(st.phase)}" + if (st.paused) " · PAUSED" else "")
            .setContentText(
                when {
                    !st.enabled -> "Off"
                    st.paused -> "Paused at ${formatRemaining(st.remainingMs)} · ${CountdownActivity.setsText(st.setsDone)}"
                    else -> "${CountdownActivity.setsText(st.setsDone)} · next bell in"
                },
            )
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, if (st.paused) "Resume" else "Pause", pause)
            .addAction(0, "↺ Reset", restart)
            .addAction(0, "Stop timer", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun createChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Gym workout timer", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Shown while the gym workout timer is running" },
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "workout_timer"
        private const val NOTIF_ID = 1002
        private const val ACTION_STOP = "com.musicintime.WORKOUT_STOP"
        private const val ACTION_PAUSE = "com.musicintime.WORKOUT_PAUSE"
        private const val ACTION_RESTART = "com.musicintime.WORKOUT_RESTART"
        private const val WAKE_LOCK_MAX_MS = 6 * 60 * 60 * 1000L // safety net if the timer is forgotten

        /**
         * Starting from the background can be refused (Android 12+). The timer itself
         * still runs in-process; it just isn't protected from the system then.
         */
        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, WorkoutTimerService::class.java))
            }.onFailure { DebugLog.log(context, "Workout timer service not started: ${it.javaClass.simpleName} ${it.message}") }
        }
    }
}

fun phaseLabel(phase: Phase?): String = when (phase) {
    Phase.WORKOUT -> "WORKOUT"
    Phase.REST -> "REST"
    Phase.NEXT_SET -> "NEXT SET"
    null -> "OFF"
}
