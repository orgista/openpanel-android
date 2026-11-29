package com.orgista.openpanel

import android.Manifest
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder


data class NativeWifiNetwork(val ssid: String, val signal: Int, val secured: Boolean = false, val connected: Boolean = false, val canForget: Boolean = false, val capabilities: String = "")
data class NativeBtDevice(val address: String, val name: String, val paired: Boolean = false, val connected: Boolean = false, val listenOrPlay: Boolean = false)
data class NativeConnectivityState(
    val networks: List<NativeWifiNetwork> = emptyList(), val devices: List<NativeBtDevice> = emptyList(),
    val bluetoothEnabled: Boolean = false, val scanning: Boolean = false, val error: String? = null,
    val scanKind: String? = null,
    val notice: String? = null, val managedBy: String = "none", val approval: String = "unknown",
    val places: List<String> = emptyList(),
)

object NativeConnectivityRules {
    const val ARBORXR_MESSAGE = "This tablet's Wi-Fi is managed by ArborXR. Add this network in ArborXR and the tablet will join it."
    const val KIOSK_MESSAGE = "Android needs a one-time approval for OpenPanel to add networks, and the kiosk hides that prompt."
    fun bluetooth(devices: List<NativeBtDevice>, touch: Boolean) = devices.filter { it.name.isNotBlank() && (!touch || it.paired || it.listenOrPlay) }
    fun isManaged(network: NativeWifiNetwork) = network.connected && !network.canForget
    fun signalBars(signal: Int) = when { signal >= 75 -> 4; signal >= 50 -> 3; signal >= 25 -> 2; else -> 1 }
    fun approvalNotice(approval: String, lockTask: Boolean, managedBy: String): String? {
        if (approval == "approved" || approval != "rejected" && (!lockTask || managedBy == "deviceOwner")) return null
        return if (managedBy == "arborxr") ARBORXR_MESSAGE else KIOSK_MESSAGE
    }
}

/** The native sheet calls platform APIs directly; connectivity never depends on a PIN session. */
@Suppress("DEPRECATION", "MissingPermission")
class NativeConnectivityRepository(private val activity: MainActivity) {
    private val context = activity.applicationContext
    private val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val policy = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val ownership = context.getSharedPreferences("wifi_ownership", Context.MODE_PRIVATE)
    private val adapter get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val owner get() = policy.isDeviceOwnerApp(context.packageName)
    private val operationSequence = java.util.concurrent.atomic.AtomicLong()
    private val mutable = MutableStateFlow(NativeConnectivityState())
    val state = mutable.asStateFlow()

    init {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                callbackFlow {
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) { trySend(Unit) }
                    }
                    val filter = IntentFilter().apply {
                        addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                        addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                        addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                        addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                    }
                    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
                    trySend(Unit)
                    awaitClose { context.unregisterReceiver(receiver) }
                }.collect { refreshBluetooth() }
            }
        }
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    private suspend fun permissions(names: Array<String>): Boolean {
        val missing = names.filterNot(::granted)
        if (missing.isEmpty()) return true
        withContext(Dispatchers.Main) { activity.requestPermissions(missing.toTypedArray(), 3203) }
        mutable.value = mutable.value.copy(error = "Permission is required. Allow access, then scan again.")
        return false
    }
    private fun btPermissions() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun wifiPermissions() = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    suspend fun refreshBluetooth() = withContext(Dispatchers.IO) {
        val bt = adapter
        if (!BluetoothAccess.canReadAdapterState(Build.VERSION.SDK_INT, granted(Manifest.permission.BLUETOOTH_CONNECT))) return@withContext
        try {
            val enabled = bt?.isEnabled == true
            val paired = if (enabled) bt!!.bondedDevices.map(::device) else emptyList()
            mutable.update { it.copy(bluetoothEnabled = enabled, devices = if (enabled) (paired + it.devices.filterNot { device -> device.paired }).distinctBy { device -> device.address } else emptyList()) }
        } catch (error: SecurityException) { mutable.value = mutable.value.copy(error = "Bluetooth permission is required.") }
    }

    suspend fun refreshWifiConnection() = withContext(Dispatchers.IO) {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) return@withContext
        try {
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val connected = connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            val ssid = if (connected) wifi.connectionInfo?.ssid?.removeSurrounding("\"") else null
            mutable.update { it.copy(networks = it.networks.map { network -> network.copy(connected = network.ssid == ssid) }.sortedByDescending { network -> network.connected }) }
        } catch (error: SecurityException) {
            android.util.Log.w("OpenPanel", "Wi-Fi connection status unavailable", error)
        }
    }

    suspend fun scanWifi() = operation("Could not scan Wi-Fi networks.") {
        if (!permissions(wifiPermissions())) return@operation
        check(wifi.isWifiEnabled) { "Wi-Fi is disabled." }
        val location = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val enabled = if (Build.VERSION.SDK_INT >= 28) location.isLocationEnabled else Settings.Secure.getInt(context.contentResolver, Settings.Secure.LOCATION_MODE, 0) != 0
        check(enabled) { "Location Services must be on for this device to see nearby Wi-Fi networks." }
        mutable.value = mutable.value.copy(scanning = true, scanKind = "wifi")
        withTimeoutOrNull(8_000) {
            callbackFlow {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) { trySend(Unit) }
                }
                ContextCompat.registerReceiver(context, receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_EXPORTED)
                if (!wifi.startScan()) trySend(Unit)
                awaitClose { context.unregisterReceiver(receiver) }
            }.first()
        }
        val current = wifi.connectionInfo?.ssid?.removeSurrounding("\"")
        val forgettable = forgettable()
        val networks = wifi.scanResults.filter { it.SSID.isNotBlank() }.sortedByDescending { it.level }.distinctBy { it.SSID }.map { result ->
            NativeWifiNetwork(result.SSID, WifiManager.calculateSignalLevel(result.level, 100), listOf("WPA", "WEP", "EAP", "SAE").any { result.capabilities.contains(it) }, result.SSID == current, result.SSID in forgettable, result.capabilities)
        }.sortedByDescending { it.connected }
        val approval = approval()
        val manager = manager()
        mutable.value = mutable.value.copy(networks = networks, managedBy = manager, approval = approval,
            notice = NativeConnectivityRules.approvalNotice(approval, locked(), manager))
    }

    private fun manager() = WifiAddDecisions.managedBy(policy.isDeviceOwnerApp(NotificationBlockPolicy.ARBORXR_DPC_PACKAGE), owner)
    private fun locked() = (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
    private fun approval(): String {
        if (owner) return "approved"
        if (Build.VERSION.SDK_INT < 33) return "unknown"
        try { WifiApprovalStatusReader().use { reader ->
            val status = reader.read { executor, onStatus ->
                val listener = WifiManager.SuggestionUserApprovalStatusListener { onStatus.accept(it) }
                wifi.addSuggestionUserApprovalStatusListener(executor, listener)
                Runnable { wifi.removeSuggestionUserApprovalStatusListener(listener) }
            }
            return WifiAddDecisions.approvalFromStatus(Build.VERSION.SDK_INT, status)
        } } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: RuntimeException) {
            android.util.Log.w("OpenPanel", "Wi-Fi approval status unavailable", error)
        }
        return "unknown"
    }

    private fun forgettable(): Set<String> {
        val owned = if (Build.VERSION.SDK_INT >= 30) wifi.networkSuggestions.mapNotNull { it.ssid }.toMutableSet() else ownership.all.keys.toMutableSet()
        configuredNetworks().forEach { network ->
            val ssid = network.SSID.removeSurrounding("\"")
            if (WifiForgetPolicy.canForget(owner, ownership.contains(ssid))) owned.add(ssid)
        }
        return owned
    }

    private fun configuredNetworks(): List<WifiConfiguration> = try {
        wifi.configuredNetworks.orEmpty()
    } catch (error: SecurityException) {
        android.util.Log.w("OpenPanel", "Saved Wi-Fi ownership unavailable", error)
        emptyList()
    }

    suspend fun connect(ssid: String, password: String) = operation("Could not connect to this network.") {
        require(ssid.isNotBlank())
        if (!permissions(wifiPermissions())) return@operation
        if (LandscapeOrientationLock.isFireDevice(Build.MANUFACTURER, Build.BRAND)) {
            withContext(Dispatchers.Main) { WifiController.openWifiPanel(activity) }
            return@operation
        }
        val scan = mutable.value.networks.find { it.ssid == ssid }
        require(scan?.secured != true || password.length >= 8) { "Wi-Fi passwords have at least 8 characters." }
        val security = WifiAddDecisions.chooseSecurity(scan?.capabilities, password.isNotEmpty())
        if (Build.VERSION.SDK_INT < 29 || WifiAddDecisions.choosePath(owner, Build.VERSION.SDK_INT) == WifiAddDecisions.Path.SAVE_NETWORK) {
            val configuration = WifiConfiguration().apply {
                SSID = quote(ssid)
                if (security == WifiAddDecisions.Security.OPEN) allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                else {
                    allowedKeyManagement.set(if (Build.VERSION.SDK_INT >= 29 && security == WifiAddDecisions.Security.WPA3_SAE) WifiConfiguration.KeyMgmt.SAE else WifiConfiguration.KeyMgmt.WPA_PSK)
                    preSharedKey = quote(password)
                }
            }
            val id = wifi.addNetwork(configuration)
            check(id >= 0 && wifi.enableNetwork(id, true))
            ownership.edit().putBoolean(ssid, password.isNotEmpty()).apply()
            wifi.reconnect()
            mutable.value = mutable.value.copy(notice = "Connecting to $ssid…")
        } else {
            val builder = WifiNetworkSuggestion.Builder().setSsid(ssid)
            when (security) {
                WifiAddDecisions.Security.WPA3_SAE -> builder.setWpa3Passphrase(password)
                WifiAddDecisions.Security.WPA2_PSK -> builder.setWpa2Passphrase(password)
                else -> Unit
            }
            val suggestions = listOf(builder.build())
            var result = wifi.addNetworkSuggestions(suggestions)
            if (result == WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE) {
                wifi.removeNetworkSuggestions(suggestions); result = wifi.addNetworkSuggestions(suggestions)
            }
            check(result == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS)
            ownership.edit().putBoolean(ssid, password.isNotEmpty()).apply()
            val approval = approval()
            val manager = manager()
            if (WifiAddDecisions.shouldRemoveSuggestion(approval, locked())) {
                wifi.removeNetworkSuggestions(suggestions); ownership.edit().remove(ssid).apply()
            }
            mutable.value = mutable.value.copy(approval = approval, managedBy = manager,
                notice = NativeConnectivityRules.approvalNotice(approval, locked(), manager) ?: if (approval == "pending") "Approve OpenPanel in Android's Wi-Fi notification." else "Connecting to $ssid…")
        }
    }

    suspend fun forget(ssid: String) = operation("Could not forget this network.") {
        check(ssid in forgettable()) { "This network is managed by another app." }
        var removed = false
        configuredNetworks().filter { it.SSID.removeSurrounding("\"") == ssid }.forEach {
            check(WifiForgetPolicy.canForget(owner, ownership.contains(ssid)))
            check(wifi.removeNetwork(it.networkId)); wifi.saveConfiguration(); removed = true
        }
        if (!removed && Build.VERSION.SDK_INT >= 29) {
            val suggestions = if (Build.VERSION.SDK_INT >= 30) wifi.networkSuggestions.filter { it.ssid == ssid } else listOf(WifiNetworkSuggestion.Builder().setSsid(ssid).apply { if (ownership.getBoolean(ssid, false)) setWpa2Passphrase("unused-key") }.build())
            check(suggestions.isNotEmpty() && wifi.removeNetworkSuggestions(suggestions) == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS)
        }
        ownership.edit().remove(ssid).apply()
        mutable.value = mutable.value.copy(networks = mutable.value.networks.map { if (it.ssid == ssid) it.copy(connected = false, canForget = false) else it })
    }

    suspend fun scanBluetooth() = operation("Could not scan for Bluetooth devices.") {
        if (!permissions(btPermissions())) return@operation
        val bt = requireNotNull(adapter) { "Bluetooth unavailable." }
        check(bt.isEnabled) { "Turn on Bluetooth to scan." }
        mutable.value = mutable.value.copy(scanning = true, scanKind = "bluetooth", bluetoothEnabled = true, devices = bt.bondedDevices.map(::device))
        withTimeoutOrNull(15_000) {
            callbackFlow {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (intent.action == BluetoothAdapter.ACTION_DISCOVERY_FINISHED) trySend(Unit)
                        else {
                            val found = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                            val next = device(found)
                            mutable.update { it.copy(devices = it.devices.filterNot { device -> device.address == next.address } + next) }
                        }
                    }
                }
                ContextCompat.registerReceiver(context, receiver, IntentFilter().apply { addAction(BluetoothDevice.ACTION_FOUND); addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED) }, ContextCompat.RECEIVER_EXPORTED)
                bt.cancelDiscovery()
                if (!bt.startDiscovery()) trySend(Unit)
                awaitClose { bt.cancelDiscovery(); context.unregisterReceiver(receiver) }
            }.first()
        }
    }

    private fun device(device: BluetoothDevice): NativeBtDevice {
        val category = device.bluetoothClass
        val playable = category?.majorDeviceClass in setOf(BluetoothClass.Device.Major.AUDIO_VIDEO, BluetoothClass.Device.Major.PERIPHERAL) || category?.hasService(BluetoothClass.Service.AUDIO) == true
        val connected = try { device.javaClass.getMethod("isConnected").invoke(device) == true } catch (_: ReflectiveOperationException) { false }
        return NativeBtDevice(device.address, device.name.orEmpty(), device.bondState == BluetoothDevice.BOND_BONDED, connected, playable)
    }

    suspend fun pair(address: String, remove: Boolean) = operation(if (remove) "Could not unpair this device." else "Could not pair this device.") {
        if (!permissions(btPermissions())) return@operation
        val bt = requireNotNull(adapter) { "Bluetooth unavailable." }
        bt.cancelDiscovery()
        val target = bt.getRemoteDevice(address)
        val accepted = if (remove) target.javaClass.getMethod("removeBond").invoke(target) == true else target.createBond()
        check(accepted)
        mutable.value = mutable.value.copy(notice = if (remove) "Unpairing…" else "Pairing…")
    }

    suspend fun toggleBluetooth(enabled: Boolean) = operation("Could not change Bluetooth.") {
        if (!permissions(btPermissions())) return@operation
        val bt = requireNotNull(adapter) { "Bluetooth unavailable." }
        if (bt.isEnabled == enabled) return@operation
        withContext(Dispatchers.Main) {
            WifiController.toggleBluetooth(activity, enabled)
        }
    }

    suspend fun searchCity(query: String) = operation("Could not find this city.") {
        if (query.trim().length < 2) return@operation
        mutable.value = mutable.value.copy(scanning = true, scanKind = "weather", places = emptyList())
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val connection = URI("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=6&language=en&format=json").toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8_000; connection.readTimeout = 8_000
            check(connection.responseCode == 200)
            val body = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
            val results = body.optJSONArray("results")
            val places = (0 until (results?.length() ?: 0)).map { index ->
                val place = results!!.getJSONObject(index)
                JSONObject().put("name", place.getString("name")).put("region", place.optString("admin1")).put("country", place.optString("country"))
                    .put("latitude", place.getDouble("latitude")).put("longitude", place.getDouble("longitude")).toString()
            }
            mutable.value = mutable.value.copy(places = places, notice = if (places.isEmpty()) "No cities found." else null)
        } finally { connection.disconnect() }
    }

    private suspend fun operation(message: String, block: suspend () -> Unit) = withContext(Dispatchers.IO) {
        val sequence = operationSequence.incrementAndGet()
        mutable.value = mutable.value.copy(error = null, notice = null)
        try { block() }
        catch (error: kotlinx.coroutines.CancellationException) { throw error }
        catch (error: Exception) {
            android.util.Log.w("OpenPanel", message, error)
            mutable.value = mutable.value.copy(error = when {
                error is SecurityException -> "Permission is required. Allow access, then try again."
                error is IllegalStateException && error.message in setOf("Wi-Fi is disabled.", "Turn on Bluetooth to scan.", "Bluetooth unavailable.", "Location Services must be on for this device to see nearby Wi-Fi networks.", "This network is managed by another app.") -> error.message
                else -> message
            })
        } finally { if (operationSequence.get() == sequence) mutable.update { it.copy(scanning = false) } }
    }
    private fun quote(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
