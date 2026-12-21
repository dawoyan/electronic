package com.musicintime.workout

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.musicintime.service.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Process-wide entry point to the one [WorkoutTimerController]. The player screen,
 * Settings, the notification and the volume keys (in the activity and in
 * PlaybackService's media session) all go through here.
 *
 * - Clock: [SystemClock.elapsedRealtime] — monotonic, keeps counting in deep sleep.
 * - Scheduling: a main-thread Handler, one callback at a time (the controller cancels
 *   before it schedules).
 * - Background: while on, [WorkoutTimerService] keeps the process in the foreground
 *   with a partial wake lock, so ticks fire with the screen off and music paused.
 * - Never enabled automatically: state lives only in memory, so a restarted process
 *   starts with the timer off.
 */
@SuppressLint("StaticFieldLeak") // application context only
object WorkoutTimer : TimerSwitch {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private lateinit var controller: WorkoutTimerController

    fun init(context: Context) {
        if (::controller.isInitialized) return
        app = context.applicationContext
        WorkoutSettingsStore.init(app)
        WorkoutLog.init(app)
        controller = WorkoutTimerController(
            clock = SystemClock::elapsedRealtime,
            scheduler = { delay, block ->
                val r = Runnable(block)
                main.postDelayed(r, delay)
                Cancellable { main.removeCallbacks(r) }
            },
            bells = BellPlayer(app),
            settings = { WorkoutSettingsStore.current },
            onRunningChanged = { running ->
                if (!running) waker.release()
                DebugLog.log(app, if (running) "Workout timer ON" else "Workout timer OFF")
                if (running) WorkoutTimerService.start(app)
            },
            onSessionEnded = { session ->
                val kept = WorkoutLog.add(app, session)
                if (kept) android.widget.Toast.makeText(app, "🏋 Workout logged: ${session.sets} sets · ${WorkoutStats.duration(session.activeMs)}", android.widget.Toast.LENGTH_SHORT).show()
                DebugLog.log(app, "Workout session: ${session.sets} sets, ${WorkoutStats.duration(session.activeMs)}" + if (kept) " — logged" else " — too short, not logged")
            },
        )
        waker = CountdownWaker(app)
        scope.launch { controller.state.collect { waker.onState(it); WorkoutTimerWidget.updateAll(app, it) } }
        // Headphone battery changes redraw the widget even while the timer is off.
        scope.launch { com.musicintime.service.HeadsetBattery.info.collect { WorkoutTimerWidget.updateAll(app, controller.state.value) } }
    }

    private lateinit var waker: CountdownWaker

    /** Set by PlaybackService while it's alive, so the volume keys can pause/play the music too. */
    @Volatile var musicKeys: MusicKeys? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val state: StateFlow<TimerState> get() = controller.state
    val isEnabled: Boolean get() = ::controller.isInitialized && controller.isEnabled

    override fun enable(): Boolean = onMain { controller.enable() }
    override fun disable(): Boolean = onMain { controller.disable() }
    override fun pause(): Boolean = onMain { controller.pause() }
    override fun skipRest(): Boolean = onMain { controller.skipRest() }


    override fun resume(): Boolean = onMain { controller.resume() }
    val isPaused: Boolean get() = ::controller.isInitialized && controller.isPaused
    fun toggle() { onMain { controller.toggle() } }
    fun resetSets(): Int = onMain { controller.resetSets() }
    fun undoResetSets() { onMain { controller.undoResetSets() } }
    fun togglePause() { onMain { if (controller.isPaused) controller.resume() else controller.pause() } }

    /**
     * The widget's / notification's ▶/Ⅱ: the timer and the music together, like the
     * volume keys — off → start, paused → resume (both with the music playing),
     * running → pause both. Starts PlaybackService if it isn't running.
     */
    fun playPauseWithMusic(context: Context) {
        onMain {
            val music = musicKeys
            when {
                !controller.isEnabled -> { controller.enable(); resumeMusic(context, music) }
                controller.isPaused -> { controller.resume(); resumeMusic(context, music) }
                else -> { music?.pauseForKeys(); controller.pause() }
            }
        }
    }

    private fun resumeMusic(context: Context, music: MusicKeys?) {
        if (music != null) music.resumeForKeys() else com.musicintime.service.PlaybackService.resumeMusic(context)
    }

    /** Big timer screen over the lock screen (screen went off while the timer runs). */
    fun showTimerScreen() { if (::waker.isInitialized) main.post { waker.showTimerScreen() } }

    /** From PlaybackService: the user paused / played the song. */
    fun onMusicPlaying(playing: Boolean) {
        if (!::controller.isInitialized || !WorkoutSettingsStore.current.pauseWithMusic) return
        onMain {
            if (controller.onMusicPlaying(playing)) {
                DebugLog.log(app, if (playing) "Workout timer resumed with the music" else "Workout timer paused with the music")
            }
        }
    }

    fun onSettingsChanged() { if (::controller.isInitialized) onMain { controller.onSettingsChanged() } }

    /** Plays a bell now with the current settings (Settings screen "Test" buttons). */
    fun testBell(bell: Bell) {
        val s = WorkoutSettingsStore.current
        val ms = when (bell) {
            Bell.START -> s.startBellSec * 1000L
            Bell.FINISH -> s.finishBellSec * 1000L
            Bell.BEEP -> WorkoutSettings.BEEP_MS
            Bell.DING -> WorkoutTimerController.DING_MS
        }
        bellPreview.ring(bell, ms, s.bellVolumePct / 100f)
    }

    private val bellPreview by lazy { BellPlayer(app) }

    private fun <T> onMain(block: () -> T): T {
        check(::controller.isInitialized) { "WorkoutTimer.init not called" }
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        // Off-main callers (rare): run on main and wait, keeping a single-threaded controller.
        val lock = Object()
        var result: Any? = UNSET
        main.post { val r = block(); synchronized(lock) { result = r; lock.notifyAll() } }
        synchronized(lock) { while (result === UNSET) lock.wait() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private val UNSET = Any()
}
