package com.orgista.openpanel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

enum class SessionSurface { Home, Onboarding, Pin, TimeLock, Quiz, Sleep, Admin }
data class GateInputs(
    val onboarding: Boolean = false,
    val pin: Boolean = false,
    val admin: Boolean = false,
    val sleeping: Boolean = false,
    val timeLocked: Boolean = false,
    val quiz: Boolean = false,
)

class SessionGate(
    store: StateFlow<PanelState>,
    scope: CoroutineScope,
    triggers: Flow<Unit> = flowOf(Unit),
    inputs: (PanelState) -> GateInputs,
) {
    private val ticks: Flow<Unit> = flow { while (true) { emit(Unit); delay(1000) } }
    val surface: StateFlow<SessionSurface> = combine(store, ticks, triggers.onStart { emit(Unit) }) { state, _, _ ->
        decide(inputs(state))
    }.stateIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0), SessionSurface.Onboarding)

    companion object {
        @JvmStatic fun decide(input: GateInputs): SessionSurface = when {
            input.onboarding -> SessionSurface.Onboarding
            input.admin -> SessionSurface.Admin
            input.pin -> SessionSurface.Pin
            input.timeLocked -> SessionSurface.TimeLock
            input.sleeping -> SessionSurface.Sleep
            input.quiz -> SessionSurface.Quiz
            else -> SessionSurface.Home
        }
    }
}
