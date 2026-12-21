package com.musicintime.ui.devices

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.musicintime.data.AppDatabase
import com.musicintime.data.BtDeviceMapping
import com.musicintime.data.DEFAULT_BT_MAC
import com.musicintime.databinding.ActivityDeviceTagsBinding
import com.musicintime.databinding.ItemDeviceTagBinding
import com.musicintime.ui.applySystemBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Set / clear each known Bluetooth device's place/activity tag (e.g. "Driving",
 * "Gym") — the CSV equivalent of the `activity` column in the headset-tied CSV.
 * See [[BtDeviceMapping.activityTag]].
 */
class DeviceTagEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDeviceTagsBinding
    private lateinit var adapter: Adapter
    private var knownGenres: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDeviceTagsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = Adapter(onTap = { editOne(it) })
        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter

        load()
    }

    private fun load() = lifecycleScope.launch {
        val (rows, genres) = withContext(Dispatchers.IO) {
            val db = AppDatabase.get(this@DeviceTagEditorActivity)
            val devices = db.btDeviceDao().all().filter { it.macAddress != DEFAULT_BT_MAC }
            devices to com.musicintime.playback.SongGenre.allKnownGenres(this@DeviceTagEditorActivity)
        }
        knownGenres = genres
        adapter.submit(rows)
        binding.empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        binding.list.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun editOne(mapping: BtDeviceMapping) {
        val input = android.widget.AutoCompleteTextView(this).apply {
            setText(mapping.activityTag ?: "")
            setAdapter(
                android.widget.ArrayAdapter(
                    this@DeviceTagEditorActivity,
                    android.R.layout.simple_list_item_1,
                    knownGenres,
                ),
            )
            threshold = 1
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Tag — ${mapping.deviceName}")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                save(mapping, input.text.toString().trim().ifBlank { null })
            }
            .setNeutralButton("Clear") { _, _ -> save(mapping, null) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun save(mapping: BtDeviceMapping, tag: String?) = lifecycleScope.launch {
        withContext(Dispatchers.IO) {
            AppDatabase.get(this@DeviceTagEditorActivity).btDeviceDao().upsert(mapping.copy(activityTag = tag))
        }
        Snackbar.make(binding.root, "Updated ${mapping.deviceName}", Snackbar.LENGTH_SHORT).show()
        load()
    }

    // --- list ---------------------------------------------------------------

    private class Adapter(val onTap: (BtDeviceMapping) -> Unit) : RecyclerView.Adapter<Adapter.VH>() {
        private val rows = ArrayList<BtDeviceMapping>()

        fun submit(list: List<BtDeviceMapping>) {
            rows.clear(); rows.addAll(list)
            notifyDataSetChanged()
        }

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemDeviceTagBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val row = rows[position]
            holder.b.deviceName.text = row.deviceName
            holder.b.deviceSub.text = if (row.macAddress.startsWith("pending:")) {
                "not yet connected"
            } else {
                row.macAddress
            }
            holder.b.tagChip.text = row.activityTag?.ifBlank { null } ?: "no tag"
            holder.b.root.setOnClickListener { onTap(row) }
        }

        class VH(val b: ItemDeviceTagBinding) : RecyclerView.ViewHolder(b.root)
    }
}
