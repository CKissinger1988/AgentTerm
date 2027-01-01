package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReviewedRepairPatchTest {
    private fun diff(path: String = "a.txt", replacement: String = "new") =
        "diff --git a/$path b/$path\n--- a/$path\n+++ b/$path\n@@ -1 +1 @@\n-old\n+$replacement\n"

    @Test fun acceptsBoundedTextDiffsAndRejectsUnsupportedOperations() {
        assertEquals(listOf("a.txt"), ReviewedRepairPatch.parse(diff()).getOrThrow().paths)
        assertTrue(ReviewedRepairPatch.parse(diff("../escape")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff(".git/config")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff("a.txt").replace("+++ b/a.txt", "+++ /dev/null")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff().replace("@@ -1 +1 @@", "new file mode 100644")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff().replace("@@ -1 +1 @@", "@@ -2,2 +1 @@")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff() + diff()).isFailure)
        assertTrue(ReviewedRepairPatch.parse("x".repeat(ReviewedRepairPatch.MAX_CHARS + 1)).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff(replacement = "bad\u001b")).isFailure)
    }

    @Test fun createDeleteRenameOperationsValidateAndApplyWithoutStaging() {
        val create = "diff --git a/folder/new.txt b/folder/new.txt\nnew file mode 100644\n--- /dev/null\n+++ b/folder/new.txt\n@@ -0,0 +1 @@\n+new\n"
        val delete = "diff --git a/delete.txt b/delete.txt\ndeleted file mode 100644\n--- a/delete.txt\n+++ /dev/null\n@@ -1 +0,0 @@\n-remove\n"
        val rename = "diff --git a/old.txt b/renamed.txt\nsimilarity index 100%\nrename from old.txt\nrename to renamed.txt\n"
        val patch = ReviewedRepairPatch.parse(create + delete + rename).getOrThrow()
        assertEquals(listOf(ReviewedRepairPatch.Operation.CREATE, ReviewedRepairPatch.Operation.DELETE,
            ReviewedRepairPatch.Operation.RENAME), patch.changes.map { it.operation })
        assertTrue(patch.destructive)
        assertFalse(patch.changes.single { it.operation == ReviewedRepairPatch.Operation.CREATE }.destructive)
        assertTrue(ReviewedRepairPatch.parse(create.replace("100644", "100600")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(rename.replace("100%", "80%")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(create + create.replace("folder/new.txt", "folder/new.txt/child")).isFailure)
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-file-operations").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            File(root, "delete.txt").writeText("remove\n")
            File(root, "old.txt").writeText("rename contents\n")
            File(root, ".gitignore").writeText("folder/\n")
            ok("git add . && git commit -qm initial")
            val folder = File(root, "folder").apply { mkdir() }
            val target = File(folder, "new.txt").apply { writeText("existing ignored file") }
            assertNotEquals(0, run(ReviewedRepairPatch.command(patch)).first)
            assertEquals("existing ignored file", target.readText())
            target.delete()
            folder.delete()
            assertNotEquals(0, run(ReviewedRepairPatch.command(patch)).first)
            File(root, ".gitignore").writeText("")
            ok("git add .gitignore && git commit -qm unignore")
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            ok(ReviewedRepairPatch.command(patch, head))
            assertEquals("new\n", target.readText())
            assertFalse(File(root, "delete.txt").exists())
            assertFalse(File(root, "old.txt").exists())
            assertEquals("rename contents\n", File(root, "renamed.txt").readText())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun literalPatchNamesDoNotExpandGitPathspecs() {
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-literal-pathspec").toFile()
        try {
            fun ok(command: String): String {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(output, 0, process.waitFor())
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            File(root, "note-other.txt").writeText("existing\n")
            ok("git add . && git commit -qm initial")
            val path = "note*.txt"
            val patch = ReviewedRepairPatch.parse(
                "diff --git a/$path b/$path\nnew file mode 100644\n--- /dev/null\n+++ b/$path\n@@ -0,0 +1 @@\n+new\n"
            ).getOrThrow()
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            ok(ReviewedRepairPatch.command(patch, head))
            assertEquals("new\n", File(root, path).readText())
            assertEquals("existing\n", File(root, "note-other.txt").readText())
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun executableCreateParsesRequiresConfirmationAndAppliesWithoutStaging() {
        val create = "diff --git a/bin/run.sh b/bin/run.sh\nnew file mode 100755\n--- /dev/null\n+++ b/bin/run.sh\n@@ -0,0 +1 @@\n+#!/bin/sh\n"
        val patch = ReviewedRepairPatch.parse(create).getOrThrow()
        val change = patch.changes.single()
        assertEquals(ReviewedRepairPatch.Operation.CREATE_EXECUTABLE, change.operation)
        assertEquals("Create executable bin/run.sh", change.description)
        assertTrue(change.destructive)
        assertTrue(patch.destructive)
        assertTrue(ReviewedRepairPatch.parse(create.replace("100755", "100600")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(create.replace("--- /dev/null", "new mode 100755\n--- /dev/null")).isFailure)
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-exec-create").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            ok("git commit --allow-empty -qm initial")
            File(root, "bin").mkdir()
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            ok(ReviewedRepairPatch.command(patch, head))
            val script = File(root, "bin/run.sh")
            assertEquals("#!/bin/sh\n", script.readText())
            assertTrue(Files.isExecutable(script.toPath()))
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun mixedRenameAndEditIsReviewedAndRevalidated() {
        val diff = "diff --git a/old.txt b/new.txt\nsimilarity index 60%\nrename from old.txt\nrename to new.txt\n--- a/old.txt\n+++ b/new.txt\n@@ -1,3 +1,3 @@\n first\n-old\n+new\n last\n"
        val patch = ReviewedRepairPatch.parse(diff).getOrThrow()
        assertEquals(ReviewedRepairPatch.Operation.RENAME_EDIT, patch.changes.single().operation)
        assertTrue(patch.destructive)
        assertEquals(listOf("old.txt", "new.txt"), patch.paths)
        assertTrue(ReviewedRepairPatch.parse(diff.replace("60%", "101%")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff.replace("60%", "100%")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff.replace("rename to new.txt", "rename to other.txt")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff.replace("--- a/old.txt", "new mode 100755\n--- a/old.txt")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff.substringBefore("--- a/old.txt")).isFailure)
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-rename-edit").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val proc = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = proc.inputStream.bufferedReader().readText()
                return proc.waitFor() to output
            }
            fun ok(command: String): String {
                val (code, output) = run(command)
                assertEquals(output, 0, code)
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            val source = File(root, "old.txt").apply { writeText("first\nold\nlast\n") }
            ok("git add . && git commit -qm initial")
            val target = File(root, "new.txt")
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            target.writeText("unreviewed")
            assertNotEquals(0, run(ReviewedRepairPatch.command(patch, head)).first)
            assertTrue(source.exists())
            assertEquals("unreviewed", target.readText())
            target.delete()
            ok(ReviewedRepairPatch.command(patch, head))
            assertFalse(source.exists())
            assertEquals("first\nnew\nlast\n", target.readText())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
            target.writeText("changed again")
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(patch, head)).first)
        } finally { root.deleteRecursively() }
    }

    @Test fun checkAndApplyInRealGitRepository() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "git --version").start().waitFor() == 0
        }.getOrDefault(false))
        val root = Files.createTempDirectory("clydevibe-repair-test").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command)
                    .directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (code, output) = run(command)
                assertEquals(output, 0, code)
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            val target = File(root, "a.txt")
            target.writeText("old\n")
            ok("git add a.txt && git commit -qm initial")
            val literal = "new ' \$(touch must-not-exist)"
            val patch = ReviewedRepairPatch.parse(diff(replacement = literal)).getOrThrow()
            val check = ok(ReviewedRepairPatch.command(patch))
            val head = ReviewedRepairPatch.checkedHead(check) ?: error(check)
            assertEquals("old\n", target.readText())
            assertTrue(ok("git status --porcelain").isBlank())
            assertFalse(File(root, "must-not-exist").exists())

            target.writeText("dirty\n")
            assertNotEquals(0, run(ReviewedRepairPatch.command(patch, head)).first)
            assertEquals("dirty\n", target.readText())
            ok("git checkout -- a.txt")
            ok("git commit --allow-empty -qm changed-head")
            assertNotEquals(0, run(ReviewedRepairPatch.command(patch, head)).first)
            assertEquals("old\n", target.readText())

            val freshHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            val verify = ReviewedRepairPatch.verificationPrefix(patch, freshHead)
            val task = "\ntouch verification-ran"
            assertNotEquals(0, run(verify + task).first)
            assertFalse(File(root, "verification-ran").exists())
            ok(ReviewedRepairPatch.command(patch, freshHead))
            assertEquals("$literal\n", target.readText())
            assertFalse(File(root, "must-not-exist").exists())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            assertEquals("a.txt", ok("git diff --name-only").trim())
            ok(verify + task)
            assertTrue(File(root, "verification-ran").delete())
            assertFalse(File(root, "must-not-exist").exists())
            assertEquals("$literal\n", target.readText())
            val stale = ReviewedRepairPatch.verificationPrefix(patch, head)
            assertNotEquals(0, run(stale + task).first)
            assertFalse(File(root, "verification-ran").exists())
            target.writeText("changed again\n")
            assertNotEquals(0, run(verify + task).first)
            assertFalse(File(root, "verification-ran").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun exactCopyKeepsSourceRequiresConfirmationAndAppliesWithoutStaging() {
        val copy = "diff --git a/src.txt b/copy.txt\nsimilarity index 100%\ncopy from src.txt\ncopy to copy.txt\n"
        val patch = ReviewedRepairPatch.parse(copy).getOrThrow()
        val change = patch.changes.single()
        assertEquals(ReviewedRepairPatch.Operation.COPY, change.operation)
        assertEquals("Copy src.txt → copy.txt", change.description)
        assertTrue(change.destructive)
        assertTrue(ReviewedRepairPatch.parse(copy.replace("100%", "80%")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(copy.replace("copy to copy.txt", "copy to other.txt")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(copy + "--- a/copy.txt\n+++ b/copy.txt\n@@ -1 +1 @@\n-hello\n+edited\n").isFailure)
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-copy").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            File(root, "src.txt").writeText("hello\n")
            File(root, "bin").mkdir()
            val script = File(root, "bin/run.sh").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
            ok("git add . && git update-index --chmod=+x bin/run.sh && git commit -qm initial")
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            File(root, "copy.txt").writeText("already here\n")
            assertNotEquals(0, run(ReviewedRepairPatch.command(patch, head)).first)
            assertEquals("already here\n", File(root, "copy.txt").readText())
            File(root, "copy.txt").delete()
            ok(ReviewedRepairPatch.command(patch, head))
            assertEquals("hello\n", File(root, "src.txt").readText())
            assertEquals("hello\n", File(root, "copy.txt").readText())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
            File(root, "copy.txt").writeText("changed\n")
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(patch, head)).first)
            File(root, "copy.txt").writeText("hello\n")
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
            // The copy must still match the reviewed HEAD even if both working files change together.
            File(root, "src.txt").writeText("unreviewed\n")
            File(root, "copy.txt").writeText("unreviewed\n")
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(patch, head)).first)
            File(root, "src.txt").writeText("hello\n")
            File(root, "copy.txt").delete()
            val execCopy = ReviewedRepairPatch.parse(
                "diff --git a/bin/run.sh b/bin/run2.sh\nsimilarity index 100%\ncopy from bin/run.sh\ncopy to bin/run2.sh\n",
            ).getOrThrow()
            val execHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(execCopy)))!!
            ok(ReviewedRepairPatch.command(execCopy, execHead))
            assertTrue(script.canExecute())
            assertTrue(File(root, "bin/run2.sh").canExecute())
            assertTrue(File(root, "bin/run.sh").isFile)
            assertTrue(ok("git diff --cached --name-only").isBlank())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun cleanFileWithLaterCtimeStillAppliesWithoutStaging() {
        val patch = ReviewedRepairPatch.parse(diff("note.txt")).getOrThrow()
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-ctime").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            val note = File(root, "note.txt").apply { writeText("old\n") }
            ok("chmod 644 note.txt && git add . && git commit -qm initial")
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            val second = System.currentTimeMillis() / 1000
            while (System.currentTimeMillis() / 1000 == second) Thread.sleep(20)
            ok("chmod 644 note.txt")
            assertEquals("old\n", note.readText())
            assertTrue(ok("git status --porcelain=v1 --untracked-files=all").isBlank())
            ok(ReviewedRepairPatch.command(patch, head))
            assertEquals("new\n", note.readText())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun copyAndEditKeepsSourceAndVerifiesReviewedDestination() {
        val diff = "diff --git a/src.txt b/copy.txt\nsimilarity index 73%\ncopy from src.txt\ncopy to copy.txt\nindex dad2832..3c6ec42 100644\n--- a/src.txt\n+++ b/copy.txt\n@@ -1,3 +1,3 @@\n first\n-old\n+new\n last\n"
        val patch = ReviewedRepairPatch.parse(diff).getOrThrow()
        assertEquals(ReviewedRepairPatch.Operation.COPY_EDIT, patch.changes.single().operation)
        assertEquals("Copy and edit src.txt → copy.txt", patch.changes.single().description)
        assertTrue(patch.destructive)
        assertTrue(ReviewedRepairPatch.parse(diff.replace("73%", "100%")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff.replace("copy to copy.txt", "copy to other.txt")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff.substringBefore("--- a/src.txt")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(diff.replace("--- a/src.txt", "new mode 100755\n--- a/src.txt")).isFailure)
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-copy-edit").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            File(root, "src.txt").writeText("first\nold\nlast\n")
            ok("git add . && git commit -qm initial")
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            File(root, "copy.txt").writeText("blocked\n")
            assertNotEquals(0, run(ReviewedRepairPatch.command(patch, head)).first)
            assertEquals("first\nold\nlast\n", File(root, "src.txt").readText())
            File(root, "copy.txt").delete()
            ok(ReviewedRepairPatch.command(patch, head))
            assertEquals("first\nold\nlast\n", File(root, "src.txt").readText())
            assertEquals("first\nnew\nlast\n", File(root, "copy.txt").readText())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
            File(root, "copy.txt").writeText("changed\n")
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(patch, head)).first)
            File(root, "copy.txt").writeText("first\nnew\nlast\n")
            File(root, "src.txt").writeText("first\nold\nchanged\n")
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(patch, head)).first)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun existingFileModeChangeRequiresConfirmationAndAppliesWithoutStaging() {
        val modeOnly = "diff --git a/run.sh b/run.sh\nold mode 100644\nnew mode 100755\n"
        val patch = ReviewedRepairPatch.parse(modeOnly).getOrThrow()
        val change = patch.changes.single()
        assertEquals(ReviewedRepairPatch.Operation.MODE, change.operation)
        assertEquals("Change mode run.sh 100644 → 100755", change.description)
        assertTrue(change.destructive)
        assertTrue(ReviewedRepairPatch.parse(modeOnly.replace("100755", "100600")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(modeOnly.replace("new mode 100755", "new mode 100644")).isFailure)
        assertTrue(ReviewedRepairPatch.parse("diff --git a/run.sh b/run.sh\nold mode 100644\n").isFailure)
        val modeEdit = "diff --git a/run.sh b/run.sh\nold mode 100644\nnew mode 100755\nindex 8b2fe54..4935e13\n--- a/run.sh\n+++ b/run.sh\n@@ -1 +1,2 @@\n echo hi\n+echo more\n"
        assertEquals(ReviewedRepairPatch.Operation.MODE_EDIT, ReviewedRepairPatch.parse(modeEdit).getOrThrow().changes.single().operation)
        assertTrue(ReviewedRepairPatch.parse(modeEdit.substringBefore("--- a/run.sh")).isFailure)
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-mode").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            val script = File(root, "run.sh").apply { writeText("echo hi\n") }
            ok("git add . && git commit -qm initial")
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            script.setExecutable(true)
            assertNotEquals(0, run(ReviewedRepairPatch.command(patch, head)).first)
            script.setExecutable(false)
            ok(ReviewedRepairPatch.command(patch, head))
            assertTrue(script.canExecute())
            assertEquals("echo hi\n", script.readText())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
            script.setExecutable(false)
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(patch, head)).first)
            script.setExecutable(true)
            script.writeText("changed\n")
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(patch, head)).first)
            script.writeText("echo hi\n")
            script.setExecutable(true)
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
            ok("git checkout -- run.sh && chmod 644 run.sh")
            val editPatch = ReviewedRepairPatch.parse(modeEdit).getOrThrow()
            val editHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(editPatch)))!!
            ok(ReviewedRepairPatch.command(editPatch, editHead))
            assertTrue(script.canExecute())
            assertEquals("echo hi\necho more\n", script.readText())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(editPatch, editHead))
            script.setExecutable(false)
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(editPatch, editHead)).first)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun gitBinaryPatchRequiresConfirmationAndAppliesWithoutStaging() {
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-binary").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            fun gitDiff(vararg paths: String): String {
                val process = ProcessBuilder(listOf("git", "diff", "--binary") + paths).directory(root).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.waitFor())
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            val blob = File(root, "blob.bin").apply { writeBytes(byteArrayOf(0, 1, 2, 3, 4)) }
            ok("git add . && git commit -qm initial")
            blob.writeBytes(byteArrayOf(0, 1, 9, 3, 4))
            val modifyText = gitDiff("blob.bin")
            ok("git checkout -- blob.bin")
            val modify = ReviewedRepairPatch.parse(modifyText).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.MODIFY, modify.changes.single().operation)
            assertTrue(modify.changes.single().binary)
            assertEquals("Modify binary blob.bin", modify.changes.single().description)
            assertTrue(modify.destructive)
            assertTrue(ReviewedRepairPatch.parse(modifyText.replace("GIT binary patch\n", "")).isFailure)
            assertTrue(ReviewedRepairPatch.parse(modifyText.lineSequence().filterNot { it.startsWith("index ") }.joinToString("\n")).isFailure)
            assertTrue(ReviewedRepairPatch.parse("diff --git a/blob.bin b/blob.bin\nBinary files a/blob.bin and b/blob.bin differ\n").isFailure)
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(modify)))!!
            ok(ReviewedRepairPatch.command(modify, head))
            assertArrayEquals(byteArrayOf(0, 1, 9, 3, 4), blob.readBytes())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(modify, head))
            blob.writeBytes(byteArrayOf(7, 7, 7))
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(modify, head)).first)
            blob.writeBytes(byteArrayOf(0, 1, 9, 3, 4))
            ok(ReviewedRepairPatch.verificationPrefix(modify, head))
            ok("git checkout -- blob.bin")

            val created = File(root, "new.bin").apply { writeBytes(byteArrayOf(0, 8, 8)) }
            ok("git add -N new.bin")
            val createText = gitDiff("new.bin")
            created.delete()
            ok("git reset -q -- new.bin")
            val create = ReviewedRepairPatch.parse(createText).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.CREATE, create.changes.single().operation)
            assertTrue(create.changes.single().binary)
            assertTrue(create.destructive)
            val createHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(create)))!!
            ok(ReviewedRepairPatch.command(create, createHead))
            assertArrayEquals(byteArrayOf(0, 8, 8), created.readBytes())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(create, createHead))
            created.delete()
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(create, createHead)).first)
            created.delete()

            val large = File(root, "large.bin")
            large.writeBytes(ByteArray(4096) { it.toByte() })
            ok("git add large.bin && git commit -qm large")
            large.writeBytes(ByteArray(4096) { if (it == 20) 99 else it.toByte() })
            val deltaText = gitDiff("large.bin")
            assertTrue(deltaText.contains("\ndelta "))
            ok("git checkout -- large.bin")
            val delta = ReviewedRepairPatch.parse(deltaText).getOrThrow()
            assertTrue(delta.changes.single().binary)
            val deltaHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(delta)))!!
            ok(ReviewedRepairPatch.command(delta, deltaHead))
            assertEquals(99, large.readBytes()[20].toInt() and 0xff)
            ok(ReviewedRepairPatch.verificationPrefix(delta, deltaHead))
            ok("git checkout -- large.bin")

            val executable = File(root, "run.bin").apply {
                writeBytes(byteArrayOf(0, 7))
                setExecutable(true)
            }
            ok("git add -N run.bin")
            val executableText = gitDiff("run.bin")
            executable.delete()
            ok("git reset -q -- run.bin")
            val executablePatch = ReviewedRepairPatch.parse(executableText).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.CREATE_EXECUTABLE, executablePatch.changes.single().operation)
            assertTrue(executablePatch.changes.single().binary)
            assertEquals("Create executable binary run.bin", executablePatch.changes.single().description)
            val executableHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(executablePatch)))!!
            ok(ReviewedRepairPatch.command(executablePatch, executableHead))
            assertTrue(executable.canExecute())
            assertArrayEquals(byteArrayOf(0, 7), executable.readBytes())
            ok(ReviewedRepairPatch.verificationPrefix(executablePatch, executableHead))
            executable.delete()

            ok("git rm -q blob.bin")
            val deleteText = ProcessBuilder("git", "diff", "--binary", "--cached", "--", "blob.bin").directory(root).start().let { process ->
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.waitFor())
                output
            }
            ok("git reset --hard -q HEAD")
            val delete = ReviewedRepairPatch.parse(deleteText).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.DELETE, delete.changes.single().operation)
            assertTrue(delete.changes.single().binary)
            val deleteHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(delete)))!!
            ok(ReviewedRepairPatch.command(delete, deleteHead))
            assertFalse(blob.exists())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(delete, deleteHead))
            ok("git checkout -- blob.bin")

            File(root, "note.txt").writeText("old\n")
            ok("git add note.txt && git commit -qm note")
            blob.writeBytes(byteArrayOf(4, 3, 2, 1, 0))
            File(root, "note.txt").writeText("new\n")
            val mixedText = gitDiff()
            ok("git checkout -- blob.bin note.txt")
            val mixed = ReviewedRepairPatch.parse(mixedText).getOrThrow()
            assertEquals(2, mixed.changes.size)
            assertTrue(mixed.changes.any { it.binary })
            val mixedHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(mixed)))!!
            ok(ReviewedRepairPatch.command(mixed, mixedHead))
            assertArrayEquals(byteArrayOf(4, 3, 2, 1, 0), blob.readBytes())
            assertEquals("new\n", File(root, "note.txt").readText())
            ok(ReviewedRepairPatch.verificationPrefix(mixed, mixedHead))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun modeBinaryRenameAndCopyFormsApplyWithoutStaging() {
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-mode-binary").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            fun git(vararg args: String): String {
                val process = ProcessBuilder(listOf("git") + args).directory(root).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.waitFor())
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            val blob = File(root, "blob.bin").apply {
                writeBytes(byteArrayOf(0, 1, 2, 3, 4))
                setExecutable(true)
            }
            ok("git add . && git commit -qm initial")
            blob.setExecutable(false)
            blob.writeBytes(byteArrayOf(0, 1, 2, 3, 9))
            val modeText = git("diff", "--binary", "--", "blob.bin")
            ok("git checkout -- blob.bin && chmod 755 blob.bin")
            val modePatch = ReviewedRepairPatch.parse(modeText).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.MODE_EDIT, modePatch.changes.single().operation)
            assertTrue(modePatch.changes.single().binary)
            assertEquals("Change mode and edit binary blob.bin 100755 → 100644", modePatch.changes.single().description)
            val modeHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(modePatch)))!!
            ok(ReviewedRepairPatch.command(modePatch, modeHead))
            assertFalse(blob.canExecute())
            assertArrayEquals(byteArrayOf(0, 1, 2, 3, 9), blob.readBytes())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(modePatch, modeHead))
            blob.setExecutable(true)
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(modePatch, modeHead)).first)
            blob.setExecutable(false)
            ok(ReviewedRepairPatch.verificationPrefix(modePatch, modeHead))
            ok("git checkout -- blob.bin && chmod 755 blob.bin")

            ok("git mv blob.bin renamed.bin")
            val renameText = git("diff", "--binary", "--cached", "-M")
            ok("git reset --hard -q HEAD && git clean -fdq && chmod 755 blob.bin")
            val rename = ReviewedRepairPatch.parse(renameText).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.RENAME, rename.changes.single().operation)
            val renameHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(rename)))!!
            ok(ReviewedRepairPatch.command(rename, renameHead))
            assertFalse(blob.exists())
            assertArrayEquals(byteArrayOf(0, 1, 2, 3, 4), File(root, "renamed.bin").readBytes())
            ok(ReviewedRepairPatch.verificationPrefix(rename, renameHead))
            ok("git reset --hard -q HEAD && git clean -fdq && chmod 755 blob.bin")

            ok("git mv blob.bin edited.bin")
            File(root, "edited.bin").writeBytes(byteArrayOf(0, 1, 2, 3, 8))
            ok("git add -A")
            val renameEditText = git("diff", "--binary", "--cached", "-M")
            ok("git reset --hard -q HEAD && git clean -fdq && chmod 755 blob.bin")
            val renameEdit = ReviewedRepairPatch.parse(renameEditText).getOrThrow()
            assertEquals(listOf(ReviewedRepairPatch.Operation.DELETE, ReviewedRepairPatch.Operation.CREATE_EXECUTABLE),
                renameEdit.changes.map { it.operation })
            assertTrue(renameEdit.changes.all { it.binary })
            val renameEditHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(renameEdit)))!!
            ok(ReviewedRepairPatch.command(renameEdit, renameEditHead))
            assertFalse(blob.exists())
            assertArrayEquals(byteArrayOf(0, 1, 2, 3, 8), File(root, "edited.bin").readBytes())
            ok(ReviewedRepairPatch.verificationPrefix(renameEdit, renameEditHead))
            ok("git reset --hard -q HEAD && git clean -fdq && chmod 755 blob.bin")

            File(root, "copy.bin").writeBytes(blob.readBytes())
            ok("git add copy.bin")
            val copyText = git("diff", "--binary", "--cached", "-C")
            ok("git reset --hard -q HEAD && git clean -fdq && chmod 755 blob.bin")
            val copy = ReviewedRepairPatch.parse(copyText).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.CREATE, copy.changes.single().operation)
            assertTrue(copy.changes.single().binary)
            val copyHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(copy)))!!
            ok(ReviewedRepairPatch.command(copy, copyHead))
            assertArrayEquals(blob.readBytes(), File(root, "copy.bin").readBytes())
            assertArrayEquals(byteArrayOf(0, 1, 2, 3, 4), blob.readBytes())
            ok(ReviewedRepairPatch.verificationPrefix(copy, copyHead))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun explicitBinaryRenameAndCopyEditsApplyAndVerify() {
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-binary-rename-copy").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            fun git(vararg args: String): String {
                val process = ProcessBuilder(listOf("git") + args).directory(root).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.waitFor())
                return output
            }
            fun binarySection(patch: String, path: String): String {
                val marker = "diff --git a/$path b/$path"
                val start = patch.indexOf(marker)
                assertTrue(patch, start >= 0)
                val next = patch.indexOf("diff --git ", start + marker.length)
                return patch.substring(start, if (next < 0) patch.length else next)
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            val source = File(root, "blob.bin")
            source.writeBytes(ByteArray(4000) { index -> ((index * 17) % 256).toByte() })
            ok("git add . && git commit -qm initial")
            val edited = source.readBytes().also { it[100] = 1; it[200] = 2 }
            source.writeBytes(edited)
            val modify = git("diff", "--binary", "--", "blob.bin")
            ok("git checkout -- blob.bin")
            val modifySection = binarySection(modify, "blob.bin")
            val indexLine = modifySection.lineSequence().first { it.startsWith("index ") }
            val binaryBody = modifySection.substring(modifySection.indexOf("GIT binary patch"))
            val renameText = "diff --git a/blob.bin b/renamed.bin\nsimilarity index 90%\nrename from blob.bin\nrename to renamed.bin\n$indexLine\n$binaryBody"
            val rename = ReviewedRepairPatch.parse(renameText).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.RENAME_EDIT, rename.changes.single().operation)
            assertTrue(rename.changes.single().binary)
            assertEquals("Rename and edit binary blob.bin → renamed.bin", rename.changes.single().description)
            val renameHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(rename)))!!
            ok(ReviewedRepairPatch.command(rename, renameHead))
            assertFalse(source.exists())
            assertArrayEquals(edited, File(root, "renamed.bin").readBytes())
            ok(ReviewedRepairPatch.verificationPrefix(rename, renameHead))
            File(root, "renamed.bin").writeBytes(edited.also { it[100] = 9 })
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(rename, renameHead)).first)
            ok("git reset --hard -q HEAD && git clean -fdq")

            val copyText = "diff --git a/blob.bin b/copy.bin\nsimilarity index 90%\ncopy from blob.bin\ncopy to copy.bin\n$indexLine\n$binaryBody"
            val copy = ReviewedRepairPatch.parse(copyText).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.COPY_EDIT, copy.changes.single().operation)
            assertTrue(copy.changes.single().binary)
            val copyHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(copy)))!!
            ok(ReviewedRepairPatch.command(copy, copyHead))
            assertArrayEquals(source.readBytes(), File(root, "blob.bin").readBytes())
            assertArrayEquals(edited.also { it[100] = 1 }, File(root, "copy.bin").readBytes())
            ok(ReviewedRepairPatch.verificationPrefix(copy, copyHead))
            File(root, "copy.bin").writeBytes(byteArrayOf(1, 2, 3))
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(copy, copyHead)).first)
            ok("git reset --hard -q HEAD && git clean -fdq")

            val literal = File(root, "small.bin")
            literal.writeBytes(ByteArray(64) { it.toByte() })
            ok("git add small.bin && git commit -qm small")
            val literalEdited = literal.readBytes().also { it[3] = 9 }
            literal.writeBytes(literalEdited)
            val literalModify = git("diff", "--binary", "--", "small.bin")
            ok("git checkout -- small.bin")
            val literalSection = binarySection(literalModify, "small.bin")
            assertTrue(literalSection.contains("GIT binary patch"))
            val literalIndex = literalSection.lineSequence().first { it.startsWith("index ") }
            val literalBody = literalSection.substring(literalSection.indexOf("GIT binary patch"))
            val literalCopyText = "diff --git a/small.bin b/small-copy.bin\nsimilarity index 90%\ncopy from small.bin\ncopy to small-copy.bin\n$literalIndex\n$literalBody"
            val literalCopy = ReviewedRepairPatch.parse(literalCopyText).getOrThrow()
            val literalHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(literalCopy)))!!
            ok(ReviewedRepairPatch.command(literalCopy, literalHead))
            assertArrayEquals(literalEdited, File(root, "small-copy.bin").readBytes())
            ok(ReviewedRepairPatch.verificationPrefix(literalCopy, literalHead))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun renameAndCopyModeChangesRequireConfirmationAndVerifyDestinationMode() {
        val renameMode = "diff --git a/run.sh b/tool.sh\nold mode 100644\nnew mode 100755\nsimilarity index 100%\nrename from run.sh\nrename to tool.sh\n"
        val patch = ReviewedRepairPatch.parse(renameMode).getOrThrow()
        val change = patch.changes.single()
        assertEquals(ReviewedRepairPatch.Operation.RENAME, change.operation)
        assertEquals("100644", change.fromMode)
        assertEquals("100755", change.toMode)
        assertEquals("Rename run.sh → tool.sh and change mode 100644 → 100755", change.description)
        assertTrue(change.destructive)
        assertTrue(ReviewedRepairPatch.parse(renameMode.replace("100755", "100600")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(renameMode.replace("new mode 100755", "new mode 100644")).isFailure)
        val renameEditMode = "diff --git a/old.txt b/new.txt\nold mode 100644\nnew mode 100755\nsimilarity index 60%\nrename from old.txt\nrename to new.txt\n--- a/old.txt\n+++ b/new.txt\n@@ -1 +1 @@\n-old\n+new\n"
        assertEquals(ReviewedRepairPatch.Operation.RENAME_EDIT, ReviewedRepairPatch.parse(renameEditMode).getOrThrow().changes.single().operation)
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-rename-mode").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            val source = File(root, "run.sh").apply { writeText("echo hi\n") }
            ok("git add . && git commit -qm initial")
            val head = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(patch)))!!
            source.setExecutable(true)
            assertNotEquals(0, run(ReviewedRepairPatch.command(patch, head)).first)
            source.setExecutable(false)
            ok(ReviewedRepairPatch.command(patch, head))
            val destination = File(root, "tool.sh")
            assertFalse(source.exists())
            assertTrue(destination.canExecute())
            assertEquals("echo hi\n", destination.readText())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))
            destination.setExecutable(false)
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(patch, head)).first)
            destination.setExecutable(true)
            ok(ReviewedRepairPatch.verificationPrefix(patch, head))

            ok("git reset --hard -q HEAD && git clean -fdq")
            val copyMode = "diff --git a/run.sh b/copy.sh\nold mode 100644\nnew mode 100755\nsimilarity index 100%\ncopy from run.sh\ncopy to copy.sh\n"
            val copyPatch = ReviewedRepairPatch.parse(copyMode).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.COPY, copyPatch.changes.single().operation)
            val copyHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(copyPatch)))!!
            ok(ReviewedRepairPatch.command(copyPatch, copyHead))
            assertTrue(File(root, "run.sh").exists())
            assertFalse(File(root, "run.sh").canExecute())
            assertTrue(File(root, "copy.sh").canExecute())
            assertEquals("echo hi\n", File(root, "copy.sh").readText())
            ok(ReviewedRepairPatch.verificationPrefix(copyPatch, copyHead))
            File(root, "copy.sh").setExecutable(false)
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(copyPatch, copyHead)).first)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun spacedQuotedAndUtf8PathsParseApplyAndVerify() {
        val spaced = "diff --git a/foo bar.txt b/foo bar.txt\n--- a/foo bar.txt\t\n+++ b/foo bar.txt\t\n@@ -1 +1 @@\n-old\n+new\n"
        assertEquals(listOf("foo bar.txt"), ReviewedRepairPatch.parse(spaced).getOrThrow().paths)
        val quoted = "diff --git \"a/say \\\"hi\\\".txt\" \"b/say \\\"hi\\\".txt\"\n--- \"a/say \\\"hi\\\".txt\"\t\n+++ \"b/say \\\"hi\\\".txt\"\t\n@@ -1 +1 @@\n-old\n+new\n"
        assertEquals(listOf("say \"hi\".txt"), ReviewedRepairPatch.parse(quoted).getOrThrow().paths)
        val ambiguous = "diff --git a/foo b/bar.txt b/foo b/bar.txt\n--- a/foo b/bar.txt\t\n+++ b/foo b/bar.txt\t\n@@ -1 +1 @@\n-old\n+new\n"
        assertEquals(listOf("foo b/bar.txt"), ReviewedRepairPatch.parse(ambiguous).getOrThrow().paths)
        assertTrue(ReviewedRepairPatch.parse("diff --git a/foo b/bar.txt b/foo b/bar.txt\nold mode 100644\nnew mode 100755\n").isSuccess)
        assertTrue(ReviewedRepairPatch.parse(spaced.replace("foo bar.txt", "../foo bar.txt")).isFailure)
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-spaced-paths").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            fun gitDiff(vararg args: String): String {
                val process = ProcessBuilder(listOf("git") + args).directory(root).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(output, 0, process.waitFor())
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false && git config diff.renames copies")
            File(root, "foo bar.txt").writeText("old\n")
            File(root, "say \"hi\".txt").writeText("old\n")
            File(root, "café.txt").writeText("old\n")
            File(root, "foo b").mkdir()
            File(root, "foo b/bar.txt").writeText("old\n")
            File(root, "src name.txt").writeText("first\nold\nlast\n")
            ok("git add . && git commit -qm initial")

            File(root, "foo bar.txt").writeText("new\n")
            val spacedPatch = ReviewedRepairPatch.parse(gitDiff("diff", "--", "foo bar.txt")).getOrThrow()
            ok("git checkout -q -- .")
            val spacedHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(spacedPatch)))!!
            ok(ReviewedRepairPatch.command(spacedPatch, spacedHead))
            assertEquals("new\n", File(root, "foo bar.txt").readText())
            ok(ReviewedRepairPatch.verificationPrefix(spacedPatch, spacedHead))
            ok("git reset --hard -q HEAD")

            File(root, "say \"hi\".txt").writeText("new\n")
            val quotedPatch = ReviewedRepairPatch.parse(gitDiff("diff", "--", "say \"hi\".txt")).getOrThrow()
            ok("git checkout -q -- .")
            val quotedHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(quotedPatch)))!!
            ok(ReviewedRepairPatch.command(quotedPatch, quotedHead))
            assertEquals("new\n", File(root, "say \"hi\".txt").readText())
            ok("git reset --hard -q HEAD")

            File(root, "café.txt").writeText("new\n")
            val utfPatch = ReviewedRepairPatch.parse(gitDiff("-c", "core.quotepath=true", "diff", "--", "café.txt")).getOrThrow()
            assertEquals(listOf("café.txt"), utfPatch.paths)
            ok("git checkout -q -- .")
            val utfHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(utfPatch)))!!
            ok(ReviewedRepairPatch.command(utfPatch, utfHead))
            assertEquals("new\n", File(root, "café.txt").readText())
            ok("git reset --hard -q HEAD")

            File(root, "foo b/bar.txt").writeText("new\n")
            val dirPatch = ReviewedRepairPatch.parse(gitDiff("diff", "--", "foo b/bar.txt")).getOrThrow()
            assertEquals(listOf("foo b/bar.txt"), dirPatch.paths)
            ok("git checkout -q -- .")
            val dirHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(dirPatch)))!!
            ok(ReviewedRepairPatch.command(dirPatch, dirHead))
            assertEquals("new\n", File(root, "foo b/bar.txt").readText())
            ok("git reset --hard -q HEAD")

            ok("git mv \"say \\\"hi\\\".txt\" \"other name.txt\"")
            val renamePatch = ReviewedRepairPatch.parse(gitDiff("diff", "--cached", "-M")).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.RENAME, renamePatch.changes.single().operation)
            ok("git reset --hard -q HEAD && git clean -fdq")
            val renameHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(renamePatch)))!!
            ok(ReviewedRepairPatch.command(renamePatch, renameHead))
            assertFalse(File(root, "say \"hi\".txt").exists())
            assertEquals("old\n", File(root, "other name.txt").readText())
            ok(ReviewedRepairPatch.verificationPrefix(renamePatch, renameHead))
            ok("git reset --hard -q HEAD && git clean -fdq")

            File(root, "copy name.txt").writeText("first\nnew\nlast\n")
            ok("git add \"copy name.txt\"")
            val copyPatch = ReviewedRepairPatch.parse(gitDiff("diff", "--cached", "-C", "--find-copies-harder")).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.COPY_EDIT, copyPatch.changes.single().operation)
            ok("git reset --hard -q HEAD && git clean -fdq")
            val copyHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(copyPatch)))!!
            ok(ReviewedRepairPatch.command(copyPatch, copyHead))
            assertEquals("first\nold\nlast\n", File(root, "src name.txt").readText())
            assertEquals("first\nnew\nlast\n", File(root, "copy name.txt").readText())
            ok(ReviewedRepairPatch.verificationPrefix(copyPatch, copyHead))
            ok("git reset --hard -q HEAD && git clean -fdq")

            File(root, "blob name.bin").writeBytes(byteArrayOf(0, 1, 2, 3))
            ok("git add \"blob name.bin\" && git commit -qm binary")
            File(root, "blob name.bin").writeBytes(byteArrayOf(0, 9, 2, 3))
            val binaryPatch = ReviewedRepairPatch.parse(gitDiff("diff", "--binary", "--", "blob name.bin")).getOrThrow()
            assertTrue(binaryPatch.changes.single().binary)
            assertEquals(listOf("blob name.bin"), binaryPatch.paths)
            ok("git checkout -q -- .")
            val binaryHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(binaryPatch)))!!
            ok(ReviewedRepairPatch.command(binaryPatch, binaryHead))
            assertTrue(File(root, "blob name.bin").readBytes().contentEquals(byteArrayOf(0, 9, 2, 3)))
            ok(ReviewedRepairPatch.verificationPrefix(binaryPatch, binaryHead))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun symlinkCreateRetargetAndDeleteRequireConfirmationAndVerifyTarget() {
        val create = "diff --git a/link.txt b/link.txt\nnew file mode 120000\nindex 0000000..4cbb553\n--- /dev/null\n+++ b/link.txt\n@@ -0,0 +1 @@\n+target.txt\n\\ No newline at end of file\n"
        val patch = ReviewedRepairPatch.parse(create).getOrThrow()
        assertTrue(patch.changes.single().symlink)
        assertTrue(patch.destructive)
        assertEquals("Create symlink link.txt → target.txt", patch.changes.single().description)
        assertTrue(ReviewedRepairPatch.parse(create.replace("+target.txt", "+/etc/passwd")).isFailure)
        assertTrue(ReviewedRepairPatch.parse(create.replace("+target.txt", "+../escape")).isFailure)
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-symlink").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            fun gitDiff(vararg args: String): String {
                val process = ProcessBuilder(listOf("git") + args).directory(root).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(output, 0, process.waitFor())
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            File(root, "target.txt").writeText("one\n")
            File(root, "other.txt").writeText("two\n")
            java.nio.file.Files.createSymbolicLink(File(root, "link.txt").toPath(), File("target.txt").toPath())
            ok("git add . && git commit -qm initial")

            java.nio.file.Files.delete(File(root, "link.txt").toPath())
            java.nio.file.Files.createSymbolicLink(File(root, "link.txt").toPath(), File("other.txt").toPath())
            val modify = ReviewedRepairPatch.parse(gitDiff("diff", "--", "link.txt")).getOrThrow()
            assertEquals("other.txt", modify.changes.single().symlinkTarget)
            ok("git checkout -q -- .")
            val modifyHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(modify)))!!
            ok(ReviewedRepairPatch.command(modify, modifyHead))
            assertEquals("other.txt", java.nio.file.Files.readSymbolicLink(File(root, "link.txt").toPath()).toString())
            ok(ReviewedRepairPatch.verificationPrefix(modify, modifyHead))
            java.nio.file.Files.delete(File(root, "link.txt").toPath())
            java.nio.file.Files.createSymbolicLink(File(root, "link.txt").toPath(), File("target.txt").toPath())
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(modify, modifyHead)).first)
            ok("git reset --hard -q HEAD")

            ok("git rm -q link.txt")
            val delete = ReviewedRepairPatch.parse(gitDiff("diff", "--cached", "--", "link.txt")).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.DELETE, delete.changes.single().operation)
            assertTrue(delete.changes.single().symlink)
            ok("git reset --hard -q HEAD")
            val deleteHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(delete)))!!
            ok(ReviewedRepairPatch.command(delete, deleteHead))
            assertFalse(File(root, "link.txt").exists())
            ok(ReviewedRepairPatch.verificationPrefix(delete, deleteHead))
            ok("git reset --hard -q HEAD")

            java.nio.file.Files.createSymbolicLink(File(root, "fresh.txt").toPath(), File("target.txt").toPath())
            ok("git add fresh.txt")
            val created = ReviewedRepairPatch.parse(gitDiff("diff", "--cached", "--", "fresh.txt")).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.CREATE, created.changes.single().operation)
            ok("git reset --hard -q HEAD && git clean -fdq")
            val createHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(created)))!!
            ok(ReviewedRepairPatch.command(created, createHead))
            assertEquals("target.txt", java.nio.file.Files.readSymbolicLink(File(root, "fresh.txt").toPath()).toString())
            ok(ReviewedRepairPatch.verificationPrefix(created, createHead))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun exactSymlinkRenameAndCopyKeepTargetAndRejectRetarget() {
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-symlink-rename").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            fun gitDiff(vararg args: String): String {
                val process = ProcessBuilder(listOf("git") + args).directory(root).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(output, 0, process.waitFor())
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            File(root, "target.txt").writeText("one\n")
            File(root, "other.txt").writeText("two\n")
            java.nio.file.Files.createSymbolicLink(File(root, "link.txt").toPath(), File("target.txt").toPath())
            ok("git add . && git commit -qm initial")

            ok("git mv link.txt renamed.txt")
            val renameDiff = gitDiff("diff", "--cached")
            assertFalse(renameDiff.contains("120000"))
            val rename = ReviewedRepairPatch.parse(renameDiff).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.RENAME, rename.changes.single().operation)
            assertTrue(rename.destructive)
            ok("git reset --hard -q HEAD")
            val renameHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(rename)))!!
            ok(ReviewedRepairPatch.command(rename, renameHead))
            assertFalse(File(root, "link.txt").exists())
            assertEquals("target.txt", java.nio.file.Files.readSymbolicLink(File(root, "renamed.txt").toPath()).toString())
            ok(ReviewedRepairPatch.verificationPrefix(rename, renameHead))
            java.nio.file.Files.delete(File(root, "renamed.txt").toPath())
            java.nio.file.Files.createSymbolicLink(File(root, "renamed.txt").toPath(), File("other.txt").toPath())
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(rename, renameHead)).first)
            ok("git reset --hard -q HEAD")

            java.nio.file.Files.createSymbolicLink(File(root, "copied.txt").toPath(), File("target.txt").toPath())
            ok("git add copied.txt")
            val copyDiff = gitDiff("diff", "--cached", "-C", "-C")
            assertTrue(copyDiff.contains("copy from link.txt"))
            val copy = ReviewedRepairPatch.parse(copyDiff).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.COPY, copy.changes.single().operation)
            ok("git reset --hard -q HEAD && git clean -fdq")
            val copyHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(copy)))!!
            ok(ReviewedRepairPatch.command(copy, copyHead))
            assertEquals("target.txt", java.nio.file.Files.readSymbolicLink(File(root, "link.txt").toPath()).toString())
            assertEquals("target.txt", java.nio.file.Files.readSymbolicLink(File(root, "copied.txt").toPath()).toString())
            ok(ReviewedRepairPatch.verificationPrefix(copy, copyHead))
            java.nio.file.Files.delete(File(root, "copied.txt").toPath())
            java.nio.file.Files.createSymbolicLink(File(root, "copied.txt").toPath(), File("other.txt").toPath())
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(copy, copyHead)).first)
            ok("git reset --hard -q HEAD && git clean -fdq")

            java.nio.file.Files.delete(File(root, "link.txt").toPath())
            java.nio.file.Files.createSymbolicLink(File(root, "link.txt").toPath(), File("../escape").toPath())
            ok("git add link.txt && git commit -qm unsafe")
            ok("git mv link.txt moved.txt")
            val unsafe = ReviewedRepairPatch.parse(gitDiff("diff", "--cached")).getOrThrow()
            ok("git reset --hard -q HEAD")
            assertNotEquals(0, run(ReviewedRepairPatch.command(unsafe)).first)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun fileAndSymlinkTypeChangeRequiresConfirmationAndVerifiesResult() {
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val root = Files.createTempDirectory("repair-typechange").toFile()
        try {
            fun run(command: String): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", command).directory(root).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            fun ok(command: String): String {
                val (status, output) = run(command)
                assertEquals(output, 0, status)
                return output
            }
            fun gitDiff(vararg args: String): String {
                val process = ProcessBuilder(listOf("git") + args).directory(root).start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(output, 0, process.waitFor())
                return output
            }
            ok("git init -q && git config user.name Test && git config user.email test@example.invalid && git config commit.gpgsign false")
            File(root, "note.txt").writeText("hello\n")
            File(root, "run.sh").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
            File(root, "blob.bin").writeBytes(byteArrayOf(0, 1, 2, 3))
            java.nio.file.Files.createSymbolicLink(File(root, "link.txt").toPath(), File("note.txt").toPath())
            ok("git add . && git commit -qm initial")

            File(root, "note.txt").delete()
            java.nio.file.Files.createSymbolicLink(File(root, "note.txt").toPath(), File("link.txt").toPath())
            val toLink = ReviewedRepairPatch.parse(gitDiff("diff", "--", "note.txt")).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.TYPECHANGE, toLink.changes.single().operation)
            assertTrue(toLink.destructive)
            assertEquals("link.txt", toLink.changes.single().symlinkTarget)
            ok("git checkout -q -- .")
            val toLinkHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(toLink)))!!
            ok(ReviewedRepairPatch.command(toLink, toLinkHead))
            assertEquals("link.txt", java.nio.file.Files.readSymbolicLink(File(root, "note.txt").toPath()).toString())
            assertTrue(ok("git diff --cached --name-only").isBlank())
            ok(ReviewedRepairPatch.verificationPrefix(toLink, toLinkHead))
            java.nio.file.Files.delete(File(root, "note.txt").toPath())
            java.nio.file.Files.createSymbolicLink(File(root, "note.txt").toPath(), File("run.sh").toPath())
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(toLink, toLinkHead)).first)
            ok("git reset --hard -q HEAD")

            java.nio.file.Files.delete(File(root, "link.txt").toPath())
            File(root, "link.txt").writeText("now a file\n")
            val toFile = ReviewedRepairPatch.parse(gitDiff("diff", "--", "link.txt")).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.TYPECHANGE, toFile.changes.single().operation)
            assertEquals("100644", toFile.changes.single().toMode)
            ok("git checkout -q -- .")
            val toFileHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(toFile)))!!
            ok(ReviewedRepairPatch.command(toFile, toFileHead))
            assertEquals("now a file\n", File(root, "link.txt").readText())
            assertFalse(java.nio.file.Files.isSymbolicLink(File(root, "link.txt").toPath()))
            ok(ReviewedRepairPatch.verificationPrefix(toFile, toFileHead))
            ok("git reset --hard -q HEAD")

            java.nio.file.Files.delete(File(root, "link.txt").toPath())
            File(root, "link.txt").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
            val toExec = ReviewedRepairPatch.parse(gitDiff("diff", "--", "link.txt")).getOrThrow()
            assertEquals("100755", toExec.changes.single().toMode)
            ok("git reset --hard -q HEAD")
            val execFileHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(toExec)))!!
            ok(ReviewedRepairPatch.command(toExec, execFileHead))
            assertTrue(File(root, "link.txt").canExecute())
            assertFalse(java.nio.file.Files.isSymbolicLink(File(root, "link.txt").toPath()))
            ok(ReviewedRepairPatch.verificationPrefix(toExec, execFileHead))
            File(root, "link.txt").setExecutable(false)
            assertNotEquals(0, run(ReviewedRepairPatch.verificationPrefix(toExec, execFileHead)).first)
            ok("git reset --hard -q HEAD")

            java.nio.file.Files.delete(File(root, "link.txt").toPath())
            File(root, "link.txt").writeBytes(byteArrayOf(0, 9, 8, 7))
            assertTrue(ReviewedRepairPatch.parse(gitDiff("diff", "--", "link.txt")).isFailure)
            val linkToBinary = ReviewedRepairPatch.parse(gitDiff("diff", "--binary", "--", "link.txt")).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.TYPECHANGE, linkToBinary.changes.single().operation)
            assertTrue(linkToBinary.changes.single().binary)
            ok("git checkout -q -- .")
            val linkBinaryHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(linkToBinary)))!!
            ok(ReviewedRepairPatch.command(linkToBinary, linkBinaryHead))
            assertArrayEquals(byteArrayOf(0, 9, 8, 7), File(root, "link.txt").readBytes())
            ok(ReviewedRepairPatch.verificationPrefix(linkToBinary, linkBinaryHead))
            ok("git reset --hard -q HEAD")

            File(root, "run.sh").delete()
            java.nio.file.Files.createSymbolicLink(File(root, "run.sh").toPath(), File("note.txt").toPath())
            val execToLink = ReviewedRepairPatch.parse(gitDiff("diff", "--", "run.sh")).getOrThrow()
            assertEquals("100755", execToLink.changes.single().fromMode)
            ok("git checkout -q -- .")
            val execHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(execToLink)))!!
            ok(ReviewedRepairPatch.command(execToLink, execHead))
            ok(ReviewedRepairPatch.verificationPrefix(execToLink, execHead))
            ok("git reset --hard -q HEAD")

            File(root, "blob.bin").delete()
            java.nio.file.Files.createSymbolicLink(File(root, "blob.bin").toPath(), File("note.txt").toPath())
            assertTrue(ReviewedRepairPatch.parse(gitDiff("diff", "--", "blob.bin")).isFailure)
            val binaryToLink = ReviewedRepairPatch.parse(gitDiff("diff", "--binary", "--", "blob.bin")).getOrThrow()
            assertEquals(ReviewedRepairPatch.Operation.TYPECHANGE, binaryToLink.changes.single().operation)
            assertTrue(binaryToLink.changes.single().binary)
            ok("git checkout -q -- .")
            val binaryHead = ReviewedRepairPatch.checkedHead(ok(ReviewedRepairPatch.command(binaryToLink)))!!
            ok(ReviewedRepairPatch.command(binaryToLink, binaryHead))
            assertEquals("note.txt", java.nio.file.Files.readSymbolicLink(File(root, "blob.bin").toPath()).toString())
            ok(ReviewedRepairPatch.verificationPrefix(binaryToLink, binaryHead))
            ok("git reset --hard -q HEAD")

            val rewrite = "diff --git a/note.txt b/note.txt\ndeleted file mode 100644\n--- a/note.txt\n+++ /dev/null\n@@ -1 +0,0 @@\n-hello\n" +
                "diff --git a/note.txt b/note.txt\nnew file mode 100644\n--- /dev/null\n+++ b/note.txt\n@@ -0,0 +1 @@\n+other\n"
            assertTrue(ReviewedRepairPatch.parse(rewrite).isFailure)
        } finally {
            root.deleteRecursively()
        }
    }
}
