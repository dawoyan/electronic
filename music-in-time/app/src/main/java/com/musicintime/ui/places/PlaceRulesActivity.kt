package com.musicintime.ui.places

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.location.Geocoder
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.JavascriptInterface
import android.widget.EditText
import android.widget.Toast
import android.widget.LinearLayout
import android.widget.TextView
import android.text.TextWatcher
import android.text.Editable
import android.location.Location
import android.os.SystemClock
import com.musicintime.service.DebugLog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import com.google.android.gms.tasks.CancellationTokenSource
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.musicintime.R
import com.musicintime.context.ContextMonitor
import com.musicintime.data.AppDatabase
import com.musicintime.data.PlaceRule
import com.musicintime.databinding.ActivityPlaceRulesBinding
import com.musicintime.databinding.DialogPlaceRuleBinding
import com.musicintime.databinding.ItemPlaceRuleBinding
import com.musicintime.ui.applySystemBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale

/** Add / edit / delete GPS place & speed auto-context rules — see [[PlaceRule]]. */
class PlaceRulesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlaceRulesBinding
    private lateinit var adapter: Adapter
    private var knownGenres: List<String> = emptyList()
    private var collections: List<com.musicintime.data.Collection> = emptyList()

    private val requestLocationForCapture = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) pendingCapture?.invoke()
        else Toast.makeText(this, "Location permission denied. Use an address or the map instead.", Toast.LENGTH_LONG).show()
        pendingCapture = null
    }
    private var pendingCapture: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaceRulesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = Adapter(onEdit = { showDialog(it) }, onDelete = { delete(it) }, categoryLabel = { category ->
            if (category.startsWith("collection:")) collections.firstOrNull { it.id.toString() == category.removePrefix("collection:") }?.let { "Collection: ${it.name}" } ?: "Collection unavailable" else category
        })
        binding.list.layoutManager = LinearLayoutManager(this)
        binding.list.adapter = adapter
        binding.fabAdd.setOnClickListener { showDialog(null) }

        load()
    }

    private fun load() = lifecycleScope.launch {
        val (rows, genres, savedCollections) = withContext(Dispatchers.IO) {
            val db = AppDatabase.get(this@PlaceRulesActivity)
            Triple(db.placeRuleDao().all(), com.musicintime.playback.SongGenre.allKnownGenres(this@PlaceRulesActivity), db.collectionDao().all())
        }
        knownGenres = genres
        collections = savedCollections
        adapter.submit(rows)
        binding.empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        binding.list.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun delete(rule: PlaceRule) = lifecycleScope.launch {
        withContext(Dispatchers.IO) {
            AppDatabase.get(this@PlaceRulesActivity).placeRuleDao().delete(rule.id)
        }
        ContextMonitor.refresh(this@PlaceRulesActivity)
        Snackbar.make(binding.root, "Deleted ${rule.name}", Snackbar.LENGTH_SHORT).show()
        load()
    }

    private fun showDialog(existing: PlaceRule?) {
        val db = DialogPlaceRuleBinding.inflate(LayoutInflater.from(this))
        db.name.setText(existing?.name.orEmpty())
        var selectedCategory = existing?.category.orEmpty()
        fun updateCategory() {
            val id = selectedCategory.removePrefix("collection:").toLongOrNull()
            db.category.setText(if (selectedCategory.startsWith("collection:") && id != null)
                collections.firstOrNull { it.id == id }?.let { "Collection: ${it.name}" } ?: "Collection unavailable"
                else selectedCategory)
        }
        updateCategory()
        db.category.setOnClickListener {
            val values = knownGenres.map { it to "Genre: $it" } + collections.map { "collection:${it.id}" to "Collection: ${it.name}" }
            if (values.isEmpty()) {
                Toast.makeText(this, "Add a genre or collection first", Toast.LENGTH_LONG).show()
            } else {
                MaterialAlertDialogBuilder(this).setTitle("Choose genre or collection")
                    .setItems(values.map { it.second }.toTypedArray()) { _, index ->
                        selectedCategory = values[index].first
                        updateCategory()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
        db.lat.setText(existing?.lat?.toString().orEmpty())
        db.lng.setText(existing?.lng?.toString().orEmpty())
        db.radius.setText((existing?.radiusMeters ?: 150f).toInt().toString())
        db.minSpeed.setText((existing?.minSpeedKmh ?: 20f).toInt().toString())

        val isSpeed = existing?.type == "speed"
        db.typeGroup.check(if (isSpeed) db.typeSpeed.id else db.typePlace.id)
        togglePlaceSpeedFields(db, isSpeed)
        db.typeGroup.addOnButtonCheckedListener { _, checkedId, checked ->
            if (checked) togglePlaceSpeedFields(db, checkedId == db.typeSpeed.id)
        }
        db.btnUseLocation.setOnClickListener { captureLocation(db) }
        db.btnAddress.setOnClickListener { searchAddress(db) }
        db.btnMap.setOnClickListener { showMap(db) }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) getString(R.string.add_place) else existing.name)
            .setView(db.root)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .show()
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (save(existing, db, selectedCategory)) dialog.dismiss()
        }
    }

    private fun togglePlaceSpeedFields(db: DialogPlaceRuleBinding, speed: Boolean) {
        db.placeFields.visibility = if (speed) View.GONE else View.VISIBLE
        db.speedFields.visibility = if (speed) View.VISIBLE else View.GONE
    }

    private fun captureLocation(db: DialogPlaceRuleBinding) {
        val capture: () -> Unit = {
            lifecycleScope.launch {
                db.btnUseLocation.isEnabled = false
                db.btnUseLocation.text = "Finding location…"
                DebugLog.log(this@PlaceRulesActivity, "Location capture started")
                val client = LocationServices.getFusedLocationProviderClient(this@PlaceRulesActivity)
                val token = CancellationTokenSource()
                val loc = try {
                    withTimeoutOrNull(20000) {
                        runCatching { client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, token.token).await() }.getOrNull()
                    } ?: runCatching { client.lastLocation.await() }.getOrNull()?.takeIf {
                        SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 5L * 60 * 1_000_000_000
                    }
                } finally { token.cancel() }
                db.btnUseLocation.isEnabled = true
                db.btnUseLocation.setText(R.string.use_current_location)
                if (loc == null) {
                    DebugLog.log(this@PlaceRulesActivity, "Location capture failed: no current or recent fix")
                    Toast.makeText(this@PlaceRulesActivity, "No location fix. Turn on location and try outdoors, or use address or map.", Toast.LENGTH_LONG).show()
                } else {
                    setCoordinates(db, loc.latitude, loc.longitude)
                    DebugLog.log(this@PlaceRulesActivity, "Location capture succeeded: accuracy ±${loc.accuracy.toInt()} m")
                    Toast.makeText(this@PlaceRulesActivity, "Location added (accuracy ±${loc.accuracy.toInt()} m)", Toast.LENGTH_LONG).show()
                }
            }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) capture()
        else {
            pendingCapture = capture
            requestLocationForCapture.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    private fun searchAddress(db: DialogPlaceRuleBinding) {
        val input = EditText(this).apply { hint = "Enter an address or place"; setSingleLine() }
        val status = TextView(this).apply { text = "Type an address to see suggestions"; setPadding(0, 12, 0, 12) }
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
            addView(input); addView(status); addView(results)
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Find address")
            .setView(box).setNegativeButton("Cancel", null).create()
        var job: Job? = null
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                job?.cancel(); results.removeAllViews()
                val query = s?.toString()?.trim().orEmpty()
                if (query.length < 3) { status.text = "Type at least 3 characters"; return }
                status.text = "Searching…"
                job = lifecycleScope.launch {
                    delay(600)
                    @Suppress("DEPRECATION")
                    val found = withContext(Dispatchers.IO) {
                        runCatching { Geocoder(this@PlaceRulesActivity).getFromLocationName(query, 5).orEmpty() }.getOrDefault(emptyList())
                    }
                    if (!dialog.isShowing || input.text.toString().trim() != query) return@launch
                    status.text = if (found.isEmpty()) "No suggestions. Try a fuller address or use the map." else "Select a result:"
                    found.filter { it.hasLatitude() && it.hasLongitude() }.forEach { address ->
                        val item = TextView(this@PlaceRulesActivity).apply {
                            text = address.getAddressLine(0) ?: "${address.latitude}, ${address.longitude}"
                            val pad = (12 * resources.displayMetrics.density).toInt()
                            setPadding(0, pad, 0, pad)
                            setOnClickListener { setCoordinates(db, address.latitude, address.longitude); dialog.dismiss() }
                        }
                        results.addView(item)
                    }
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        dialog.setOnDismissListener { job?.cancel() }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun setCoordinates(db: DialogPlaceRuleBinding, lat: Double, lng: Double) {
        db.lat.setText(String.format(Locale.US, "%.6f", lat))
        db.lng.setText(String.format(Locale.US, "%.6f", lng))
    }

    private fun showMap(db: DialogPlaceRuleBinding) {
        val lat = db.lat.text.toString().toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: 40.1792
        val lng = db.lng.text.toString().toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: 44.4991
        var selectedLat: Double? = null
        var selectedLng: Double? = null
        val map = WebView(this)
        map.settings.javaScriptEnabled = true
        map.settings.allowFileAccess = true
        map.settings.domStorageEnabled = true
        map.webViewClient = WebViewClient()
        map.addJavascriptInterface(object {
            @JavascriptInterface fun select(latitude: Double, longitude: Double) {
                runOnUiThread { selectedLat = latitude; selectedLng = longitude }
            }
        }, "PlacePicker")
        val html = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1"><link rel="stylesheet" href="leaflet.css"><style>html,body,#map{height:100%;margin:0}</style></head><body><div id="map"></div><script src="leaflet.js"></script><script>var map=L.map('map').setView([$lat,$lng],13); L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'&copy; OpenStreetMap contributors'}).addTo(map); var marker; map.on('click',function(e){if(marker)map.removeLayer(marker);marker=L.circleMarker(e.latlng,{radius:8,color:'red'}).addTo(map);PlacePicker.select(e.latlng.lat,e.latlng.lng);});</script></body></html>"""
        map.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null)
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Tap a location on the map")
            .setView(map).setNegativeButton("Cancel", null).setPositiveButton("Use location", null).create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a = selectedLat; val b = selectedLng
                if (a == null || b == null) Toast.makeText(this, "Tap the map to choose a location", Toast.LENGTH_SHORT).show()
                else { setCoordinates(db, a, b); dialog.dismiss() }
            }
        }
        dialog.setOnDismissListener { map.destroy() }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.95).toInt(), (resources.displayMetrics.heightPixels * 0.8).toInt())
    }

    private fun save(existing: PlaceRule?, db: DialogPlaceRuleBinding, selectedCategory: String): Boolean {
        val name = db.name.text.toString().trim().ifBlank { "Place" }
        val category = selectedCategory.trim()
        if (category.isEmpty()) {
            Toast.makeText(this, "Choose a genre or collection", Toast.LENGTH_SHORT).show()
            return false
        }
        val speed = db.typeGroup.checkedButtonId == db.typeSpeed.id
        val rule = if (speed) {
            PlaceRule(
                id = existing?.id ?: 0,
                name = name,
                category = category,
                type = "speed",
                minSpeedKmh = db.minSpeed.text.toString().toFloatOrNull() ?: 20f,
            )
        } else {
            val lat = db.lat.text.toString().toDoubleOrNull()
            val lng = db.lng.text.toString().toDoubleOrNull()
            if (lat == null || lng == null || lat !in -90.0..90.0 || lng !in -180.0..180.0) {
                Toast.makeText(this, "Set a valid location first", Toast.LENGTH_SHORT).show()
                return false
            }
            PlaceRule(
                id = existing?.id ?: 0,
                name = name,
                category = category,
                type = "place",
                lat = lat,
                lng = lng,
                radiusMeters = db.radius.text.toString().toFloatOrNull() ?: 150f,
            )
        }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { AppDatabase.get(this@PlaceRulesActivity).placeRuleDao().upsert(rule) }
            ContextMonitor.refresh(this@PlaceRulesActivity)
            Snackbar.make(binding.root, "Saved $name", Snackbar.LENGTH_SHORT).show()
            load()
        }
        return true
    }

    // --- list ---------------------------------------------------------------

    private class Adapter(
        val onEdit: (PlaceRule) -> Unit,
        val onDelete: (PlaceRule) -> Unit,
        val categoryLabel: (String) -> String,
    ) : RecyclerView.Adapter<Adapter.VH>() {
        private val rows = ArrayList<PlaceRule>()

        fun submit(list: List<PlaceRule>) {
            rows.clear(); rows.addAll(list)
            notifyDataSetChanged()
        }

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(ItemPlaceRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val r = rows[position]
            holder.b.ruleName.text = r.name
            holder.b.ruleSub.text = if (r.type == "speed") {
                "Above ${r.minSpeedKmh?.toInt() ?: 0} km/h"
            } else {
                "%.4f, %.4f · %dm radius".format(r.lat ?: 0.0, r.lng ?: 0.0, (r.radiusMeters ?: 0f).toInt())
            }
            holder.b.ruleChip.text = categoryLabel(r.category)
            holder.b.root.setOnClickListener { onEdit(r) }
            holder.b.btnDelete.setOnClickListener { onDelete(r) }
        }

        class VH(val b: ItemPlaceRuleBinding) : RecyclerView.ViewHolder(b.root)
    }
}
