package com.orgista.openpanel

data class NativeAdminAppChoice(val app: HomeApp, val allowed: Boolean, val managed: Boolean)

object NativeAdminAppPolicy {
    fun rows(
        installed: List<HomeApp>, standalone: Boolean, arborManaged: Boolean, debugBuild: Boolean,
        hidden: Set<String>, managedAllowed: Set<String>?, managedHidden: Set<String>,
    ): List<NativeAdminAppChoice> {
        val eligible = HomePolicy.approved(installed, standalone, arborManaged && !debugBuild, emptySet(), null, emptySet())
        return eligible.map { app ->
            val visible = app.packageName !in managedHidden &&
                (managedAllowed?.contains(app.packageName) ?: (app.packageName !in hidden))
            NativeAdminAppChoice(app, visible, managedAllowed != null || app.packageName in managedHidden)
        }
    }
}
