package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryBundleExportTest {

    private val revisionId = AgentTaskIdentity.create("c34a1f36-832a-4f9e-8b3e-104f90c2710a", 1_700_000_000_000L)!!
    private val hash = "a".repeat(64)
    private val fingerprint = HandoffGitSnapshot(hash, hash, 3, hash, hash, hash).encode()

    private fun bundle(
        formatVersion: String = RecoveryBundleExport.FORMAT_VERSION,
        exportedAtMs: Long = 1_700_000_000_000L,
        exportedBy: SessionKind = SessionKind.CODEX,
        taskRevisionIds: List<String> = listOf(revisionId),
        checkpointFingerprints: List<String> = listOf(fingerprint),
    ) = RecoveryBundleExport.RecoveryBundle(
        formatVersion, exportedAtMs, exportedBy, taskRevisionIds, checkpointFingerprints
    )

    @Test fun encodeDecodeRoundTripPreservesBoundedMetadata() {
        val raw = RecoveryBundleExport.encode(bundle())!!
        val decoded = RecoveryBundleExport.decode(raw)!!
        assertEquals(bundle(), decoded)
        assertEquals(RecoveryBundleExport.FORMAT_VERSION, decoded.formatVersion)
        assertEquals(1_700_000_000_000L, decoded.exportedAtMs)
        assertEquals(SessionKind.CODEX, decoded.exportedBy)
        assertEquals(listOf(revisionId), decoded.taskRevisionIds)
        assertEquals(listOf(fingerprint), decoded.checkpointFingerprints)
    }

    @Test fun encodedJsonContainsOnlyBoundedMetadata() {
        val raw = RecoveryBundleExport.encode(bundle())!!
        assertTrue(raw.contains(RecoveryBundleExport.FORMAT_VERSION))
        assertTrue(raw.contains(SessionKind.CODEX.name))
        assertTrue(raw.contains(revisionId))
        assertTrue(raw.contains(fingerprint))
    }

    @Test fun rejectsExporterThatIsNotAnAgent() {
        assertNull(RecoveryBundleExport.encode(bundle(exportedBy = SessionKind.SHELL)))
        val shellJson =
            "{\"format\":\"${RecoveryBundleExport.FORMAT_VERSION}\",\"exportedAt\":1700000000000," +
                "\"exportedBy\":\"SHELL\",\"taskRevisionIds\":[\"$revisionId\"],\"checkpointFingerprints\":[\"$fingerprint\"]}"
        assertNull(RecoveryBundleExport.decode(shellJson))
    }

    @Test fun rejectsWrongFormatVersionAndNonPositiveTimestamp() {
        assertNull(RecoveryBundleExport.encode(bundle(formatVersion = "clydevibe-recovery-bundle-2")))
        assertNull(RecoveryBundleExport.encode(bundle(exportedAtMs = 0L)))
        assertNull(RecoveryBundleExport.encode(bundle(exportedAtMs = -1L)))
    }

    @Test fun rejectsOutOfLineageTaskRevisionId() {
        assertNull(RecoveryBundleExport.encode(bundle(taskRevisionIds = listOf("not-a-lineage"))))
        assertNull(RecoveryBundleExport.encode(bundle(taskRevisionIds = listOf("profile:source:-1"))))
    }

    @Test fun rejectsInvalidCheckpointFingerprint() {
        assertNull(RecoveryBundleExport.encode(bundle(checkpointFingerprints = listOf("CV_GIT_SNAPSHOT_1 bad"))))
        assertNull(RecoveryBundleExport.encode(bundle(checkpointFingerprints = listOf(""))))
    }

    @Test fun enforcesTaskRevisionIdBound() {
        val tooMany = List(RecoveryBundleExport.MAX_TASK_REVISION_IDS + 1) { revisionId }
        assertNull(RecoveryBundleExport.encode(bundle(taskRevisionIds = tooMany)))
    }

    @Test fun enforcesCheckpointFingerprintBound() {
        val tooMany = List(RecoveryBundleExport.MAX_CHECKPOINT_FINGERPRINTS + 1) { fingerprint }
        assertNull(RecoveryBundleExport.encode(bundle(checkpointFingerprints = tooMany)))
    }

    @Test fun checkpointExportExcludesPrivateNotes() {
        val snapshot = HandoffGitSnapshot.parse(fingerprint)!!
        val checkpoint = ProviderFailoverState.StoredCheckpoint(
            revisionId, 100L, SessionKind.CODEX,
            mapOf(ProviderFailoverCheckpoint.Field.GOAL to "private note token=secret"), snapshot,
        )
        val selected = RecoveryBundleExport.forCheckpoint(checkpoint, SessionKind.CLAUDE, 200L)!!
        val payload = RecoveryBundleExport.encode(selected)!!
        assertEquals(listOf(revisionId), selected.taskRevisionIds)
        assertEquals(listOf(fingerprint), selected.checkpointFingerprints)
        assertFalse(payload.contains("private note"))
        assertFalse(payload.contains("token=secret"))
        assertNull(RecoveryBundleExport.forCheckpoint(checkpoint.copy(snapshot = null), SessionKind.CLAUDE, 200L))
        assertNull(RecoveryBundleExport.forCheckpoint(checkpoint, SessionKind.SHELL, 200L))
        assertNull(RecoveryBundleExport.forCheckpoint(checkpoint.copy(taskId = "invalid"), SessionKind.CLAUDE, 200L))
    }

    @Test fun rejectsDuplicateMetadata() {
        assertNull(RecoveryBundleExport.encode(bundle(taskRevisionIds = listOf(revisionId, revisionId))))
        assertNull(RecoveryBundleExport.encode(bundle(checkpointFingerprints = listOf(fingerprint, fingerprint))))
    }

    @Test fun rejectsMalformedJson() {
        for (bad in listOf("{not json", "", "{}", "{\"format\":\"x\"}", "[1,2,3]")) {
            assertNull(RecoveryBundleExport.decode(bad))
        }
    }

    @Test fun decodeRequiresTypedFields() {
        fun json(timestamp: String = "1700000000000") =
            """{"format":"${RecoveryBundleExport.FORMAT_VERSION}","exportedAt":$timestamp,"exportedBy":"CODEX","taskRevisionIds":["$revisionId"],"checkpointFingerprints":["$fingerprint"]}"""
        assertEquals(bundle(), RecoveryBundleExport.decode(json()))
        for (bad in listOf("\"1700000000000\"", "1.5", "1e3", "true", "0", "-1", "9223372036854775808"))
            assertNull(bad, RecoveryBundleExport.decode(json(bad)))
    }

    @Test fun rejectsAmbiguousOrOversizedJsonBeforeParsing() {
        val valid = RecoveryBundleExport.encode(bundle())!!
        val compact = """{"format":"${RecoveryBundleExport.FORMAT_VERSION}","exportedAt":1700000000000,"exportedBy":"CODEX","taskRevisionIds":[],"checkpointFingerprints":[]}"""
        assertNotNull(RecoveryBundleExport.decode(compact))
        val bad = listOf(
            compact + " trailing",
            compact.replace("{", """{"exportedBy":"CODEX","""),
            compact.replace("{", """{"extra":"x","""),
            compact.replace("\"format\"", "'format'"),
            compact.replace("[]", "[null]"),
            compact.replace("[]", "[1]"),
            compact.replace("}", ",}"),
            valid + " ".repeat(RecoveryBundleExport.MAX_BYTES),
            valid + "é".repeat(RecoveryBundleExport.MAX_BYTES / 2)
        )
        bad.forEach { assertNull(RecoveryBundleExport.decode(it)) }
    }

    @Test fun reportsInterruptedExportWhenMarkerPresentButNoBundle() {
        assertTrue(RecoveryBundleExport.isInterrupted(markerPresent = true, bundlePresent = false))
        assertFalse(RecoveryBundleExport.isInterrupted(true, true))
        assertFalse(RecoveryBundleExport.isInterrupted(false, false))
        assertFalse(RecoveryBundleExport.isInterrupted(false, true))
    }

    @Test fun exportMarkerPlanReportsPatternAndNeverWritesOrRestores() {
        val plan = RecoveryBundleExport.exportMarkerPlan("/tmp/export.tmp", "/tmp/export.json")
        assertTrue(plan.contains("WRITE"))
        assertTrue(plan.contains("RENAME"))
        assertFalse(plan.contains("import"))
        assertFalse(plan.contains("restore"))
    }
}
