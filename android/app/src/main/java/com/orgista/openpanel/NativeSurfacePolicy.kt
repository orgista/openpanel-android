package com.orgista.openpanel

object NativeSurfacePolicy {
    val betaSurfaces = setOf("home", "onboarding", "pin", "timelock", "quiz", "settings", "admin", "youtube")
    private val sessionFlags = setOf("onboarding", "pin", "timelock", "quiz", "sleep")

    /** "timeLock" was the step-1 spelling; both are stored and read as "timelock". */
    fun normalize(flags: Set<String>): Set<String> = flags.mapTo(mutableSetOf()) { if (it == "timeLock") "timelock" else it }

    fun sessionEnabled(flags: Set<String>): Boolean = normalize(flags).any { it in sessionFlags }

    fun owns(surface: SessionSurface): Boolean = when (surface) {
        SessionSurface.Onboarding, SessionSurface.Pin, SessionSurface.Sleep,
        SessionSurface.TimeLock, SessionSurface.Quiz -> true
        else -> false
    }

    /** With every session flag off, native Home keeps its step-1 gating; otherwise it also needs SessionGate's Home. */
    fun homeAllowed(flags: Set<String>, gate: SessionSurface, pinRequested: Boolean): Boolean =
        !pinRequested && (!sessionEnabled(flags) || gate == SessionSurface.Home)
}
