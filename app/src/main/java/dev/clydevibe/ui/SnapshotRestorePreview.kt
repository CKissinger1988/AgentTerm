package dev.clydevibe.ui

/** Preview is strictly read-only. The restore command requires the reviewed SHA-256. */
internal object SnapshotRestorePreview {
    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
    private val hashPattern = Regex("[0-9a-f]{64}")

    fun previewCommand(archive: String): String {
        val file = quote(archive)
        return "set -o pipefail; [ -f $file ] && [ ! -L $file ] || exit 2; " +
            "before=\$(timeout 90s sha256sum < $file) || exit 3; " +
            "LC_ALL=C timeout 90s env -u TAR_OPTIONS tar --list --gzip --quoting-style=escape --file=$file | " +
            "awk 'NR<=100 { print substr(\$0,1,200) } END { print \"Entries: \" NR; if (NR>100) print \"Only first 100 entries shown\" }' || exit 4; " +
            "after=\$(timeout 90s sha256sum < $file) || exit 5; [ \"\$before\" = \"\$after\" ] || exit 6; " +
            "printf '\\nClydevibe-SHA256: %s\\n' \"\${after%% *}\""
    }

    fun reviewedHash(output: String): String? =
        output.lineSequence().filter { it.isNotBlank() }.lastOrNull()
            ?.takeIf { it.startsWith("Clydevibe-SHA256: ") }
            ?.removePrefix("Clydevibe-SHA256: ")?.takeIf(hashPattern::matches)

    fun restoreCommand(archive: String, target: String, reviewedHash: String): String {
        require(hashPattern.matches(reviewedHash))
        val file = quote(archive)
        val dir = quote(target)
        return "[ -f $file ] && [ ! -L $file ] || exit 2; " +
            "actual=\$(timeout 90s sha256sum < $file) || exit 3; " +
            "[ \"\${actual%% *}\" = ${quote(reviewedHash)} ] || { echo 'Archive changed since review'; exit 4; }; " +
            "mkdir -- $dir || exit 5; " +
            "env -u TAR_OPTIONS tar --extract --gzip --no-same-owner --no-same-permissions --file=$file --directory=$dir"
    }
}
