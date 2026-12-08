package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class RecoveryPolicyTest {
    @Test fun distinguishesExpiryOutagesAndRestrictions() {
        assertTrue(RecoveryPolicy.expired("https://example.com/path?expire=50", 100))
        assertFalse(RecoveryPolicy.expired("https://example.com/?expire=5000", 100))
        assertTrue(RecoveryPolicy.retryHttp(403, true))
        for (code in listOf(401, 403, 404, 429)) assertFalse(RecoveryPolicy.retryHttp(code, false))
        assertTrue(RecoveryPolicy.retryExtraction("HTTP_503"))
        assertFalse(RecoveryPolicy.retryExtraction("AgeRestrictedContentException"))
    }
    @Test fun retriesAreBoundedUntilReset() {
        val budget = RetryBudget()
        assertEquals(1000L, budget.nextDelayMs())
        assertEquals(1000L, budget.nextDelayMs())
        assertEquals(listOf(1000L, 3000L, 8000L), List(3) {
            budget.nextDelayMs().also { budget.recordAttempt() }
        })
        assertNull(budget.nextDelayMs())
        budget.reset()
        assertEquals(1000L, budget.nextDelayMs())
    }
}
