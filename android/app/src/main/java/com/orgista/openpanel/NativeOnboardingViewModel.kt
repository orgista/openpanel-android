package com.orgista.openpanel

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

class NativeOnboardingViewModel(
    private val store: PanelStore,
    private val pinRepository: NativePinRepository,
    private val adminRepository: NativeAdminRepository? = null,
    val deviceProfile: NativeDeviceProfile,
    scope: CoroutineScope? = null,
    private val storageErrorFlow: StateFlow<Boolean>? = null,
    private val context: Context? = null,
    private val activity: MainActivity? = null,
    initialStorageError: Boolean = false,
    private val onFinished: (suspend () -> Unit)? = null,
    private val importLegacy: suspend () -> Unit = { (context ?: activity)?.let { LegacyWebStorage.run(it, store) } },
) : ViewModel() {
    private val work = scope ?: viewModelScope
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(NativeOnboardingUiState(loading = true, storageError = initialStorageError,
        isTelevision = deviceProfile.isTelevision, isFireOs = deviceProfile.isFireOs, remoteMode = deviceProfile.remoteUi))
    val uiState = mutable.asStateFlow()
    val panelState: StateFlow<PanelState> = store.state
    val acceptedSettings: JSONObject? = ManagedSettingsFile.acceptedSettings()
    val managedNotifications: Boolean get() = acceptedSettings?.optJSONObject("kiosk")?.has("manageNotifications") == true
    val managedCatalogs: Boolean get() = acceptedSettings?.has("catalogs") == true
    val managedYouTube: Boolean get() = acceptedSettings?.has("youtubeChannels") == true

    init {
        work.launch { mutex.withLock { load() } }
        storageErrorFlow?.let { errors -> work.launch { errors.collect { if (it) mutable.value = mutable.value.copy(storageError = true, loading = false) } } }
    }

    private fun json(value: String?) = JSONObject(value ?: "{}")
    private fun strings(array: JSONArray?) = (0 until (array?.length() ?: 0)).mapNotNull { array?.opt(it) as? String }.toSet()
    private val managed: Boolean get() {
        val ctx = context ?: activity ?: return false
        return (ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).isDeviceOwnerApp(NotificationBlockPolicy.ARBORXR_DPC_PACKAGE)
    }

    private suspend fun load() {
        if (withTimeoutOrNull(5_000) { loadStored(); true } != true) {
            mutable.value = mutable.value.copy(loading = false, busy = false, storageError = true)
        }
    }

    private suspend fun loadStored() {
        try {
            if (withTimeoutOrNull(5_000) { store.state.first { it.loaded && it.imported } } == null) {
                mutable.value = mutable.value.copy(loading = false, busy = false, storageError = true)
                return
            }
            pinRepository.recoverPendingChange()
            val saved = store.snapshot()
            val admin = saved.values["openpanel.admin.v1"]?.let(::JSONObject)
            val configured = admin != null
            val native = store.native.value
            val missingAdmin = !configured && !native.verifier.isNullOrEmpty()
            if (missingAdmin && !NativePinCrypto.isLegacyVerifier(native.verifier)) {
                mutable.value = mutable.value.copy(loading = false, busy = false, storageError = true, managerResetRequired = true)
                return
            }
            if (admin != null) check(admin.optString("pinHash").isNotBlank() && admin.optString("answerHash").isNotBlank() && admin.optString("question").isNotBlank())
            val rawMode = saved.values["openpanel.appMode.v1"]
            val mode = when { deviceProfile.isFireOs -> "standalone"; managed -> "companion"; rawMode in setOf("standalone", "companion") -> rawMode; else -> null }
            val steps = NativeOnboardingPolicy.stepsForDevice(deviceProfile.isTelevision, mode)
            val staleProgress = configured && saved.values["openpanel.standalone.onboarded.v1"] == "1"
            val savedProgress = if (staleProgress) null else NativeOnboardingProgress.fromJson(saved.values["openpanel.standalone.onboarding.progress.v1"])
            if (staleProgress && saved.values["openpanel.standalone.onboarding.progress.v1"] != null) {
                store.updateState(mapOf("openpanel.standalone.onboarding.progress.v1" to null)) {}
            }
            val target = if (!configured) NativeOnboardingStep.AdminPin else if (savedProgress == null) NativeOnboardingStep.KidPin
                else NativeOnboardingProgress.mapToStep(savedProgress, deviceProfile.isTelevision)
            val index = steps.indexOf(target).coerceIn(if (configured) 1 else 0, steps.lastIndex)
            val hidden = savedProgress?.hiddenPackages?.toSet() ?: strings(json(saved.values["openpanel.adminSettings.v1"]).optJSONArray("hiddenAppIds"))
            if (mode != null && rawMode != mode) {
                store.updateState(mapOf("openpanel.appMode.v1" to mode, "openpanel.standalone.onboarding.progress.v1" to progress(steps[index], hidden))) {}
                (context ?: activity)?.let { KioskState.setMode(it, mode) }
            }
            val active = (configured || missingAdmin) && pinRepository.adminSessionActive()
            if (active) pinRepository.allowRenewal()
            mutable.value = mutable.value.copy(loading = false, busy = false, storageError = storageErrorFlow?.value == true,
                mode = mode, steps = steps, stepIndex = index, step = if (mode == null) NativeOnboardingStep.Mode else steps[index],
                hiddenPackages = hidden, adminConfigured = configured, missingAdminRecord = missingAdmin, managerResetRequired = false, kidPinConfigured = saved.values["openpanel.kid-pin.v1"] != null,
                isFinished = false, message = null, recoveryQuestion = admin?.optString("question"), authenticationRequired = (configured || missingAdmin) && !active, error = null)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { mutable.value = mutable.value.copy(loading = false, busy = false, storageError = true) }
    }

    private fun progress(step: NativeOnboardingStep, hidden: Set<String>) = NativeOnboardingProgress(
        NativeOnboardingProgress.webStepIndex(step, deviceProfile.isTelevision), hidden.sorted(), step.name).toJson()

    fun touchSession() {
        pinRepository.allowRenewal()
        pinRepository.touchAdminSession()
    }

    fun clearError() { mutable.value = mutable.value.copy(error = null) }
    fun refreshSession() {
        if ((mutable.value.adminConfigured || mutable.value.missingAdminRecord) && !pinRepository.adminSessionActive()) mutable.value = mutable.value.copy(authenticationRequired = true)
        else if (pinRepository.adminSessionActive()) touchSession()
    }
    private fun requireSession() {
        if (!mutable.value.adminConfigured || !pinRepository.adminSessionActive()) {
            mutable.value = mutable.value.copy(authenticationRequired = mutable.value.adminConfigured)
            throw AdminAuthRequired()
        }
        touchSession()
    }
    private fun transition(action: suspend () -> Unit) {
        if (mutable.value.busy || mutable.value.loading || mutable.value.storageError) return
        touchSession()
        mutable.value = mutable.value.copy(busy = true, error = null, message = null)
        work.launch {
            try { mutex.withLock { action() } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: AdminAuthRequired) { mutable.value = mutable.value.copy(authenticationRequired = true, error = "Enter Admin PIN again.") }
            catch (_: Exception) { mutable.value = mutable.value.copy(error = "Could not save setup. Try again.") }
            finally { mutable.value = mutable.value.copy(busy = false) }
        }
    }

    fun reload() { work.launch { mutex.withLock { load() } } }
    fun chooseMode(mode: String) = transition {
        if (mutable.value.adminConfigured) requireSession()
        check(mutable.value.mode == null)
        val selected = when { deviceProfile.isFireOs -> "standalone"; managed -> "companion"; else -> mode }
        if (selected !in setOf("standalone", "companion")) { mutable.value = mutable.value.copy(error = "Choose a management mode."); return@transition }
        val steps = NativeOnboardingPolicy.stepsForDevice(deviceProfile.isTelevision, selected)
        val index = if (mutable.value.adminConfigured) 1 else 0
        try {
            store.updateState(mapOf("openpanel.appMode.v1" to selected, "openpanel.standalone.onboarding.progress.v1" to progress(steps[index], mutable.value.hiddenPackages))) { if (it.values["openpanel.admin.v1"] != null) requireSession() }
            (context ?: activity)?.let { KioskState.setMode(it, selected) }
            mutable.value = mutable.value.copy(mode = selected, steps = steps, stepIndex = index, step = steps[index], error = null)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { mutable.value = mutable.value.copy(error = "Could not save mode selection.") }
    }

    suspend fun submitAdminPin(pin: String, confirmPin: String, question: String, answer: String): Boolean = mutex.withLock {
        if (mutable.value.busy) return@withLock false
        val error = when {
            mutable.value.mode == null -> "Choose a management mode."
            !pin.matches(Regex("[0-9]{4}")) -> "Use four digits."
            pin != confirmPin -> "Those PINs didn't match. Start again."
            NativePinRepository.normalizeAnswer(answer).length < 2 -> "Enter a recovery answer you'll remember."
            question.isBlank() -> "Choose a recovery question."
            else -> null
        }
        if (error != null) { mutable.value = mutable.value.copy(error = error); return@withLock false }
        mutable.value = mutable.value.copy(busy = true, error = null)
        try {
            pinRepository.setupAdmin(pin, question, answer, renewable = true)
            touchSession()
            mutable.value = mutable.value.copy(adminConfigured = true, missingAdminRecord = false, recoveryQuestion = question, authenticationRequired = false)
            advance()
            true
        } catch (_: AdminPinNotSaved) {
            mutable.value = mutable.value.copy(error = "Could not save the PIN on this device. OpenPanel will try again when it restarts.")
            false
        } catch (_: AdminAuthRequired) {
            load()
            mutable.value = mutable.value.copy(error = "Enter Admin PIN again.")
            false
        } catch (_: java.io.IOException) {
            load()
            mutable.value = mutable.value.copy(error = "Could not save the admin PIN. Try again.")
            false
        } catch (_: IllegalArgumentException) {
            mutable.value = mutable.value.copy(error = "Use a different PIN from the kid PIN.")
            false
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { mutable.value = mutable.value.copy(error = "Could not save the admin PIN. Try again."); false }
        finally { mutable.value = mutable.value.copy(busy = false) }
    }
    suspend fun submitKidPin(pin: String, confirmPin: String): Boolean = mutex.withLock {
        if (mutable.value.busy) return@withLock false
        if (!mutable.value.adminConfigured) { mutable.value = mutable.value.copy(error = "Create an admin PIN before continuing."); return@withLock false }
        if (pin != confirmPin) { mutable.value = mutable.value.copy(error = "PINs do not match."); return@withLock false }
        mutable.value = mutable.value.copy(busy = true, error = null)
        try {
            requireSession()
            pinRepository.setKidPin(pin)
            touchSession()
            mutable.value = mutable.value.copy(kidPinConfigured = true)
            advance()
            true
        } catch (_: AdminAuthRequired) {
            refreshSession()
            mutable.value = mutable.value.copy(error = "Enter Admin PIN again.")
            false
        } catch (collision: IllegalArgumentException) {
            throw collision
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            mutable.value = mutable.value.copy(error = "Could not save kid PIN. Try again.")
            false
        } finally {
            mutable.value = mutable.value.copy(busy = false)
        }
    }
    suspend fun skipKidPin() = mutex.withLock {
        if (mutable.value.busy) return@withLock
        if (!mutable.value.adminConfigured) { mutable.value = mutable.value.copy(error = "Create an admin PIN before continuing."); return@withLock }
        mutable.value = mutable.value.copy(busy = true, error = null)
        try {
            requireSession()
            advance()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: AdminAuthRequired) { refreshSession() }
        catch (_: Exception) { mutable.value = mutable.value.copy(error = "Could not save setup. Try again.") }
        finally { mutable.value = mutable.value.copy(busy = false) }
    }
    fun nextStep() = transition { advance() }
    fun saveApps(hidden: Set<String>) = transition { requireSession(); advance(hidden) }
    private suspend fun advance(hidden: Set<String> = mutable.value.hiddenPackages) {
        val current = mutable.value
        if (!current.adminConfigured) { mutable.value = current.copy(error = "Create an admin PIN before continuing."); return }
        requireSession()
        check(current.mode != null)
        if (current.mode == "companion" && current.step == NativeOnboardingStep.KidPin) { complete(); return }
        val next = (current.stepIndex + 1).coerceAtMost(current.steps.lastIndex)
        store.updateState(mapOf("openpanel.standalone.onboarding.progress.v1" to progress(current.steps[next], hidden))) { requireSession() }
        mutable.value = mutable.value.copy(stepIndex = next, step = current.steps[next], hiddenPackages = hidden, error = null, message = null)
    }
    fun goBack(): Boolean {
        val current = mutable.value
        if (current.loading || current.storageError || current.authenticationRequired || current.busy || current.stepIndex <= if (current.adminConfigured) 1 else 0) return false
        transition {
            requireSession()
            val next = mutable.value.stepIndex - 1
            store.updateState(mapOf("openpanel.standalone.onboarding.progress.v1" to progress(current.steps[next], current.hiddenPackages))) { requireSession() }
            mutable.value = mutable.value.copy(stepIndex = next, step = current.steps[next])
        }
        return true
    }
    fun finish() = transition { complete() }
    private suspend fun complete() {
        val current = mutable.value
        if (!current.adminConfigured) { mutable.value = current.copy(error = "Create an admin PIN before continuing."); return }
        requireSession()
        check(current.step == NativeOnboardingStep.Optional || current.mode == "companion" && current.step == NativeOnboardingStep.KidPin)
        store.adminSettingsMutex.withLock {
            val saved = store.snapshot()
            val settings = json(saved.values["openpanel.adminSettings.v1"])
            if (current.mode == "standalone") settings.put("hiddenAppIds", JSONArray(current.hiddenPackages.sorted()))
            requireSession()
            store.updateState(mapOf("openpanel.appMode.v1" to requireNotNull(current.mode),
                "openpanel.standalone.onboarded.v1" to if (current.mode == "standalone") "1" else saved.values["openpanel.standalone.onboarded.v1"],
                "openpanel.standalone.onboarding.progress.v1" to null, "openpanel.adminSettings.v1" to settings.toString())) { requireSession() }
        }
        (context ?: activity)?.let { KioskState.setMode(it, requireNotNull(current.mode)) }
        mutable.value = mutable.value.copy(step = NativeOnboardingStep.Finished, isFinished = true, busy = false, message = null)
        onFinished?.invoke()
    }

    suspend fun authenticateAdmin(pin: String) = authenticate { pinRepository.verifyAdmin(pin) }
    suspend fun recoverAdmin(answer: String) = authenticate { pinRepository.verifyAdminAnswer(answer) }
    private suspend fun authenticate(verify: suspend () -> Boolean): Boolean = mutex.withLock {
        mutable.value = mutable.value.copy(busy = true, error = null)
        try {
            val ok = verify()
            if (ok) {
                touchSession()
                if (mutable.value.missingAdminRecord) store.updateState(mapOf("openpanel.standalone.onboarded.v1" to null,
                    "openpanel.standalone.onboarding.progress.v1" to null)) { requireAdmin(pinRepository.adminSessionActive()) }
            }
            val wait = if (ok) 0 else pinRepository.lockoutRemaining(NativePinKind.Admin)
            mutable.value = mutable.value.copy(authenticationRequired = !ok,
                error = if (ok) null else if (wait > 0) "Try again in ${(wait + 999) / 1000} s." else "Incorrect PIN or recovery answer.")
            ok
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { mutable.value = mutable.value.copy(error = "Could not verify Admin. Try again."); false }
        finally { mutable.value = mutable.value.copy(busy = false) }
    }
    suspend fun retrySettings() = mutex.withLock {
        importLegacy()
        load()
        mutable.value = mutable.value.copy(managerResetRequired = store.legacyImport.resetRequired.value || mutable.value.managerResetRequired)
    }

    private fun repository() = requireNotNull(adminRepository)
    suspend fun readApps() = repository().apps(store.snapshot())
    suspend fun readDevice(): NativeAdminDevice {
        withContext(Dispatchers.IO) {
            val ctx = context ?: activity ?: return@withContext
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            if (dpm.isDeviceOwnerApp(ctx.packageName)) {
                val permissions = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 31) permissions += listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                if (Build.VERSION.SDK_INT >= 33) permissions += Manifest.permission.NEARBY_WIFI_DEVICES
                permissions.forEach { permission ->
                    try { dpm.setPermissionGrantState(OpenPanelDeviceAdminReceiver.getComponentName(ctx), ctx.packageName, permission, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED) }
                    catch (denied: SecurityException) { android.util.Log.w("OpenPanel", "Permission grant unavailable", denied) }
                }
            }
        }
        return repository().readDevice()
    }
    suspend fun toggleHideLockScreen(disabled: Boolean) = withContext(Dispatchers.IO) {
        requireSession()
        val ctx = requireNotNull(context ?: activity)
        val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        check(dpm.isDeviceOwnerApp(ctx.packageName))
        check(dpm.setKeyguardDisabled(OpenPanelDeviceAdminReceiver.getComponentName(ctx), disabled))
        KioskState.setKeyguardDisabled(ctx, disabled)
    }
    private val connectivity by lazy { NativeConnectivityRepository(requireNotNull(activity)) }
    fun grantPermission(key: String) {
        if (key in setOf("wifi", "bluetooth")) {
            work.launch {
                if (key == "wifi") connectivity.scanWifi() else connectivity.scanBluetooth()
                connectivity.state.value.error?.let { mutable.value = mutable.value.copy(error = it) }
            }
            return
        }
        try { repository().grant(key) }
        catch (_: SecurityException) { refreshSession(); mutable.value = mutable.value.copy(error = "Could not open permission settings.") }
        catch (_: Exception) { mutable.value = mutable.value.copy(error = "Could not open permission settings.") }
    }
    suspend fun readWifiSsid(): String? = withContext(Dispatchers.IO) {
        val ctx = context ?: activity ?: return@withContext null
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@withContext null
            val active = cm.activeNetwork ?: return@withContext null
            val caps = cm.getNetworkCapabilities(active) ?: return@withContext null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@withContext null

            val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@withContext null
            @Suppress("DEPRECATION")
            val info = wifi.connectionInfo ?: return@withContext null
            var ssid = info.ssid ?: return@withContext null
            ssid = ssid.replace("\"", "")
            if (ssid == "<unknown ssid>" || ssid.isBlank()) null else ssid
        } catch (_: SecurityException) {
            null
        }
    }
    fun openWifi() {
        touchSession()
        val ctx = activity ?: context ?: return
        val actions = NativeOnboardingPolicy.wifiActions(Build.VERSION.SDK_INT, pinRepository.adminSessionActive())
        if (actions.isEmpty()) {
            mutable.value = mutable.value.copy(error = "Enter the Admin PIN to open Wi-Fi settings on this device.")
            return
        }
        for (action in actions) {
            val intent = Intent(action)
            if (ctx !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(intent); return } catch (_: Exception) { }
        }
        mutable.value = mutable.value.copy(error = "Could not open Wi-Fi settings.")
    }
    suspend fun setNotifications(enabled: Boolean) { requireSession(); repository().setNotifications(enabled) }
    suspend fun optimizeDevice(notifications: Boolean) { requireSession(); repository().optimizeApps(notifications) }
    suspend fun restoreDevice() { requireSession(); repository().restoreApps() }
    suspend fun setOptionalApp(id: String, hidden: Boolean) { requireSession(); repository().setOptionalApp(id, hidden) }
    suspend fun uninstallOptionalApp(id: String) = withContext(Dispatchers.Main) { requireSession(); repository().uninstallOptionalApp(id) }

    private suspend fun contentAction(error: String, success: String, action: suspend () -> Unit): Boolean {
        if (mutable.value.busy) return false
        mutable.value = mutable.value.copy(busy = true, error = null, message = null)
        return try { requireSession(); action(); mutable.value = mutable.value.copy(message = success); true }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: AdminAuthRequired) { refreshSession(); mutable.value = mutable.value.copy(error = "Enter Admin PIN again."); false }
        catch (_: Exception) { mutable.value = mutable.value.copy(error = error); false }
        finally { mutable.value = mutable.value.copy(busy = false) }
    }
    private suspend fun enableLibrary() {
        val repo = repository()
        if (!repo.managedSection("kiosk").has("libraryEnabled")) repo.setPreference("libraryEnabled", true)
    }
    suspend fun importPublication(uri: Uri): Boolean {
        var addedTitle = ""
        val ok = contentAction("The selected file could not be imported.", "Publication is ready offline.") {
            val pub = repository().importPublication(uri)
            addedTitle = pub.optString("title")
            enableLibrary()
        }
        if (ok && addedTitle.isNotBlank()) mutable.value = mutable.value.copy(message = "$addedTitle is ready offline.")
        return ok
    }
    suspend fun addCatalog(url: String, title: String): Boolean {
        var addedTitle = title
        val added = contentAction("That OPDS catalog could not be added.", "Catalog was added.") {
            val catalog = repository().addCatalog(url, title)
            addedTitle = catalog.optString("title")
            enableLibrary()
        }
        if (added && addedTitle.isNotBlank()) mutable.value = mutable.value.copy(message = "$addedTitle was added.")
        return added
    }
    suspend fun addYouTubeChannel(input: String): Boolean {
        if (input.trim().length < 2) { mutable.value = mutable.value.copy(error = "Enter a channel name, @handle, or URL."); return false }
        if (mutable.value.busy) return false
        mutable.value = mutable.value.copy(busy = true, error = null, message = null)
        return try {
            requireSession()
            val channel = repository().verifyChannel(input.trim())
            val title = channel.getString("title")
            repository().addYouTube(channel.getString("sourceUrl"), title, channel.optString("thumbnailUrl").takeIf { it.isNotBlank() })
            mutable.value = mutable.value.copy(message = "Added: $title")
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: AdminAuthRequired) { refreshSession(); mutable.value = mutable.value.copy(error = "Enter Admin PIN again."); false }
        catch (failed: YouTubeVerifier.YouTubeVerificationException) {
            mutable.value = mutable.value.copy(error = NativeOnboardingPolicy.youtubeChannelError(failed.code, input)); false
        } catch (_: java.io.IOException) {
            mutable.value = mutable.value.copy(error = NativeOnboardingPolicy.youtubeChannelError("YOUTUBE_CHANNEL_LOOKUP_FAILED", input)); false
        } catch (_: Exception) {
            mutable.value = mutable.value.copy(error = NativeOnboardingPolicy.youtubeChannelError(null, input)); false
        } finally { mutable.value = mutable.value.copy(busy = false) }
    }
}
