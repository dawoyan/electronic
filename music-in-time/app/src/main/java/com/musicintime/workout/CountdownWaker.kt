package com.musicintime.workout

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.musicintime.R
import com.musicintime.service.DebugLog

/**
 * Turns the screen on for the countdown before a start bell when the phone is
 * asleep or locked, then lets it go back to sleep.
 *
 * - Shows [CountdownActivity] over the lock screen through a full-screen-intent
 *   notification (the only way Android lets a background app show a screen).
 * - If full-screen intents aren't allowed for the app (Android 14+ setting), it
 *   falls back to a screen wake lock: the lock screen lights up with the timer's
 *   notification counting down.
 * - Everything is released 2 s after the start bell; the screen then times out
 *   like any lock screen (a normal app can't switch the screen off itself).
 */
@SuppressLint("StaticFieldLeak") // application context only
class CountdownWaker(context: Context) {
    private val app = context.applicationContext
    private val power = app.getSystemService(PowerManager::class.java)
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var screenLock: PowerManager.WakeLock? = null
    private var wasInCountdown = false
    private val releaseRunnable = Runnable { release(closeScreen = !WorkoutSettingsStore.current.keepScreenOn) }

    /** Fed every timer state; acts on the moment the countdown begins. */
    fun onState(st: TimerState) {
        val starting = st.inCountdown && !wasInCountdown
        wasInCountdown = st.inCountdown
        if (!st.enabled) { release(); return }
        if (st.paused) { release(closeScreen = !WorkoutSettingsStore.current.keepScreenOn); return }
        if (!starting || !WorkoutSettingsStore.current.wakeForCountdown) return
        val asleepOrLocked = !power.isInteractive || keyguard.isKeyguardLocked
        if (!asleepOrLocked) return
        wake(st.remainingMs)
    }

    private fun wake(countdownMs: Long) {
        val holdMs = countdownMs + AFTER_BELL_MS
        main.removeCallbacks(releaseRunnable)
        main.postDelayed(releaseRunnable, holdMs)
        if (canFullScreen()) {
            postFullScreen("Next set — get ready", "Start bell in ${formatRemaining(countdownMs)}", holdMs)
        } else {
            @Suppress("DEPRECATION")
            screenLock = power.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "MusicInTime:countdownScreen",
            ).apply { setReferenceCounted(false); acquire(holdMs) }
        }
    }

    /**
     * Puts the big timer screen over the lock screen (full-screen intent; Android turns
     * the screen on for it). No-op if full-screen intents aren't allowed.
     */
    fun showTimerScreen() {
        if (!canFullScreen()) return
        postFullScreen("Gym timer", "Tap to show the timer", 10_000)
    }

    private fun postFullScreen(title: String, text: String, timeoutMs: Long) {
        ensureChannel()
        val pi = PendingIntent.getActivity(
            app, 3,
            Intent(app, CountdownActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            // Not setSilent(): that marks it a silent group and Android then drops the
            // full-screen intent. The channel itself has no sound or vibration.
            .setFullScreenIntent(pi, true)
            .setContentIntent(pi)
            .setTimeoutAfter(timeoutMs)
            .build()
        runCatching { nm.notify(NOTIF_ID, n) }
            .onFailure { DebugLog.log(app, "Timer screen not shown: ${it.message}") }
    }

    /** Drops the screen wake lock / notification; [closeScreen] also closes the timer screen. */
    fun release(closeScreen: Boolean = true) {
        main.removeCallbacks(releaseRunnable)
        nm.cancel(NOTIF_ID)
        screenLock?.let { if (it.isHeld) it.release() }
        screenLock = null
        if (closeScreen) CountdownActivity.finishIfShown()
    }

    private fun canFullScreen(): Boolean =
        Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent()

    private fun ensureChannel() {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Gym timer countdown screen", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Turns the screen on for the last seconds before a start bell"
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    companion object {
        private const val CHANNEL_ID = "workout_countdown"
        const val NOTIF_ID = 1003
        const val AFTER_BELL_MS = 2_000L
    }
}
