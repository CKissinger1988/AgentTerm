package dev.clydevibe.env

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class DownloaderTest {
    private fun copy(bytes: ByteArray, reported: Long, limit: Long): ByteArray {
        val output = ByteArrayOutputStream()
        Downloader.copyBounded(ByteArrayInputStream(bytes), output, reported, limit)
        return output.toByteArray()
    }

    @Test fun acceptsCompleteKnownAndUnknownSize() {
        val payload = byteArrayOf(1, 2, 3)
        assertArrayEquals(payload, copy(payload, 3, 3))
        assertArrayEquals(payload, copy(payload, -1, 3))
    }

    @Test fun rejectsTruncatedOversizedAndEmptyPayloads() {
        val bytes = byteArrayOf(1, 2, 3)
        assertTrue(runCatching { copy(bytes, 4, 4) }.isFailure)
        assertTrue(runCatching { copy(bytes, 2, 3) }.isFailure)
        assertTrue(runCatching { copy(bytes, -1, 2) }.isFailure)
        assertTrue(runCatching { copy(bytes, 3, 2) }.isFailure)
        assertTrue(runCatching { copy(byteArrayOf(), -1, 3) }.isFailure)
    }

    @Test fun reportsExactFinalProgress() {
        val calls = mutableListOf<Pair<Long, Long>>()
        Downloader.copyBounded(ByteArrayInputStream(byteArrayOf(1, 2)), ByteArrayOutputStream(), 2, 3) { done, total ->
            calls.add(done to total)
        }
        assertEquals(2L to 2L, calls.last())
    }
}
