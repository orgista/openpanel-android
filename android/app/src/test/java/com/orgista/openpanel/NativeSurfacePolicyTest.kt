package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test

class NativeSurfacePolicyTest {
    @Test fun disablingLockScreenRequiresAdminButEnablingIsPublic() {
        assertFalse(NativeSettingsPolicy.preferenceAllowed("lockScreenEnabled", false, false))
        assertTrue(NativeSettingsPolicy.preferenceAllowed("lockScreenEnabled", false, true))
        assertTrue(NativeSettingsPolicy.preferenceAllowed("lockScreenEnabled", true, false))
        assertTrue(NativeSettingsPolicy.preferenceAllowed("wallpaperId", "blue", false))
        assertFalse(NativeSettingsPolicy.preferenceAllowed("inactivityTimeoutMinutes", 1, false))
    }

    @Test fun settingsAndAdminFlagsAreIndependentAndDefaultOff() {
        assertFalse(NativeSettingsPolicy.enabled(emptySet()))
        assertTrue(NativeSettingsPolicy.enabled(setOf("settings")))
        assertTrue(NativeSettingsPolicy.enabled(setOf("admin")))
        assertFalse(NativeSettingsPolicy.owns(setOf("admin"), "wifi"))
        assertFalse(NativeSettingsPolicy.owns(setOf("settings"), "admin"))
        listOf("wifi", "bluetooth", "appearance", "weather").forEach {
            assertTrue(NativeSettingsPolicy.owns(setOf("settings"), it))
        }
        listOf("admin", "apps", "content", "time", "tablet", "general", "health").forEach {
            assertTrue(NativeSettingsPolicy.owns(setOf("admin"), it))
        }
        assertFalse(NativeSettingsPolicy.owns(setOf("settings", "admin"), "unknown"))
    }
    @Test fun everySessionGateHasANativeSurface() {
        listOf(SessionSurface.Onboarding, SessionSurface.Pin, SessionSurface.Sleep,
            SessionSurface.TimeLock, SessionSurface.Quiz).forEach { assertTrue(NativeSurfacePolicy.owns(it)) }
        assertFalse(NativeSurfacePolicy.owns(SessionSurface.Home))
        assertFalse(NativeSurfacePolicy.owns(SessionSurface.Admin))
    }

    @Test fun routesTimeLockQuizAndKidSleepWithoutUnlockingHome() {
        assertEquals(SessionSurface.TimeLock, SessionGate.decide(GateInputs(timeLocked = true, quiz = true)))
        assertEquals(SessionSurface.Sleep, SessionGate.decide(GateInputs(sleeping = true, quiz = true)))
        assertEquals(SessionSurface.Quiz, SessionGate.decide(GateInputs(quiz = true)))
        assertEquals(SessionSurface.Pin, SessionGate.decide(GateInputs(pin = true, timeLocked = true)))
    }

    @Test fun pinAndOnboardingCannotBeSkippedByQuiz() {
        assertEquals(SessionSurface.Onboarding, SessionGate.decide(GateInputs(onboarding = true, pin = true, quiz = true)))
        assertEquals(SessionSurface.Pin, SessionGate.decide(GateInputs(pin = true, quiz = true)))
    }

    @Test fun homeGateIsUnchangedUntilASessionFlagIsOn() {
        SessionSurface.entries.forEach { assertTrue(NativeSurfacePolicy.homeAllowed(setOf("home"), it, false)) }
        assertFalse(NativeSurfacePolicy.homeAllowed(emptySet(), SessionSurface.Home, true))
        assertTrue(NativeSurfacePolicy.homeAllowed(setOf("home", "quiz"), SessionSurface.Home, false))
        listOf("pin", "timelock", "quiz", "onboarding").forEach { flag ->
            assertFalse(NativeSurfacePolicy.homeAllowed(setOf("home", flag), SessionSurface.Quiz, false))
            assertFalse(NativeSurfacePolicy.homeAllowed(setOf("home", flag), SessionSurface.Onboarding, false))
        }
    }

    @Test fun bothTimeLockSpellingsMeanOneFlagAndHomeOrOtherFlagsStartNoSession() {
        assertEquals(setOf("timelock", "home"), NativeSurfacePolicy.normalize(setOf("timeLock", "home")))
        assertTrue(NativeSurfacePolicy.owns(SessionSurface.TimeLock))
        assertFalse(NativeSurfacePolicy.sessionEnabled(emptySet()))
        assertFalse(NativeSurfacePolicy.sessionEnabled(setOf("home", "library", "admin")))
        assertTrue(NativeSurfacePolicy.sessionEnabled(setOf("timeLock")))
        assertTrue(NativeSurfacePolicy.sessionEnabled(setOf("quiz")))
        assertTrue(NativeSurfacePolicy.sessionEnabled(setOf("onboarding")))
    }
}
