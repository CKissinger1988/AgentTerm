package dev.clydevibe.env

/** Alpha version names carry the Android versionCode, not a misleading SemVer build order. */
object ReleaseChannel {
    private val alpha = Regex("""([0-9]+\.[0-9]+\.[0-9]+)-alpha\.([0-9]+)""")
    private val stable = Regex("""[0-9]+\.[0-9]+\.[0-9]+""")
    enum class Channel { AUTO, ALPHA, STABLE;
        companion object {
            fun parse(value: String?): Channel = entries.firstOrNull { it.name == value } ?: AUTO
        }
    }
    data class Candidate(val tag: String, val prerelease: Boolean, val url: String)
    data class Selection(val version: String, val url: String)

    fun select(
        currentVersion: String,
        installedCode: Long,
        candidates: List<Candidate>,
        channel: Channel = Channel.AUTO,
    ): Selection? = when (channel) {
        Channel.AUTO -> selectAuto(currentVersion, installedCode, candidates)
        Channel.ALPHA -> selectAlpha(installedCode, candidates)
        Channel.STABLE -> selectStable(currentVersion, candidates)
    }

    private fun selectAlpha(installedCode: Long, candidates: List<Candidate>): Selection? =
        candidates.asSequence().filter { it.prerelease && it.tag.startsWith("test-v") }
            .mapNotNull { candidate ->
                val version = candidate.tag.removePrefix("test-v")
                val code = alpha.matchEntire(version)?.groupValues?.get(2)?.toLongOrNull()
                    ?: return@mapNotNull null
                if (code <= installedCode || code > Int.MAX_VALUE) return@mapNotNull null
                code to Selection(version, candidate.url)
            }.maxByOrNull { it.first }?.second

    private fun baseVersion(version: String): String {
        val dash = version.indexOf('-')
        return if (dash > 0) version.substring(0, dash) else version
    }

    private fun selectStable(currentVersion: String, candidates: List<Candidate>): Selection? {
        val currentBase = baseVersion(currentVersion)
        if (!stable.matches(currentBase)) return null
        return candidates.asSequence().filter { !it.prerelease && it.tag.startsWith("v") }
            .mapNotNull { candidate ->
                val version = candidate.tag.removePrefix("v")
                if (!stable.matches(version) || VersionComparator.compare(version, currentBase) <= 0) null
                else Selection(version, candidate.url)
            }.maxWithOrNull { a, b -> VersionComparator.compare(a.version, b.version) }
    }

    private fun selectAuto(currentVersion: String, installedCode: Long, candidates: List<Candidate>): Selection? {
        if (alpha.matches(currentVersion) || currentVersion.contains("-test.")) {
            return candidates.asSequence().filter { it.prerelease && it.tag.startsWith("test-v") }
                .mapNotNull { candidate ->
                    val version = candidate.tag.removePrefix("test-v")
                    val code = alpha.matchEntire(version)?.groupValues?.get(2)?.toLongOrNull()
                        ?: return@mapNotNull null
                    if (code <= installedCode || code > Int.MAX_VALUE) return@mapNotNull null
                    code to Selection(version, candidate.url)
                }.maxByOrNull { it.first }?.second
        }
        if (!stable.matches(currentVersion)) return null
        return candidates.asSequence().filter { !it.prerelease && it.tag.startsWith("v") }
            .mapNotNull { candidate ->
                val version = candidate.tag.removePrefix("v")
                if (!stable.matches(version) || VersionComparator.compare(version, currentVersion) <= 0) null
                else Selection(version, candidate.url)
            }.maxWithOrNull { a, b -> VersionComparator.compare(a.version, b.version) }
    }
}
