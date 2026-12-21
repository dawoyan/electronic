package com.musicintime.ui.nowplaying

import android.app.Activity
import android.content.ComponentName
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.musicintime.R
import com.musicintime.data.AppDatabase
import com.musicintime.data.DEFAULT_BT_MAC
import com.musicintime.data.LibrarySong
import com.musicintime.data.PlaylistEntry
import com.musicintime.databinding.FragmentNowPlayingBinding
import com.musicintime.playback.AppState
import com.musicintime.playback.FileDelete
import com.musicintime.playback.QueueEditor
import com.musicintime.playback.SongGenre
import com.musicintime.service.PlaybackService
import com.musicintime.workout.TimerState
import com.musicintime.workout.WorkoutTimer
import com.musicintime.workout.formatRemaining
import com.musicintime.workout.phaseLabel
import com.musicintime.ui.showAddToCollectionDialog
import com.musicintime.ui.showGenreDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NowPlayingFragment : Fragment() {

    private var _binding: FragmentNowPlayingBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: QueueAdapter
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private var entries: List<PlaylistEntry> = emptyList()
    private var library: Map<String, LibrarySong> = emptyMap()
    private var currentMediaId: String? = null
    private var playlistJob: Job? = null
    private var lastArtPath: String? = null
    private var currentCategory: String? = null
    private var itemTouchHelper: ItemTouchHelper? = null
    private var pendingDeletePath: String? = null

    private val deleteFileLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val path = pendingDeletePath
        pendingDeletePath = null
        if (path == null) return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            viewLifecycleOwner.lifecycleScope.launch {
                FileDelete.cleanUpDb(requireContext(), path)
                Snackbar.make(binding.root, "Deleted from phone", Snackbar.LENGTH_SHORT).show()
            }
        } else {
            Snackbar.make(binding.root, "Delete cancelled", Snackbar.LENGTH_SHORT).show()
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            currentMediaId = mediaItem?.mediaId
            render()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = updatePlayPause()
        override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) = render()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentNowPlayingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = QueueAdapter(
            scope = viewLifecycleOwner.lifecycleScope,
            onRowClick = { row -> playFromQueue(row) },
            onRowLongClick = { row -> showRowMenu(row) },
            onStartDrag = { vh -> itemTouchHelper?.startDrag(vh) },
        )
        binding.queueList.layoutManager = LinearLayoutManager(requireContext())
        binding.queueList.adapter = adapter
        attachItemTouchHelper()

        binding.btnPlayPause.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (c.isPlaying) c.pause() else c.play()
        }
        binding.btnHeart.setOnClickListener { rateCurrentTrack(1) }
        binding.btnPoop.setOnClickListener { rateCurrentTrack(-1) }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppState.active.collectLatest { active ->
                    bindActive(active)
                }
            }
        }

        // Gym timer: never touches playback — enabling/disabling leaves the music alone.
        binding.btnWorkoutToggle.setOnClickListener {
            val wasOn = WorkoutTimer.isEnabled
            WorkoutTimer.toggle()
            if (!wasOn && com.musicintime.workout.WorkoutSettingsStore.current.keepScreenOn) {
                com.musicintime.workout.CountdownActivity.open(requireContext())
            }
        }
        // Tap the countdown row → big high-contrast timer screen (while the timer is on).
        binding.workoutRowMain.setOnClickListener {
            if (WorkoutTimer.isEnabled) com.musicintime.workout.CountdownActivity.open(requireContext())
        }
        binding.workoutRowMain.setOnLongClickListener {
            startActivity(android.content.Intent(requireContext(), com.musicintime.ui.settings.SettingsActivity::class.java))
            true
        }
        binding.btnWorkoutPause.setOnClickListener { WorkoutTimer.togglePause() }
        binding.btnResetSets.setOnClickListener {
            val cleared = WorkoutTimer.resetSets()
            Snackbar.make(binding.root, "Sets reset ($cleared cleared)", Snackbar.LENGTH_LONG)
                .setAction("Undo") { WorkoutTimer.undoResetSets() }
                .show()
        }
        binding.workoutBar.setOnLongClickListener {
            startActivity(android.content.Intent(requireContext(), com.musicintime.ui.settings.SettingsActivity::class.java))
            true
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                WorkoutTimer.state.collect { bindWorkout(it) }
            }
        }
    }

    private fun bindWorkout(st: TimerState) {
        val b = _binding ?: return
        b.workoutDot.backgroundTintList = android.content.res.ColorStateList.valueOf(
            when {
                !st.enabled -> 0xFF9E9E9E.toInt() // grey: off
                st.paused -> 0xFFF9A825.toInt()   // amber: paused
                else -> 0xFF2E7D32.toInt()        // green: running
            },
        )
        b.workoutPhase.text = if (!st.enabled) "Gym timer" else phaseLabel(st.phase)
        b.workoutSets.text = when {
            st.paused -> "Paused · ${st.setsDone} " + if (st.setsDone == 1) "set" else "sets"
            !st.enabled && st.setsDone > 0 -> "Last time: " + com.musicintime.workout.CountdownActivity.setsText(st.setsDone)
            else -> com.musicintime.workout.CountdownActivity.setsText(st.setsDone)
        }
        b.btnResetSets.visibility = if (st.enabled || st.setsDone > 0) View.VISIBLE else View.GONE
        b.btnWorkoutPause.visibility = if (st.enabled) View.VISIBLE else View.GONE
        b.btnWorkoutPause.setIconResource(if (st.paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
        b.workoutTime.text = formatRemaining(if (st.enabled) st.remainingMs else st.idleMs)
        b.btnWorkoutToggle.text = if (st.enabled) "ON" else "OFF"
        b.btnWorkoutToggle.contentDescription = if (st.enabled) "Workout timer on — tap to turn off" else "Workout timer off — tap to turn on"
    }

    private fun bindActive(active: AppState.Active?) {
        // Show the queue that "Add" targets: the connected device's queue, or the
        // default/unknown queue whenever nothing is connected. (A disconnected
        // device's saved position still resumes on reconnect.)
        val connected = active?.connected == true
        val mac = if (connected) active!!.mac else DEFAULT_BT_MAC
        binding.deviceLabel.text = when {
            connected -> buildString {
                append(active!!.name)
                active.category?.let { append(" · ").append(it) }
            }
            active != null -> "Default queue · last: ${active.name} (not connected)"
            else -> "Default queue · ${getString(R.string.not_connected)}"
        }

        playlistJob?.cancel()
        playlistJob = viewLifecycleOwner.lifecycleScope.launch {
            val db = AppDatabase.get(requireContext())
            db.playlistDao().forDeviceFlow(mac).collectLatest { list ->
                library = withContext(Dispatchers.IO) {
                    db.librarySongDao().all().associateBy { it.filePath }
                }
                // A category is only ever set by a genre/artist selection (see
                // PlaybackService.playFilter) — show it once, big, above the queue
                // instead of repeating it on every row.
                currentCategory = withContext(Dispatchers.IO) {
                    db.btDeviceDao().byMac(mac)?.category?.takeIf { it.isNotBlank() }
                }
                binding.selectionHeader.text = currentCategory
                binding.selectionHeader.visibility = if (currentCategory != null) View.VISIBLE else View.GONE
                entries = list
                render()
            }
        }
    }

    private fun render() {
        val b = _binding ?: return
        val currentIdx = entries.indexOfFirst { it.filePath == currentMediaId }
        val rows = entries.mapIndexed { i, e ->
            val song = library[e.filePath]
            // Don't repeat the genre/artist per row when it's the same for the whole
            // queue — it's already shown once in the selection header.
            val parts = listOfNotNull(
                song?.artist?.takeIf { it != currentCategory },
                song?.genre?.takeIf { it != currentCategory },
            )
            QueueRow(
                filePath = e.filePath,
                position = i,
                title = song?.title ?: com.musicintime.playback.MediaUri.displayName(e.filePath),
                subtitle = parts.joinToString(" · "),
                isCurrent = e.filePath == currentMediaId,
                isPlayed = currentIdx >= 0 && i < currentIdx,
                rating = song?.rating ?: 0,
            )
        }
        adapter.submitList(rows)

        val meta = controller?.mediaMetadata
        val current = rows.firstOrNull { it.isCurrent }
        b.trackTitle.text = meta?.title
            ?: current?.title
            ?: getString(R.string.nothing_playing)
        b.trackArtist.text = meta?.artist ?: library[currentMediaId]?.artist ?: ""
        updatePlayPause()
        updateRatingButtons(library[currentMediaId]?.rating ?: 0)
        loadHeaderArt()
    }

    private fun updateRatingButtons(rating: Int) {
        val b = _binding ?: return
        b.btnHeart.text = if (rating == 1) "❤" else "🤍"
        b.btnHeart.alpha = if (rating == 1) 1f else 0.6f
        b.btnPoop.alpha = if (rating == -1) 1f else 0.35f
    }

    /**
     * Rate the currently playing track. Updates the ❤/💩 badge (header + this
     * song's row) immediately, but deliberately does **not** reorder the queue
     * right now — reordering a queue that's actively being played turned out to
     * replay already-played songs (a rated song could jump from the "already
     * played" part of the queue into the "upcoming" part, so the next auto-advance
     * played it again). Rating-based grouping is applied fresh the next time this
     * queue is (re)built instead — see QueueEditor.applyBaseOrder in
     * PlaybackService.playFilter — which never has an "already played" boundary to
     * disturb since it's starting from track 0.
     */
    private fun rateCurrentTrack(target: Int) {
        val path = currentMediaId ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val newRating = withContext(Dispatchers.IO) {
                val dao = AppDatabase.get(requireContext()).librarySongDao()
                val current = dao.byPath(path)?.rating ?: 0
                val next = if (current == target) 0 else target
                dao.setRating(path, next)
                next
            }
            library = withContext(Dispatchers.IO) {
                AppDatabase.get(requireContext()).librarySongDao().all().associateBy { it.filePath }
            }
            updateRatingButtons(newRating)
            render()
            val msg = when (newRating) {
                1 -> "Liked"
                -1 -> "Disliked"
                else -> "Rating cleared"
            }
            Snackbar.make(binding.root, msg, Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun loadHeaderArt() {
        val b = _binding ?: return
        val path = currentMediaId
        if (path == lastArtPath) return
        lastArtPath = path
        b.art.setImageResource(R.drawable.ic_notification)
        if (path == null) return
        viewLifecycleOwner.lifecycleScope.launch {
            val bmp = com.musicintime.playback.AlbumArt.load(requireContext(), path)
            if (_binding != null && lastArtPath == path && bmp != null) b.art.setImageBitmap(bmp)
        }
    }

    private fun updatePlayPause() {
        val playing = controller?.isPlaying == true
        binding.btnPlayPause.setImageResource(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
        )
    }

    /** Swipe-left-to-delete (unchanged) plus drag-to-reorder via each row's handle. */
    private fun attachItemTouchHelper() {
        val cb = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.LEFT,
        ) {
            // Drag only starts from the explicit handle (QueueAdapter.onStartDrag) —
            // a long-press on the row already opens the row menu.
            override fun isLongPressDragEnabled() = false

            override fun onMove(
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder,
            ): Boolean {
                val from = vh.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                adapter.moveItem(from, to)
                return true
            }

            override fun onChildDraw(
                c: android.graphics.Canvas,
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean,
            ) {
                (vh as? QueueAdapter.VH)?.binding?.swipeBg?.visibility =
                    if (dX < 0) View.VISIBLE else View.INVISIBLE
                super.onChildDraw(c, rv, vh, dX, dY, actionState, isCurrentlyActive)
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                val row = adapter.rowAt(pos) ?: return
                deleteEntry(currentQueueMac(), row.filePath)
            }

            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                persistDragOrder()
            }
        }
        itemTouchHelper = ItemTouchHelper(cb).also { it.attachToRecyclerView(binding.queueList) }
    }

    /**
     * Called once a drag gesture ends (clearView fires on every touch release, drag
     * or not — the order comparison makes this a no-op unless something actually
     * moved). Persists the row order the user dragged into place, then nudges the
     * live player to match (same non-interrupting sync as a rating re-sort).
     */
    private fun persistDragOrder() {
        val newOrder = adapter.currentList.map { it.filePath }
        val oldOrder = entries.map { it.filePath }
        if (newOrder == oldOrder || newOrder.size != oldOrder.size) return
        val mac = currentQueueMac()
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                AppDatabase.get(requireContext()).playlistDao().replaceDevice(mac, newOrder)
            }
            PlaybackService.syncQueueOrder(requireContext(), mac, newOrder)
        }
    }

    private fun deleteEntry(mac: String, filePath: String) {
        val ctx = requireContext().applicationContext
        // Playing a collection → removing a song from the queue removes it from
        // that collection too, so it doesn't come back next time it's played.
        val collectionId = AppState.active.value?.collectionId
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val db = AppDatabase.get(ctx)
                db.playlistDao().delete(mac, filePath)
                if (collectionId != null) db.collectionDao().removeSong(collectionId, filePath)
            }
            PlaybackService.removeFromLive(ctx, filePath, mac)
        }
    }

    private fun currentQueueMac(): String {
        val a = AppState.active.value
        return if (a?.connected == true) a.mac else DEFAULT_BT_MAC
    }

    /**
     * Tap a queue row → jump to that track. Finds the tapped song **by its file
     * path (identity) in the live player's own timeline**, never by assuming the
     * player's item order still matches `entries`' order — a ❤/💩 re-sort (or any
     * other DB-only reorder) changes `entries` without reloading an
     * already-playing controller, so trusting positions there played the wrong
     * song.
     */
    private fun playFromQueue(row: QueueRow) {
        val c = controller
        if (c != null && c.mediaItemCount > 0) {
            val liveIndex = (0 until c.mediaItemCount).firstOrNull { i ->
                c.getMediaItemAt(i).mediaId == row.filePath
            }
            if (liveIndex != null) {
                c.seekTo(liveIndex, 0)
                c.play()
                return
            }
        }
        val idx = entries.indexOfFirst { it.filePath == row.filePath }
        if (idx < 0) return
        PlaybackService.playQueueAt(requireContext(), currentQueueMac(), idx)
    }

    /** Long-press a queue row. */
    private fun showRowMenu(row: QueueRow) {
        val ctx = context ?: return
        MaterialAlertDialogBuilder(ctx)
            .setTitle(row.title)
            .setItems(
                arrayOf(
                    getString(R.string.set_genre),
                    getString(R.string.add_to_collection),
                    getString(R.string.remove_from_queue),
                    getString(R.string.delete_from_device),
                ),
            ) { _, which ->
                when (which) {
                    0 -> setRowGenre(row)
                    1 -> addRowToCollection(row)
                    2 -> deleteEntry(currentQueueMac(), row.filePath)
                    3 -> confirmDeleteFromDevice(row.filePath, row.title)
                }
            }
            .show()
    }

    private fun addRowToCollection(row: QueueRow) {
        val ctx = context ?: return
        showAddToCollectionDialog(ctx, viewLifecycleOwner.lifecycleScope, row.filePath, row.title) { name ->
            Snackbar.make(binding.root, "Added to \"$name\"", Snackbar.LENGTH_SHORT).show()
        }
    }

    /**
     * Permanently deletes the audio file from the phone (not just this app's
     * queue/library rows) — a real, irreversible action, so this always confirms
     * first. On Android 11+, deleting a MediaStore item needs the system's own
     * confirmation dialog too ([deleteFileLauncher]); below that, deletion happens
     * immediately once the user confirms here.
     */
    private fun confirmDeleteFromDevice(filePath: String, title: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.delete_from_device))
            .setMessage(getString(R.string.delete_from_device_confirm, title))
            .setPositiveButton(getString(R.string.delete)) { _, _ -> startDeleteFromDevice(filePath) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startDeleteFromDevice(filePath: String) = viewLifecycleOwner.lifecycleScope.launch {
        val uri = withContext(Dispatchers.IO) { FileDelete.resolveUri(requireContext(), filePath) }
        if (FileDelete.needsSystemConfirmation(uri)) {
            pendingDeletePath = filePath
            val pi = MediaStore.createDeleteRequest(requireContext().contentResolver, listOf(uri))
            deleteFileLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } else {
            val ok = FileDelete.deleteDirect(requireContext(), filePath, uri)
            if (ok) {
                FileDelete.cleanUpDb(requireContext(), filePath)
                Snackbar.make(binding.root, "Deleted from phone", Snackbar.LENGTH_SHORT).show()
            } else {
                Snackbar.make(binding.root, "Couldn't delete the file", Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private fun setRowGenre(row: QueueRow) {
        viewLifecycleOwner.lifecycleScope.launch {
            val known = withContext(Dispatchers.IO) {
                com.musicintime.playback.SongGenre.allKnownGenres(requireContext())
            }
            val current = library[row.filePath]?.genre
            requireContext().showGenreDialog(row.title, current, known) { genre ->
                viewLifecycleOwner.lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        SongGenre.set(requireContext(), row.filePath, genre)
                    }
                    // refresh the local library map so the row's subtitle updates
                    library = withContext(Dispatchers.IO) {
                        AppDatabase.get(requireContext()).librarySongDao().all()
                            .associateBy { it.filePath }
                    }
                    render()
                    Snackbar.make(
                        binding.root,
                        if (genre == null) "Genre cleared" else "Genre set to $genre",
                        Snackbar.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    /**
     * Alternates each tap: "grouped" (liked songs stay on top, shuffled only within
     * their rating tier) then "full" (every song shuffled together, ratings
     * ignored) — see QueueEditor.shuffle. Re-syncs the live player's upcoming order
     * to match, same non-interrupting approach as a rating re-sort, instead of
     * reloading the queue from scratch.
     */
    fun shuffleQueue() {
        val b = _binding ?: return
        val mac = currentQueueMac()
        viewLifecycleOwner.lifecycleScope.launch {
            val (n, grouped) = withContext(Dispatchers.IO) {
                QueueEditor.shuffle(requireContext(), mac)
            }
            if (n < 2) {
                Snackbar.make(b.root, "Nothing to shuffle", Snackbar.LENGTH_SHORT).show()
                return@launch
            }
            AppState.active.value?.ruleId?.let { QueueEditor.rememberRuleShuffle(requireContext(), it, grouped) }
            if ((controller?.mediaItemCount ?: 0) > 0) {
                val newOrder = withContext(Dispatchers.IO) {
                    AppDatabase.get(requireContext()).playlistDao().forDevice(mac).map { it.filePath }
                }
                PlaybackService.syncQueueOrder(requireContext(), mac, newOrder)
            }
            val mode = if (grouped) "liked on top" else "full"
            Snackbar.make(b.root, "Shuffled $n songs ($mode)", Snackbar.LENGTH_SHORT).show()
        }
    }

    /** Sorts once and persists that exact queue order for future sessions. */
    fun sortQueueByDateDescending() {
        val b = _binding ?: return
        val mac = currentQueueMac()
        viewLifecycleOwner.lifecycleScope.launch {
            val paths = withContext(Dispatchers.IO) {
                QueueEditor.sortByDateDescending(requireContext(), mac)
            }
            if (paths.size < 2) {
                Snackbar.make(b.root, "Nothing to sort", Snackbar.LENGTH_SHORT).show()
                return@launch
            }
            PlaybackService.syncQueueOrder(requireContext(), mac, paths)
            Snackbar.make(b.root, "Saved newest-first playlist order", Snackbar.LENGTH_SHORT).show()
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(
            requireContext(),
            ComponentName(requireContext(), PlaybackService::class.java),
        )
        val future = MediaController.Builder(requireContext(), token).buildAsync()
        controllerFuture = future
        future.addListener({
            controller = runCatching { future.get() }.getOrNull()?.also {
                it.addListener(playerListener)
                currentMediaId = it.currentMediaItem?.mediaId
            }
            render()
        }, MoreExecutors.directExecutor())
    }

    override fun onStop() {
        super.onStop()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        controllerFuture = null
    }

    override fun onDestroyView() {
        super.onDestroyView()
        playlistJob = null
        _binding = null
    }
}
