package com.orgista.openpanel

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/** Process start work the Capacitor plugin used to do in its load(), now that no plugin loads. */
object AppStartup {
    private const val TAG = "OpenPanel"
    private val executor = Executors.newSingleThreadExecutor()
    private var started = false

    @JvmStatic @Synchronized fun start(context: Context) {
        if (started) return
        started = true
        val application = context.applicationContext
        watchVolume(application)
        executor.execute {
            grantSelfPermissionsAsOwner(application)
            purgeUnapprovedWifiSuggestions(application)
        }
    }

    /** Holds the volume limit while a child is inside another app, where OpenPanel sees no key presses. */
    private fun watchVolume(application: Context) {
        ContextCompat.registerReceiver(application, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (isMediaVolumeStream(intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_MUSIC))) {
                    KioskVolumePolicy.enforceTarget(context)
                }
            }
        }, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    @JvmStatic fun isMediaVolumeStream(stream: Int): Boolean = stream == AudioManager.STREAM_MUSIC

    @JvmStatic fun showVolumeHint(context: Context) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, "Try headphones", Toast.LENGTH_SHORT).show()
        }
    }

    /** Device Owner only: grant the Wi-Fi and Bluetooth runtime permissions without prompts. */
    private fun grantSelfPermissionsAsOwner(context: Context) {
        val policy = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
        if (!policy.isDeviceOwnerApp(context.packageName)) return
        val admin = OpenPanelDeviceAdminReceiver.getComponentName(context)
        val permissions = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) permissions += Manifest.permission.NEARBY_WIFI_DEVICES
        if (Build.VERSION.SDK_INT >= 31) permissions += listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        permissions.forEach { permission ->
            try { policy.setPermissionGrantState(admin, context.packageName, permission, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED) }
            catch (error: SecurityException) { Log.w(TAG, "Permission grant unavailable", error) }
        }
    }

    /** Android 13+: drops OpenPanel's Wi-Fi suggestions the user never approved, so none is left pending. */
    private fun purgeUnapprovedWifiSuggestions(context: Context) {
        if (Build.VERSION.SDK_INT < 33 || OptionalApps.isDeviceOwner(context)) return
        try {
            val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val status = WifiApprovalStatusReader().use { reader ->
                reader.read { executor, onStatus ->
                    val listener = WifiManager.SuggestionUserApprovalStatusListener { onStatus.accept(it) }
                    wifi.addSuggestionUserApprovalStatusListener(executor, listener)
                    Runnable { wifi.removeSuggestionUserApprovalStatusListener(listener) }
                }
            }
            if (!WifiAddDecisions.shouldPurgeAtLoad(Build.VERSION.SDK_INT, status)) return
            val own = wifi.networkSuggestions
            if (own.isEmpty()) return
            if (wifi.removeNetworkSuggestions(own) == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) {
                val ownership = context.getSharedPreferences("wifi_ownership", Context.MODE_PRIVATE).edit()
                own.forEach { suggestion -> suggestion.ssid?.let { ownership.remove(it) } }
                ownership.apply()
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            Log.w(TAG, "Wi-Fi suggestion cleanup skipped", error)
        }
    }
}
