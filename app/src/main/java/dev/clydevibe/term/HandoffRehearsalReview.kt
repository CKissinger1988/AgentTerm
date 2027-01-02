package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** A separate, owner-reviewed draft bound to the exact retained checkpoint. Never launches a session. */
internal object HandoffRehearsalReview {
    private const val TTL = 15 * 60_000L
    data class Bound(val draft: HandoffRehearsalPolicy.RehearsalDraft, val fingerprint: String,
                     val corrections: Set<ProviderFailoverCheckpoint.Field>)

    private fun fingerprint(checkpoint: ProviderFailoverState.StoredCheckpoint): String? = runCatching {
        val source = requireNotNull(checkpoint.sourceKind)
        val restored = ProviderFailoverCheckpoint.create(checkpoint.taskId, checkpoint.savedAtMs, checkpoint.fields)
        val bytes = ProviderFailoverState.encodeCheckpoint(restored, source, checkpoint.snapshot).toByteArray(Charsets.UTF_8)
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun summary(checkpoint: ProviderFailoverState.StoredCheckpoint,
                        corrections: Set<ProviderFailoverCheckpoint.Field>): String {
        val fields = ProviderFailoverCheckpoint.Field.values()
        return "Present: " + fields.filter { it in checkpoint.fields }.joinToString(",") { it.name } +
            " · Correct: " + fields.filter { it in corrections }.joinToString(",") { it.name } +
            " · Git fingerprint: " + if (checkpoint.snapshot != null) "present" else "unknown"
    }

    fun create(checkpoint: ProviderFailoverState.StoredCheckpoint, dest: SessionKind,
               corrections: Set<ProviderFailoverCheckpoint.Field>, now: Long): Bound? {
        val source = checkpoint.sourceKind ?: return null
        val hash = fingerprint(checkpoint) ?: return null
        if (checkpoint.savedAtMs <= 0 || now < checkpoint.savedAtMs || now <= 0 || now > Long.MAX_VALUE - TTL) return null
        val draft = HandoffRehearsalPolicy.RehearsalDraft(checkpoint.taskId, source, dest, now, now + TTL,
            contextSummary = summary(checkpoint, corrections))
        return Bound(draft, hash, corrections.toSet()).takeIf { HandoffRehearsalPolicy.isValid(it.draft) }
    }

    /** Check exact retained checkpoint, selected destination and expiry before showing or reviewing a draft. */
    fun current(bound: Bound, checkpoint: ProviderFailoverState.StoredCheckpoint?, enabled: List<SessionKind>, now: Long): Boolean {
        if (checkpoint == null || !HandoffRehearsalPolicy.isValid(bound.draft)) return false
        val draft = bound.draft
        if (draft.state == HandoffRehearsalPolicy.DraftState.DISCARDED) return false
        return now >= draft.createdAtMs && now < draft.expiresAtMs &&
            draft.expiresAtMs - draft.createdAtMs == TTL &&
            checkpoint.taskId == draft.revisionId && checkpoint.sourceKind == draft.sourceKind &&
            draft.destKind in enabled && draft.destKind != draft.sourceKind &&
            fingerprint(checkpoint) == bound.fingerprint && draft.contextSummary == summary(checkpoint, bound.corrections)
    }

    fun reviewed(bound: Bound): Bound = bound.copy(draft = bound.draft.copy(state = HandoffRehearsalPolicy.DraftState.REVIEWED))

    fun encode(bound: Bound): String {
        require(bound.fingerprint.matches(Regex("[a-f0-9]{64}")))
        return JSONObject().put("draft", HandoffRehearsalPolicy.encode(bound.draft))
            .put("fingerprint", bound.fingerprint)
            .put("corrections", JSONArray(ProviderFailoverCheckpoint.Field.values()
                .filter { it in bound.corrections }.map { it.name })).toString()
    }

    fun decode(raw: String?): Bound? = runCatching {
        require(raw != null && raw.length <= 2048)
        val row = JSONObject(raw)
        require(row.keys().asSequence().toSet() == setOf("draft", "fingerprint", "corrections"))
        val draft = HandoffRehearsalPolicy.decode(row.get("draft") as? String) ?: error("Invalid draft")
        val hash = (row.get("fingerprint") as? String)?.takeIf { it.matches(Regex("[a-f0-9]{64}")) } ?: error("Invalid hash")
        val array = row.getJSONArray("corrections")
        require(array.length() <= ProviderFailoverCheckpoint.Field.values().size)
        val corrections = (0 until array.length()).map {
            ProviderFailoverCheckpoint.Field.valueOf(array.get(it) as? String ?: error("Invalid field"))
        }
        require(corrections.distinct().size == corrections.size)
        Bound(draft, hash, corrections.toSet())
    }.getOrNull()
}
