package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class TerraformLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "terraform" }.associate { it.name to it.status }

    private fun lock(address: String, version: String) =
        "provider \"$address\" {\n  version = \"$version\"\n  hashes = [\"h1:abc\"]\n}\n"

    @Test fun comparesExactTerraformProviderPins() {
        put(
            "versions.tf",
            """
            terraform {
              required_providers {
                match = {
                  source = "hashicorp/match"
                  version = "1.2.3"
                }
                diff = {
                  source = "hashicorp/diff"
                  version = "= 1.0.0"
                }
                range = {
                  source = "hashicorp/range"
                  version = ">= 4.5.0"
                }
                missing = {
                  source = "hashicorp/missing"
                  version = "1.0.0"
                }
              }
            }
            """.trimIndent(),
        )
        put(
            ".terraform.lock.hcl",
            lock("registry.terraform.io/hashicorp/match", "1.2.3") +
                lock("registry.terraform.io/hashicorp/diff", "1.0.1") +
                lock("registry.terraform.io/hashicorp/range", "4.6.0") +
                lock("registry.terraform.io/hashicorp/lockonly", "9.9.9"),
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["range"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No terraform or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun commentsImpliedSourceAndMalformedLocksFailClosed() {
        put(
            "terraform.tf",
            """
            terraform {
              /* pinned providers */
              required_providers {
                random = {
                  version = "3.1.0"
                }
              }
            }
            """.trimIndent(),
        )
        put(".terraform.lock.hcl", "# generated\n" + lock("registry.terraform.io/hashicorp/random", "3.1.0"))
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["random"])

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("main.tf", "terraform {\n  required_providers {\n    aws = {\n      source = \"hashicorp/aws\"\n      version = \"1.0.0\"\n    }\n    aws = {\n      source = \"hashicorp/aws\"\n      version = \"1.0.0\"\n    }\n  }\n}\n")
        put(".terraform.lock.hcl", lock("registry.terraform.io/hashicorp/aws", "1.0.0"))
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("terraform: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("main.tf", "terraform {\n  required_providers {\n    aws = {\n      source = \"hashicorp/aws\"\n      version = \"1.0.0\"\n    }\n  }\n}\n")
        put("real.hcl", lock("registry.terraform.io/hashicorp/aws", "1.0.0"))
        Files.createSymbolicLink(File(temp.root, ".terraform.lock.hcl").toPath(), File(temp.root, "real.hcl").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
