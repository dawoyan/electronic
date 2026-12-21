package com.musicintime.ui.collections

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.musicintime.R
import com.musicintime.data.AppDatabase
import com.musicintime.data.Collection
import com.musicintime.databinding.ActivityCollectionsBinding
import com.musicintime.databinding.ItemCollectionBinding
import com.musicintime.playback.CollectionManager
import com.musicintime.ui.applySystemBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Collections: create / rename / delete (CRUD), capped at [CollectionManager.MAX_COLLECTIONS]. */
class CollectionsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCollectionsBinding
    private lateinit var adapter: Adapter
    private val adder = AddToCollection(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCollectionsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = Adapter(onOpen = { openDetail(it) }, onDelete = { confirmDelete(it) })
        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter
        binding.fabAdd.setOnClickListener { showAddDialog() }

        load()
    }

    override fun onResume() {
        super.onResume()
        load() // a rename/song-count change in the detail screen should show up on the way back
    }

    private fun load() = lifecycleScope.launch {
        val (collections, counts) = withContext(Dispatchers.IO) {
            val dao = AppDatabase.get(this@CollectionsActivity).collectionDao()
            val all = dao.all()
            all to all.associate { it.id to dao.songCount(it.id) }
        }
        adapter.submit(collections, counts)
        binding.empty.visibility = if (collections.isEmpty()) View.VISIBLE else View.GONE
        binding.list.visibility = if (collections.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showAddDialog() = lifecycleScope.launch {
        val count = withContext(Dispatchers.IO) { AppDatabase.get(this@CollectionsActivity).collectionDao().count() }
        if (count >= CollectionManager.MAX_COLLECTIONS) {
            Snackbar.make(binding.root, getString(R.string.max_collections_reached), Snackbar.LENGTH_LONG).show()
            return@launch
        }
        val input = EditText(this@CollectionsActivity).apply {
            hint = "Collection name"
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        MaterialAlertDialogBuilder(this@CollectionsActivity)
            .setTitle(getString(R.string.add_collection))
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                lifecycleScope.launch {
                    val created = withContext(Dispatchers.IO) { CollectionManager.create(this@CollectionsActivity, name) }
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

    private fun confirmDelete(collection: Collection) {
        MaterialAlertDialogBuilder(this)
            .setTitle(collection.name)
            .setMessage("Delete this collection? The songs themselves aren't touched.")
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        AppDatabase.get(this@CollectionsActivity).collectionDao().delete(collection.id)
                    }
                    load()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openDetail(collection: Collection) {
        startActivity(CollectionDetailActivity.intent(this, collection.id, collection.name))
    }

    // --- list ---------------------------------------------------------------

    private class Adapter(
        val onOpen: (Collection) -> Unit,
        val onDelete: (Collection) -> Unit,
    ) : RecyclerView.Adapter<Adapter.VH>() {
        private val rows = ArrayList<Collection>()
        private var counts: Map<Long, Int> = emptyMap()

        fun submit(list: List<Collection>, counts: Map<Long, Int>) {
            rows.clear(); rows.addAll(list)
            this.counts = counts
            notifyDataSetChanged()
        }

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemCollectionBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val c = rows[position]
            val n = counts[c.id] ?: 0
            holder.b.collectionName.text = c.name
            holder.b.collectionCount.text = if (n == 1) "1 song" else "$n songs"
            holder.b.root.setOnClickListener { onOpen(c) }
            holder.b.btnDelete.setOnClickListener { onDelete(c) }
        }

        class VH(val b: ItemCollectionBinding) : RecyclerView.ViewHolder(b.root)
    }
}
