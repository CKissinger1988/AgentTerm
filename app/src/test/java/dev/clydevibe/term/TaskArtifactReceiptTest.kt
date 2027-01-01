package dev.clydevibe.term

import org.junit.Assert.*
import org.junit.Test

class TaskArtifactReceiptTest {
    @Test fun verifiesOnlyMatchingValidReceipts() {
        val bytes = "sample".toByteArray()
        val fingerprint = TaskArtifactReceipt.fingerprint(bytes.inputStream())!!
        val receipt = TaskArtifactReceipt.Receipt(TaskArtifactReceipt.Kind.REPORT, "session 1", fingerprint.first, fingerprint.second, 101)
        assertTrue(TaskArtifactReceipt.verify(bytes.inputStream(), receipt))
        assertFalse(TaskArtifactReceipt.verify("samplf".toByteArray().inputStream(), receipt))
        assertFalse(TaskArtifactReceipt.verify(bytes.inputStream(), receipt.copy(bytes = 7)))
        assertFalse(TaskArtifactReceipt.verify(bytes.inputStream(), receipt.copy(digest = "invalid")))
        assertFalse(TaskArtifactReceipt.verify(ByteArray(0).inputStream(), receipt))
        assertFalse(TaskArtifactReceipt.verify(object : java.io.InputStream() {
            override fun read(): Int = throw java.io.IOException("unavailable")
        }, receipt))
    }

    @Test fun fingerprintsWithoutRetainingContent() {
        val bytes = "sample".toByteArray()
        val result = TaskArtifactReceipt.fingerprint(bytes.inputStream())!!
        assertEquals(6, result.second)
        assertEquals(64, result.first.length)
        assertNull(TaskArtifactReceipt.fingerprint(ByteArray(0).inputStream()))
        assertNull(TaskArtifactReceipt.fingerprint(ByteArray(TaskArtifactReceipt.MAX_BYTES + 1).inputStream()))
        val task = TaskInbox.create("Review output", TaskInbox.Priority.NORMAL, 100)!!
        val receipt = TaskArtifactReceipt.Receipt(TaskArtifactReceipt.Kind.SCREENSHOT, "session 1", result.first, 6, 101)
        val updated = TaskInbox.addArtifact(task, receipt)!!
        assertEquals(updated, TaskInbox.decode(TaskInbox.encode(listOf(updated)))!!.single())
        assertNull(TaskInbox.addArtifact(updated, receipt))
        assertNull(TaskInbox.removeArtifact(updated, receipt.copy(bytes = 7), 102))
        assertTrue(TaskInbox.removeArtifact(updated, receipt, 102)!!.artifacts.isEmpty())
    }
}
