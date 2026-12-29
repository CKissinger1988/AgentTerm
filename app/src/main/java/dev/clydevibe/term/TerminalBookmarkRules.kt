package dev.clydevibe.term

/** Validation shared by terminal bookmark storage, navigation, and UI. */
object TerminalBookmarkRules {
    const val MAX_BOOKMARKS = 50
    const val MAX_LABEL_LENGTH = 80

    fun normalizeLabel(value: String): String? =
        value.trim().take(MAX_LABEL_LENGTH).takeIf { it.isNotEmpty() && it.none { ch -> ch.code < 0x20 || ch.code == 0x7f } }

    fun belongsToSession(bookmark: TerminalBookmark, sessionStartedAtMs: Long): Boolean =
        bookmark.sessionStartedAtMs > 0L && bookmark.sessionStartedAtMs == sessionStartedAtMs

    fun clampLine(bookmark: TerminalBookmark, totalLines: Int): Int? =
        if (totalLines <= 0 || bookmark.absoluteLine < 0) null
        else bookmark.absoluteLine.coerceAtMost(totalLines - 1)
}
