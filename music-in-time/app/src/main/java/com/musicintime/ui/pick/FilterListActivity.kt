package com.musicintime.ui.pick

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.musicintime.R
import com.musicintime.data.AppDatabase
import com.musicintime.data.Genre
import com.musicintime.databinding.ActivityFilterListBinding
import com.musicintime.databinding.ItemGenreBinding
import com.musicintime.playback.CollectionManager
import com.musicintime.service.PlaybackService
import com.musicintime.ui.applySystemBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FilterMode { GENRE, ARTIST, COLLECTION }

/** "Genres" / "Artists" / "Collections" — search, tap a row to play everything in it. */
class FilterListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFilterListBinding
    private lateinit var adapter: Adapter
    private lateinit var mode: FilterMode
    private val adder = com.musicintime.ui.collections.AddToCollection(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFilterListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setNavigationOnClickListener { finish() }

        mode = FilterMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: FilterMode.GENRE.name)
        binding.toolbar.title = getString(
            when (mode) {
                FilterMode.GENRE -> R.string.genres_title
                FilterMode.ARTIST -> R.string.artists_title
                FilterMode.COLLECTION -> R.string.collections
            },
        )
        binding.empty.text = getString(
            when (mode) {
                FilterMode.GENRE -> R.string.no_genres
                FilterMode.ARTIST -> R.string.no_artists
                FilterMode.COLLECTION -> R.string.no_collections_yet
            },
        )
        // Artists come only from library metadata — nothing to fabricate a "+" for.
        binding.fabAdd.visibility = if (mode == FilterMode.ARTIST) View.GONE else View.VISIBLE

        adapter = Adapter { row -> onRowTap(row) }
        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter
        binding.search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = adapter.filter(s?.toString().orEmpty())
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        binding.fabAdd.setOnClickListener { showAddDialog() }

        load()
    }

    override fun onResume() {
        super.onResume()
        load() // reflects a genre/collection added via the FAB, or a collection edited in Settings
    }

    private fun onRowTap(row: Row) {
        if (mode == FilterMode.COLLECTION && row.count == 0) {
            // Nothing to play yet — offer to fill it instead of silently doing nothing.
            adder.show(row.id!!, row.name)
            return
        }
        when (mode) {
            FilterMode.GENRE -> PlaybackService.playGenre(this, row.name)
            FilterMode.ARTIST -> PlaybackService.playArtist(this, row.name)
            FilterMode.COLLECTION -> PlaybackService.playCollection(this, row.id!!, row.name)
        }
        Toast.makeText(this, "Playing ${row.name}", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun load() = lifecycleScope.launch {
        val rows = withContext(Dispatchers.IO) {
            val db = AppDatabase.get(this@FilterListActivity)
            when (mode) {
                FilterMode.GENRE -> db.librarySongDao().allGenres().map { Row(null, it.name, it.count) }
                FilterMode.ARTIST -> db.librarySongDao().allArtists().map { Row(null, it.name, it.count) }
                FilterMode.COLLECTION -> db.collectionDao().all()
                    .map { Row(it.id, it.name, db.collectionDao().songCount(it.id)) }
            }
        }
        adapter.submit(rows)
        binding.empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        binding.list.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showAddDialog() {
        when (mode) {
            FilterMode.GENRE -> showAddGenreDialog()
            FilterMode.COLLECTION -> showAddCollectionDialog()
            FilterMode.ARTIST -> {}
        }
    }

    private fun showAddGenreDialog() {
        val input = nameInput()
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.add_genre))
            .setView(input)
            .setPositiveButton(getString(R.string.add)) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { AppDatabase.get(this@FilterListActivity).genreDao().upsert(Genre(name)) }
                    load()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddCollectionDialog() = lifecycleScope.launch {
        val count = withContext(Dispatchers.IO) { AppDatabase.get(this@FilterListActivity).collectionDao().count() }
        if (count >= CollectionManager.MAX_COLLECTIONS) {
            Snackbar.make(binding.root, getString(R.string.max_collections_reached), Snackbar.LENGTH_LONG).show()
            return@launch
        }
        val input = nameInput()
        MaterialAlertDialogBuilder(this@FilterListActivity)
            .setTitle(getString(R.string.add_collection))
            .setView(input)
            .setPositiveButton(getString(R.string.add)) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                lifecycleScope.launch {
                    val created = withContext(Dispatchers.IO) { CollectionManager.create(this@FilterListActivity, name) }
                    if (created == null) {
                        Snackbar.make(binding.root, getString(R.string.max_collections_reached), Snackbar.LENGTH_LONG).show()
                    } else {
                        load()
                        adder.show(created.id, created.name)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun nameInput() = EditText(this).apply {
        hint = "Name"
        val pad = (16 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
    }

    // --- list ---------------------------------------------------------------

    data class Row(val id: Long?, val name: String, val count: Int)

    private class Adapter(val onClick: (Row) -> Unit) : RecyclerView.Adapter<Adapter.VH>() {
        private val all = ArrayList<Row>()
        private val shown = ArrayList<Row>()
        private var query = ""

        fun submit(list: List<Row>) {
            all.clear(); all.addAll(list); apply()
        }

        fun filter(q: String) {
            query = q.trim().lowercase(); apply()
        }

        private fun apply() {
            shown.clear()
            shown.addAll(if (query.isEmpty()) all else all.filter { it.name.lowercase().contains(query) })
            notifyDataSetChanged()
        }

        override fun getItemCount() = shown.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemGenreBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val row = shown[position]
            holder.b.genre.text = row.name
            holder.b.count.text = "${row.count}"
            holder.b.root.setOnClickListener { onClick(row) }
        }

        class VH(val b: ItemGenreBinding) : RecyclerView.ViewHolder(b.root)
    }

    companion object {
        private const val EXTRA_MODE = "mode"

        fun genres(context: Context) = start(context, FilterMode.GENRE)
        fun artists(context: Context) = start(context, FilterMode.ARTIST)
        fun collections(context: Context) = start(context, FilterMode.COLLECTION)

        private fun start(context: Context, mode: FilterMode) =
            context.startActivity(Intent(context, FilterListActivity::class.java).putExtra(EXTRA_MODE, mode.name))
    }
}
