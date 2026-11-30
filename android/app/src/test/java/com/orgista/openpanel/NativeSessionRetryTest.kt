package com.orgista.openpanel

import org.junit.Assert.*
import org.junit.Test

class NativeSessionRetryTest {
    @Test fun failureWaitsBeforeRetryAndRepeatedFailuresBackOff() {
        val retry = NativeSessionRetry()
        retry.failed(100)
        assertFalse(retry.ready(1_099))
        assertTrue(retry.ready(1_100))
        retry.failed(1_100)
        assertFalse(retry.ready(3_099))
        assertTrue(retry.ready(3_100))
        retry.failed(3_100)
        assertFalse(retry.ready(7_099))
        assertTrue(retry.ready(7_100))
    }

    @Test fun persistentErrorsKeepRetryingAtTheMaximumDelay() {
        val retry = NativeSessionRetry()
        var now = 0L
        repeat(20) {
            retry.failed(now)
            assertFalse(retry.ready(now))
            now += 30_000
            assertTrue(retry.ready(now))
        }
        retry.failed(now)
        assertFalse(retry.ready(now + 29_999))
        assertTrue(retry.ready(now + 30_000))
    }
}
