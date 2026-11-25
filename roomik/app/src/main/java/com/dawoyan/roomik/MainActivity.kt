package com.dawoyan.roomik

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.activity.viewModels
import android.content.Intent
import com.dawoyan.roomik.ui.EditorScreen
import com.dawoyan.roomik.ui.MaterialsScreen
import com.dawoyan.roomik.ui.ProjectsScreen
import com.dawoyan.roomik.ui.View3DScreen

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    /** The language chosen in the app (🌐) instead of the phone's, when one is. */
    override fun attachBaseContext(newBase: android.content.Context) {
        val lang = newBase.getSharedPreferences("roomik", MODE_PRIVATE).getString("lang", "").orEmpty()
        if (lang.isEmpty()) { super.attachBaseContext(newBase); return }
        val cfg = android.content.res.Configuration(newBase.resources.configuration)
        cfg.setLocale(java.util.Locale.forLanguageTag(lang))
        super.attachBaseContext(newBase.createConfigurationContext(cfg))
    }

    /** A link from elektronik: roomik://open?plan=<plan id>&room=<room id>. */
    private fun take(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "roomik") vm.openLink(uri.getQueryParameter("plan"), uri.getQueryParameter("room"))
        // a 3D model from Idea 3D: into the library of 3D assets (or, back from an edit, in place of what it was)
        if (intent.action == ACTION_IMPORT_MODEL || intent.action == Intent.ACTION_VIEW && uri.scheme == "content") runCatching {
            val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            val file = com.dawoyan.roomik.ui.fileNameOf(this, uri)
            val name = intent.getStringExtra("name")?.takeIf { it.isNotBlank() } ?: file.substringBeforeLast('.')
            vm.receiveModel(name, file, bytes)
            if (vm.pendingModel != null && vm.screen != Screen.EDITOR) android.widget.Toast.makeText(this, R.string.open_plan_first, android.widget.Toast.LENGTH_LONG).show()
        }.onFailure { android.util.Log.e("Roomik", "model not read", it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) take(intent)
        setContent {
            val scheme = if (isSystemInDarkTheme()) darkColorScheme(primary = Color(0xFF8FCBE6), secondary = Color(0xFFFFC857))
            else lightColorScheme(primary = Color(0xFF2F6B8A), secondary = Color(0xFFB7791F))
            MaterialTheme(colorScheme = scheme) {
                BackHandler(vm.screen != Screen.PROJECTS) { vm.back() }
                when (vm.screen) {
                    Screen.PROJECTS -> ProjectsScreen(vm)
                    Screen.EDITOR -> EditorScreen(vm)
                    Screen.VIEW3D -> View3DScreen(vm)
                    Screen.MATERIALS -> MaterialsScreen(vm)
                }
            }
        }
    }
}

/** Idea 3D hands a 3D model (a 3MF file) to Roomik with this action. */
const val ACTION_IMPORT_MODEL = "com.dawoyan.roomik.IMPORT_MODEL"
