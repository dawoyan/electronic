package com.musicintime.service

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Battery level of the connected Bluetooth *headphones* (not car audio or speakers),
 * for the gym widget and timer screen.
 *
 * Android has no public API for this. Its own Settings app shows it from
 * BluetoothDevice.getBatteryLevel() and the BATTERY_LEVEL_CHANGED broadcast (both
 * hidden, but open to apps holding BLUETOOTH_CONNECT — the same values battery
 * widgets use). Headphones that don't report battery over Bluetooth give nothing.
 */
object HeadsetBattery {
    data class Info(val name: String, val level: Int) {
        val low: Boolean get() = isLow(level)
    }

    private const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
    private const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
    const val LOW_BELOW = 30

    /** Below 30 % → shown red and blinking. */
    fun isLow(level: Int) = level in 0 until LOW_BELOW

    /** Bluetooth device classes that are headphones/earbuds/headsets worn by a person. */
    fun isHeadsetClass(deviceClass: Int) = deviceClass == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ||
        deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES

    private val _info = MutableStateFlow<Info?>(null)
    val info: StateFlow<Info?> = _info.asStateFlow()

    private val reported = HashMap<String, Int>() // address → last broadcast level
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private lateinit var app: Context
    private var started = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_BATTERY_LEVEL_CHANGED) {
                val d: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                if (d != null) reported[d.address] = level
            }
            // Connect/disconnect/battery: re-read which headphones are on and their level.
            main.postDelayed({ refresh() }, 500)
        }
    }

    fun init(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        val filter = IntentFilter().apply {
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        probe()
        refresh()
    }

    /** Asks which A2DP device is connected and reads its battery. */
    fun refresh() {
        if (!started) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) { _info.value = null; return }
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) { _info.value = null; return }
        adapter.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val devices = try { (proxy as BluetoothA2dp).connectedDevices } catch (_: SecurityException) { emptyList() }
                runCatching { adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy) }
                val found = devices.mapNotNull { d ->
                    try {
                        val cls = d.bluetoothClass?.deviceClass ?: return@mapNotNull null
                        if (!isHeadsetClass(cls)) return@mapNotNull null
                        val level = readLevel(d).takeIf { it in 0..100 } ?: reported[d.address]?.takeIf { it in 0..100 }
                            ?: return@mapNotNull null
                        Info(d.name ?: d.address, level)
                    } catch (_: SecurityException) { null }
                }.minByOrNull { it.level } // two earbuds/devices: show the emptier one
                _info.value = found
            }
            override fun onServiceDisconnected(profile: Int) {}
        }, BluetoothProfile.A2DP)
    }

    /** Debug Log line saying whether this Android lets the app read headset battery at all. */
    private fun probe() {
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val r = runCatching {
            val d = adapter.getRemoteDevice("00:11:22:33:44:55")
            BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(d)
        }
        val e = r.exceptionOrNull()
        val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
        DebugLog.log(
            app,
            when {
                e == null -> "Headset battery API: available (dummy device → ${r.getOrNull()})"
                cause is SecurityException -> "Headset battery API: available, needs Nearby devices permission"
                else -> "Headset battery API: blocked (${cause?.javaClass?.simpleName}: ${cause?.message})"
            },
        )
    }

    private fun readLevel(d: BluetoothDevice): Int = runCatching {
        BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(d) as Int
    }.getOrDefault(-1)
}
