package dev.clydevibe.ui

/** Pin both reviewed commit IDs and permit merge only after rechecking the local checkout. */
internal object ReviewedWorktreeMerge {
    data class Identity(val targetRef: String, val target: String, val source: String)
    private val oid = Regex("(?:[a-f0-9]{40}|[a-f0-9]{64})")
    private fun ref(value: String): Boolean = value.startsWith("refs/heads/") &&
        value.length in 12..1024 && value.none { it.isWhitespace() || it.isISOControl() }
    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    private const val clean = "status=\$(git -c core.fsmonitor=false status --porcelain=v1 --untracked-files=all --ignore-submodules=none) && [ -z \"\$status\" ]"

    fun inspect(sourceBranch: String): String {
        val sourceRef = "refs/heads/$sourceBranch"
        require(ref(sourceRef))
        return "$clean && git symbolic-ref -q HEAD && git rev-parse --verify HEAD && " +
            "git rev-parse --verify " + quote("$sourceRef^{commit}")
    }

    fun parse(output: String, sourceBranch: String): Identity? {
        if (output.length > 2048) return null
        val rows = output.trimEnd('\n', '\r').lines()
        if (rows.size != 3 || !ref(rows[0]) || rows[0] == "refs/heads/$sourceBranch" ||
            !oid.matches(rows[1]) || !oid.matches(rows[2]) || rows[1].length != rows[2].length) return null
        return Identity(rows[0], rows[1], rows[2])
    }

    fun summary(identity: Identity): String {
        require(oid.matches(identity.target) && oid.matches(identity.source))
        return "git diff --no-ext-diff --no-textconv --stat " + quote("${identity.target}...${identity.source}") + " --"
    }

    fun merge(identity: Identity, sourceBranch: String): String {
        val sourceRef = "refs/heads/$sourceBranch"
        require(ref(identity.targetRef) && ref(sourceRef) && identity.targetRef != sourceRef)
        require(oid.matches(identity.target) && oid.matches(identity.source))
        return "$clean && " +
            "[ \"\$(git symbolic-ref -q HEAD)\" = ${quote(identity.targetRef)} ] && " +
            "[ \"\$(git rev-parse --verify HEAD)\" = ${quote(identity.target)} ] && " +
            "[ \"\$(git rev-parse --verify ${quote("$sourceRef^{commit}")})\" = ${quote(identity.source)} ] || exit 23; " +
            "git merge --no-ff --no-edit -- ${quote(identity.source)}"
    }
}
