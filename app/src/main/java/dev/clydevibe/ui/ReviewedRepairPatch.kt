package dev.clydevibe.ui

/** A deliberately narrow, text-only Git repair format. No shell supplied by the agent is executed. */
internal object ReviewedRepairPatch {
    const val MAX_CHARS = 24_000
    private val header = Regex("diff --git a/([A-Za-z0-9._/-]+) b/([A-Za-z0-9._/-]+)")
    private val index = Regex("index [0-9a-f]+\\.\\.[0-9a-f]+(?: 100(?:644|755))?")
    private val hunk = Regex("@@ -([0-9]+)(?:,([0-9]+))? \\+([0-9]+)(?:,([0-9]+))? @@.*")
    private val headPattern = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

    data class Patch internal constructor(val text: String, val paths: List<String>)

    fun parse(raw: String): Result<Patch> = runCatching {
        require(raw.length <= MAX_CHARS) { "Patch exceeds the 24,000 character limit." }
        val text = raw.replace("\r\n", "\n").trimEnd('\n') + "\n"
        require(text.none { it.isISOControl() && it != '\n' && it != '\t' }) { "Patch contains unsupported control characters." }
        val lines = text.dropLast(1).split('\n')
        val paths = linkedSetOf<String>()
        var i = 0
        while (i < lines.size) {
            val match = header.matchEntire(lines[i++]) ?: error("Expected a standard diff --git header.")
            val path = match.groupValues[1]
            require(path == match.groupValues[2] && safePath(path)) { "Only safe existing-file paths are supported." }
            require(paths.add(path)) { "Duplicate file in patch." }
            require(paths.size <= 20) { "Patch touches more than 20 files." }
            if (i < lines.size && index.matches(lines[i])) i++
            require(lines.getOrNull(i++) == "--- a/$path" && lines.getOrNull(i++) == "+++ b/$path") {
                "Additions, deletions, renames, binary and mode changes are not supported."
            }
            var hunks = 0
            while (i < lines.size && lines[i].startsWith("@@ ")) {
                val range = hunk.matchEntire(lines[i++]) ?: error("Invalid hunk header.")
                var old = count(range.groupValues[2])
                var new = count(range.groupValues[4])
                require(old + new > 0) { "Empty hunk." }
                hunks++
                while (old > 0 || new > 0) {
                    val line = lines.getOrNull(i++) ?: error("Incomplete hunk.")
                    when (line.firstOrNull()) {
                        ' ' -> { old--; new-- }
                        '-' -> old--
                        '+' -> new--
                        else -> error("Invalid hunk content.")
                    }
                    require(old >= 0 && new >= 0) { "Hunk length mismatch." }
                    if (lines.getOrNull(i) == "\\ No newline at end of file") i++
                }
            }
            require(hunks > 0) { "Each file must contain a text hunk." }
        }
        require(paths.isNotEmpty()) { "Paste a unified Git diff first." }
        Patch(text, paths.toList())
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
        for (path in patch.paths) {
            appendLine("entry=\$(git ls-files --stage -- ${quote(path)})")
            appendLine("case \"\$entry\" in 100644\\ *|100755\\ *) ;; *) echo 'Patch target is not a tracked regular file.'; exit 1;; esac")
            appendLine("test -f ${quote(path)} && test ! -L ${quote(path)} || { echo 'Patch target is not a regular file.'; exit 1; }")
        }
        val input = "printf '%s' ${quote(patch.text)}"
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
        appendLine("printf '%s' ${quote(patch.text)} | git apply --reverse --check - || { echo 'Verification blocked: reviewed patch not present.'; exit 2; }")
        appendLine("echo 'Reviewed repair preflight passed; starting configured task.'")
    }

    fun checkedHead(output: String): String? = output.lineSequence()
        .mapNotNull { it.trim().takeIf { line -> line.startsWith("CV_PATCH_HEAD:") }?.substringAfter(':') }
        .filter { headPattern.matches(it) }.singleOrNull()
}
