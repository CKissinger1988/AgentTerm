package dev.clydevibe.ui

import dev.clydevibe.term.WorktreeOverlapDetector
import java.nio.ByteBuffer
import java.util.Base64

/** Read-only comparison of committed changes from each branch's unique merge base with HEAD. */
internal object WorktreeOverlapReview {
    const val MAX_OUTPUT = 700_000
    private const val START = "CV_OVERLAP_V1"
    private const val END = "CV_OVERLAP_END_V1"
    private val oid = Regex("(?:[a-f0-9]{40}|[a-f0-9]{64})")
    private val component = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}")

    fun validBranch(branch: String): Boolean = branch.length <= 256 &&
        branch.startsWith("clydevibe/") && branch.split('/').all {
            component.matches(it) && !it.contains("..") && !it.endsWith('.') && !it.endsWith(".lock")
        }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    data class Identity(val head: String, val left: String, val right: String,
                        val leftBase: String, val rightBase: String)

    fun inspect(left: String, right: String): String {
        require(validBranch(left) && validBranch(right) && left != right)
        val l = quote("refs/heads/$left^{commit}")
        val r = quote("refs/heads/$right^{commit}")
        return "(export GIT_OPTIONAL_LOCKS=0; git rev-parse --verify 'HEAD^{commit}' && " +
            "git rev-parse --verify $l && git rev-parse --verify $r && " +
            "git merge-base --all HEAD $l && git merge-base --all HEAD $r)"
    }

    fun identity(output: String): Identity? {
        if (output.length > 512) return null
        val rows = output.trimEnd('\n', '\r').lines().map { it.removeSuffix("\r") }
        if (rows.size != 5 || rows.any { !oid.matches(it) || it.length != rows[0].length }) return null
        return Identity(rows[0], rows[1], rows[2], rows[3], rows[4])
    }

    fun pathsCommand(base: String, tip: String): String {
        require(oid.matches(base) && oid.matches(tip) && base.length == tip.length)
        return "(set -o pipefail; export GIT_OPTIONAL_LOCKS=0; (printf 'CV_OVERLAP_V1\\0' && " +
            "git diff --no-color --no-ext-diff --no-textconv --no-relative --no-renames " +
            "--ignore-submodules=none --name-only -z ${quote(base)} ${quote(tip)} -- && " +
            "printf 'CV_OVERLAP_END_V1\\0') | base64 -w 0)"
    }

    fun paths(output: String): List<String>? {
        if (output.length > MAX_OUTPUT) return null
        // Base64 protects NUL-delimited paths from PTY newline and escape processing.
        val decoded = runCatching {
            val bytes = Base64.getDecoder().decode(output)
            require(Base64.getEncoder().encodeToString(bytes) == output)
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull() ?: return null
        if (!decoded.startsWith("$START\u0000") || !decoded.endsWith("$END\u0000")) return null
        val fields = decoded.split('\u0000')
        if (fields.size < 3 || fields.first() != START || fields[fields.lastIndex - 1] != END ||
            fields.last().isNotEmpty()) return null
        val paths = fields.subList(1, fields.lastIndex - 1)
        if (paths.size > WorktreeOverlapDetector.MAX_PATHS || paths.distinct().size != paths.size ||
            paths.any { '\\' in it || '\uFFFD' in it }) return null
        return paths.takeIf { WorktreeOverlapDetector.analyze(it, emptyList()) != null }
    }
}
