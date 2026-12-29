package dev.clydevibe.term

/** Validation shared by terminal bookmark storage, navigation, and UI. */
object TerminalBookmarkRules {
    const val MAX_BOOKMARKS = 50
    const val MAX_LABEL_LENGTH = 80

    fun normalizeLabel(value: String): String? =
        value.trim().take(MAX_LABEL_LENGTH).takeIf { it.isNotEmpty() && it.none { ch -> ch.code < 0x20 || ch.code == 0x7f } }

    fun belongsToSession(bookmark: TerminalBookmark, sessionStartedAtMs: Long): Boolean =
        bookmark.sessionStartedAtMs > 0L && bookmark.sessionStartedAtMs == sessionStartedAtMs

    /** Resolve a bookmark against the current ring buffer; expired lines never jump elsewhere. */
    fun currentLineIndex(
        bookmark: TerminalBookmark,
        totalPushed: Long,
        historySize: Int,
        totalLines: Int,
    ): Int? {
        if (totalLines <= 0 || historySize < 0 || bookmark.lineSerial < 0L) return null
        val index = bookmark.lineSerial - (totalPushed - historySize)
        return index.toInt().takeIf { index >= 0L && index < totalLines.toLong() }
    }
}
