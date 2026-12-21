package com.musicintime.workout

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.musicintime.databinding.ActivityCountdownBinding
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * The big, high-contrast gym timer screen (also over the lock screen).
 *
 * - "Keep the screen on" setting ON (default): stays up for as long as the timer is
 *   on and keeps the screen awake — big MM:SS, phase in colour (WORKOUT green, REST
 *   blue, NEXT SET yellow, PAUSED grey), the last seconds as a big yellow number,
 *   "GO!" at the start bell, sets done, Pause / Reset / Stop. Back closes it; the
 *   timer keeps running. Closes itself when the timer is switched off.
 * - Setting OFF: only the countdown — 5, 4, 3, 2, 1, GO! — then it closes and the
 *   phone goes back to sleep.
 */
class CountdownActivity : AppCompatActivity() {
    private lateinit var binding: ActivityCountdownBinding
    private var startCycle = -1
    private var goUntil = 0L
    private val stay get() = WorkoutSettingsStore.current.keepScreenOn

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.BLACK
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.BLACK
        binding = ActivityCountdownBinding.inflate(layoutInflater)
        setContentView(binding.root)
        shown = WeakReference(this)

        binding.btnPause.setOnClickListener { WorkoutTimer.playPauseWithMusic(this) }
        binding.btnReset.setOnClickListener { WorkoutTimer.resetSets() }
        binding.btnStop.setOnClickListener { WorkoutTimer.disable(); finish() }
        if (!stay) {
            binding.controls.visibility = View.GONE
            binding.hint.visibility = View.GONE
            binding.root.setOnClickListener { finish() }
            // Countdown-only: never stay up longer than a countdown can last.
            binding.root.postDelayed({ finish() }, 15_000)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WorkoutTimer.state.collect { render(it) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                com.musicintime.service.HeadsetBattery.refresh()
                com.musicintime.service.HeadsetBattery.info.collect { showBattery(it) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        onTopOverLock = true
        getSystemService(android.app.NotificationManager::class.java).cancel(CountdownWaker.NOTIF_ID)
    }

    override fun onPause() {
        super.onPause()
        // Paused because the screen went off → still on top, shows again on wake.
        // Paused while the screen is on → the user went elsewhere.
        onTopOverLock = !getSystemService(android.os.PowerManager::class.java).isInteractive
    }

    private fun render(st: TimerState) {
        if (!st.enabled) { finish(); return }
        if (!stay && st.paused) { finish(); return }
        if (startCycle < 0) startCycle = st.cycle
        val now = android.os.SystemClock.elapsedRealtime()
        if (st.cycle != startCycle) {
            // The start bell has rung: GO! for a moment.
            startCycle = st.cycle
            goUntil = now + CountdownWaker.AFTER_BELL_MS
            if (!stay) {
                binding.root.removeCallbacks(closer)
                binding.root.postDelayed(closer, CountdownWaker.AFTER_BELL_MS)
            }
        }
        binding.sets.text = setsText(st.setsDone)
        binding.btnPause.setIconResource(if (st.paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
        when {
            now < goUntil && !st.paused -> {
                show("SET ${st.setsDone + 1}", "GO!", GREEN, GREEN)
            }
            st.paused -> show("PAUSED · ${phaseLabel(st.phase)}", formatRemaining(st.remainingMs), GREY, GREY)
            st.inCountdown -> show(
                if (st.phase == Phase.REST) "GET READY" else "NEXT SET IN",
                ((st.remainingMs + 999) / 1000).toString(),
                YELLOW, YELLOW,
            )
            else -> show(phaseLabel(st.phase), formatRemaining(st.remainingMs), phaseColor(st.phase), Color.WHITE)
        }
    }

    private fun show(title: String, count: String, titleColor: Int, countColor: Int) {
        binding.title.text = title
        binding.title.setTextColor(titleColor)
        binding.count.text = count
        binding.count.setTextColor(countColor)
    }

    /** 🎧 NN % top right; under 30 % red and blinking so you know to charge. */
    private fun showBattery(b: com.musicintime.service.HeadsetBattery.Info?) {
        val v = binding.batt
        v.animate().cancel(); v.clearAnimation()
        if (b == null) { v.visibility = View.GONE; return }
        v.visibility = View.VISIBLE
        v.text = "🎧 ${b.level}%"
        v.setTextColor(if (b.low) 0xFFFF1744.toInt() else Color.WHITE)
        v.alpha = 1f
        if (b.low) {
            v.startAnimation(android.view.animation.AlphaAnimation(1f, 0f).apply {
                duration = 500
                repeatMode = android.view.animation.Animation.REVERSE
                repeatCount = android.view.animation.Animation.INFINITE
            })
        }
    }

    private fun phaseColor(p: Phase?) = when (p) {
        Phase.WORKOUT -> GREEN
        Phase.REST -> BLUE
        else -> YELLOW
    }

    private val closer = Runnable { finish() }

    override fun onDestroy() {
        if (shown?.get() === this) { shown = null; onTopOverLock = false }
        super.onDestroy()
    }

    companion object {
        private const val GREEN = 0xFF00E676.toInt()
        private const val BLUE = 0xFF40C4FF.toInt()
        private const val YELLOW = 0xFFFFD600.toInt()
        private const val GREY = 0xFFBDBDBD.toInt()

        private var shown: WeakReference<CountdownActivity>? = null
        /** The big screen is the top window (or was when the screen went off). */
        @Volatile var onTopOverLock = false
            private set
        val isShown: Boolean get() = shown?.get()?.isFinishing == false
        fun finishIfShown() { shown?.get()?.let { if (!it.isFinishing) it.finish() } }
        fun setsText(n: Int) = if (n == 1) "1 set done" else "$n sets done"

        /** Opens the big timer screen (from the app, where starting an activity is allowed). */
        fun open(context: Context) {
            context.startActivity(
                Intent(context, CountdownActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
