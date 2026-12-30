package dev.clydevibe.term

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRecoveryPolicyTest {
    @Test fun retainsUnexpectedEarlyFailureOnly() {
        assertTrue(SessionRecoveryPolicy.retainFailedLaunch(true, false, 1, 500))
        assertTrue(SessionRecoveryPolicy.retainFailedLaunch(true, false, 1, 10_000))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(true, true, 1, 500))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(false, false, 1, 500))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(true, false, 0, 500))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(true, false, 1, 10_001))
        assertFalse(SessionRecoveryPolicy.retainFailedLaunch(true, false, 1, -1))
    }
}
