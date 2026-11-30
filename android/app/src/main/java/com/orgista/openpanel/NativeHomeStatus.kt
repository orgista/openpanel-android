package com.orgista.openpanel

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import org.json.JSONObject

data class NativeSessionAction(val action: String, val requestId: String? = null)

class NativeHomeStatus(private val context: Context) {
    @Suppress("MissingPermission", "DEPRECATION")
    fun apply(snapshot: JSONObject): JSONObject {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = try { connectivity?.activeNetwork?.let { connectivity.getNetworkCapabilities(it) } }
            catch (_: SecurityException) { null }
        val wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val ssid = try { if (wifi) context.getSystemService(android.net.wifi.WifiManager::class.java)?.connectionInfo?.ssid
            ?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == android.net.wifi.WifiManager.UNKNOWN_SSID } else null }
            catch (_: SecurityException) { null }
        val bluetooth = try { if (android.os.Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.let { adapter ->
                adapter.isEnabled && listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET).any {
                    adapter.getProfileConnectionState(it) == BluetoothAdapter.STATE_CONNECTED
                }
            } == true
        } else false } catch (_: SecurityException) { false }
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val television = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        return snapshot.put("wifi", if (wifi) "Wi-Fi: ${ssid ?: "connected"}" else "Wi-Fi disconnected")
            .put("bluetooth", if (bluetooth) "Bluetooth connected" else "Bluetooth disconnected")
            .put("battery", if (!television && level >= 0 && scale > 0) "Battery ${level * 100 / scale}%${if (plugged != 0) ", charging" else ""}" else "")
            .put("showTimeSummary", !television)
    }
}
