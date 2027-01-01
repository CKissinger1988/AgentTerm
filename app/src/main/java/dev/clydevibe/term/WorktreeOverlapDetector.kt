package dev.clydevibe.term

/**
 * Pure policy for comparing bounded changed-path sets before parallel work.
 * It never runs Git, creates worktrees, merges, or modifies files.
 * Recommendations are advisory: a clean overlap check does not prove conflict-free merges.
 */
internal object WorktreeOverlapDetector {
    const val MAX_PATHS = 256
    const val MAX_PATH_LENGTH = 512

    enum class Recommendation { INDEPENDENT, REVIEW, ISOLATE }

    data class Report(
        val normalizedLeft: List<String>,
        val normalizedRight: List<String>,
        val exactOverlaps: List<String>,
        val sharedTopLevelDirectories: List<String>,
        val recommendation: Recommendation,
        val advisory: String,
    )

    fun analyze(left: List<String>, right: List<String>): Report? {
        val leftNorm = normalizeAll(left) ?: return null
        val rightNorm = normalizeAll(right) ?: return null
        val rightSet = rightNorm.toSet()
        val overlaps = leftNorm.filter { it in rightSet }.distinct().sorted()
        val leftDirs = topLevelDirs(leftNorm)
        val rightDirs = topLevelDirs(rightNorm)
        val sharedDirs = leftDirs.intersect(rightDirs).sorted()
        val recommendation = when {
            overlaps.isNotEmpty() -> Recommendation.ISOLATE
            sharedDirs.isNotEmpty() -> Recommendation.REVIEW
            else -> Recommendation.INDEPENDENT
        }
        val advisory = when (recommendation) {
            Recommendation.ISOLATE ->
                "Advisory only: exact changed-path overlap was detected. Use isolated worktrees and require owner review before applying or merging changes. This check does not execute Git."
            Recommendation.REVIEW ->
                "Advisory only: no exact changed-path overlap was detected, but work touches shared top-level directories. Review before applying or merging changes; a clean overlap check does not prove conflict-free merges."
            Recommendation.INDEPENDENT ->
                "Advisory only: no exact changed-path overlap or shared top-level directories were detected. This does not prove conflict-free merges; review before applying or merging changes."
        }
        return Report(leftNorm, rightNorm, overlaps, sharedDirs, recommendation, advisory)
    }

    private fun normalizeAll(paths: List<String>): List<String>? {
        if (paths.size > MAX_PATHS) return null
        val normalized = ArrayList<String>(paths.size)
        for (path in paths) {
            normalized.add(normalizePath(path) ?: return null)
        }
        return normalized
    }

    private fun normalizePath(raw: String): String? {
        if (raw.isEmpty() || raw.length > MAX_PATH_LENGTH) return null
        if (raw.any { it == '\u0000' || it.isISOControl() }) return null
        val normalized = raw.replace('\\', '/')
        if (normalized.startsWith('/') || Regex("^[A-Za-z]:/").containsMatchIn(normalized)) return null
        if (normalized.contains("/../") || normalized == ".." || normalized.startsWith("../") || normalized.endsWith("/..")) return null
        val segments = normalized.split('/')
        if (segments.isEmpty() || segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        val joined = segments.joinToString("/")
        if (joined.isEmpty() || joined.length > MAX_PATH_LENGTH) return null
        return joined
    }

    private fun topLevelDirs(paths: List<String>): Set<String> =
        paths.mapNotNull { path ->
            val slash = path.indexOf('/')
            if (slash > 0) path.substring(0, slash) else null
        }.toSet()
}
