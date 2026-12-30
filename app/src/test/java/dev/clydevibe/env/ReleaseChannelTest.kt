package dev.clydevibe.env

import org.junit.Assert.*
import org.junit.Test

class ReleaseChannelTest {
    private fun candidate(tag: String, pre: Boolean = true) = ReleaseChannel.Candidate(tag, pre, tag)
    @Test fun alphaChoosesHighestAndroidCodeNotListOrderOrStableRelease() {
        val candidates = listOf(candidate("test-v1.0.3-alpha.20100"), candidate("v9.0.0", false),
            candidate("test-v1.0.3-alpha.31002"), candidate("test-v1.0.3-alpha.31001"))
        assertEquals("1.0.3-alpha.31002", ReleaseChannel.select("1.0.3-alpha.31000", 31000, candidates)?.version)
    }
    @Test fun alphaNeverFallsBackToStableOrDowngrade() {
        val candidates = listOf(candidate("test-v1.0.3-alpha.31000"), candidate("v9.0.0", false),
            candidate("test-v1.0.3-alpha.99999999999"), candidate("test-v1.0.3-alpha.32000", false))
        assertNull(ReleaseChannel.select("1.0.3-alpha.31000", 31000, candidates))
    }
    @Test fun stableOnlySelectsNewerStableAndLegacyTestCanFindAlpha() {
        val candidates = listOf(candidate("test-v1.0.3-alpha.32000"), candidate("v1.0.4", false))
        assertEquals("1.0.4", ReleaseChannel.select("1.0.3", 31000, candidates)?.version)
        assertEquals("1.0.3-alpha.32000", ReleaseChannel.select("1.0.3-test.123", 20123, candidates)?.version)
    }

    @Test fun userPinnedChannelsIgnoreOtherTracks() {
        val candidates = listOf(candidate("test-v1.0.3-alpha.31001"), candidate("test-v1.0.3-alpha.31002"),
            candidate("v1.0.3", false), candidate("v1.0.4", false))
        assertEquals("1.0.3-alpha.31002",
            ReleaseChannel.select("1.0.3", 31000, candidates, ReleaseChannel.Channel.ALPHA)?.version)
        assertEquals("1.0.3-alpha.31002",
            ReleaseChannel.select("1.0.3-alpha.31000", 31000, candidates, ReleaseChannel.Channel.ALPHA)?.version)
        assertEquals("1.0.4",
            ReleaseChannel.select("1.0.3-alpha.31000", 31000, candidates, ReleaseChannel.Channel.STABLE)?.version)
        assertNull(ReleaseChannel.select("1.0.4", 31000, candidates, ReleaseChannel.Channel.STABLE))
        assertNull(ReleaseChannel.select("1.0.3-alpha.31000", 31000, emptyList(), ReleaseChannel.Channel.STABLE))
        assertEquals(ReleaseChannel.Channel.AUTO, ReleaseChannel.Channel.parse("bogus"))
        assertEquals(ReleaseChannel.Channel.STABLE, ReleaseChannel.Channel.parse("STABLE"))
    }
    @Test fun stablePinAllowsSameBaseUpgradeButNotAnOlderStable() {
        val candidates = listOf(candidate("v1.0.3", false), candidate("v1.0.2", false))
        assertEquals("1.0.3", ReleaseChannel.select("1.0.3-alpha.31000", 31000, candidates, ReleaseChannel.Channel.STABLE)?.version)
        assertNull(ReleaseChannel.select("1.0.3", 31000, candidates, ReleaseChannel.Channel.STABLE))
        assertNull(ReleaseChannel.select("1.0.3-alpha.31000", 31000, candidates, ReleaseChannel.Channel.AUTO))
    }

    @Test fun releaseAssetMetadataMustMatchTagAndAlphaCode() {
        val prefix = "https://github.com/CKissinger1988/ClydeVibe/releases/download/"
        val alpha = prefix + "test-v1.0.3-alpha.31001/ClydeVibe.apk"
        val stable = prefix + "v1.0.3/ClydeVibe.apk"
        assertTrue(ReleaseChannel.matchesDownload(alpha, "1.0.3-alpha.31001", 31001))
        assertFalse(ReleaseChannel.matchesDownload(alpha, "1.0.3-alpha.31001", 31002))
        assertFalse(ReleaseChannel.matchesDownload(alpha, "1.0.3", 31001))
        assertTrue(ReleaseChannel.matchesDownload(stable, "1.0.3", 41000))
        assertFalse(ReleaseChannel.matchesDownload(stable, "1.0.3-alpha.41000", 41000))
        assertNull(ReleaseChannel.versionForDownloadUrl(prefix + "test-v1.0.3/ClydeVibe.apk"))
        assertNull(ReleaseChannel.versionForDownloadUrl(prefix + "v1.0.3/../ClydeVibe.apk"))
        assertNull(ReleaseChannel.versionForDownloadUrl("https://example.com/v1.0.3/ClydeVibe.apk"))
    }
}
