package dev.clydevibe.term

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecoveryExportMarkerTest {
    @Test fun persistedMarkerWithoutLiveWriterIsUncertain() {
        assertEquals(RecoveryExportMarker.State.CLEAR, RecoveryExportMarker.classify(false, false))
        assertEquals(RecoveryExportMarker.State.WRITING, RecoveryExportMarker.classify(true, true))
        // A new process has no live writer, regardless of whether the document finished.
        assertEquals(RecoveryExportMarker.State.UNCERTAIN, RecoveryExportMarker.classify(true, false))
        assertEquals(RecoveryExportMarker.State.WRITING, RecoveryExportMarker.classify(false, true))
    }

    @Test fun timestampAcceptsOnlyCanonicalPositiveMetadata() {
        assertEquals(123L, RecoveryExportMarker.timestamp("123"))
        for (bad in listOf(null, "", "0", "-1", "0123", "123\\n", "content://document", "99999999999999999999")) {
            assertNull(RecoveryExportMarker.timestamp(bad))
        }
    }
}
