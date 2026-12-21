package com.musicintime.ui.addfolder

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.musicintime.data.DEFAULT_BT_MAC
import com.musicintime.databinding.ActivityFolderPickerBinding
import com.musicintime.databinding.ItemFolderMp3Binding
import com.musicintime.playback.CollectionManager
import com.musicintime.playback.QueueEditor
import com.musicintime.playback.SongPreview
import com.musicintime.ui.applySystemBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * In-app browser for the folder the user granted access to: lists every MP3 it
 * contains (recursively), with per-file checkboxes and a "Select all" toggle.
 */
class FolderPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFolderPickerBinding
    private val adapter = Mp3Adapter(
        onChange = { updateFooter() },
        onPreview = { row: Mp3Row -> SongPreview.toggle(this, row.uri.toString()) },
    )

    private var targetMac: String = DEFAULT_BT_MAC
    private var targetCollectionId: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFolderPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter
        SongPreview.onStateChange = { adapter.notifyDataSetChanged() }

        targetMac = intent.getStringExtra(EXTRA_MAC) ?: DEFAULT_BT_MAC
        targetCollectionId = intent.getLongExtra(EXTRA_COLLECTION_ID, -1L).takeIf { it >= 0 }
        val treeUri = intent.getParcelableExtraCompat<Uri>(EXTRA_TREE_URI)
        if (treeUri == null) {
            finish()
            return
        }

        binding.selectAll.setOnClickListener {
            adapter.setAllChecked(binding.selectAll.isChecked)
            updateFooter()
        }
        binding.btnAdd.setOnClickListener { addSelected() }

        scan(treeUri)
    }

    private fun scan(treeUri: Uri) {
        binding.progress.visibility = android.view.View.VISIBLE
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                val root = DocumentFile.fromTreeUri(this@FolderPickerActivity, treeUri)
                val out = ArrayList<Mp3Row>()
                if (root != null) collect(root, root.name ?: "", out, 0)
                out.sortBy { (it.folder + "/" + it.name).lowercase() }
                out
            }
            binding.progress.visibility = android.view.View.GONE
            if (items.isEmpty()) {
                binding.empty.visibility = android.view.View.VISIBLE
                binding.selectAll.isEnabled = false
            } else {
                adapter.submit(items)
            }
            updateFooter()
        }
    }

    private fun collect(dir: DocumentFile, path: String, out: MutableList<Mp3Row>, depth: Int) {
        if (depth > 10 || out.size > 8000) return
        for (child in dir.listFiles()) {
            val name = child.name ?: continue
            if (child.isDirectory) {
                collect(child, "$path/$name", out, depth + 1)
            } else if (name.lowercase().endsWith(".mp3") || child.type == "audio/mpeg") {
                out.add(Mp3Row(child.uri, name, path))
            }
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
        val total = adapter.itemCount
        val selected = adapter.selectedCount()
        binding.count.text = if (total == 0) "" else "$selected / $total"
        binding.btnAdd.isEnabled = selected > 0
        binding.btnAdd.text = if (selected > 0) "Add $selected" else getString(com.musicintime.R.string.add_songs)
        binding.selectAll.isChecked = total > 0 && selected == total
    }

    private fun addSelected() {
        val chosen = adapter.selected()
        if (chosen.isEmpty()) return
        binding.btnAdd.isEnabled = false
        lifecycleScope.launch {
            val collectionId = targetCollectionId
            val added = withContext(Dispatchers.IO) {
                val paths = QueueEditor.add(
                    this@FolderPickerActivity,
                    targetMac,
                    chosen.map { it.name to it.uri.toString() },
                )
                if (collectionId != null) {
                    paths.forEach { CollectionManager.addSong(this@FolderPickerActivity, collectionId, it) }
                }
                paths.size
            }
            val msg = if (collectionId != null) {
                "Added $added MP3(s) to ${QueueEditor.label(targetMac)} and the collection"
            } else {
                "Added $added MP3(s) to ${QueueEditor.label(targetMac)}"
            }
            Toast.makeText(this@FolderPickerActivity, msg, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    // --- list ------------------------------------------------------------

    data class Mp3Row(val uri: Uri, val name: String, val folder: String, var checked: Boolean = false)

    private class Mp3Adapter(
        val onChange: () -> Unit,
        val onPreview: (Mp3Row) -> Unit,
    ) : RecyclerView.Adapter<Mp3Adapter.VH>() {

        private val items = ArrayList<Mp3Row>()

        fun submit(rows: List<Mp3Row>) {
            items.clear()
            items.addAll(rows)
            notifyDataSetChanged()
        }

        fun setAllChecked(checked: Boolean) {
            items.forEach { it.checked = checked }
            notifyItemRangeChanged(0, items.size)
        }

        fun selectedCount() = items.count { it.checked }
        fun selected() = items.filter { it.checked }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemFolderMp3Binding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val row = items[position]
            holder.b.name.text = row.name
            holder.b.folder.text = row.folder
            holder.b.check.isChecked = row.checked
            holder.b.root.setOnClickListener {
                row.checked = !row.checked
                holder.b.check.isChecked = row.checked
                onChange()
            }
            holder.b.btnPreview.setImageResource(
                if (SongPreview.isPreviewing(row.uri.toString())) {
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
        private const val EXTRA_TREE_URI = "tree_uri"
        private const val EXTRA_MAC = "mac"
        private const val EXTRA_COLLECTION_ID = "collectionId"

        fun start(context: Context, treeUri: Uri, mac: String, collectionId: Long? = null) {
            context.startActivity(
                Intent(context, FolderPickerActivity::class.java).apply {
                    putExtra(EXTRA_TREE_URI, treeUri)
                    putExtra(EXTRA_MAC, mac)
                    collectionId?.let { putExtra(EXTRA_COLLECTION_ID, it) }
                },
            )
        }
    }
}

@Suppress("DEPRECATION")
private inline fun <reified T> Intent.getParcelableExtraCompat(key: String): T? =
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, T::class.java)
    } else {
        getParcelableExtra(key) as? T
    }
