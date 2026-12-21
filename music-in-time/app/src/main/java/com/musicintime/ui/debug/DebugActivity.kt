package com.musicintime.ui.debug

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.musicintime.R
import com.musicintime.data.AppDatabase
import com.musicintime.databinding.ActivityDebugBinding
import com.musicintime.playback.AppState
import com.musicintime.service.DebugLog
import com.musicintime.ui.applySystemBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DebugActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDebugBinding

    private val saveLog =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            uri?.let { writeLog(it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDebugBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_copy -> { copyLog(); true }
                R.id.action_share -> { shareLog(); true }
                R.id.action_save -> {
                    saveLog.launch("music-in-time-debug-${stamp()}.txt"); true
                }
                else -> false
            }
        }
        binding.btnRefresh.setOnClickListener { render() }
        binding.btnSimConnect.setOnClickListener { simulateConnect() }
        binding.btnSimDisconnect.setOnClickListener { simulateDisconnect() }
        render()
    }

    private fun simPrefs() = getSharedPreferences("sim_bt", MODE_PRIVATE)

    private fun simulateConnect() {
        val p = simPrefs()
        val macField = android.widget.EditText(this).apply {
            hint = "MAC (e.g. AA:BB:CC:DD:EE:FF)"
            setText(p.getString("mac", "AA:BB:CC:DD:EE:FF"))
        }
        val nameField = android.widget.EditText(this).apply {
            hint = "Name"
            setText(p.getString("name", "Test Headset"))
        }
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(macField)
            addView(nameField)
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Simulate BT device connect")
            .setView(box)
            .setPositiveButton("Connect") { _, _ ->
                val mac = macField.text.toString().trim().ifBlank { "AA:BB:CC:DD:EE:FF" }
                val name = nameField.text.toString().trim().ifBlank { mac }
                p.edit().putString("mac", mac).putString("name", name).apply()
                com.musicintime.service.PlaybackService.notifyDeviceConnected(this, mac, name, simulated = true)
                Snackbar.make(binding.root, "Simulated connect: $name", Snackbar.LENGTH_SHORT).show()
                binding.root.postDelayed({ render() }, 800)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun simulateDisconnect() {
        val p = simPrefs()
        val mac = p.getString("mac", null)
        if (mac == null) {
            Snackbar.make(binding.root, "No simulated device yet", Snackbar.LENGTH_SHORT).show()
            return
        }
        com.musicintime.service.PlaybackService.notifyDeviceDisconnected(this, mac, p.getString("name", mac)!!)
        Snackbar.make(binding.root, "Simulated disconnect", Snackbar.LENGTH_SHORT).show()
        binding.root.postDelayed({ render() }, 800)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        binding.eventLog.text = DebugLog.events(this).joinToString("\n")
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) { buildSummary() }
            binding.stateSummary.text = summary
        }
    }

    private suspend fun buildSummary(): String {
        val db = AppDatabase.get(this)
        val active = AppState.active.value
        val states = db.playbackStateDao().all()
        val songs = db.librarySongDao().count()
        val devices = db.btDeviceDao().all()
        val places = db.placeRuleDao().all()
        return buildString {
            append("BT state: ").append(DebugLog.btState(this@DebugActivity)).append('\n')
            append("Library songs: ").append(songs).append('\n')
            append("BT device mappings: ").append(devices.size).append('\n')
            append("Active device: ")
            if (active == null) {
                append("none\n")
            } else {
                append(active.name).append(" / ").append(active.mac)
                append(if (active.connected) " [connected]" else " [not connected]").append('\n')
            }
            append("Place rules: ").append(places.size).append('\n')
            for (place in places) append("  ").append(place.name).append(" type=").append(place.type)
                .append(" enabled=").append(place.enabled).append(" target=").append(place.category)
                .append(" coordinates=").append(place.lat).append(", ").append(place.lng)
                .append(" radius=").append(place.radiusMeters).append("m\n")
            append("\nPlaybackState rows:\n")
            if (states.isEmpty()) append("  (none)\n")
            for (s in states) {
                append("  ").append(s.btMac).append(" -> ")
                    .append(s.lastFilePath?.let { com.musicintime.playback.MediaUri.displayName(it) } ?: "null")
                    .append(" @ ").append(s.lastPositionMs).append("ms\n")
            }
        }
    }

    private fun fullLogText(): String = buildString {
        append("Music in Time — debug log (").append(stamp()).append(")\n\n")
        append(binding.stateSummary.text).append("\n\n")
        append("Recent events\n")
        append(DebugLog.events(this@DebugActivity).joinToString("\n"))
        append('\n')
    }

    private fun copyLog() {
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("Music in Time debug log", fullLogText()))
        Snackbar.make(binding.root, "Log copied to clipboard", Snackbar.LENGTH_SHORT).show()
    }

    private fun shareLog() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Music in Time debug log")
            putExtra(Intent.EXTRA_TEXT, fullLogText())
        }
        startActivity(Intent.createChooser(send, getString(R.string.share_log)))
    }

    private fun writeLog(uri: Uri) = lifecycleScope.launch {
        val ok = runCatching {
            withContext(Dispatchers.IO) {
                contentResolver.openOutputStream(uri)!!.use { it.write(fullLogText().toByteArray()) }
            }
        }.isSuccess
        Snackbar.make(
            binding.root,
            if (ok) "Log saved" else "Save failed",
            Snackbar.LENGTH_SHORT,
        ).show()
    }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}
