package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class HomePolicyTest {
    private val game = HomeApp("game", "Game", false, false)
    private val approved = HomeApp("approved", "Approved", false, true)
    private val system = HomeApp("system", "System", true, true)

    @Test fun companionUsesPolicyAndFallsBackOnlyWhenUnmanaged() {
        val installed = listOf(game, system)
        assertTrue(HomePolicy.approved(installed, false, true, emptySet(), null, emptySet()).isEmpty())
        assertEquals(listOf(game), HomePolicy.approved(installed, false, false, emptySet(), null, emptySet()))
        assertEquals(listOf(approved), HomePolicy.approved(listOf(game, approved), false, false, emptySet(), null, emptySet()))
    }

    @Test fun managedAllowlistOverridesLocalHiddenButManagedHiddenWins() {
        assertEquals(listOf(game), HomePolicy.approved(listOf(game), true, false, setOf("game"), setOf("game"), emptySet()))
        assertTrue(HomePolicy.approved(listOf(game), true, false, emptySet(), setOf("game"), setOf("game")).isEmpty())
        assertTrue(HomePolicy.approved(listOf(system), true, false, emptySet(), null, emptySet()).isEmpty())
    }

    @Test fun catalogSortsLabelsAndExcludesRecoveryPackages() {
        val recovery = HomeApp("org.mozilla.firefox", "Browser", false, true)
        assertEquals(listOf(approved, game), HomePolicy.approved(listOf(game, recovery, approved), true, false, emptySet(), null, emptySet()))
    }

    @Test fun timeSummaryFloorsUsageCapsAwardsAndDiscardsYesterday() {
        assertEquals("Today 2 min · Earned today 20 min", HomePolicy.timeSummary(179_999, 30, "today", "today", 20))
        assertEquals("Today 0 min · Earned today 0 min", HomePolicy.timeSummary(0, 30, "yesterday", "today", 20))
    }

    @Test fun recurringSeasonsWrapYearAndSlotsWrapWallpaperCount() {
        val seasons = listOf(HomeSeason("03-01", listOf("sage")), HomeSeason("11-01", listOf("forest", "space")))
        assertEquals("space", HomePolicy.wallpaper("season:3", seasons, LocalDate.of(2026, 1, 5)))
        assertEquals("sage", HomePolicy.wallpaper("season:4", seasons, LocalDate.of(2026, 6, 1)))
        assertEquals("mist", HomePolicy.wallpaper("season:no", seasons, LocalDate.of(2026, 6, 1)))
        assertEquals("mist", HomePolicy.wallpaper("season:0", emptyList(), LocalDate.of(2026, 6, 1)))
        assertEquals("mist", HomePolicy.wallpaper("season:9007199254740992", seasons, LocalDate.of(2026, 6, 1)))
        assertEquals("slate", HomePolicy.wallpaper("slate", seasons, LocalDate.of(2026, 6, 1)))
    }
}
