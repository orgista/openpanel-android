package com.orgista.openpanel

class NativeSessionRetry {
    private var delayMs = 1_000L
    private var retryAt = 0L

    fun failed(now: Long) {
        retryAt = now + delayMs
        delayMs = (delayMs * 2).coerceAtMost(30_000L)
    }

    fun ready(now: Long): Boolean = now >= retryAt
}
