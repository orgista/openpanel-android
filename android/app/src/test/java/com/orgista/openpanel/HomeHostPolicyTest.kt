package com.orgista.openpanel

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HomeHostPolicyTest {
    @Test fun unreadableStartupReportsTheFailure() = runBlocking {
        val error = IOException("Store unavailable")
        var failure: IOException? = null
        assertNull(HomeHostPolicy.readInitial({ throw error }, { failure = it }))
        assertSame(error, failure)
    }

    @Test fun refreshesDoNotInvalidateLaunchButSurfaceTransitionsDo() {
        val surface = HomeSurfaceRevision()
        surface.update("home", true)
        val revision = surface.revision
        repeat(5) { surface.update(null, true); surface.update("home", true) }
        assertEquals(revision, surface.revision)
        surface.update("admin", false)
        assertTrue(revision < surface.revision)
    }
}
