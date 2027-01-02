package dev.clydevibe.term

import org.json.JSONObject

/** Validates read-only object metadata returned for one exact retained repository and commit. */
internal object CheckpointCommittedTree {
    const val MAX_OUTPUT = 700_000
    private val hash = Regex("[a-f0-9]{64}")
    private val oid = Regex("(?:[a-f0-9]{40}|[a-f0-9]{64})")
    data class Entry(val path: String, val mode: String, val oid: String) {
        val regular get() = mode == "100644" || mode == "100755"
    }
    data class Tree(val entries: List<Entry>, val total: Int)
    data class Blob(val text: String)

    fun command(snapshot: HandoffGitSnapshot, blob: String? = null): String? {
        if (!hash.matches(snapshot.repository) || !oid.matches(snapshot.head) ||
            (blob != null && (!oid.matches(blob) || blob.length != snapshot.head.length))) return null
        return "/usr/bin/python3 -I /usr/local/bin/clydevibe-handoff-snapshot --committed-tree " +
            snapshot.repository + " " + snapshot.head + (blob?.let { " $it" } ?: "")
    }

    private fun row(output: String, snapshot: HandoffGitSnapshot): JSONObject? = runCatching {
        require(output.length <= MAX_OUTPUT)
        val line = output.trimEnd('\n', '\r')
        require(line.startsWith("CV_COMMITTED_TREE_1 ") && !line.contains('\n'))
        JSONObject(line.removePrefix("CV_COMMITTED_TREE_1 ")).also {
            require(it.get("repo") == snapshot.repository && it.get("head") == snapshot.head)
        }
    }.getOrNull()

    fun tree(output: String, snapshot: HandoffGitSnapshot): Tree? = runCatching {
        val row = requireNotNull(row(output, snapshot))
        require(row.keys().asSequence().toSet() == setOf("repo", "head", "entries", "total"))
        val total = when (val n = row.get("total")) {
            is Int -> n
            else -> error("Invalid count")
        }
        val array = row.getJSONArray("entries")
        require(total in 0..1_048_576 && array.length() <= 100 && array.length() <= total)
        val entries = (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            require(item.keys().asSequence().toSet() == setOf("path", "mode", "oid"))
            val path = item.get("path") as? String ?: error("Invalid path")
            val mode = item.get("mode") as? String ?: error("Invalid mode")
            val id = item.get("oid") as? String ?: error("Invalid object")
            require(path.length in 1..512 && !path.startsWith('/') &&
                path.split('/').none { it.isEmpty() || it == "." || it == ".." } &&
                path.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() })
            require(mode in setOf("100644", "100755", "120000", "160000") &&
                oid.matches(id) && id.length == snapshot.head.length)
            Entry(path, mode, id)
        }
        require(entries.map { it.path }.distinct().size == entries.size)
        Tree(entries, total)
    }.getOrNull()

    fun blob(output: String, snapshot: HandoffGitSnapshot, entry: Entry): Blob? = runCatching {
        require(entry.regular && oid.matches(entry.oid))
        val row = requireNotNull(row(output, snapshot))
        require(row.keys().asSequence().toSet() == setOf("repo", "head", "blob", "text"))
        require(row.get("blob") == entry.oid)
        val text = row.get("text") as? String ?: error("Invalid text")
        require(text.toByteArray(Charsets.UTF_8).size <= 8192 && '\u0000' !in text)
        Blob(buildString {
            text.forEach { c ->
                if ((c.isISOControl() && c != '\n' && c != '\t') ||
                    Character.getType(c) == Character.FORMAT.toInt())
                    append("\\u" + c.code.toString(16).padStart(4, '0'))
                else append(c)
            }
        })
    }.getOrNull()
}
