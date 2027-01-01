package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CocoaPodsLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "CocoaPods" }.associate { it.name to it.status }

    private fun podfile(vararg lines: String) = buildString {
        lines.forEach { appendLine(it) }
    }.trimEnd()

    private fun podlock(pods: List<String>, vararg trailers: String) = buildString {
        appendLine("PODS:")
        pods.forEach { appendLine("  - $it") }
        appendLine("DEPENDENCIES:")
        appendLine("  - Alamofire")
        trailers.forEach { appendLine(it) }
        appendLine("SPEC CHECKSUMS:")
        appendLine("  foo: bar")
        appendLine("COCOAPODS:")
        appendLine("  :version: 1.0.0")
    }.trimEnd()

    @Test fun comparesExactPodDeclarations() {
        put(
            "Podfile",
            podfile(
                "platform :ios, '12.0'",
                "pod 'MatchPod', '1.0.0'",
                "pod 'DifferentPod', '2.0.0'",
                "pod 'MissingPod', '3.0.0'",
                "pod 'RangePod', '~> 4.0'",
            ),
        )
        put(
            "Podfile.lock",
            podlock(
                listOf(
                    "MatchPod (1.0.0)",
                    "DifferentPod (2.1.0)",
                    "RangePod (4.5.0)",
                    "LockOnlyPod (9.0.0):",
                ),
            ),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["MatchPod"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, s["DifferentPod"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, s["MissingPod"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["RangePod"])
        assertFalse(report.rows.any { it.name == "LockOnlyPod" })
        assertTrue(report.notes.any { it.contains("No pod, ruby or CocoaPods command was executed") })
        assertFalse(report.toString().contains("2.1.0"))
    }

    @Test fun pathOptionIsUnchecked() {
        put(
            "Podfile",
            podfile(
                "pod 'MatchPod', '1.0.0'",
                "pod 'PathPod', :path => '../PathPod'",
            ),
        )
        put("Podfile.lock", podlock(listOf("MatchPod (1.0.0)", "PathPod (1.0.0)")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val s = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, s["MatchPod"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, s["PathPod"])
    }

    @Test fun symlinkedLockFailsClosed() {
        put("Podfile", podfile("pod 'FooPod', '1.0.0'"))
        val target = File(temp.root, "Podfile.lock.target")
        target.writeText(podlock(listOf("FooPod (1.0.0)")))
        Files.createSymbolicLink(File(temp.root, "Podfile.lock").toPath(), target.toPath())
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("CocoaPods: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "CocoaPods" })
    }

    @Test fun absentPodfileLockDoesNotRunCheck() {
        put("Podfile", podfile("pod 'FooPod', '1.0.0'"))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.single().startsWith("No supported root manifest"))
        assertTrue(report.rows.none { it.ecosystem == "CocoaPods" })
        assertFalse(report.notes.any { it.startsWith("CocoaPods:") })
    }

    @Test fun duplicatePodfileNamesFailClosed() {
        put(
            "Podfile",
            podfile(
                "pod 'DupPod', '1.0.0'",
                "pod 'DupPod', '2.0.0'",
            ),
        )
        put("Podfile.lock", podlock(listOf("DupPod (1.0.0)")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertTrue(report.notes.any { it.startsWith("CocoaPods: comparison unavailable") })
        assertTrue(report.rows.none { it.ecosystem == "CocoaPods" })
    }

    @Test fun podfileWithLockIsSupportedManifest() {
        put("Podfile", podfile("pod 'FooPod', '1.0.0'"))
        put("Podfile.lock", podlock(listOf("FooPod (1.0.0)")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
        assertEquals(1, report.rows.count { it.ecosystem == "CocoaPods" })
    }

    @Test fun podWithoutVersionIsUnchecked() {
        put("Podfile", podfile("pod 'NoVerPod'"))
        put("Podfile.lock", podlock(listOf("NoVerPod (1.0.0)")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(report)["NoVerPod"])
    }

    @Test fun podsInsideTargetBlockCompare() {
        put(
            "Podfile",
            """
            target 'App' do
              pod 'NestedPod', '1.2.0'
            end
            """.trimIndent(),
        )
        put("Podfile.lock", podlock(listOf("NestedPod (1.2.0)")))
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(report)["NestedPod"])
    }
}