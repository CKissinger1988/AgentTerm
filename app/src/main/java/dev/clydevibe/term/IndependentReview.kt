package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Owner-recorded cross-provider review of an exact retained evidence fingerprint. */
internal object IndependentReview {
    enum class Verdict { AGREES, CONCERNS, INCONCLUSIVE }
    data class Record(val author: SessionKind, val reviewer: SessionKind, val fingerprint: String,
                      val verdict: Verdict, val findings: String, val comparison: String, val at: Long)
    fun valid(record: Record): Boolean =
        AgentActivityJournal.isAgent(record.author) && AgentActivityJournal.isAgent(record.reviewer) &&
            record.author != record.reviewer && record.fingerprint.matches(Regex("[a-f0-9]{64}")) &&
            record.at > 0 && record.findings.length <= 400 && TaskInbox.validText(record.findings) &&
            record.comparison.length <= 400 && TaskInbox.validText(record.comparison)

    fun encode(record: Record): org.json.JSONObject {
        require(valid(record))
        return org.json.JSONObject().put("author", record.author.name).put("reviewer", record.reviewer.name)
            .put("fingerprint", record.fingerprint).put("verdict", record.verdict.name)
            .put("findings", record.findings).put("comparison", record.comparison).put("at", record.at)
    }
    fun decode(row: org.json.JSONObject): Record = Record(
        SessionKind.valueOf(row.getString("author")), SessionKind.valueOf(row.getString("reviewer")),
        row.getString("fingerprint"), Verdict.valueOf(row.getString("verdict")),
        row.getString("findings"), row.getString("comparison"), row.getLong("at")
    ).also { require(valid(it)) }
}
