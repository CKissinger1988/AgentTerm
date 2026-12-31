package dev.clydevibe.ui

/** Bounded, review-gated Git text and file operations. No agent-supplied shell is executed. */
internal object ReviewedRepairPatch {
    const val MAX_CHARS = 24_000
    private val header = Regex("diff --git a/([A-Za-z0-9._/-]+) b/([A-Za-z0-9._/-]+)")
    private val index = Regex("index [0-9a-f]+\\.\\.[0-9a-f]+(?: 100(?:644|755))?")
    private val hunk = Regex("@@ -([0-9]+)(?:,([0-9]+))? \\+([0-9]+)(?:,([0-9]+))? @@.*")
    private val headPattern = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

    enum class Operation { MODIFY, CREATE, CREATE_EXECUTABLE, DELETE, RENAME, RENAME_EDIT, COPY }
    data class Change(val operation: Operation, val source: String?, val destination: String?) {
        val destructive: Boolean get() = operation in setOf(
            Operation.CREATE_EXECUTABLE, Operation.DELETE, Operation.RENAME, Operation.RENAME_EDIT, Operation.COPY)
        val description: String get() = when (operation) {
            Operation.MODIFY -> "Modify $source"
            Operation.CREATE -> "Create $destination"
            Operation.CREATE_EXECUTABLE -> "Create executable $destination"
            Operation.DELETE -> "Delete $source"
            Operation.RENAME -> "Rename $source → $destination"
            Operation.RENAME_EDIT -> "Rename and edit $source → $destination"
            Operation.COPY -> "Copy $source → $destination"
        }
    }
    data class Patch internal constructor(val text: String, val changes: List<Change>) {
        val paths: List<String> get() = changes.flatMap { listOfNotNull(it.source, it.destination).distinct() }
        val destructive: Boolean get() = changes.any { it.destructive }
    }

    fun parse(raw: String): Result<Patch> = runCatching {
        require(raw.length <= MAX_CHARS) { "Patch exceeds the 24,000 character limit." }
        val text = raw.replace("\r\n", "\n").trimEnd('\n') + "\n"
        require(text.none { it.isISOControl() && it != '\n' && it != '\t' }) { "Patch contains unsupported control characters." }
        val lines = text.dropLast(1).split('\n')
        val paths = linkedSetOf<String>()
        val changes = mutableListOf<Change>()
        var i = 0
        while (i < lines.size) {
            val match = header.matchEntire(lines[i++]) ?: error("Expected a standard diff --git header.")
            val source = match.groupValues[1]
            val destination = match.groupValues[2]
            require(safePath(source) && safePath(destination)) { "Only safe repository-relative paths are supported." }
            val change = when {
                source != destination -> {
                    val similarity = Regex("similarity index (0|[1-9][0-9]?|100)%")
                        .matchEntire(lines.getOrNull(i++).orEmpty())?.groupValues?.get(1)?.toInt()
                        ?: error("Expected a valid Git similarity index.")
                    val from = lines.getOrNull(i)
                    val to = lines.getOrNull(i + 1)
                    when {
                        from == "rename from $source" && to == "rename to $destination" -> {
                            i += 2
                            Change(if (similarity == 100) Operation.RENAME else Operation.RENAME_EDIT, source, destination)
                        }
                        from == "copy from $source" && to == "copy to $destination" -> {
                            require(similarity == 100) { "Only exact 100% copies are supported." }
                            i += 2
                            Change(Operation.COPY, source, destination)
                        }
                        else -> error("Expected matching rename or copy source and destination.")
                    }
                }
                lines.getOrNull(i) == "new file mode 100644" -> {
                    i++
                    Change(Operation.CREATE, null, destination)
                }
                lines.getOrNull(i) == "new file mode 100755" -> {
                    i++
                    Change(Operation.CREATE_EXECUTABLE, null, destination)
                }
                lines.getOrNull(i)?.startsWith("new file mode ") == true -> error(
                    "Only nonexecutable and executable new-file modes are supported.")
                lines.getOrNull(i) in setOf("deleted file mode 100644", "deleted file mode 100755") -> {
                    i++
                    Change(Operation.DELETE, source, null)
                }
                else -> Change(Operation.MODIFY, source, destination)
            }
            changes += change
            require(changes.size <= 20) { "Patch touches more than 20 file operations." }
            listOfNotNull(change.source, change.destination).distinct().forEach { path ->
                require(paths.none { it == path || it.startsWith("$path/") || path.startsWith("$it/") }) {
                    "Duplicate or overlapping file paths in patch."
                }
                paths += path
            }
            // Pure renames and copies have no text hunks.
            if (change.operation == Operation.RENAME || change.operation == Operation.COPY) continue
            if (i < lines.size && index.matches(lines[i])) i++
            val oldHeader = change.source?.let { "--- a/$it" } ?: "--- /dev/null"
            val newHeader = change.destination?.let { "+++ b/$it" } ?: "+++ /dev/null"
            require(lines.getOrNull(i++) == oldHeader && lines.getOrNull(i++) == newHeader) {
                "Expected matching text headers; binary and mode changes are not supported."
            }
            var hunks = 0
            var hasTextChange = false
            while (i < lines.size && lines[i].startsWith("@@ ")) {
                val range = hunk.matchEntire(lines[i++]) ?: error("Invalid hunk header.")
                var old = count(range.groupValues[2])
                var new = count(range.groupValues[4])
                require(old + new > 0) { "Empty hunk." }
                if (change.operation in setOf(Operation.CREATE, Operation.CREATE_EXECUTABLE)) {
                    require(old == 0 && range.groupValues[1] == "0")
                }
                if (change.operation == Operation.DELETE) require(new == 0 && range.groupValues[3] == "0")
                hunks++
                while (old > 0 || new > 0) {
                    val line = lines.getOrNull(i++) ?: error("Incomplete hunk.")
                    when (line.firstOrNull()) {
                        ' ' -> { old--; new-- }
                        '-' -> { old--; hasTextChange = true }
                        '+' -> { new--; hasTextChange = true }
                        else -> error("Invalid hunk content.")
                    }
                    require(old >= 0 && new >= 0) { "Hunk length mismatch." }
                    if (lines.getOrNull(i) == "\\ No newline at end of file") i++
                }
            }
            require(hunks > 0 && hasTextChange) { "Edited file operations must contain a text change." }
        }
        require(paths.isNotEmpty()) { "Paste a unified Git diff first." }
        Patch(text, changes.toList())
    }

    private fun count(value: String): Int =
        if (value.isEmpty()) 1 else value.toIntOrNull()?.takeIf { it in 0..MAX_CHARS }
            ?: error("Unsupported hunk length.")

    private fun safePath(path: String): Boolean =
        path.length <= 240 && path.split('/').all {
            it.isNotEmpty() && it != "." && it != ".." && !it.equals(".git", ignoreCase = true)
        }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Same checks run again immediately before apply. No staging, commits, hooks or task execution. */
    fun command(patch: Patch, expectedHead: String? = null): String = buildString {
        require(expectedHead == null || headPattern.matches(expectedHead))
        appendLine("set -eu")
        appendLine("export LC_ALL=C GIT_OPTIONAL_LOCKS=0")
        appendLine("prefix=\$(git rev-parse --show-prefix)")
        appendLine("test -z \"\$prefix\" || { echo 'Open the Git repository root.'; exit 1; }")
        appendLine("head=\$(git rev-parse --verify HEAD)")
        if (expectedHead != null) {
            appendLine("test \"\$head\" = ${quote(expectedHead)} || { echo 'HEAD changed; review the patch again.'; exit 1; }")
        }
        appendLine("status=\$(git status --porcelain=v1 --untracked-files=all)")
        appendLine("test -z \"\$status\" || { echo 'Working tree is not clean; commit or save changes separately.'; exit 1; }")
        // Do not traverse directory aliases, even if Git itself would reject the path.
        for (path in patch.paths) {
            val parents = path.split('/').dropLast(1)
            for (length in 1..parents.size) {
                val parent = quote(parents.take(length).joinToString("/"))
                appendLine("test ! -L $parent && { test ! -e $parent || test -d $parent; } || { echo 'Unsafe parent directory.'; exit 1; }")
            }
        }
        for (change in patch.changes) {
            change.source?.let { path ->
                appendLine("entry=\$(git ls-files --stage -- ${quote(path)})")
                appendLine("case \"\$entry\" in 100644\\ *|100755\\ *) ;; *) echo 'Patch source is not a tracked regular file.'; exit 1;; esac")
                appendLine("test -f ${quote(path)} && test ! -L ${quote(path)} || { echo 'Patch source is not a regular file.'; exit 1; }")
            }
            if (change.operation in setOf(Operation.CREATE, Operation.CREATE_EXECUTABLE, Operation.RENAME, Operation.RENAME_EDIT, Operation.COPY)) {
                val target = quote(requireNotNull(change.destination))
                appendLine("test ! -e $target && test ! -L $target || { echo 'Patch destination already exists.'; exit 1; }")
                appendLine("test -z \"\$(git ls-files -- $target)\" || { echo 'Patch destination is already tracked.'; exit 1; }")
                appendLine("if git check-ignore -q -- $target; then echo 'Patch destination is ignored by Git.'; exit 1; else code=\$?; test \"\$code\" -eq 1 || exit 1; fi")
            }
        }
        val input = "printf '%s' ${quote(patch.text)}"
        // git apply --index compares the cached stat and rejects a clean file whose ctime second changed.
        appendLine("git update-index -q --refresh || { echo 'Working tree does not match the index.'; exit 1; }")
        appendLine("$input | git apply --check --index -")
        if (expectedHead == null) appendLine("printf 'CV_PATCH_HEAD:%s\\n' \"\$head\"")
        else appendLine("$input | git apply -")
    }

    /** Refuse verification if HEAD changed or the reviewed text cannot be reverse-checked. */
    fun verificationPrefix(patch: Patch, head: String): String = buildString {
        require(headPattern.matches(head))
        appendLine("set -eu")
        appendLine("export LC_ALL=C GIT_OPTIONAL_LOCKS=0")
        appendLine("test \"\$(git rev-parse --show-prefix)\" = '' || { echo 'Verification requires the Git root.'; exit 2; }")
        appendLine("test \"\$(git rev-parse --verify HEAD)\" = ${quote(head)} || { echo 'Verification blocked: HEAD changed.'; exit 2; }")
        val copies = patch.changes.filter { it.operation == Operation.COPY }
        if (copies.isEmpty()) {
            appendLine("printf '%s' ${quote(patch.text)} | git apply --reverse --check - || { echo 'Verification blocked: reviewed patch not present.'; exit 2; }")
        } else {
            // git apply --reverse treats this copy form as recreating the source, which already exists.
            if (copies.size != patch.changes.size) {
                appendLine("echo 'Verification blocked: copy verification cannot be combined with other file operations.'; exit 2")
            }
            for (change in copies) {
                val source = quote(requireNotNull(change.source))
                val destination = quote(requireNotNull(change.destination))
                appendLine("test -f $source && test ! -L $source && test -f $destination && test ! -L $destination || { echo 'Verification blocked: reviewed copy not present.'; exit 2; }")
                appendLine("cmp -s $source $destination || { echo 'Verification blocked: reviewed copy not present.'; exit 2; }")
                appendLine("test \"\$(stat -c %a -- $source)\" = \"\$(stat -c %a -- $destination)\" || { echo 'Verification blocked: reviewed copy not present.'; exit 2; }")
            }
        }
        appendLine("echo 'Reviewed repair preflight passed; starting configured task.'")
    }

    fun checkedHead(output: String): String? = output.lineSequence()
        .mapNotNull { it.trim().takeIf { line -> line.startsWith("CV_PATCH_HEAD:") }?.substringAfter(':') }
        .filter { headPattern.matches(it) }.singleOrNull()
}
