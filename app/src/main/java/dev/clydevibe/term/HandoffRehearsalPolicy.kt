package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import dev.clydevibe.env.SessionKind.{isAgent => isAgentKind}

/**
 * Pure metadata-only policy for a disposable rehearsal draft.
 *
 * This file defines data models and functions for a rehearsal draft that
 * is completely separate from original task progress.  The rehearsal output
 * is explicitly not original task progress (see summarizeRehearsalSeparation).
 *
 * All validation fails closed on invalid lineage, kind, timestamps or oversized
 * input.  No Android dependencies.
 */
internal object HandoffRehearsalPolicy {

  /** Draft state machine. */
  enum class DraftState {
    DRAFT,
    REVIEWED,
    DISCARDED,
  }

  /**
   * A bounded, immutable rehearsal draft.
   *
   * Invariants (fail-closed):
   *   - revisionId must pass AgentTaskIdentity.validLineage
   *   - sourceKind / destKind must be an agent SessionKind
   *   - createdAtMs must be > 0 and <= expiresAtMs
   *   - expiresAtMs must be > 0
   *   - contextSummary must be bounded in size and contain no paths, credentials or prompt text
   */
  data class RehearsalDraft(
      val revisionId: String,
      val sourceKind: SessionKind,
      val destKind: SessionKind,
      val createdAtMs: Long,
      val expiresAtMs: Long,
      val contextSummary: String,
      val state: DraftState = DraftState.DRAFT,
  )

  /**
   * The outcome of a rehearsal review, containing a review report and
   * an explicit separation statement.
   */
  data class RehearsalOutcome(
      val draft: RehearsalDraft,
      val reviewReport: String,
      val separationStatement: String,
  )

  // --------------------------------------------------------------------------
  // Bounded context summary: max 512 bytes, no paths, no credentials, no prompt text
  // --------------------------------------------------------------------------

  private val CONTEXT_SUMMARY_MAX_BYTES = 512
  private val PATH_PREFIXES = arrayOf("/",
      "C:/",
      "~",
      "home",
      "users",
      "root",
      "proc",
      "sys",
      "dev",
      "tmp",
      "var",
      "etc",
      "secret",
      "credential",
      "password",
      "token",
      "api",
      "key",
      "cert",
      "pem",
      "pkcs")

  /** Returns true if the summary contains disallowed content. */
  private fun hasDisallowedContent(summary: String): Boolean {
    val lower = summary.toLowerCase()
    // Check for path-like segments (sequences of word chars preceded by / or start)
    if (lower.contains("/")) {
      for (prefix in PATH_PREFIXES) {
        if (lower.contains(prefix)) return true
      }
    }
    // Check for common credential/prompt patterns (case-insensitive)
    val disallowedKeywords = arrayOf(
        "password", "passwd", "passkey",
        "api.key", "apikey",
        "auth.token", "auth_token",
        "private.key", "privatekey",
        "certificate", "cert file",
        "prompt:", "prompt text",
        "commands", "command:")
    for (kw in disallowedKeywords) {
      if (lower.contains(kw)) return true
    }
    return false
  }

  /** Bounds-checked creation of a RehearsalDraft. Fails closed on any invariant violation. */
  fun createDraft(
      revisionId: String,
      sourceKind: SessionKind,
      destKind: SessionKind,
      createdAtMs: Long,
      expiresAtMs: Long,
      contextSummary: String,
  ): RehearsalDraft? {
    // revisionId must pass validLineage
    val validRev = AgentTaskIdentity.validLineage(revisionId) ?: return null
    // sourceKind and destKind must be agent kinds
    if (!isAgentKind(sourceKind) || !isAgentKind(destKind)) return null
    // timestamps must be positive and ordered
    if (createdAtMs <= 0L || expiresAtMs <= 0L) return null
    if (createdAtMs > expiresAtMs) return null
    // contextSummary bounded size and no disallowed content
    val summaryBytes = contextSummary.toByteArray().size
    if (summaryBytes > CONTEXT_SUMMARY_MAX_BYTES) return null
    if (hasDisallowedContent(contextSummary)) return null
    return RehearsalDraft(
      revisionId = validRev,
      sourceKind = sourceKind,
      destKind = destKind,
      createdAtMs = createdAtMs,
      expiresAtMs = expiresAtMs,
      contextSummary = contextSummary,
    )
  }

  /** Review a draft, producing a review report and separation statement. */
  fun reviewDraft(draft: RehearsalDraft): RehearsalOutcome {
    val report = reviewReportFor(draft)
    val separation = summarizeRehearsalSeparation()
    return RehearsalOutcome(draft = draft, reviewReport = report, separationStatement = separation)
  }

  /** Discard a draft, marking it DISCARDED. */
  fun discardDraft(draft: RehearsalDraft): RehearsalDraft {
    return draft.copy(state = DraftState.DISCARDED)
  }

  /** Explicit statement: rehearsal output is not original task progress. */
  private fun summarizeRehearsalSeparation(): String =
    "REHEARSAL SEPARATION: Output of this rehearsal draft is not original task progress; " +
    "it is a disposable metadata-only review artifact that does not modify any task, " +
    "lineage, checkpoint, or persistent state."

  /** Returns true if the draft has expired (current time past expiresAtMs). */
  fun isExpired(draft: RehearsalDraft, nowMs: Long = System.currentTimeMillis()): Boolean =
    nowMs > draft.expiresAtMs

  // --------------------------------------------------------------------------
  // Strict bounded encode/decode (fail-closed on invalid input)
  // --------------------------------------------------------------------------

  /** Encode a draft as a compact tab-separated string. Fails closed on invalid state. */
  fun encodeDraft(draft: RehearsalDraft): String {
    // We validate by attempting to reconstruct; invalid data will produce null.
    decodeDraft(encodeDraftUnsafe(draft)) ?: error("Encode/decode cycle failed")
  }

  /** Unsafe encode assuming invariants hold (called by encodeDraft for validation). */
  private fun encodeDraftUnsafe(draft: RehearsalDraft): String {
    val revOk = AgentTaskIdentity.validLineage(draft.revisionId) ?: return ""
    if (!isAgentKind(draft.sourceKind) || !isAgentKind(draft.destKind)) return ""
    val timeOk = draft.createdAtMs > 0L && draft.expiresAtMs > 0L && draft.createdAtMs <= draft.expiresAtMs
    if (!timeOk) return ""
    val summaryOk = draft.contextSummary.toByteArray().size <= CONTEXT_SUMMARY_MAX_BYTES
    if (!summaryOk) return ""
    if (hasDisallowedContent(draft.contextSummary)) return ""
    // Encode: revisionId \t kindName \t sourceKindName \t destKindName \t createdAtMs \t expiresAtMs \t state \t contextSummary
    "${draft.revisionId}\t${draft.sourceKind.name}\t${draft.destKind.name}\t${draft.createdAtMs}\t${draft.expiresAtMs}\t${draft.state.name}\t${draft.contextSummary}"
  }

  /** Decode a tab-separated string back to RehearsalDraft; returns null on any invalid field. */
  fun decodeDraft(text: String): RehearsalDraft? {
    runCatching {
      val fields = text.split('\t')
      // Expected 7 fields: revisionId, sourceKindName, destKindName, createdAtMs, expiresAtMs, state, contextSummary
      require(fields.size == 7) { "Expected 7 fields, got ${fields.size}" }
      val revisionId = fields[0]
      val sourceKind = SessionKind.valueOf(fields[1])
      val destKind = SessionKind.valueOf(fields[2])
      val createdAtMs = fields[3].toLongOrNull() ?: return null
      val expiresAtMs = fields[4].toLongOrNull() ?: return null
      val state = DraftState.valueOf(fields[5])
      val contextSummary = fields[6]
      // Validate all invariants
      AgentTaskIdentity.validLineage(revisionId) ?: throw IllegalArgumentException("Invalid lineage")
      if (!isAgentKind(sourceKind) || !isAgentKind(destKind)) throw IllegalArgumentException("Non-agent kind")
      if (createdAtMs <= 0L || expiresAtMs <= 0L || createdAtMs > expiresAtMs) throw IllegalArgumentException("Bad timestamps")
      if (contextSummary.toByteArray().size > CONTEXT_SUMMARY_MAX_BYTES) throw IllegalArgumentException("Oversized summary")
      if (hasDisallowedContent(contextSummary)) throw IllegalArgumentException("Disallowed content")
      return RehearsalDraft(
        revisionId = revisionId,
        sourceKind = sourceKind,
        destKind = destKind,
        createdAtMs = createdAtMs,
        expiresAtMs = expiresAtMs,
        contextSummary = contextSummary,
        state = state,
      )
    }.getOrNull()
  }
}