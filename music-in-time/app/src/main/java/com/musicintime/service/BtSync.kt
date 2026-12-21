package com.musicintime.service

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.musicintime.playback.AppState

/**
 * Asks Android which Bluetooth audio (A2DP) device is connected *right now* and
 * brings the app in line. The manifest receiver only hears a connect/disconnect
 * as it happens, so a device that was already connected before the app was
 * installed, updated, opened, or before Bluetooth permission was granted, was
 * never noticed. Called when the app comes to the front.
 */
object BtSync {
    fun check(context: Context) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            DebugLog.log(app, "BT check: Nearby devices permission not granted")
            return
        }
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) {
            if (AppState.active.value?.connected == true) AppState.setDisconnected()
            return
        }
        adapter.getProfileProxy(
            app,
            object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    val devices = try {
                        (proxy as BluetoothA2dp).connectedDevices
                    } catch (_: SecurityException) {
                        emptyList()
                    }
                    runCatching { adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy) }
                    val active = AppState.active.value
                    val device = devices.firstOrNull { it.address.equals(active?.mac, ignoreCase = true) }
                        ?: devices.firstOrNull()
                    if (device != null) {
                        if (active?.connected == true && active.mac.equals(device.address, ignoreCase = true)) return
                        val name = try { device.name } catch (_: SecurityException) { null } ?: device.address
                        DebugLog.log(app, "BT check: $name (${device.address}) is connected — loading it")
                        runCatching { PlaybackService.notifyDeviceConnected(app, device.address, name) }
                    } else if (active?.connected == true) {
                        DebugLog.log(app, "BT check: ${active.name} is no longer connected")
                        DebugLog.setBtState(app, "disconnected")
                        runCatching { PlaybackService.notifyDeviceDisconnected(app, active.mac, active.name) }
                        AppState.setDisconnected()
                    }
                }

                override fun onServiceDisconnected(profile: Int) {}
            },
            BluetoothProfile.A2DP,
        )
    }
}
