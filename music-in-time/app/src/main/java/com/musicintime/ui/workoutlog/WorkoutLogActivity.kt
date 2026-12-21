package com.musicintime.ui.workoutlog

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.musicintime.R
import com.musicintime.databinding.ActivityWorkoutLogBinding
import com.musicintime.ui.applySystemBarInsets
import com.musicintime.workout.WorkoutLog
import com.musicintime.workout.WorkoutSession
import com.musicintime.workout.WorkoutStats
import com.musicintime.workout.WorkoutTotals
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Every gym timer session: this week / month / streak on top, then day by day. */
class WorkoutLogActivity : AppCompatActivity() {
    private lateinit var binding: ActivityWorkoutLogBinding
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private val saveCsv = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let { writeCsv(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWorkoutLogBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        WorkoutLog.init(this)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_share_csv -> { shareCsv(); true }
                R.id.action_save_csv -> { saveCsv.launch("gym-log-${LocalDate.now(zone)}.csv"); true }
                else -> false
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { WorkoutLog.sessions.collect { render(it) } }
        }
    }

    private fun render(all: List<WorkoutSession>) {
        val list = binding.list
        list.removeAllViews()
        val today = LocalDate.now(zone)

        if (all.isEmpty()) {
            list.addView(text(
                "No workouts yet.\n\nEvery time you switch the gym timer on and then off, the session is " +
                    "saved here: date, time, sets done and how long it ran (pauses left out). " +
                    "Sessions under a minute with no sets are skipped.",
                TextSize.BODY,
            ).apply { setPadding(0, dp(24), 0, 0) })
            return
        }

        // Summary card
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
            radius = dp(16).toFloat()
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val streak = WorkoutStats.streakDays(all, today, zone)
        box.addView(text(
            if (streak > 0) "🔥 $streak day${if (streak == 1) "" else "s"} in a row" else "No streak — time for the gym 💪",
            TextSize.TITLE,
        ))
        box.addView(summaryRow("This week", WorkoutStats.thisWeek(all, today, zone)))
        box.addView(summaryRow("This month", WorkoutStats.thisMonth(all, today, zone)))
        box.addView(summaryRow("All time", WorkoutStats.totals(all)))
        card.addView(box)
        list.addView(card)

        list.addView(text("Long-press a session to delete it.", TextSize.SMALL).apply { setPadding(0, dp(8), 0, 0) })

        val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.getDefault())
        for ((day, sessions) in WorkoutStats.byDay(all, zone).take(MAX_DAYS)) {
            val t = WorkoutStats.totals(sessions)
            val label = when (day) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> day.format(dayFmt)
            }
            list.addView(text("$label · ${t.sets} sets · ${WorkoutStats.duration(t.activeMs)}", TextSize.HEADER).apply {
                setPadding(0, dp(20), 0, dp(4))
            })
            sessions.forEach { list.addView(sessionRow(it)) }
        }
    }

    private fun summaryRow(title: String, t: WorkoutTotals) = text(
        "$title: ${t.sessions} workout${if (t.sessions == 1) "" else "s"} · ${t.sets} sets · ${WorkoutStats.duration(t.activeMs)}",
        TextSize.BODY,
    ).apply { setPadding(0, dp(4), 0, 0) }

    private fun sessionRow(s: WorkoutSession): View {
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        val from = Instant.ofEpochMilli(s.startMs).atZone(zone).format(timeFmt)
        val to = Instant.ofEpochMilli(s.endMs).atZone(zone).format(timeFmt)
        val plan = if (s.workoutSec > 0) "${s.workoutSec} s work / ${s.intervalSec} s rest" else "set every ${s.intervalSec} s"
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            val outValue = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            addView(text("$from – $to   💪 ${s.sets} sets   ⏱ ${WorkoutStats.duration(s.activeMs)}", TextSize.BODY))
            addView(text(plan, TextSize.SMALL))
            setOnLongClickListener { confirmDelete(s); true }
        }
    }

    private fun confirmDelete(s: WorkoutSession) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete this session?")
            .setMessage("${s.sets} sets · ${WorkoutStats.duration(s.activeMs)}")
            .setPositiveButton("Delete") { _, _ ->
                WorkoutLog.delete(this, s)
                Snackbar.make(binding.root, "Session deleted", Snackbar.LENGTH_LONG)
                    .setAction("Undo") { WorkoutLog.restore(this, s) }
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun shareCsv() {
        val csv = WorkoutStats.csv(WorkoutLog.sessions.value, zone)
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Gym log")
                .putExtra(Intent.EXTRA_TEXT, csv),
            "Share gym log",
        ))
    }

    private fun writeCsv(uri: Uri) {
        val ok = runCatching {
            contentResolver.openOutputStream(uri)?.use { it.write(WorkoutStats.csv(WorkoutLog.sessions.value, zone).toByteArray()) }
        }.isSuccess
        Snackbar.make(binding.root, if (ok) "Saved" else "Couldn't save the file", Snackbar.LENGTH_SHORT).show()
    }

    private enum class TextSize { TITLE, HEADER, BODY, SMALL }

    private fun text(s: String, size: TextSize) = TextView(this).apply {
        text = s
        setTextAppearance(
            when (size) {
                TextSize.TITLE -> com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
                TextSize.HEADER -> com.google.android.material.R.style.TextAppearance_Material3_TitleSmall
                TextSize.BODY -> com.google.android.material.R.style.TextAppearance_Material3_BodyMedium
                TextSize.SMALL -> com.google.android.material.R.style.TextAppearance_Material3_BodySmall
            },
        )
        if (size == TextSize.HEADER) setTypeface(typeface, Typeface.BOLD)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val MAX_DAYS = 365

        fun open(context: Context) = context.startActivity(Intent(context, WorkoutLogActivity::class.java))
    }
}
