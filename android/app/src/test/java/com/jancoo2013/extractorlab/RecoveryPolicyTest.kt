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
    @Test fun freshMediaOnlyAndIndependentFallbacks() {
        assertTrue(RecoveryPolicy.refreshMedia(403, false))
        for (status in listOf(401, 429, 451)) assertFalse(RecoveryPolicy.refreshMedia(status, false))
        assertFalse(RecoveryPolicy.retryExtraction("HTTP_403"))
        assertFalse(RecoveryPolicy.retryExtraction("HTTP_429"))
        fun media(video: String, quality: String = "720p", audio: String = "a") =
            LabProvider.Candidate(quality, video, audio, audio, "ru", "", "ORIGINAL")
        val old = media("v1")
        val fresh = media("v2")
        val lower = media("v3", "360p")
        val failures = RejectedMedia()
        failures.reject("v1", listOf(old), old)
        assertEquals(fresh, AudioChoices.recover(failures.eligible(listOf(old, fresh, lower)), old))
        failures.reject("v2", listOf(fresh), fresh)
        assertEquals(lower, AudioChoices.recover(failures.eligible(listOf(media("v4"), lower)), fresh))
        val audio = RejectedMedia()
        audio.reject("a", listOf(old), old)
        val replacement = media("v1", audio = "b")
        assertEquals(replacement, AudioChoices.recover(audio.eligible(listOf(old, replacement)), old))
        assertNull(AudioChoices.recover(audio.eligible(listOf(old, lower)), old))
        assertFalse(RecoveryPolicy.message("https://invalid/?token=secret").contains("secret"))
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
