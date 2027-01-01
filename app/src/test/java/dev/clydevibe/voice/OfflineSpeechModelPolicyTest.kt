package dev.clydevibe.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineSpeechModelPolicyTest {
    @Test fun classifiesExactLanguageAndPrioritizesInstalledStatus() {
        val status = OfflineSpeechModelPolicy.classify("en-US", listOf("en-us"), listOf("en-US"),
            listOf("en-US"), listOf("en-US"))
        assertEquals(OfflineSpeechModelPolicy.Status.INSTALLED, status)
        assertEquals(OfflineSpeechModelPolicy.Status.PENDING,
            OfflineSpeechModelPolicy.classify("en-US", emptyList(), listOf("en-US"), listOf("en-US"), emptyList()))
        assertEquals(OfflineSpeechModelPolicy.Status.DOWNLOADABLE,
            OfflineSpeechModelPolicy.classify("en-US", emptyList(), emptyList(), listOf("en-US"), emptyList()))
    }

    @Test fun neverTreatsNearbyOrOnlineLanguageAsInstalled() {
        assertEquals(OfflineSpeechModelPolicy.Status.ONLINE_ONLY,
            OfflineSpeechModelPolicy.classify("en-US", listOf("en", "en-GB"), emptyList(), emptyList(), listOf("en-US")))
        assertEquals(OfflineSpeechModelPolicy.Status.UNKNOWN,
            OfflineSpeechModelPolicy.classify("en-US", listOf("en", "en-GB", "bogus_"), emptyList(), emptyList(), emptyList()))
    }
}
