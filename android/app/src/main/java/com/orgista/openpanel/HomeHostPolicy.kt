package com.orgista.openpanel

import java.io.IOException

object HomeHostPolicy {
    suspend fun readInitial(read: suspend () -> PanelState, failed: (IOException) -> Unit): PanelState? =
        try { read() } catch (error: IOException) { failed(error); null }

}

class HomeSurfaceRevision {
    var revision = 0L
        private set
    private var surface: String? = null
    private var allowed = false

    fun update(next: String?, homeAllowed: Boolean) {
        if (next != null && next != surface || allowed != homeAllowed) revision++
        if (next != null) surface = next
        allowed = homeAllowed
    }
}
