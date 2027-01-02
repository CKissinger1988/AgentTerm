package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/**
 * Pure metadata-only policy for a disposable rehearsal draft.
 *
 * NO PTY, NO session creation, NO task mutation.
 * Bounded fields: revision ID (validated via AgentTaskIdentity.validLineage),
 * source/destination agent kinds (via AgentActivityJournal.isAgent),
 * createdAtMs, expiresAtMs, state (DRAFT/REVIEWED/DISCARDED),
 * and a bounded redacted context summary (no paths, no credentials, no prompt text).
 *
 * Explicitly states: rehearsal output does not establish original task progress.
 */
internal object HandoffRehearsalPolicy {

    sealed class DraftState {
        object DRAFT : DraftState()
        object REVIEWED : DraftState()
        object DISCARDED : DraftState()
    }

    data class RehearsalDraft(
        val revisionId: String,
        val sourceKind: SessionKind,
        val destKind: SessionKind,
        val createdAtMs: Long,
        val expiresAtMs: Long,
        val state: DraftState = DraftState.DRAFT,
        val contextSummary: String = "",
    )

    data class RehearsalOutcome(
        val draft: RehearsalDraft,
        val separationStatement: String,
        val reviewOk: Boolean,
    )

    companion {
        private val MAX_CONTEXT_CHARS = 512
        private val MAX_REVISION_ID = 64
        private val MAX_EXPIRY_MS = 30L * 24 * 60 * 60 * 1000L // 30 days

        fun validRevisionId(id: String): Boolean {
            return id.isNotBlank() && id.length <= MAX_REVISION_ID &&
                !id.contains('\u0000') && !id.contains("\n") && !id.contains("\r")
        }

        fun isAgentKind(kind: SessionKind): Boolean = dev.clydevibe.term.AgentActivityJournal.isAgent(kind)

        fun isValid(draft: RehearsalDraft): Boolean {
            return validRevisionId(draft.revisionId)
                && draft.createdAtMs > 0
                && draft.expiresAtMs > draft.createdAtMs
                && draft.expiresAtMs - draft.createdAtMs <= MAX_EXPIRY_MS
                && draft.contextSummary.length <= MAX_CONTEXT_CHARS
        }

        val separationStatement: String
            get() = "Rehearsal output is a disposable draft and does not establish, prove, or count as original task progress, CLI authentication, task execution, or recovery."

        fun encode(draft: RehearsalDraft): String {
            "${draft.revisionId}\t${draft.sourceKind.name}\t${draft.destKind.name}\t${draft.createdAtMs}\t${draft.expiresAtMs}\t${draft.state.javaClass.simpleName}\t${draft.contextSummary.take(MAX_CONTEXT_CHARS)}"
        }

        fun decode(text: String?): RehearsalDraft? {
            if (text.isNullOrBlank()) return null
            val parts = text.split('\t')
            require(parts.size == 7) { "HandoffRehearsalPolicy expected 7 fields, got ${parts.size}" }
            val revisionId = parts[0]
            val sourceKind = SessionKind.entries.find { it.name == parts[1] } ?: return null
            val destKind = SessionKind.entries.find { it.name == parts[2] } ?: return null
            val createdAtMs = parts[3].toLongOrNull() ?: return null
            val expiresAtMs = parts[4].toLongOrNull() ?: return null
            val state = when (parts[5]) {
                "DRAFT" -> DraftState.DRAFT
                "REVIEWED" -> DraftState.REVIEWED
                "DISCARDED" -> DraftState.DISCARDED
                else -> return null
            }
            val contextSummary = parts[6].take(MAX_CONTEXT_CHARS)
            val draft = RehearsalDraft(revisionId, sourceKind, destKind, createdAtMs, expiresAtMs, state, contextSummary)
            return if (isValid(draft)) draft else null
        }
    }
}