package com.musicintime.ui.genres

import android.app.Activity
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.musicintime.R
import com.musicintime.ui.showAddToCollectionDialog
import com.musicintime.ui.showGenreDialog
import com.musicintime.data.AppDatabase
import com.musicintime.databinding.ActivityGenreEditorBinding
import com.musicintime.databinding.ItemGenreEditBinding
import com.musicintime.playback.FileDelete
import com.musicintime.playback.GenreShortcuts
import com.musicintime.playback.SongGenre
import com.musicintime.playback.SongPreview
import com.musicintime.ui.applySystemBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Set / clear / bulk-map the genre of each library song, in-app. */
class GenreEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGenreEditorBinding
    private lateinit var adapter: Adapter
    private var knownGenres: List<String> = emptyList()
    private var pendingDeletePath: String? = null

    private val deleteFileLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val path = pendingDeletePath
        pendingDeletePath = null
        if (path == null) return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            lifecycleScope.launch {
                FileDelete.cleanUpDb(this@GenreEditorActivity, path)
                adapter.removePath(path)
                Snackbar.make(binding.root, "Deleted from phone", Snackbar.LENGTH_SHORT).show()
            }
        } else {
            Snackbar.make(binding.root, "Delete cancelled", Snackbar.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGenreEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = Adapter(
            onTap = { editOne(it) },
            onCheck = { updateBulkBar() },
            onLongPress = { showRowMenu(it) },
            onPreview = { SongPreview.toggle(this, it.path) },
        )
        // Redraw whichever rows changed when a preview starts or auto-stops.
        SongPreview.onStateChange = { adapter.notifyDataSetChanged() }
        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter
        binding.search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                adapter.filter(s?.toString().orEmpty()); updateBulkBar()
            }

            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        binding.btnBulk.setOnClickListener { editSelected() }
        binding.btnNoGenre.setOnClickListener {
            adapter.toggleNoGenreOnly()
            binding.btnNoGenre.isChecked = adapter.noGenreOnly
        }

        load()
    }

    private fun load() = lifecycleScope.launch {
        val (rows, genres) = withContext(Dispatchers.IO) {
            val dao = AppDatabase.get(this@GenreEditorActivity).librarySongDao()
            val songs = dao.all()
                .sortedWith(compareBy({ it.title ?: it.filePath.substringAfterLast('/') }, { it.filePath }))
                .map {
                    Row(
                        it.filePath,
                        it.title ?: it.filePath.substringAfterLast('/'),
                        it.artist ?: "",
                        it.genre,
                    )
                }
            songs to SongGenre.allKnownGenres(this@GenreEditorActivity)
        }
        knownGenres = genres
        adapter.submit(rows)
        val noGenreCount = rows.count { it.genre.isNullOrBlank() }
        binding.btnNoGenre.text = getString(R.string.no_genre_filter, noGenreCount)
        updateBulkBar()
    }

    /** A preview is a look-at-this-screen affordance — never leave it playing in the background. */
    override fun onStop() {
        super.onStop()
        SongPreview.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        SongPreview.onStateChange = null // the lambda holds this activity's adapter
    }

    private fun updateBulkBar() {
        val n = adapter.checkedCount()
        binding.btnBulk.visibility = if (n > 0) View.VISIBLE else View.GONE
        binding.btnBulk.text = "Set genre for $n song(s)"
    }

    private fun editOne(row: Row) = showGenreDialog(row.title, row.genre, knownGenres) { genre ->
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                AppDatabase.get(this@GenreEditorActivity).librarySongDao()
                    .updateGenre(row.path, genre)
            }
            row.genre = genre
            adapter.refreshRow(row)
            afterChange(1)
        }
    }

    private fun editSelected() {
        val chosen = adapter.checkedRows()
        if (chosen.isEmpty()) return
        showGenreDialog("${chosen.size} songs", chosen.firstOrNull()?.genre, knownGenres) { genre ->
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    AppDatabase.get(this@GenreEditorActivity).librarySongDao()
                        .updateGenres(chosen.map { it.path }, genre)
                }
                chosen.forEach { it.genre = genre; it.checked = false }
                adapter.clearChecks()
                updateBulkBar()
                afterChange(chosen.size)
            }
        }
    }

    private fun afterChange(count: Int) {
        Snackbar.make(binding.root, "Updated $count song(s)", Snackbar.LENGTH_SHORT).show()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                GenreShortcuts.refresh(this@GenreEditorActivity, AppDatabase.get(this@GenreEditorActivity))
            }
        }
    }

    /** Long-press a row — tap already edits the genre, this covers the rest. */
    private fun showRowMenu(row: Row) {
        MaterialAlertDialogBuilder(this)
            .setTitle(row.title)
            .setItems(
                arrayOf(getString(R.string.add_to_collection), getString(R.string.delete_from_device)),
            ) { _, which ->
                when (which) {
                    0 -> showAddToCollectionDialog(this, lifecycleScope, row.path, row.title) { name ->
                        Snackbar.make(binding.root, "Added to \"$name\"", Snackbar.LENGTH_SHORT).show()
                    }
                    1 -> confirmDeleteFromDevice(row)
                }
            }
            .show()
    }

    private fun confirmDeleteFromDevice(row: Row) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_from_device))
            .setMessage(getString(R.string.delete_from_device_confirm, row.title))
            .setPositiveButton(getString(R.string.delete)) { _, _ -> startDeleteFromDevice(row.path) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startDeleteFromDevice(filePath: String) = lifecycleScope.launch {
        val uri = withContext(Dispatchers.IO) { FileDelete.resolveUri(this@GenreEditorActivity, filePath) }
        if (FileDelete.needsSystemConfirmation(uri)) {
            pendingDeletePath = filePath
            val pi = MediaStore.createDeleteRequest(contentResolver, listOf(uri))
            deleteFileLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } else {
            val ok = FileDelete.deleteDirect(this@GenreEditorActivity, filePath, uri)
            if (ok) {
                FileDelete.cleanUpDb(this@GenreEditorActivity, filePath)
                adapter.removePath(filePath)
                Snackbar.make(binding.root, "Deleted from phone", Snackbar.LENGTH_SHORT).show()
            } else {
                Snackbar.make(binding.root, "Couldn't delete the file", Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    // --- list ---------------------------------------------------------------

    data class Row(
        val path: String,
        val title: String,
        val artist: String,
        var genre: String?,
        var checked: Boolean = false,
    )

    private class Adapter(
        val onTap: (Row) -> Unit,
        val onCheck: () -> Unit,
        val onLongPress: (Row) -> Unit,
        val onPreview: (Row) -> Unit,
    ) : RecyclerView.Adapter<Adapter.VH>() {

        private val all = ArrayList<Row>()
        private val shown = ArrayList<Row>()
        private var query = ""
        var noGenreOnly = false
            private set

        fun submit(rows: List<Row>) {
            all.clear(); all.addAll(rows); apply()
        }

        fun filter(q: String) {
            query = q.trim().lowercase(); apply()
        }

        fun toggleNoGenreOnly() {
            noGenreOnly = !noGenreOnly
            apply()
        }

        fun removePath(path: String) {
            all.removeAll { it.path == path }
            apply()
        }

        private fun apply() {
            shown.clear()
            shown.addAll(
                all.filter { row ->
                    (!noGenreOnly || row.genre.isNullOrBlank()) &&
                        (
                            query.isEmpty() ||
                                row.title.lowercase().contains(query) ||
                                row.artist.lowercase().contains(query) ||
                                (row.genre ?: "").lowercase().contains(query) ||
                                row.path.substringAfterLast('/').lowercase().contains(query)
                            )
                },
            )
            notifyDataSetChanged()
        }

        fun checkedCount() = all.count { it.checked }
        fun checkedRows() = all.filter { it.checked }

        fun clearChecks() {
            all.forEach { it.checked = false }
            notifyDataSetChanged()
        }

        fun refreshRow(row: Row) {
            val i = shown.indexOf(row)
            if (i >= 0) notifyItemChanged(i)
            if (noGenreOnly && !row.genre.isNullOrBlank()) apply() // no longer belongs in this filter
        }

        override fun getItemCount() = shown.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemGenreEditBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val row = shown[position]
            holder.b.title.text = row.title
            holder.b.artist.text = row.artist.ifEmpty { "—" }
            holder.b.genreChip.text = row.genre?.ifBlank { null } ?: "no genre"
            holder.b.check.isChecked = row.checked
            holder.b.check.setOnClickListener {
                row.checked = holder.b.check.isChecked
                onCheck()
            }
            holder.b.root.setOnClickListener { onTap(row) }
            holder.b.root.setOnLongClickListener { onLongPress(row); true }
            holder.b.btnPreview.setImageResource(
                if (SongPreview.isPreviewing(row.path)) {
                    android.R.drawable.ic_media_pause
                } else {
                    android.R.drawable.ic_media_play
                },
            )
            holder.b.btnPreview.setOnClickListener { onPreview(row) }
        }

        class VH(val b: ItemGenreEditBinding) : RecyclerView.ViewHolder(b.root)
    }
}
