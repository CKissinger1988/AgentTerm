package dev.clydevibe.term

/** Metadata fingerprint only; untracked contents and submodule internals are not attested. */
internal data class HandoffGitSnapshot(
    val repository: String, val head: String, val changed: Int, val status: String,
    val tracked: String, val staged: String,
) {
    fun encode(): String = "CV_GIT_SNAPSHOT_1 $repository $head $changed $status $tracked $staged"

    fun describe(): String = "HEAD ${head.take(12)} · $changed changed path entries\n" +
        "Status fingerprint ${status.take(12)} · tracked diff ${tracked.take(12)} · staged diff ${staged.take(12)}"

    companion object {
        private val hash = Regex("[a-f0-9]{64}")
        private val headHash = Regex("[a-f0-9]{40}|[a-f0-9]{64}")
        fun parse(text: String): HandoffGitSnapshot? {
            if (text.length > 512) return null
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val fields = lines.singleOrNull()?.split(' ') ?: return null
            if (fields.size != 7 || fields[0] != "CV_GIT_SNAPSHOT_1" || !hash.matches(fields[1]) ||
                !headHash.matches(fields[2]) || fields.drop(4).any { !hash.matches(it) }) return null
            val count = fields[3].toIntOrNull()?.takeIf { it in 0..1_048_576 && it.toString() == fields[3] } ?: return null
            return HandoffGitSnapshot(fields[1], fields[2], count, fields[4], fields[5], fields[6])
        }
    }
}
