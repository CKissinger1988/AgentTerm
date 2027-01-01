package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class FlakeLockfileConsistencyTest {
    @get:Rule val temp = TemporaryFolder()
    private fun put(name: String, text: String) = File(temp.root, name).apply { parentFile?.mkdirs(); writeText(text) }
    private fun statuses(report: LockfileConsistencyCheck.Report) =
        report.rows.filter { it.ecosystem == "flake.lock" }.associate { it.name to it.status }

    @Test fun comparesPinnedAndUnpinnedFlakeInputs() {
        put(
            "flake.nix",
            """
            {
              inputs.match.url = "github:NixOS/nixpkgs/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
              inputs.diff.url = "github:NixOS/nixpkgs/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
              inputs.missing.url = "github:NixOS/nixpkgs/cccccccccccccccccccccccccccccccccccccccc";
              inputs.bare.url = "github:hercules-ci/flake-parts";
              inputs.compat = {
                url = "github:NixOS/flake-compat";
                flake = false;
              };
              inputs.bare.inputs.nixpkgs.follows = "match";
              outputs = { ... }: {};
            }
            """.trimIndent() + "\n",
        )
        put(
            "flake.lock",
            """
            {
              "nodes": {
                "match": { "locked": { "rev": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "type": "github" } },
                "diff": { "locked": { "rev": "dddddddddddddddddddddddddddddddddddddddd", "type": "github" } },
                "bare": { "locked": { "rev": "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", "type": "github" } },
                "compat": { "locked": { "rev": "ffffffffffffffffffffffffffffffffffffffff", "type": "github" } },
                "lockonly": { "locked": { "rev": "1111111111111111111111111111111111111111", "type": "github" } },
                "root": {
                  "inputs": {
                    "match": "match",
                    "diff": "diff",
                    "bare": "bare",
                    "compat": "compat",
                    "lockonly": "lockonly"
                  }
                }
              },
              "root": "root",
              "version": 7
            }
            """.trimIndent() + "\n",
        )
        val report = LockfileConsistencyCheck.inspectAll(temp.root)
        val statuses = statuses(report)
        assertEquals(LockfileConsistencyCheck.Status.MATCH, statuses["match"])
        assertEquals(LockfileConsistencyCheck.Status.DIFFERENT, statuses["diff"])
        assertEquals(LockfileConsistencyCheck.Status.MISSING_FROM_LOCK, statuses["missing"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["bare"])
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses["compat"])
        assertFalse(statuses.containsKey("lockonly"))
        assertTrue(report.notes.any { it.contains("No nix or package manager command was executed") })
        assertFalse(report.notes.any { it.startsWith("No supported root manifest") })
    }

    @Test fun attrsetInputsAndMalformedLockFailClosed() {
        put(
            "flake.nix",
            """
            {
              inputs = {
                nixpkgs-lib.url = "github:nix-community/nixpkgs.lib";
              };
              outputs = inputs: {};
            }
            """.trimIndent() + "\n",
        )
        put(
            "flake.lock",
            """
            {"nodes":{"nixpkgs-lib":{"locked":{"rev":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}},"root":{"inputs":{"nixpkgs-lib":"nixpkgs-lib"}}},"root":"root","version":7}
            """.trimIndent(),
        )
        assertEquals(LockfileConsistencyCheck.Status.UNCHECKED, statuses(LockfileConsistencyCheck.inspectAll(temp.root))["nixpkgs-lib"])

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("flake.nix", "{\n  inputs.nixpkgs.url = \"github:NixOS/nixpkgs\";\n  outputs = _: {};\n}\n")
        put("flake.lock", "{")
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
        assertTrue(LockfileConsistencyCheck.inspectAll(temp.root).notes.any { it.startsWith("flake.lock: comparison unavailable") })

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put(
            "flake.nix",
            """
            {
              inputs.nixpkgs.url = "github:NixOS/nixpkgs";
              inputs.nixpkgs.url = "github:NixOS/nixpkgs";
              outputs = _: {};
            }
            """.trimIndent() + "\n",
        )
        put(
            "flake.lock",
            """{"nodes":{"nixpkgs":{"locked":{"rev":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}},"root":{"inputs":{"nixpkgs":"nixpkgs"}}},"root":"root","version":7}""",
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("flake.nix", "{\n  inputs.nixpkgs.url = \"github:NixOS/nixpkgs\";\n  outputs = _: {};\n}\n")
        put("real.lock", """{"nodes":{"nixpkgs":{"locked":{"rev":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}},"root":{"inputs":{"nixpkgs":"nixpkgs"}}},"root":"root","version":7}""")
        Files.createSymbolicLink(File(temp.root, "flake.lock").toPath(), File(temp.root, "real.lock").toPath())
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())

        temp.root.deleteRecursively()
        temp.root.mkdirs()
        put("flake.nix", "{\n  inputs.nixpkgs.url = \"github:NixOS/nixpkgs\";\n  outputs = _: {};\n}\n")
        put(
            "flake.lock",
            """{"nodes":{"nixpkgs":{"locked":{"rev":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}},"root":{"inputs":{"nixpkgs":"nixpkgs","nixpkgs":"nixpkgs"}}},"root":"root","version":7}""",
        )
        assertTrue(statuses(LockfileConsistencyCheck.inspectAll(temp.root)).isEmpty())
    }
}
