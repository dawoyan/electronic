package com.musicintime.ui.pick

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.musicintime.data.AppDatabase
import com.musicintime.data.DEFAULT_BT_MAC
import com.musicintime.databinding.ActivityLibraryPickerBinding
import com.musicintime.databinding.ItemFolderMp3Binding
import com.musicintime.playback.CollectionManager
import com.musicintime.playback.QueueEditor
import com.musicintime.playback.SongPreview
import com.musicintime.ui.applySystemBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pick MP3s to add to a queue from the indexed music library, with search + select-all. */
class LibraryPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLibraryPickerBinding
    private val adapter = Adapter(
        onChange = { updateFooter() },
        onPreview = { row: Row -> SongPreview.toggle(this, row.path) },
    )
    private var targetMac = DEFAULT_BT_MAC
    private var targetCollectionId: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLibraryPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setNavigationOnClickListener { finish() }

        targetMac = intent.getStringExtra(EXTRA_MAC) ?: DEFAULT_BT_MAC
        targetCollectionId = intent.getLongExtra(EXTRA_COLLECTION_ID, -1L).takeIf { it >= 0 }
        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter
        SongPreview.onStateChange = { adapter.notifyDataSetChanged() }

        binding.selectAll.setOnClickListener {
            adapter.setAllShownChecked(binding.selectAll.isChecked)
            updateFooter()
        }
        binding.search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                adapter.filter(s?.toString().orEmpty())
                updateFooter()
            }

            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        binding.btnAdd.setOnClickListener { addSelected() }

        load()
    }

    private fun load() {
        binding.progress.visibility = android.view.View.VISIBLE
        lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                AppDatabase.get(this@LibraryPickerActivity).librarySongDao().allMp3().map {
                    val name = it.filePath.substringAfterLast('/')
                    Row(
                        path = it.filePath,
                        name = it.title ?: name,
                        sub = listOfNotNull(it.artist, it.genre).joinToString(" · ").ifEmpty { name },
                    )
                }
            }
            binding.progress.visibility = android.view.View.GONE
            if (rows.isEmpty()) {
                binding.empty.visibility = android.view.View.VISIBLE
            } else {
                adapter.submit(rows)
            }
            updateFooter()
        }
    }

    override fun onStop() {
        super.onStop()
        SongPreview.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        SongPreview.onStateChange = null // the lambda holds this activity's adapter
    }

    private fun updateFooter() {
        val shown = adapter.shownCount()
        val checkedAll = adapter.totalCheckedCount()
        val checkedShown = adapter.shownCheckedCount()
        binding.count.text = if (shown == 0) "" else "$checkedShown / $shown"
        binding.selectAll.isChecked = shown > 0 && checkedShown == shown
        binding.btnAdd.isEnabled = checkedAll > 0
        binding.btnAdd.text = if (checkedAll > 0) {
            "Add $checkedAll"
        } else {
            getString(com.musicintime.R.string.add_songs)
        }
    }

    private fun addSelected() {
        val chosen = adapter.checkedRows()
        if (chosen.isEmpty()) return
        binding.btnAdd.isEnabled = false
        lifecycleScope.launch {
            val collectionId = targetCollectionId
            val added = withContext(Dispatchers.IO) {
                val paths = QueueEditor.add(this@LibraryPickerActivity, targetMac, chosen.map { it.name to it.path })
                if (collectionId != null) {
                    paths.forEach { CollectionManager.addSong(this@LibraryPickerActivity, collectionId, it) }
                }
                paths.size
            }
            val msg = if (collectionId != null) {
                "Added $added song(s) to ${QueueEditor.label(targetMac)} and the collection"
            } else {
                "Added $added song(s) to ${QueueEditor.label(targetMac)}"
            }
            Toast.makeText(this@LibraryPickerActivity, msg, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    data class Row(val path: String, val name: String, val sub: String, var checked: Boolean = false)

    private class Adapter(
        val onChange: () -> Unit,
        val onPreview: (Row) -> Unit,
    ) : RecyclerView.Adapter<Adapter.VH>() {
        private val all = ArrayList<Row>()
        private val shown = ArrayList<Row>()
        private var query = ""

        fun submit(rows: List<Row>) {
            all.clear(); all.addAll(rows); apply()
        }

        fun filter(q: String) {
            query = q.trim().lowercase(); apply()
        }

        private fun apply() {
            shown.clear()
            shown.addAll(
                if (query.isEmpty()) {
                    all
                } else {
                    all.filter {
                        it.name.lowercase().contains(query) || it.sub.lowercase().contains(query)
                    }
                },
            )
            notifyDataSetChanged()
        }

        fun setAllShownChecked(c: Boolean) {
            shown.forEach { it.checked = c }
            notifyItemRangeChanged(0, shown.size)
        }

        fun shownCount() = shown.size
        fun shownCheckedCount() = shown.count { it.checked }
        fun totalCheckedCount() = all.count { it.checked }
        fun checkedRows() = all.filter { it.checked }

        override fun getItemCount() = shown.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemFolderMp3Binding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val row = shown[position]
            holder.b.name.text = row.name
            holder.b.folder.text = row.sub
            holder.b.check.isChecked = row.checked
            holder.b.root.setOnClickListener {
                row.checked = !row.checked
                holder.b.check.isChecked = row.checked
                onChange()
            }
            holder.b.btnPreview.setImageResource(
                if (SongPreview.isPreviewing(row.path)) {
                    android.R.drawable.ic_media_pause
                } else {
                    android.R.drawable.ic_media_play
                },
            )
            holder.b.btnPreview.setOnClickListener { onPreview(row) }
        }

        class VH(val b: ItemFolderMp3Binding) : RecyclerView.ViewHolder(b.root)
    }

    companion object {
        private const val EXTRA_MAC = "mac"
        private const val EXTRA_COLLECTION_ID = "collectionId"

        fun start(context: Context, mac: String, collectionId: Long? = null) {
            context.startActivity(
                Intent(context, LibraryPickerActivity::class.java)
                    .putExtra(EXTRA_MAC, mac)
                    .apply { collectionId?.let { putExtra(EXTRA_COLLECTION_ID, it) } },
            )
        }
    }
}
