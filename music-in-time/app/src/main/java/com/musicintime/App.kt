package com.musicintime

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.musicintime.context.AutoMode
import com.musicintime.context.ContextMonitor
import com.musicintime.data.AppDatabase
import com.musicintime.data.MediaLibrary
import com.musicintime.playback.AppState
import com.musicintime.playback.GenreShortcuts
import com.musicintime.playback.PlaylistRepair
import com.musicintime.service.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        AppState.init(this)
        AutoMode.init(this)
        // Gym timer: settings load; the timer itself always starts OFF after a restart.
        com.musicintime.workout.WorkoutTimer.init(this)
        com.musicintime.service.HeadsetBattery.init(this)
        // Registrations (geofences/location updates) don't survive a process restart,
        // so re-sync them with whatever's in the DB every time the app starts — a
        // no-op if auto mode is off or permission isn't granted.
        if (AutoMode.isEnabled(this)) {
            appScope.launch { runCatching { ContextMonitor.refresh(this@App) } }
        }
        if (hasAudioPermission()) {
            appScope.launch {
                runCatching {
                    val db = AppDatabase.get(this@App)
                    val n = MediaLibrary.refresh(this@App, db)
                    DebugLog.log(this@App, "Library refreshed on launch: $n songs")
                    PlaylistRepair.run(this@App, db)
                    GenreShortcuts.refresh(this@App, db)
                }
            }
        }
    }

    private fun hasAudioPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
    }
}
