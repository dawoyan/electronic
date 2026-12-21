package com.musicintime.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.snackbar.Snackbar
import com.musicintime.R
import com.musicintime.context.AutoMode
import com.musicintime.context.ContextMonitor
import com.musicintime.service.BtSync
import com.musicintime.databinding.ActivityMainBinding
import com.musicintime.playback.AppState
import com.musicintime.playback.GenreShortcuts
import com.musicintime.service.PlaybackService
import com.musicintime.ui.addfolder.FolderPickerActivity
import com.musicintime.ui.nowplaying.NowPlayingFragment
import com.musicintime.ui.pick.FilterListActivity
import com.musicintime.ui.pick.LibraryPickerActivity
import com.musicintime.ui.settings.SettingsActivity
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val requestPerms = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { /* best effort; features degrade gracefully */ }

    private val pickFolder = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            FolderPickerActivity.start(this, uri, AppState.addTargetMac(), AppState.active.value?.collectionId)
        }
    }

    // "Auto (place/speed)" menu toggle: foreground location first, then — only if
    // that was granted, and only on API 29+ where it's a thing — background
    // location, which the OS requires as a separate, subsequent request.
    private val requestAutoForegroundLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted && !ContextMonitor.hasBackgroundLocation(this) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            requestAutoBackgroundLocation.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            finishEnablingAutoMode()
        }
    }
    private val requestAutoBackgroundLocation = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { finishEnablingAutoMode() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyMainInsets()

        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_settings -> {
                    startActivity(Intent(this, SettingsActivity::class.java)); true
                }
                R.id.action_workout_log -> { com.musicintime.ui.workoutlog.WorkoutLogActivity.open(this); true }
                R.id.action_genres -> { FilterListActivity.genres(this); true }
                R.id.action_artists -> { FilterListActivity.artists(this); true }
                R.id.action_search_songs -> {
                    startActivity(Intent(this, com.musicintime.ui.genres.GenreEditorActivity::class.java)); true
                }
                R.id.action_collections -> { FilterListActivity.collections(this); true }
                R.id.action_shuffle -> {
                    (supportFragmentManager.findFragmentById(R.id.nav_host) as? NowPlayingFragment)
                        ?.shuffleQueue()
                    true
                }
                R.id.action_sort_date_desc -> {
                    (supportFragmentManager.findFragmentById(R.id.nav_host) as? NowPlayingFragment)
                        ?.sortQueueByDateDescending()
                    true
                }
                R.id.action_auto -> { toggleAutoMode(); true }
                R.id.action_where -> { showWhereAmI(); true }
                else -> false
            }
        }
        binding.fabAdd.setOnClickListener { showAddChooser() }

        requestRuntimePermissions()
        BatteryOptimizationHelper.maybePrompt(this)
        handleGenreShortcut(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AutoMode.enabled.collectLatest { updateAutoMenuItem(it) }
            }
        }
        // Gym timer on + "Keep the screen on" → the app screen doesn't sleep either.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                kotlinx.coroutines.flow.combine(
                    com.musicintime.workout.WorkoutTimer.state,
                    com.musicintime.workout.WorkoutSettingsStore.settings,
                ) { st, s -> st.enabled && s.keepScreenOn }
                    .collect { on ->
                        if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
            }
        }
    }

    /**
     * Volume Button Control while the app is on screen (works whether or not music is
     * playing). In the background/lock screen the media session does it instead — see
     * service.VolumeKeyPlayer.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val on = com.musicintime.workout.WorkoutSettingsStore.current.volumeButtons
        if (com.musicintime.workout.VolumeKeyControl.onKeyEvent(
                event.keyCode, event.action, event.repeatCount, on, com.musicintime.workout.WorkoutTimer,
                com.musicintime.workout.WorkoutTimer.musicKeys,
            )
        ) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        // The BT receiver only hears a connection as it happens; a device that was
        // already connected (before install/update/permission, or while the process
        // was dead) is picked up here. Places are checked here too, which is what
        // makes Auto work with "Allow only while using the app".
        BtSync.check(this)
        if (AutoMode.isEnabled(this)) {
            lifecycleScope.launch { runCatching { ContextMonitor.checkNow(this@MainActivity) } }
        }
    }

    private fun showWhereAmI() {
        if (!ContextMonitor.hasLocationPermission(this)) {
            Snackbar.make(binding.root, getString(R.string.place_no_permission), Snackbar.LENGTH_LONG)
                .setAction(R.string.open_settings) { openAppSettings() }.show()
            return
        }
        lifecycleScope.launch {
            val here = runCatching { ContextMonitor.checkNow(this@MainActivity) }.getOrNull()
            val msg = when {
                here == null -> getString(R.string.place_no_fix)
                here.place != null -> getString(R.string.place_here, here.place.name, here.accuracyM.toInt())
                here.distanceM == null -> getString(R.string.place_no_places)
                else -> getString(R.string.place_none, here.distanceM.toInt(), here.accuracyM.toInt())
            }
            Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).show()
        }
    }

    private fun openAppSettings() {
        startActivity(
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.fromParts("package", packageName, null)),
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleGenreShortcut(intent)
    }

    private fun applyMainInsets() {
        val fabBaseMargin = binding.fabAdd.marginBottomPx
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, wi ->
            val bars = wi.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout(),
            )
            binding.root.setPadding(bars.left, 0, bars.right, 0)
            binding.appBar.setPadding(0, bars.top, 0, 0)
            (binding.fabAdd.layoutParams as android.view.ViewGroup.MarginLayoutParams).also {
                it.bottomMargin = fabBaseMargin + bars.bottom
                binding.fabAdd.layoutParams = it
            }
            binding.navHost.setPadding(0, 0, 0, bars.bottom)
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
    }

    /** Launcher long-press → "Play <genre>" / "Play <artist>" shortcut. */
    private fun handleGenreShortcut(intent: Intent?) {
        when (intent?.action) {
            ACTION_PLAY_GENRE -> {
                val genre = intent.getStringExtra(EXTRA_GENRE) ?: return
                intent.action = null
                runCatching { ShortcutManagerCompat.reportShortcutUsed(this, "genre:$genre") }
                PlaybackService.playGenre(this, genre)
                Snackbar.make(binding.root, "Playing $genre", Snackbar.LENGTH_LONG).show()
            }
            ACTION_PLAY_ARTIST -> {
                val artist = intent.getStringExtra(EXTRA_ARTIST) ?: return
                intent.action = null
                runCatching { ShortcutManagerCompat.reportShortcutUsed(this, "artist:$artist") }
                PlaybackService.playArtist(this, artist)
                Snackbar.make(binding.root, "Playing $artist", Snackbar.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Turns GPS place/speed auto-context ([[AutoMode]]) on or off. Turning it off
     * is immediate. Turning it on requests location permission first (foreground,
     * then background on API 29+) — [[finishEnablingAutoMode]] only actually
     * flips the switch once that's settled, whatever the outcome.
     */
    private fun toggleAutoMode() {
        if (AutoMode.isEnabled(this)) {
            AutoMode.setEnabled(this, false)
            lifecycleScope.launch { ContextMonitor.refresh(this@MainActivity) }
            Snackbar.make(binding.root, getString(R.string.auto_disabled_toast), Snackbar.LENGTH_SHORT).show()
        } else {
            requestAutoForegroundLocation.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        }
    }

    private fun finishEnablingAutoMode() {
        if (ContextMonitor.hasLocationPermission(this)) {
            AutoMode.setEnabled(this, true)
            lifecycleScope.launch {
                ContextMonitor.refresh(this@MainActivity)
                runCatching { ContextMonitor.checkNow(this@MainActivity, force = true) }
            }
            if (ContextMonitor.hasBackgroundLocation(this)) {
                Snackbar.make(binding.root, getString(R.string.auto_enabled_toast), Snackbar.LENGTH_LONG).show()
            } else {
                Snackbar.make(binding.root, getString(R.string.auto_foreground_only), 8000)
                    .setAction(R.string.open_settings) { openAppSettings() }.show()
            }
        } else {
            Snackbar.make(binding.root, getString(R.string.auto_needs_permission), Snackbar.LENGTH_LONG)
                .setAction(R.string.open_settings) { openAppSettings() }.show()
        }
    }

    private fun updateAutoMenuItem(on: Boolean) {
        binding.toolbar.menu.findItem(R.id.action_auto)?.title =
            getString(if (on) R.string.auto_on else R.string.auto_off)
    }

    private fun requestRuntimePermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.READ_MEDIA_AUDIO
            perms += Manifest.permission.POST_NOTIFICATIONS
        } else {
            perms += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) {
            perms += Manifest.permission.ACCESS_FINE_LOCATION
        }
        requestPerms.launch(perms.toTypedArray())
    }

    /**
     * "+" add. When the currently playing selection is a Collection (see
     * [[AppState.Active.collectionId]]), whatever gets picked here is tagged into
     * that collection too, not just appended to the live queue — the collection
     * grows as you add to what's playing, same as "+" already does for the queue.
     */
    private fun showAddChooser() {
        val mac = AppState.addTargetMac()
        val active = AppState.active.value
        val collectionId = active?.collectionId
        val title = if (collectionId != null) {
            getString(R.string.add_to_playing_collection, active.category ?: "")
        } else {
            getString(R.string.add_songs)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(
                arrayOf(getString(R.string.from_library), getString(R.string.add_folder)),
            ) { _, which ->
                when (which) {
                    0 -> LibraryPickerActivity.start(this, mac, collectionId)
                    1 -> pickFolder.launch(null)
                }
            }
            .show()
    }

    companion object {
        const val ACTION_PLAY_GENRE = "com.musicintime.action.PLAY_GENRE"
        const val ACTION_PLAY_ARTIST = "com.musicintime.action.PLAY_ARTIST"
        const val EXTRA_GENRE = "genre"
        const val EXTRA_ARTIST = "artist"
    }
}
