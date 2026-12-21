package com.musicintime.ui.collections

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.musicintime.R
import com.musicintime.data.AppDatabase
import com.musicintime.databinding.ActivityCollectionDetailBinding
import com.musicintime.databinding.ItemCollectionSongBinding
import com.musicintime.playback.MediaUri
import com.musicintime.ui.applySystemBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One collection's songs — remove (swipe), rename, or delete the whole collection. */
class CollectionDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCollectionDetailBinding
    private lateinit var adapter: Adapter
    private var collectionId = -1L
    private var collectionName = ""
    private val adder = AddToCollection(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCollectionDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        collectionId = intent.getLongExtra(EXTRA_ID, -1L)
        collectionName = intent.getStringExtra(EXTRA_NAME).orEmpty()
        if (collectionId < 0) {
            finish()
            return
        }
        binding.toolbar.title = collectionName
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_add_songs -> { adder.show(collectionId, collectionName); true }
                R.id.action_rename -> { showRenameDialog(); true }
                R.id.action_delete_collection -> { confirmDeleteCollection(); true }
                else -> false
            }
        }

        adapter = Adapter()
        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter
        attachSwipeToRemove()

        load()
    }

    override fun onResume() {
        super.onResume()
        if (collectionId >= 0) load() // songs added via the library/folder pickers
    }

    private fun load() = lifecycleScope.launch {
        val rows = withContext(Dispatchers.IO) {
            val db = AppDatabase.get(this@CollectionDetailActivity)
            val paths = db.collectionDao().songPaths(collectionId)
            val library = db.librarySongDao().all().associateBy { it.filePath }
            paths.map { path ->
                val song = library[path]
                Row(path, song?.title ?: MediaUri.displayName(path), song?.artist ?: "")
            }
        }
        adapter.submit(rows)
        binding.empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        binding.list.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun attachSwipeToRemove() {
        val cb = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false

            override fun onChildDraw(
                c: android.graphics.Canvas,
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean,
            ) {
                (vh as? Adapter.VH)?.b?.swipeBg?.visibility = if (dX < 0) View.VISIBLE else View.INVISIBLE
                super.onChildDraw(c, rv, vh, dX, dY, actionState, isCurrentlyActive)
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val row = adapter.rowAt(vh.bindingAdapterPosition) ?: return
                lifecycleScope.launch {
                    val active = com.musicintime.playback.AppState.active.value
                    val playingThis = active?.collectionId == collectionId
                    val mac = com.musicintime.playback.AppState.addTargetMac()
                    withContext(Dispatchers.IO) {
                        val db = AppDatabase.get(this@CollectionDetailActivity)
                        db.collectionDao().removeSong(collectionId, row.path)
                        if (playingThis) db.playlistDao().delete(mac, row.path)
                    }
                    if (playingThis) {
                        com.musicintime.service.PlaybackService.removeFromLive(this@CollectionDetailActivity, row.path, mac)
                    }
                    adapter.removePath(row.path)
                    if (adapter.itemCount == 0) binding.empty.visibility = View.VISIBLE
                }
            }
        }
        ItemTouchHelper(cb).attachToRecyclerView(binding.list)
    }

    private fun showRenameDialog() {
        val input = EditText(this).apply {
            setText(collectionName)
            setSelection(collectionName.length)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.rename))
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        AppDatabase.get(this@CollectionDetailActivity).collectionDao().rename(collectionId, name)
                    }
                    collectionName = name
                    binding.toolbar.title = name
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteCollection() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete \"$collectionName\"?")
            .setMessage("The songs themselves aren't touched.")
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        AppDatabase.get(this@CollectionDetailActivity).collectionDao().delete(collectionId)
                    }
                    finish()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --- list ---------------------------------------------------------------

    data class Row(val path: String, val title: String, val artist: String)

    private class Adapter : RecyclerView.Adapter<Adapter.VH>() {
        private val rows = ArrayList<Row>()

        fun submit(list: List<Row>) {
            rows.clear(); rows.addAll(list)
            notifyDataSetChanged()
        }

        fun rowAt(position: Int): Row? = if (position in 0 until rows.size) rows[position] else null

        fun removePath(path: String) {
            val i = rows.indexOfFirst { it.path == path }
            if (i >= 0) { rows.removeAt(i); notifyItemRemoved(i) }
        }

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemCollectionSongBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val row = rows[position]
            holder.b.title.text = row.title
            holder.b.artist.text = row.artist
            holder.b.artist.visibility = if (row.artist.isBlank()) View.GONE else View.VISIBLE
            holder.b.swipeBg.visibility = View.INVISIBLE
        }

        class VH(val b: ItemCollectionSongBinding) : RecyclerView.ViewHolder(b.root)
    }

    companion object {
        private const val EXTRA_ID = "id"
        private const val EXTRA_NAME = "name"

        fun intent(context: Context, id: Long, name: String) =
            Intent(context, CollectionDetailActivity::class.java)
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_NAME, name)
    }
}
