package com.musicintime.service

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/**
 * Manifest-registered wake-up trigger. ACL_CONNECTED / ACL_DISCONNECTED are on the
 * implicit-broadcast allow-list and require BLUETOOTH_CONNECT on API 31+, which
 * also lifts the background foreground-service-start restriction.
 *
 * This receiver does the cheapest possible filtering (device major class) and then
 * hands off to [PlaybackService], which confirms the A2DP audio profile via the
 * BluetoothA2dp proxy before touching playback.
 */
class BtConnectionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val device: BluetoothDevice? =
            intent.getParcelableExtraCompat(BluetoothDevice.EXTRA_DEVICE)
        if (device == null) return

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
        ) {
            DebugLog.log(context, "BT event but BLUETOOTH_CONNECT not granted; ignoring")
            return
        }

        val mac = device.address
        val name = safeName(device) ?: mac

        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                if (!looksLikeAudio(device)) {
                    DebugLog.log(context, "ACL connect $name ($mac) — not an audio device, ignoring")
                    return
                }
                DebugLog.log(context, "ACL connect $name ($mac) — handing to service")
                DebugLog.setBtState(context, "connecting: $name")
                PlaybackService.notifyDeviceConnected(context, mac, name)
            }

            BluetoothDevice.ACTION_ACL_DISCONNECTED,
            BluetoothDevice.ACTION_ACL_DISCONNECT_REQUESTED,
            -> {
                DebugLog.log(context, "ACL disconnect $name ($mac)")
                DebugLog.setBtState(context, "disconnected")
                PlaybackService.notifyDeviceDisconnected(context, mac, name)
            }
        }
    }

    private fun looksLikeAudio(device: BluetoothDevice): Boolean {
        val cls = try {
            device.bluetoothClass
        } catch (_: SecurityException) {
            null
        } ?: return true // can't tell — let the service's A2DP proxy decide
        if (cls.hasService(BluetoothClass.Service.AUDIO) ||
            cls.hasService(BluetoothClass.Service.RENDER)
        ) {
            return true
        }
        return cls.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO
    }

    private fun safeName(device: BluetoothDevice): String? = try {
        device.name
    } catch (_: SecurityException) {
        null
    }
}

@Suppress("DEPRECATION")
private inline fun <reified T> Intent.getParcelableExtraCompat(key: String): T? =
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, T::class.java)
    } else {
        getParcelableExtra(key) as? T
    }
