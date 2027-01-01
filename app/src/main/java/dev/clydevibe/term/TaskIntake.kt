package dev.clydevibe.term

/** Owner-selected source only. Never flatten multiline commands or retain raw source text. */
internal object TaskIntake {
    fun initialDraft(source: String): String? = source.takeIf(TaskInbox::validText)
}
