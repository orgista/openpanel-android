package com.orgista.openpanel

object PanelKeys {
    val web = setOf(
        "openpanel.admin.pending.v1",
        "openpanel.admin.throttle.v1",
        "openpanel.admin.v1",
        "openpanel.adminSettings.v1",
        "openpanel.appMode.v1",
        "openpanel.diagnostics.v1",
        "openpanel.earned-time.v1",
        "openpanel.kid-pin.throttle.v1",
        "openpanel.kid-pin.v1",
        "openpanel.library.web.catalogs.v1",
        "openpanel.library.web.publications.v1",
        "openpanel.quiz-break-session.v1",
        "openpanel.quiz-state.v1",
        "openpanel.quizzes.v1",
        "openpanel.standalone.onboarded.v1",
        "openpanel.standalone.onboarding.progress.v1",
        "openpanel.time-limits.v1",
        "openpanel.time-usage.v1",
        "openpanel.video-rewards.v1",
        "openpanel.weather.v1",
        "openpanel.youtube.history.v1",
        "openpanel.youtube.progress.v1",
        "openpanel.youtube.v1",
        "openpanel.youtube.v2"
    )
    val nativeSurfaces = setOf("home", "onboarding", "pin", "timelock", "timeLock", "quiz", "sleep", "settings", "admin", "library", "youtube")
}

object PanelImport {
    fun merge(current: Map<String, String>, incoming: Map<String, String>, imported: Boolean): Map<String, String> {
        require(incoming.keys.all { it in PanelKeys.web }) { "Unknown web state key" }
        return if (imported) current else incoming + current
    }

    private val usageDay = Regex(""""day"\s*:\s*"(\d+)-(\d+)-(\d+)"""")
    private val usageUsed = Regex(""""usedMs"\s*:\s*(\d+)""")

    /**
     * Usage only grows within a day, so a record from an older day or with less usedMs is stale.
     * Keeps [chosen]'s other fields; values that do not parse are left to the caller's merge.
     */
    fun newestUsage(chosen: String?, vararg others: String?): String? {
        fun day(value: String) = usageDay.find(value)?.destructured?.let { (y, m, d) -> Triple(y.toInt(), m.toInt(), d.toInt()) }
        fun used(value: String) = usageUsed.find(value)?.groupValues?.get(1)?.toLongOrNull()
        val order = compareBy<Triple<Int, Int, Int>>({ it.first }, { it.second }, { it.third })
        var result = chosen ?: return null
        for (other in others) {
            if (other == null) continue
            val resultDay = day(result) ?: return result
            val otherDay = day(other) ?: continue
            val resultUsed = used(result) ?: return result
            val otherUsed = used(other) ?: continue
            val compared = order.compare(otherDay, resultDay)
            if (compared > 0) result = other
            else if (compared == 0 && otherUsed > resultUsed) result = usageUsed.replaceFirst(result, "\"usedMs\":$otherUsed")
        }
        return result
    }
}
