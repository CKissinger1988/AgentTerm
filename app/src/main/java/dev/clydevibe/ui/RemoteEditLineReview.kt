package dev.clydevibe.ui

/** Display-only line comparison. Never supplies the bytes for an SSH write. */
internal object RemoteEditLineReview {
    private const val MAX_CELLS = 200_000L
    private const val CONTEXT = 2
    private const val MAX_VISIBLE_ROWS = 500

    private data class Line(val text: String, val terminated: Boolean)
    private data class Row(val old: Int?, val new: Int?, val line: Line)

    data class Review(val text: String, val removed: Int, val added: Int, val coarse: Boolean)

    private fun lines(text: String): List<Line> {
        if (text.isEmpty()) return emptyList()
        val result = mutableListOf<Line>()
        var start = 0
        for (i in text.indices) {
            if (text[i] == '\n') {
                result += Line(text.substring(start, i), true)
                start = i + 1
            }
        }
        if (start < text.length) result += Line(text.substring(start), false)
        return result
    }

    fun compare(before: String, after: String): Review {
        require(before.length <= RemoteTextEdit.MAX_BYTES && after.length <= RemoteTextEdit.MAX_BYTES)
        val old = lines(before)
        val new = lines(after)
        var prefix = 0
        while (prefix < minOf(old.size, new.size) && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < minOf(old.size, new.size) - prefix &&
            old[old.lastIndex - suffix] == new[new.lastIndex - suffix]) suffix++
        val n = old.size - prefix - suffix
        val m = new.size - prefix - suffix
        val coarse = (n + 1L) * (m + 1L) > MAX_CELLS
        val rows = ArrayList<Row>(old.size + new.size)
        for (i in 0 until prefix) rows += Row(i + 1, i + 1, old[i])
        var i = 0
        var j = 0
        if (!coarse) {
            val stride = m + 1
            val lcs = IntArray((n + 1) * stride)
            for (a in n - 1 downTo 0) for (b in m - 1 downTo 0) {
                lcs[a * stride + b] = if (old[prefix + a] == new[prefix + b])
                    1 + lcs[(a + 1) * stride + b + 1]
                else maxOf(lcs[(a + 1) * stride + b], lcs[a * stride + b + 1])
            }
            while (i < n && j < m) {
                if (old[prefix + i] == new[prefix + j]) {
                    rows += Row(prefix + i + 1, prefix + j + 1, old[prefix + i])
                    i++; j++
                } else if (lcs[(i + 1) * stride + j] >= lcs[i * stride + j + 1]) {
                    rows += Row(prefix + i + 1, null, old[prefix + i]); i++
                } else {
                    rows += Row(null, prefix + j + 1, new[prefix + j]); j++
                }
            }
        }
        while (i < n) { rows += Row(prefix + i + 1, null, old[prefix + i]); i++ }
        while (j < m) { rows += Row(null, prefix + j + 1, new[prefix + j]); j++ }
        for (k in 0 until suffix) rows += Row(old.size - suffix + k + 1, new.size - suffix + k + 1, old[old.size - suffix + k])

        val visible = BooleanArray(rows.size)
        var removed = 0
        var added = 0
        rows.forEachIndexed { index, row ->
            if (row.old == null || row.new == null) {
                if (row.old == null) added++ else removed++
                for (k in maxOf(0, index - CONTEXT)..minOf(rows.lastIndex, index + CONTEXT)) visible[k] = true
            }
        }
        val text = buildString {
            if (coarse) append("Large changed region: shown as removal and insertion, not a minimal diff.\n")
            append("Old | New | Line (escaped tabs, CR, backslashes and format characters)\n")
            var omitted = 0
            var shown = 0
            var limitReached = false
            fun flush() {
                if (omitted != 0) append("… ").append(omitted).append(" unchanged lines …\n")
                omitted = 0
            }
            rows.forEachIndexed { index, row ->
                if (shown >= MAX_VISIBLE_ROWS) {
                    if (visible[index]) limitReached = true
                } else if (!visible[index]) omitted++ else {
                    shown++
                    flush()
                    append(row.old?.toString() ?: "-").append(" | ").append(row.new?.toString() ?: "-").append(" | ")
                    append(if (row.old == null) "+ " else if (row.new == null) "- " else "  ")
                    row.line.text.forEach { c ->
                        when {
                            c == '\\' -> append("\\\\")
                            c == '\t' -> append("\\t")
                            c == '\r' -> append("\\r")
                            c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt() ||
                                c == '\u2028' || c == '\u2029' ->
                                append("\\u").append(c.code.toString(16).padStart(4, '0'))
                            else -> append(c)
                        }
                    }
                    if (!row.line.terminated) append(" [no final LF]")
                    append('\n')
                }
            }
            flush()
            if (limitReached) append("Review limited to the first 500 visible rows. Use complete before and after to inspect all changes.\n")
        }
        return Review(text, removed, added, coarse)
    }
}
