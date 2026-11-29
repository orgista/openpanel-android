package com.orgista.openpanel

/** Thrown when a protected change runs without an active Admin session. */
class AdminAuthRequired : RuntimeException("Admin authorization required")
fun requireAdmin(authorized: Boolean) { if (!authorized) throw AdminAuthRequired() }
