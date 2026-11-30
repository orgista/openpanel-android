package com.orgista.openpanel

import org.json.JSONArray
import org.json.JSONObject

enum class NativeOnboardingStep {
    Mode,
    AdminPin,
    KidPin,
    Permissions,
    Health,
    Apps,
    Library,
    Optional,
    Finished
}

data class NativeDeviceProfile(
    val isTelevision: Boolean = false,
    val isFireOs: Boolean = false,
    val remoteUi: Boolean = false,
)

data class NativeOnboardingProgress(
    val stepIndex: Int,
    val hiddenPackages: List<String>? = null,
    val nativeStep: String? = null,
) {
    fun toJson(): String = JSONObject().apply {
        put("stepIndex", stepIndex)
        hiddenPackages?.let { put("hiddenPackages", JSONArray(it)) }
        nativeStep?.let { put("nativeStep", it) }
    }.toString()

    companion object {
        fun fromJson(raw: String?): NativeOnboardingProgress? {
            if (raw.isNullOrBlank()) return null
            return try {
                val json = JSONObject(raw)
                val rawStep = json.opt("stepIndex")
                val stepIndex = when (rawStep) {
                    is Number -> rawStep.toDouble().let { if (it.isFinite() && it == kotlin.math.floor(it)) it.toInt().coerceAtLeast(0) else 0 }
                    else -> 0
                }
                val pkgs = mutableListOf<String>()
                val array = json.optJSONArray("hiddenPackages")
                if (array != null) {
                    for (i in 0 until array.length()) {
                        val item = array.opt(i)
                        if (item is String && item.isNotBlank()) {
                            pkgs.add(item)
                        }
                    }
                }
                val nStep = (json.opt("nativeStep") as? String)?.takeIf { it.isNotBlank() }
                NativeOnboardingProgress(stepIndex, pkgs.takeIf { array != null }, nStep)
            } catch (_: org.json.JSONException) {
                null
            }
        }

        fun mapToStep(progress: NativeOnboardingProgress?, isTelevision: Boolean): NativeOnboardingStep {
            if (progress == null) return NativeOnboardingStep.Mode
            progress.nativeStep?.let { name ->
                when (name.lowercase()) {
                    "mode" -> return NativeOnboardingStep.Mode
                    "admin", "adminpin" -> return NativeOnboardingStep.AdminPin
                    "kid", "kidpin" -> return NativeOnboardingStep.KidPin
                    "permissions" -> return NativeOnboardingStep.Permissions
                    "health" -> return if (isTelevision) NativeOnboardingStep.Apps else NativeOnboardingStep.Health
                    "apps" -> return NativeOnboardingStep.Apps
                    "library" -> return if (isTelevision) NativeOnboardingStep.Optional else NativeOnboardingStep.Library
                    "optional" -> return NativeOnboardingStep.Optional
                    "finished" -> return NativeOnboardingStep.Finished
                }
            }
            return if (isTelevision) {
                when (progress.stepIndex) {
                    0 -> NativeOnboardingStep.AdminPin
                    1 -> NativeOnboardingStep.Permissions
                    2 -> NativeOnboardingStep.Apps
                    else -> NativeOnboardingStep.Optional
                }
            } else {
                when (progress.stepIndex) {
                    0 -> NativeOnboardingStep.AdminPin
                    1 -> NativeOnboardingStep.Permissions
                    2 -> NativeOnboardingStep.Health
                    3 -> NativeOnboardingStep.Apps
                    4 -> NativeOnboardingStep.Library
                    else -> NativeOnboardingStep.Optional
                }
            }
        }

        fun webStepIndex(step: NativeOnboardingStep, isTelevision: Boolean): Int {
            return if (isTelevision) {
                when (step) {
                    NativeOnboardingStep.Mode -> 0
                    NativeOnboardingStep.AdminPin -> 0
                    NativeOnboardingStep.KidPin -> 0
                    NativeOnboardingStep.Permissions -> 1
                    NativeOnboardingStep.Health -> 2
                    NativeOnboardingStep.Apps -> 2
                    NativeOnboardingStep.Library -> 3
                    NativeOnboardingStep.Optional -> 3
                    NativeOnboardingStep.Finished -> 3
                }
            } else {
                when (step) {
                    NativeOnboardingStep.Mode -> 0
                    NativeOnboardingStep.AdminPin -> 0
                    NativeOnboardingStep.KidPin -> 0
                    NativeOnboardingStep.Permissions -> 1
                    NativeOnboardingStep.Health -> 2
                    NativeOnboardingStep.Apps -> 3
                    NativeOnboardingStep.Library -> 4
                    NativeOnboardingStep.Optional -> 5
                    NativeOnboardingStep.Finished -> 5
                }
            }
        }
    }
}

object NativeOnboardingPolicy {
    fun required(state: PanelState, nativeMode: String): Boolean = !state.loaded || !state.imported ||
        state.values["openpanel.admin.v1"] == null ||
        (nativeMode == "standalone" && state.values["openpanel.standalone.onboarded.v1"] != "1") ||
        ("onboarding" in state.nativeUi && (state.values["openpanel.appMode.v1"] !in setOf("standalone", "companion") ||
            state.values["openpanel.standalone.onboarding.progress.v1"] != null &&
                state.values["openpanel.standalone.onboarded.v1"] != "1"))

    private val keys = setOf("openpanel.appMode.v1", "openpanel.standalone.onboarded.v1", "openpanel.standalone.onboarding.progress.v1")
    fun ownsKey(state: PanelState, key: String) = "onboarding" in state.nativeUi && key in keys

    val TABLET_STEPS = listOf(
        NativeOnboardingStep.AdminPin,
        NativeOnboardingStep.KidPin,
        NativeOnboardingStep.Permissions,
        NativeOnboardingStep.Health,
        NativeOnboardingStep.Apps,
        NativeOnboardingStep.Library,
        NativeOnboardingStep.Optional,
    )

    val TELEVISION_STEPS = listOf(
        NativeOnboardingStep.AdminPin,
        NativeOnboardingStep.KidPin,
        NativeOnboardingStep.Permissions,
        NativeOnboardingStep.Apps,
        NativeOnboardingStep.Optional,
    )

    val COMPANION_STEPS = listOf(
        NativeOnboardingStep.AdminPin,
        NativeOnboardingStep.KidPin,
    )

    val TABLET_PERMISSION_KEYS = listOf(
        "launcher",
        "admin",
        "wifi",
        "bluetooth",
        "accessibility",
        "notifications",
        "overlay",
        "usage",
        "write",
        "battery",
    )

    val TELEVISION_PERMISSION_KEYS = listOf("launcher")

    val SECURITY_QUESTIONS = listOf(
        "What was the name of your first pet?",
        "What city were you born in?",
        "What was the make of your first car?",
        "What is your mother's maiden name?",
        "What was the name of your elementary school?",
        "What is your favorite movie?",
    )

    /**
     * Intents onboarding may try for Wi-Fi, in order. Guests get only the bounded connectivity panel (Android 10+);
     * full Wi-Fi Settings leaves the kiosk surface, so it needs an active Admin session. Nothing here unpins.
     */
    fun wifiActions(sdk: Int, adminSession: Boolean): List<String> = buildList {
        if (sdk >= android.os.Build.VERSION_CODES.Q) add(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        if (adminSession) add(android.provider.Settings.ACTION_WIFI_SETTINGS)
    }

    fun stepsForDevice(isTelevision: Boolean, mode: String?): List<NativeOnboardingStep> {
        return when (mode) {
            "companion" -> COMPANION_STEPS
            else -> if (isTelevision) TELEVISION_STEPS else TABLET_STEPS
        }
    }

    fun permissionKeysForDevice(isTelevision: Boolean): List<String> =
        if (isTelevision) TELEVISION_PERMISSION_KEYS else TABLET_PERMISSION_KEYS

    fun stepTitle(step: NativeOnboardingStep): String = when (step) {
        NativeOnboardingStep.Mode -> "Choose management mode"
        NativeOnboardingStep.AdminPin -> "Create an admin PIN"
        NativeOnboardingStep.KidPin -> "Set kid PIN (optional)"
        NativeOnboardingStep.Permissions -> "Grant permissions"
        NativeOnboardingStep.Health -> "Optimize this device"
        NativeOnboardingStep.Apps -> "Choose apps"
        NativeOnboardingStep.Library -> "Books & Audio"
        NativeOnboardingStep.Optional -> "Wi-Fi & YouTube"
        NativeOnboardingStep.Finished -> "Setup complete"
    }

    fun youtubeChannelError(errorCode: String?, input: String): String = when (errorCode) {
        "YOUTUBE_CHANNEL_LOOKUP_FAILED" -> "Couldn’t connect to YouTube. Check this device’s connection and try again."
        "YOUTUBE_CHANNEL_RATE_LIMITED" -> "YouTube is temporarily limiting verification. Try again shortly."
        else -> "Couldn’t find a channel matching “$input”. Try the exact name or its @handle."
    }
}

data class NativeOnboardingUiState(
    val step: NativeOnboardingStep = NativeOnboardingStep.Mode,
    val stepIndex: Int = 0,
    val steps: List<NativeOnboardingStep> = NativeOnboardingPolicy.TABLET_STEPS,
    val mode: String? = null,
    val hiddenPackages: Set<String> = emptySet(),
    val isTelevision: Boolean = false,
    val isFireOs: Boolean = false,
    val remoteMode: Boolean = false,
    val adminConfigured: Boolean = false,
    val missingAdminRecord: Boolean = false,
    val managerResetRequired: Boolean = false,
    val kidPinConfigured: Boolean = false,
    val loading: Boolean = false,
    val authenticationRequired: Boolean = false,
    val recoveryQuestion: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    val storageError: Boolean = false,
    val isFinished: Boolean = false,
)
