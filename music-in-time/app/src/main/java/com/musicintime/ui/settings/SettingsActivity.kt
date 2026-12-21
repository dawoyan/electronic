package com.musicintime.ui.settings

import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.musicintime.csv.CsvExport
import com.musicintime.csv.CsvImport
import com.musicintime.data.AppDatabase
import com.musicintime.data.Genre
import com.musicintime.data.MediaLibrary
import com.musicintime.databinding.ActivitySettingsBinding
import com.musicintime.playback.GenreShortcuts
import com.musicintime.playback.PlaylistRepair
import com.musicintime.ui.applySystemBarInsets
import com.musicintime.ui.debug.DebugActivity
import androidx.core.widget.doAfterTextChanged
import com.musicintime.workout.Bell
import com.musicintime.workout.WorkoutSettings
import com.musicintime.workout.WorkoutSettingsStore
import com.musicintime.workout.WorkoutTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    private val createSongsCsv =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            uri?.let { exportSongs(it) }
        }
    private val createHeadsetCsv =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            uri?.let { exportHeadset(it) }
        }
    private val openGenresCsv =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { importGenres(it) }
        }
    private val openHeadsetCsv =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { importHeadset(it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.btnExportSongs.setOnClickListener { createSongsCsv.launch("music-in-time-songs.csv") }
        binding.btnExportHeadset.setOnClickListener { createHeadsetCsv.launch("music-in-time-headsets.csv") }
        binding.btnImportGenres.setOnClickListener { openGenresCsv.launch(CSV_MIME_TYPES) }
        binding.btnImportHeadset.setOnClickListener { openHeadsetCsv.launch(CSV_MIME_TYPES) }
        binding.btnEditGenres.setOnClickListener {
            startActivity(android.content.Intent(this, com.musicintime.ui.genres.GenreEditorActivity::class.java))
        }
        binding.btnAddGenre.setOnClickListener { showAddGenreDialog() }
        binding.btnEditDeviceTags.setOnClickListener {
            startActivity(android.content.Intent(this, com.musicintime.ui.devices.DeviceTagEditorActivity::class.java))
        }
        binding.btnEditPlaces.setOnClickListener {
            startActivity(android.content.Intent(this, com.musicintime.ui.places.PlaceRulesActivity::class.java))
        }
        binding.btnCollections.setOnClickListener {
            startActivity(android.content.Intent(this, com.musicintime.ui.collections.CollectionsActivity::class.java))
        }
        binding.btnRefreshLibrary.setOnClickListener { refreshLibrary() }
        binding.btnDebug.setOnClickListener { startActivity(android.content.Intent(this, DebugActivity::class.java)) }

        bindWorkoutSettings()
        refreshStatus()
    }

    /**
     * Gym Workout Timer section. Each number is saved as soon as it's valid; an
     * invalid one shows an error and keeps the last saved value.
     */
    private fun bindWorkoutSettings() {
        val s = WorkoutSettingsStore.current
        fun number(
            til: com.google.android.material.textfield.TextInputLayout,
            et: android.widget.EditText,
            initial: Int,
            range: IntRange,
            apply: (WorkoutSettings, Int) -> WorkoutSettings,
        ) {
            et.setText(initial.toString())
            et.doAfterTextChanged { text ->
                val v = WorkoutSettings.parse(text, range)
                til.error = if (v == null) "Enter ${range.first}–${range.last}" else null
                if (v != null) WorkoutSettingsStore.update(this) { apply(it, v) }
            }
        }
        number(binding.tilInterval, binding.etInterval, s.intervalSec, WorkoutSettings.INTERVAL_RANGE) { w, v -> w.copy(intervalSec = v) }
        number(binding.tilWorkout, binding.etWorkout, s.workoutSec, WorkoutSettings.WORKOUT_RANGE) { w, v -> w.copy(workoutSec = v) }
        number(binding.tilPreparation, binding.etPreparation, s.preparationSec, WorkoutSettings.PREPARATION_RANGE) { w, v -> w.copy(preparationSec = v) }
        number(binding.tilStartBell, binding.etStartBell, s.startBellSec, WorkoutSettings.BELL_RANGE) { w, v -> w.copy(startBellSec = v) }
        number(binding.tilFinishBell, binding.etFinishBell, s.finishBellSec, WorkoutSettings.BELL_RANGE) { w, v -> w.copy(finishBellSec = v) }

        number(binding.tilCountdown, binding.etCountdown, s.countdownBeeps, WorkoutSettings.COUNTDOWN_RANGE) { w, v -> w.copy(countdownBeeps = v) }

        fun volumeLabel(v: Int) { binding.tvBellVolume.text = "Bell Volume: $v%" }
        binding.sliderBellVolume.value = (s.bellVolumePct / 5 * 5).toFloat()
        volumeLabel(s.bellVolumePct)
        binding.sliderBellVolume.addOnChangeListener { _, value, fromUser ->
            volumeLabel(value.toInt())
            if (fromUser) WorkoutSettingsStore.update(this) { it.copy(bellVolumePct = value.toInt()) }
        }
        fun musicSlider(
            slider: com.google.android.material.slider.Slider,
            label: android.widget.TextView,
            title: String,
            initial: Int,
            apply: (WorkoutSettings, Int) -> WorkoutSettings,
        ) {
            slider.value = (initial / 5 * 5).toFloat()
            label.text = "$title: $initial%"
            slider.addOnChangeListener { _, value, fromUser ->
                label.text = "$title: ${value.toInt()}%"
                if (fromUser) WorkoutSettingsStore.update(this) { apply(it, value.toInt()) }
            }
        }
        musicSlider(binding.sliderWorkoutMusic, binding.tvWorkoutMusic, "Music volume during workout", s.workoutMusicPct) { w, v -> w.copy(workoutMusicPct = v) }
        musicSlider(binding.sliderRestMusic, binding.tvRestMusic, "Music volume during rest", s.restMusicPct) { w, v -> w.copy(restMusicPct = v) }

        binding.btnAddWidget.setOnClickListener {
            val mgr = android.appwidget.AppWidgetManager.getInstance(this)
            val ok = mgr.isRequestPinAppWidgetSupported && mgr.requestPinAppWidget(
                android.content.ComponentName(this, com.musicintime.workout.WorkoutTimerWidget::class.java), null, null,
            )
            if (!ok) toast("Your launcher can't add it from here — long-press the home screen → Widgets → Music in Time")
        }

        binding.btnWorkoutLog.setOnClickListener { com.musicintime.ui.workoutlog.WorkoutLogActivity.open(this) }

        binding.btnTestStartBell.setOnClickListener { WorkoutTimer.testBell(Bell.START) }
        binding.btnTestFinishBell.setOnClickListener { WorkoutTimer.testBell(Bell.FINISH) }

        binding.switchKeepScreenOn.isChecked = s.keepScreenOn
        binding.switchKeepScreenOn.setOnCheckedChangeListener { _, checked ->
            WorkoutSettingsStore.update(this) { it.copy(keepScreenOn = checked) }
        }

        binding.switchWakeCountdown.isChecked = s.wakeForCountdown
        binding.switchWakeCountdown.setOnCheckedChangeListener { _, checked ->
            WorkoutSettingsStore.update(this) { it.copy(wakeForCountdown = checked) }
            if (checked) offerFullScreenPermission()
        }

        binding.switchPauseWithMusic.isChecked = s.pauseWithMusic
        binding.switchPauseWithMusic.setOnCheckedChangeListener { _, checked ->
            WorkoutSettingsStore.update(this) { it.copy(pauseWithMusic = checked) }
        }

        binding.switchVolumeButtons.isChecked = s.volumeButtons
        binding.switchVolumeButtons.setOnCheckedChangeListener { _, checked ->
            WorkoutSettingsStore.update(this) { it.copy(volumeButtons = checked) }
        }
    }

    /** Android 14+ can switch off "full screen notifications" per app; without it the lock screen just lights up. */
    private fun offerFullScreenPermission() {
        if (android.os.Build.VERSION.SDK_INT < 34) return
        val nm = getSystemService(android.app.NotificationManager::class.java)
        if (nm.canUseFullScreenIntent()) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Allow the countdown screen")
            .setMessage("To show the big countdown over the lock screen, allow full-screen notifications for Music in Time. Without it the screen still turns on, showing the lock screen with the timer notification.")
            .setPositiveButton("Open settings") { _, _ ->
                runCatching {
                    startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                            .setData(android.net.Uri.parse("package:$packageName")),
                    )
                }
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun toast(msg: String) {
        Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).show()
        refreshStatus()
    }

    private fun exportSongs(uri: Uri) = lifecycleScope.launch {
        val n = runCatching {
            withContext(Dispatchers.IO) {
                contentResolver.openOutputStream(uri)!!.use { CsvExport.exportSongs(this@SettingsActivity, it) }
            }
        }
        n.fold({ toast("Exported $it songs (library cache refreshed)") }, { toast("Export failed: ${it.message}") })
        refreshGenreShortcuts()
    }

    private fun exportHeadset(uri: Uri) = lifecycleScope.launch {
        val n = runCatching {
            withContext(Dispatchers.IO) {
                contentResolver.openOutputStream(uri)!!.use { CsvExport.exportHeadsetTied(this@SettingsActivity, it) }
            }
        }
        n.fold({ toast("Exported $it device playlists") }, { toast("Export failed: ${it.message}") })
    }

    private fun importGenres(uri: Uri) = lifecycleScope.launch {
        val r = runCatching {
            withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)!!.use { CsvImport.importGenres(this@SettingsActivity, it) }
            }
        }
        r.fold({ toast(it.summary) }, { toast("Import failed: ${it.message}") })
        refreshGenreShortcuts()
    }

    private fun importHeadset(uri: Uri) = lifecycleScope.launch {
        val r = runCatching {
            withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)!!.use { CsvImport.importHeadsetTied(this@SettingsActivity, it) }
            }
        }
        r.fold({ res ->
            val extra = if (res.pendingDeviceNames.isNotEmpty()) {
                "\nNo paired device named ${res.pendingDeviceNames.joinToString(", ")} yet — will link automatically once it connects."
            } else {
                ""
            }
            toast(res.summary + extra)
        }, { toast("Import failed: ${it.message}") })
    }

    /**
     * Pre-creates a genre name (see [[Genre]]) so it's selectable everywhere a
     * genre picker shows up — song genre, device tags, GPS place rules — before
     * any song actually uses it.
     */
    private fun showAddGenreDialog() {
        val input = EditText(this).apply {
            hint = "Genre name"
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Add genre")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        AppDatabase.get(this@SettingsActivity).genreDao().upsert(Genre(name))
                    }
                    toast("Added genre \"$name\"")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshLibrary() = lifecycleScope.launch {
        val n = runCatching {
            withContext(Dispatchers.IO) {
                val db = AppDatabase.get(this@SettingsActivity)
                val count = MediaLibrary.refresh(this@SettingsActivity, db)
                PlaylistRepair.run(this@SettingsActivity, db)
                count
            }
        }
        n.fold({ toast("Library cache: $it songs") }, { toast("Refresh failed: ${it.message}") })
        refreshGenreShortcuts()
    }

    private fun refreshGenreShortcuts() = lifecycleScope.launch {
        runCatching {
            withContext(Dispatchers.IO) {
                GenreShortcuts.refresh(this@SettingsActivity, AppDatabase.get(this@SettingsActivity))
            }
        }
    }

    private fun refreshStatus() = lifecycleScope.launch {
        val text = withContext(Dispatchers.IO) {
            val db = AppDatabase.get(this@SettingsActivity)
            val songs = db.librarySongDao().count()
            val devices = db.btDeviceDao().all().size
            val states = db.playbackStateDao().all().size
            "library songs: $songs\nbt device mappings: $devices\nsaved playback states: $states"
        }
        binding.statusText.text = text
    }

    companion object {
        // Show CSV / text files (not audio), while still catching CSVs that file
        // managers mislabel as ms-excel / octet-stream.
        private val CSV_MIME_TYPES = arrayOf(
            "text/csv",
            "text/comma-separated-values",
            "text/plain",
            "application/csv",
            "application/vnd.ms-excel",
            "application/octet-stream",
        )
    }
}
