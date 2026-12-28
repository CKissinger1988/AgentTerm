package dev.clydevibe.env

import org.junit.Assert.assertEquals
import org.junit.Test

class VersionComparatorTest {
    @Test fun releaseMustBeNumericallyNewer() {
        assertEquals(1, VersionComparator.compare("0.1.1", "0.1.0"))
        assertEquals(0, VersionComparator.compare("v0.1.0", "0.1.0"))
        assertEquals(-1, VersionComparator.compare("0.1.0", "0.1.1"))
    }

    @Test fun stableReleaseIsNewerThanItsPrerelease() {
        assertEquals(1, VersionComparator.compare("0.1.0", "0.1.0-rc.1"))
        assertEquals(-1, VersionComparator.compare("0.1.0-alpha", "0.1.0"))
        assertEquals(1, VersionComparator.compare("0.1.0-rc.2", "0.1.0-rc.1"))
    }

    @Test fun buildMetadataDoesNotChangeReleaseOrdering() {
        assertEquals(0, VersionComparator.compare("0.1.0+build.3", "0.1.0+build.1"))
    }
}
