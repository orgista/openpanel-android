package com.orgista.openpanel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class NativeOnboardingTest {
    private val scopes = mutableListOf<CoroutineScope>()
    @org.junit.After fun closeScopes() { scopes.forEach { it.cancel() } }


    @Test
    fun stepsForDeviceMatchesFormFactorAndMode() {
        assertEquals(NativeOnboardingPolicy.TABLET_STEPS, NativeOnboardingPolicy.stepsForDevice(false, "standalone"))
        assertEquals(NativeOnboardingPolicy.TELEVISION_STEPS, NativeOnboardingPolicy.stepsForDevice(true, "standalone"))
        assertEquals(NativeOnboardingPolicy.COMPANION_STEPS, NativeOnboardingPolicy.stepsForDevice(false, "companion"))
        assertEquals(NativeOnboardingPolicy.COMPANION_STEPS, NativeOnboardingPolicy.stepsForDevice(true, "companion"))

        assertFalse(NativeOnboardingPolicy.stepsForDevice(true, "standalone").contains(NativeOnboardingStep.Health))
        assertFalse(NativeOnboardingPolicy.stepsForDevice(true, "standalone").contains(NativeOnboardingStep.Library))
        assertTrue(NativeOnboardingPolicy.stepsForDevice(false, "standalone").contains(NativeOnboardingStep.Health))
        assertTrue(NativeOnboardingPolicy.stepsForDevice(false, "standalone").contains(NativeOnboardingStep.Library))
    }

    @Test
    fun permissionsForDeviceMatchesTvRequirements() {
        assertEquals(listOf("launcher"), NativeOnboardingPolicy.permissionKeysForDevice(true))
        val tabletKeys = NativeOnboardingPolicy.permissionKeysForDevice(false)
        assertEquals(10, tabletKeys.size)
        assertTrue(tabletKeys.contains("launcher"))
        assertTrue(tabletKeys.contains("admin"))
        assertTrue(tabletKeys.contains("wifi"))
        assertTrue(tabletKeys.contains("battery"))
    }

    @Test
    fun nativeAndLegacyResumeMapping() {
        val nativeProgress = NativeOnboardingProgress(stepIndex = 2, hiddenPackages = listOf("a"), nativeStep = "health")
        assertEquals(NativeOnboardingStep.Health, NativeOnboardingProgress.mapToStep(nativeProgress, false))

        val nativeKidProgress = NativeOnboardingProgress(stepIndex = 1, hiddenPackages = emptyList(), nativeStep = "kid")
        assertEquals(NativeOnboardingStep.KidPin, NativeOnboardingProgress.mapToStep(nativeKidProgress, false))

        val legacyTabletProgress = NativeOnboardingProgress(stepIndex = 2, hiddenPackages = listOf("b"), nativeStep = null)
        assertEquals(NativeOnboardingStep.Health, NativeOnboardingProgress.mapToStep(legacyTabletProgress, false))

        val legacyTvProgress = NativeOnboardingProgress(stepIndex = 2, hiddenPackages = listOf("b"), nativeStep = null)
        assertEquals(NativeOnboardingStep.Apps, NativeOnboardingProgress.mapToStep(legacyTvProgress, true))

        assertEquals(0, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.KidPin, false))
        assertEquals(1, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Permissions, false))
        assertEquals(2, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Health, false))
        assertEquals(2, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Apps, true))
    }

    @Test
    fun corruptedProgressFiltersAndRecovers() {
        assertNull(NativeOnboardingProgress.fromJson(null))
        assertNull(NativeOnboardingProgress.fromJson(""))
        assertNull(NativeOnboardingProgress.fromJson("{corrupt json}"))

        val malformedJson = """
            {
                "stepIndex": "not-a-number",
                "hiddenPackages": [null, 123, "com.pkg.valid", "", true, "com.pkg.other"],
                "nativeStep": "apps"
            }
        """.trimIndent()
        val parsed = NativeOnboardingProgress.fromJson(malformedJson)
        assertNotNull(parsed)
        assertEquals(0, parsed!!.stepIndex)
        assertEquals(listOf("com.pkg.valid", "com.pkg.other"), parsed.hiddenPackages)
        assertEquals("apps", parsed.nativeStep)
        assertEquals(0, NativeOnboardingProgress.fromJson("{\"stepIndex\":1.5}")!!.stepIndex)
        assertEquals(0, NativeOnboardingProgress.fromJson("{\"stepIndex\":\"3\"}")!!.stepIndex)
    }

    @Test
    fun youtubeChannelErrorFormatting() {
        assertTrue(NativeOnboardingPolicy.youtubeChannelError("YOUTUBE_CHANNEL_LOOKUP_FAILED", "test")
            .contains("Check this device’s connection"))
        assertTrue(NativeOnboardingPolicy.youtubeChannelError("YOUTUBE_CHANNEL_RATE_LIMITED", "test")
            .contains("temporarily limiting"))
        assertTrue(NativeOnboardingPolicy.youtubeChannelError("OTHER", "Homeschool Pop")
            .contains("matching “Homeschool Pop”"))
    }

    @Test
    fun rejectedDurableWriteKeepsCurrentStepAndReportsError() = runBlocking {
        val fakes = createTestHarness(isTelevision = false, isFireOs = false)
        val vm = fakes.viewModel

        fakes.pinPersistence.failWrites = true
        vm.chooseMode("standalone")

        assertEquals(NativeOnboardingStep.Mode, vm.uiState.value.step)
        assertEquals("Could not save mode selection.", vm.uiState.value.error)

        fakes.pinPersistence.failWrites = false
        vm.chooseMode("standalone")
        assertEquals(NativeOnboardingStep.AdminPin, vm.uiState.value.step)
    }

    @Test
    fun requiredAdminBlocksFinishAndProgression() = runBlocking {
        val fakes = createTestHarness(isTelevision = false, isFireOs = false)
        val vm = fakes.viewModel
        vm.chooseMode("standalone")

        assertFalse(vm.uiState.value.adminConfigured)

        vm.skipKidPin()
        assertEquals(NativeOnboardingStep.AdminPin, vm.uiState.value.step)
        assertEquals("Create an admin PIN before continuing.", vm.uiState.value.error)

        vm.nextStep()
        assertEquals(NativeOnboardingStep.AdminPin, vm.uiState.value.step)

        vm.finish()
        assertFalse(vm.uiState.value.isFinished)
        assertEquals(NativeOnboardingStep.AdminPin, vm.uiState.value.step)
    }

    @Test
    fun companionProgressKeepsGate() = runBlocking {
        val fakes = createTestHarness(isTelevision = false, isFireOs = false)
        val store = fakes.pinPersistence.panelStore
        store.updateState(mapOf(
            "openpanel.appMode.v1" to "companion",
            "openpanel.admin.v1" to "{\"pinHash\":\"hash\"}",
            "openpanel.standalone.onboarding.progress.v1" to "{\"stepIndex\":1,\"nativeStep\":\"kid\"}"
        )) {}

        assertTrue(NativeOnboardingPolicy.required(store.state.value, "companion"))
        store.updateState(mapOf("openpanel.standalone.onboarding.progress.v1" to null)) {}
        assertFalse(NativeOnboardingPolicy.required(store.state.value, "companion"))
    }

    @Test
    fun expiredSessionRequiresReauthentication() = runBlocking {
        val fakes = createTestHarness(isTelevision = false, isFireOs = false)
        val vm = fakes.viewModel
        vm.chooseMode("standalone")
        vm.submitAdminPin("1234", "1234", "Question", "SecretAnswer")
        assertFalse(vm.uiState.value.authenticationRequired)

        fakes.pinRepo.clearAdminSession()
        vm.refreshSession()
        assertTrue(vm.uiState.value.authenticationRequired)

        assertFalse(vm.authenticateAdmin("9999"))
        assertTrue(vm.uiState.value.authenticationRequired)

        assertTrue(vm.authenticateAdmin("1234"))
        assertFalse(vm.uiState.value.authenticationRequired)
    }

    @Test
    fun verifierRefusalAndMissingAdminThrowsStorageError() = runBlocking {
        val fakes = createTestHarness(isTelevision = false, isFireOs = false, initialVerifier = "native-hash", initialAdminRecord = null)
        val vm = fakes.viewModel

        assertTrue(vm.uiState.value.storageError)

        val fakes2 = createTestHarness(isTelevision = false, isFireOs = false)
        val vm2 = fakes2.viewModel
        vm2.chooseMode("standalone")

        fakes2.refuseVerifierSave = true
        assertFalse(vm2.submitAdminPin("1234", "1234", "Question", "SecretAnswer"))
        assertEquals(NativeOnboardingStep.AdminPin, vm2.uiState.value.step)
        assertTrue(vm2.uiState.value.error?.contains("Could not save the PIN") == true)
    }

    @Test
    fun loadingAndErrorRetry() = runBlocking {
        val fakes = createTestHarness(isTelevision = false, isFireOs = false, initialStorageError = true)
        val vm = fakes.viewModel

        assertTrue(vm.uiState.value.storageError)

        fakes.storageErrorState.value = false
        vm.retrySettings()
        assertFalse(vm.uiState.value.storageError)
    }

    @Test
    fun settingsRetryRunsTheLegacyImportAgain() = runBlocking {
        var imports = 0
        val fakes = createTestHarness(false, false, importLegacy = { imports++ })
        fakes.viewModel.retrySettings()
        assertEquals(1, imports)
    }

    @Test
    fun lostLegacyAdminMustAuthenticateBeforeCreatingItsReplacement() = runBlocking {
        val gate = NativePinCrypto.legacy("1234")
        val fakes = createTestHarness(false, false, initialVerifier = gate)
        fakes.pinPersistence.panelStore.allowLegacyAdminRecovery("Missing admin record")
        fakes.pinPersistence.panelStore.updateState(mapOf("openpanel.standalone.onboarded.v1" to "1", "openpanel.appMode.v1" to "standalone")) {}
        fakes.viewModel.reload()
        val vm = fakes.viewModel
        assertFalse(vm.uiState.value.storageError)
        assertTrue(vm.uiState.value.missingAdminRecord)
        assertTrue(vm.uiState.value.authenticationRequired)
        assertFalse(vm.authenticateAdmin("4321"))
        assertTrue(vm.uiState.value.authenticationRequired)
        assertEquals(gate, fakes.pinPersistence.nativeVerifier)
        assertTrue(vm.authenticateAdmin("1234"))
        assertFalse(vm.uiState.value.authenticationRequired)
        assertEquals(gate, fakes.pinPersistence.nativeVerifier)
        assertTrue(vm.submitAdminPin("5678", "5678", "Question", "Answer"))
        assertTrue(vm.uiState.value.adminConfigured)
        assertFalse(vm.uiState.value.missingAdminRecord)
        assertEquals(NativeOnboardingStep.KidPin, vm.uiState.value.step)
        assertTrue(NativeOnboardingPolicy.required(fakes.pinPersistence.panelStore.snapshot(), "standalone"))
        assertNotEquals(gate, fakes.pinPersistence.nativeVerifier)
    }

    @Test
    fun backNavigationRestrictsRevisitingConfiguredAdminPin() = runBlocking {
        val fakes = createTestHarness(isTelevision = false, isFireOs = false)
        val vm = fakes.viewModel
        vm.chooseMode("standalone")
        vm.submitAdminPin("1234", "1234", "Question", "SecretAnswer")
        vm.skipKidPin()
        assertEquals(NativeOnboardingStep.Permissions, vm.uiState.value.step)

        assertTrue(vm.goBack())
        assertEquals(NativeOnboardingStep.KidPin, vm.uiState.value.step)

        assertFalse(vm.goBack())
        assertEquals(NativeOnboardingStep.KidPin, vm.uiState.value.step)
    }

    @Test
    fun finishPersistsStateAndCleansUpProgress() = runBlocking {
        val fakes = createTestHarness(isTelevision = false, isFireOs = false)
        val vm = fakes.viewModel
        vm.chooseMode("standalone")
        vm.submitAdminPin("1234", "1234", "Question", "SecretAnswer")
        vm.skipKidPin()
        vm.nextStep()
        vm.nextStep()
        vm.saveApps(setOf("com.pkg1", "com.pkg2"))
        vm.nextStep()
        vm.finish()

        val snapshot = fakes.pinPersistence.panelStore.snapshot()
        assertEquals("1", snapshot.values["openpanel.standalone.onboarded.v1"])
        assertEquals("standalone", snapshot.values["openpanel.appMode.v1"])
        assertNull(snapshot.values["openpanel.standalone.onboarding.progress.v1"])
        val adminSettings = snapshot.values["openpanel.adminSettings.v1"]
        assertNotNull(adminSettings)
        assertTrue(adminSettings!!.contains("com.pkg1"))
        assertTrue(adminSettings.contains("com.pkg2"))
    }

    @Test fun everyDeviceFlowCompletesWithoutSkippingUnconfiguredAdmin() = runBlocking {
        for ((tv, mode) in listOf(false to "standalone", true to "standalone", false to "companion", true to "companion")) {
            val f = createTestHarness(tv, false)
            val vm = f.viewModel
            vm.chooseMode(mode)
            assertEquals(NativeOnboardingStep.AdminPin, vm.uiState.value.step)
            assertTrue(vm.submitAdminPin("1234", "1234", "Question", "Answer"))
            vm.skipKidPin()
            if (mode == "standalone") {
                val expected = if (tv) listOf(NativeOnboardingStep.Permissions, NativeOnboardingStep.Apps, NativeOnboardingStep.Optional)
                    else listOf(NativeOnboardingStep.Permissions, NativeOnboardingStep.Health, NativeOnboardingStep.Apps, NativeOnboardingStep.Library, NativeOnboardingStep.Optional)
                expected.forEach { step ->
                    assertEquals(step, vm.uiState.value.step)
                    if (step != NativeOnboardingStep.Optional) vm.nextStep()
                }
                vm.finish()
            }
            assertTrue(vm.uiState.value.isFinished)
            assertNull(f.pinPersistence.panelStore.snapshot().values["openpanel.standalone.onboarding.progress.v1"])
        }
    }

    @Test fun resumedSetupRequiresAdminAndPreservesProgressOnReauthentication() = runBlocking {
        val f = createTestHarness(false, false)
        f.viewModel.chooseMode("standalone")
        f.viewModel.submitAdminPin("1234", "1234", "Question", "Answer")
        f.viewModel.skipKidPin()
        f.viewModel.nextStep()
        f.pinRepo.clearAdminSession()
        val resumed = NativeOnboardingViewModel(f.pinPersistence.panelStore, f.pinRepo, deviceProfile = NativeDeviceProfile(), scope = f.pinPersistence.scope)
        assertEquals(NativeOnboardingStep.Health, resumed.uiState.value.step)
        assertTrue(resumed.uiState.value.authenticationRequired)
        resumed.nextStep()
        assertEquals(NativeOnboardingStep.Health, resumed.uiState.value.step)
        assertTrue(resumed.authenticateAdmin("1234"))
        assertFalse(resumed.uiState.value.authenticationRequired)
        resumed.nextStep()
        assertEquals(NativeOnboardingStep.Apps, resumed.uiState.value.step)
    }

    @Test fun progressWriteFailureNeverAdvancesAndRetryPersistsNextStep() = runBlocking {
        val f = createTestHarness(false, false)
        f.viewModel.chooseMode("standalone")
        f.viewModel.submitAdminPin("1234", "1234", "Question", "Answer")
        f.pinPersistence.failWrites = true
        f.viewModel.skipKidPin()
        assertEquals(NativeOnboardingStep.KidPin, f.viewModel.uiState.value.step)
        assertNotNull(f.viewModel.uiState.value.error)
        f.pinPersistence.failWrites = false
        f.viewModel.skipKidPin()
        assertEquals(NativeOnboardingStep.Permissions, f.viewModel.uiState.value.step)
    }

    @Test fun storeReportsRealReadFailureAndClearsItAfterRetry() = runBlocking {
        var attempts = 0
        val disk = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            override val data = kotlinx.coroutines.flow.flow {
                if (++attempts == 1) throw IOException("Read failure")
                emit(androidx.datastore.preferences.core.emptyPreferences())
                kotlinx.coroutines.awaitCancellation()
            }
            override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) =
                transform(androidx.datastore.preferences.core.emptyPreferences())
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { scopes.add(it) }
        val store = PanelStore(disk, scope, MutableStateFlow(NativePanelState("companion", false, null, false, false)))
        assertTrue(store.loadError.value)
        kotlinx.coroutines.withTimeout(3_000) { store.state.first { it.loaded } }
        assertFalse(store.loadError.value)
        assertEquals(2, attempts)
    }

    @Test fun completedLegacyProgressCannotReopenSetupOrClearHiddenApps() = runBlocking {
        val f = createTestHarness(false, false)
        f.viewModel.chooseMode("standalone")
        f.viewModel.submitAdminPin("1234", "1234", "Question", "Answer")
        val store = f.pinPersistence.panelStore
        store.updateState(mapOf("openpanel.standalone.onboarded.v1" to "1", "openpanel.standalone.onboarding.progress.v1" to "{\"stepIndex\":5}",
            "openpanel.adminSettings.v1" to "{\"hiddenAppIds\":[\"hidden.app\"],\"tabletName\":\"Tablet\"}")) {}
        assertFalse(NativeOnboardingPolicy.required(store.snapshot(), "standalone"))
        assertFalse(NativeOnboardingPolicy.required(store.snapshot().copy(values = store.snapshot().values + ("openpanel.appMode.v1" to "companion")), "companion"))
        val resumed = NativeOnboardingViewModel(store, f.pinRepo, deviceProfile = NativeDeviceProfile(), scope = f.pinPersistence.scope)
        assertEquals(setOf("hidden.app"), resumed.uiState.value.hiddenPackages)
        assertNull(store.snapshot().values["openpanel.standalone.onboarding.progress.v1"])
        assertTrue(store.snapshot().values.getValue("openpanel.adminSettings.v1").contains("hidden.app"))
    }

    @Test fun existingAdminMustAuthenticateBeforeChoosingMissingMode() = runBlocking {
        val f = createTestHarness(false, false)
        f.viewModel.chooseMode("standalone")
        f.viewModel.submitAdminPin("1234", "1234", "Question", "Answer")
        val store = f.pinPersistence.panelStore
        store.updateState(mapOf("openpanel.appMode.v1" to null)) {}
        f.pinRepo.clearAdminSession()
        val resumed = NativeOnboardingViewModel(store, f.pinRepo, deviceProfile = NativeDeviceProfile(), scope = f.pinPersistence.scope)
        resumed.chooseMode("companion")
        assertNull(store.snapshot().values["openpanel.appMode.v1"])
        assertTrue(resumed.uiState.value.authenticationRequired)
        resumed.authenticateAdmin("1234")
        resumed.chooseMode("companion")
        assertEquals("companion", store.snapshot().values["openpanel.appMode.v1"])
    }

    @Test fun adminResetReloadsTheSameViewModelWithoutAStaleFinishedScreen() = runBlocking {
        val f = createTestHarness(false, false)
        val vm = f.viewModel
        vm.chooseMode("companion")
        vm.submitAdminPin("1234", "1234", "Question", "Answer")
        vm.skipKidPin()
        assertTrue(vm.uiState.value.isFinished)
        f.pinRepo.clearAdmin()
        vm.reload()
        assertFalse(vm.uiState.value.isFinished)
        assertFalse(vm.uiState.value.adminConfigured)
        assertFalse(vm.uiState.value.authenticationRequired)
        assertEquals(NativeOnboardingStep.AdminPin, vm.uiState.value.step)
    }

    @Test fun nativeOnboardingOwnsOnlySetupWrites() {
        val enabled = PanelState()
        for (key in listOf("openpanel.appMode.v1", "openpanel.standalone.onboarded.v1", "openpanel.standalone.onboarding.progress.v1")) {
            assertTrue(NativeOnboardingPolicy.ownsKey(enabled, key))
        }
        assertFalse(NativeOnboardingPolicy.ownsKey(enabled, "openpanel.weather.v1"))
    }

    @Test fun interruptedNativeFirstPinSaveRecoversDuringImport() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { scopes.add(it) }
        val record = org.json.JSONObject().put("salt", "00000000000000000000000000000000").put("pinHash", "accepted")
            .put("question", "Question").put("answerHash", "answer")
        val pending = org.json.JSONObject().put("record", record).put("previous", org.json.JSONObject.NULL).toString()
        val native = MutableStateFlow(NativePanelState("standalone", false, "accepted", true, false))
        val store = PanelStore(MemoryPreferencesDisk(), scope, native)
        val recovered = store.importWebState(mapOf("openpanel.admin.pending.v1" to pending))
        assertTrue(recovered.imported)
        assertEquals("accepted", org.json.JSONObject(recovered.values.getValue("openpanel.admin.v1")).getString("pinHash"))
        assertNull(recovered.values["openpanel.admin.pending.v1"])
        val other = PanelStore(MemoryPreferencesDisk(), scope, MutableStateFlow(native.value.copy(verifier = "other")))
        val refused = other.importWebState(mapOf("openpanel.admin.pending.v1" to pending))
        assertFalse(refused.imported)
        assertNull(refused.values["openpanel.admin.v1"])
    }

    @Test fun interruptedCredentialWriteRecoversWithoutRestartOrReplacingThePin() = runBlocking {
        val f = createTestHarness(false, false)
        f.viewModel.chooseMode("standalone")
        f.pinPersistence.adminSaveFailures = 1
        assertFalse(f.viewModel.submitAdminPin("1234", "1234", "Question", "Answer"))
        assertTrue(f.viewModel.uiState.value.adminConfigured)
        assertTrue(f.viewModel.uiState.value.authenticationRequired)
        assertTrue(f.viewModel.authenticateAdmin("1234"))
        assertEquals(NativeOnboardingStep.KidPin, f.viewModel.uiState.value.step)
    }

    @Test fun sessionIsRenewableAndKeptActiveDuringOnboarding() = runBlocking {
        val f = createTestHarness(false, false)
        f.viewModel.chooseMode("standalone")
        assertTrue(f.viewModel.submitAdminPin("1234", "1234", "Question", "Answer"))
        assertTrue(f.pinRepo.adminSessionActive())
        f.viewModel.touchSession()
        assertTrue(f.pinRepo.adminSessionActive())
    }

    @Test fun busyGuardBlocksConcurrentSubmissions() = runBlocking {
        val f = createTestHarness(false, false)
        f.viewModel.chooseMode("standalone")
        assertTrue(f.viewModel.submitAdminPin("1234", "1234", "Question", "Answer"))
        val stateField = f.viewModel.uiState.value.copy(busy = true)
        val mutableField = NativeOnboardingViewModel::class.java.getDeclaredField("mutable").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (mutableField.get(f.viewModel) as MutableStateFlow<NativeOnboardingUiState>).value = stateField

        assertFalse(f.viewModel.submitAdminPin("5678", "5678", "Q", "A"))
        f.viewModel.skipKidPin()
        assertEquals(NativeOnboardingStep.KidPin, f.viewModel.uiState.value.step)
    }

    @Test fun kidPinEqualToAdminPinThrowsCollision() = runBlocking {
        val f = createTestHarness(false, false)
        f.viewModel.chooseMode("standalone")
        assertTrue(f.viewModel.submitAdminPin("1234", "1234", "Question", "Answer"))
        try {
            f.viewModel.submitKidPin("1234", "1234")
            fail("Expected IllegalArgumentException when kid PIN matches admin PIN")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message?.contains("different") == true)
        }
    }

    @Test fun advanceReadsFreshStateAfterSuspend() = runBlocking {
        val f = createTestHarness(false, false)
        f.viewModel.chooseMode("standalone")
        assertTrue(f.viewModel.submitAdminPin("1234", "1234", "Question", "Answer"))
        assertEquals(NativeOnboardingStep.KidPin, f.viewModel.uiState.value.step)
        f.viewModel.skipKidPin()
        assertEquals(NativeOnboardingStep.Permissions, f.viewModel.uiState.value.step)
    }

    @Test fun openWifiNeverAsksForAnAdminPin() = runBlocking {
        val f = createTestHarness(false, false)
        assertFalse(f.pinRepo.adminSessionActive())
        f.viewModel.openWifi()
        assertNull(f.viewModel.uiState.value.error)
        assertFalse(f.viewModel.uiState.value.authenticationRequired)
    }

    @Test fun fullWifiSettingsNeedAnAdminSession() {
        val panel = "android.settings.panel.action.INTERNET_CONNECTIVITY"
        val full = "android.settings.WIFI_SETTINGS"
        // Without a session: only the bounded panel on Android 10+, nothing at all on Android 7 to 9.
        assertEquals(listOf(panel), NativeOnboardingPolicy.wifiActions(29, false))
        assertEquals(emptyList<String>(), NativeOnboardingPolicy.wifiActions(28, false))
        assertEquals(emptyList<String>(), NativeOnboardingPolicy.wifiActions(24, false))
        // With a session: full Wi-Fi Settings, after the panel where it exists.
        assertEquals(listOf(panel, full), NativeOnboardingPolicy.wifiActions(34, true))
        assertEquals(listOf(full), NativeOnboardingPolicy.wifiActions(28, true))
    }

    @Test fun stepCountsAndTotalForTabletAndTelevision() {
        assertEquals(0, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.AdminPin, false))
        assertEquals(0, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.KidPin, false))
        assertEquals(1, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Permissions, false))
        assertEquals(2, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Health, false))
        assertEquals(3, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Apps, false))
        assertEquals(4, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Library, false))
        assertEquals(5, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Optional, false))

        assertEquals(0, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.AdminPin, true))
        assertEquals(0, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.KidPin, true))
        assertEquals(1, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Permissions, true))
        assertEquals(2, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Apps, true))
        assertEquals(3, NativeOnboardingProgress.webStepIndex(NativeOnboardingStep.Optional, true))
    }

    @Test fun cachedManagedSettingsPropertiesAreReadableOutsideComposition() {
        val f = createTestHarness(false, false)
        assertFalse(f.viewModel.managedCatalogs)
        assertFalse(f.viewModel.managedYouTube)
    }

    private fun createTestHarness(
        isTelevision: Boolean,
        isFireOs: Boolean,
        initialStorageError: Boolean = false,
        initialVerifier: String? = null,
        initialAdminRecord: NativeAdminRecord? = null,
        importLegacy: suspend () -> Unit = {},
    ): TestHarness {
        val storageError = MutableStateFlow(initialStorageError)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { scopes.add(it) }
        val disk = MemoryPreferencesDisk()
        val nativeState = MutableStateFlow(NativePanelState(if (isFireOs) "standalone" else "companion", false, initialVerifier, initialVerifier != null, false))
        val pinPersistence = TestPinPersistence(disk, scope, nativeState, initialAdminRecord)
        val pinRepo = NativePinRepository(pinPersistence, { pinPersistence.nativeVerifier }, { 0L }, { 0L }, { 300_000L }, saveVerifier = {
            if (pinPersistence.refuseSave) {
                false
            } else {
                pinPersistence.nativeVerifier = it
                true
            }
        })
        pinPersistence.nativeVerifier = initialVerifier

        val profile = NativeDeviceProfile(
            isTelevision = isTelevision,
            isFireOs = isFireOs,
            remoteUi = isTelevision
        )

        val vm = NativeOnboardingViewModel(
            store = pinPersistence.panelStore,
            pinRepository = pinRepo,
            adminRepository = null,
            deviceProfile = profile,
            scope = scope,
            storageErrorFlow = storageError,
            initialStorageError = initialStorageError || (initialVerifier != null && initialAdminRecord == null),
            importLegacy = importLegacy
        )

        return TestHarness(vm, pinPersistence, storageError, pinRepo, nativeState)
    }

    private class TestHarness(
        val viewModel: NativeOnboardingViewModel,
        val pinPersistence: TestPinPersistence,
        val storageErrorState: MutableStateFlow<Boolean>,
        val pinRepo: NativePinRepository,
        val nativeState: MutableStateFlow<NativePanelState>
    ) {
        var refuseVerifierSave: Boolean
            get() = pinPersistence.refuseSave
            set(value) { pinPersistence.refuseSave = value }
    }

    private class TestPinPersistence(
        val disk: MemoryPreferencesDisk,
        val scope: CoroutineScope,
        val nativeState: MutableStateFlow<NativePanelState>,
        initialAdmin: NativeAdminRecord? = null
    ) : NativePinPersistence {
        var nativeVerifier: String? = null
        var refuseSave = false
        var adminSaveFailures = 0
        var failWrites: Boolean
            get() = disk.failWrites
            set(value) { disk.failWrites = value }
        val panelStore = PanelStore(
            disk,
            scope,
            nativeState
        )
        private var adminRecord: NativeAdminRecord? = initialAdmin
        private var pendingRecord: NativeAdminPending? = null
        private var kidRecord: NativePinRecord? = null
        private val throttles = mutableMapOf<NativePinKind, NativePinThrottle>()

        init {
            runBlocking {
                panelStore.importWebState(mapOf("openpanel.adminSettings.v1" to "{}"))
            }
        }

        override suspend fun record(kind: NativePinKind): NativePinRecord? =
            if (kind == NativePinKind.Admin) adminRecord?.let { NativePinRecord(it.salt, it.pinHash) } else kidRecord

        override suspend fun throttle(kind: NativePinKind): NativePinThrottle =
            throttles[kind] ?: NativePinThrottle()

        override suspend fun saveThrottle(kind: NativePinKind, throttle: NativePinThrottle?) {
            if (throttle == null) throttles.remove(kind) else throttles[kind] = throttle
        }

        override suspend fun saveKid(record: NativePinRecord?) {
            if (failWrites) throw IOException("Disk failure")
            kidRecord = record
            val patch = mapOf("openpanel.kid-pin.v1" to (record?.let { "{\"salt\":\"${it.salt}\",\"pinHash\":\"${it.pinHash}\"}" }))
            panelStore.updateState(patch) {}
        }

        override suspend fun admin(): NativeAdminRecord? = adminRecord

        override suspend fun pending(): NativeAdminPending? = pendingRecord

        override suspend fun savePending(pending: NativeAdminPending?) {
            if (failWrites) throw IOException("Disk failure")
            pendingRecord = pending
        }

        override suspend fun saveAdmin(record: NativeAdminRecord?) {
            if (adminSaveFailures > 0) { adminSaveFailures--; throw IOException("Interrupted record save") }
            if (failWrites) throw IOException("Disk failure")
            adminRecord = record
            pendingRecord = null
            if (record != null) {
                val patch = mapOf(
                    "openpanel.admin.v1" to "{\"salt\":\"${record.salt}\",\"pinHash\":\"${record.pinHash}\",\"question\":\"${record.question}\",\"answerHash\":\"${record.answerHash}\"}"
                )
                panelStore.updateState(patch) {}
            } else {
                panelStore.updateState(mapOf("openpanel.admin.v1" to null)) {}
            }
        }
    }

    private class MemoryPreferencesDisk : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
        var failWrites = false
        private val flow = MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
        override val data = flow
        override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences): androidx.datastore.preferences.core.Preferences {
            if (failWrites) throw IOException("Disk failure")
            val updated = transform(flow.value)
            flow.value = updated
            return updated
        }
    }
}
