package dev.clydevibe.term

import dev.clydevibe.ui.WorkflowExecutionEvidence
import dev.clydevibe.ui.WorkflowRecipe
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/** Owner review stays separate from retained local runner evidence. Neither is an independent attestation. */
internal object TaskAcceptance {
    const val MAX_CRITERIA = 8
    enum class Verdict { PENDING, OWNER_ACCEPTED, OWNER_REJECTED }

    data class Evidence(val project: String, val runId: String, val task: String, val startedAt: Long,
                        val durationMs: Long, val status: String, val exitCode: Int?, val digest: String)
    data class Criterion(val id: String, val description: String, val verdict: Verdict = Verdict.PENDING,
                         val note: String? = null, val reviewedAt: Long? = null, val evidence: Evidence? = null)

    private val sha = Regex("[a-f0-9]{64}")
    private fun uuid(value: String) = runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    fun projectId(path: String) = digest(path)

    fun validEvidence(e: Evidence): Boolean =
        sha.matches(e.project) && uuid(e.runId) && e.task in WorkflowRecipe.allowed && e.startedAt > 0 &&
            e.durationMs in 0..(30L * 24 * 60 * 60 * 1000) && sha.matches(e.digest) &&
            e.status in setOf("success", "failed", "stopped", "cancelled") &&
            (e.status != "success" || e.exitCode == 0)

    fun valid(c: Criterion): Boolean = uuid(c.id) && c.description.length <= 240 && TaskInbox.validText(c.description) &&
        (c.note == null || (c.note.length <= 400 && TaskInbox.validText(c.note))) &&
        (c.evidence == null || validEvidence(c.evidence)) &&
        if (c.verdict == Verdict.PENDING) c.note == null && c.reviewedAt == null
        else c.reviewedAt != null && c.reviewedAt > 0 && c.note != null

    fun validAll(criteria: List<Criterion>, project: String?): Boolean =
        (project == null || sha.matches(project)) && criteria.size <= MAX_CRITERIA &&
            criteria.map { it.id }.distinct().size == criteria.size && criteria.all {
                valid(it) && (it.evidence == null || it.evidence.project == project)
            }

    fun new(description: String): Criterion? =
        Criterion(UUID.randomUUID().toString(), description).takeIf(::valid)

    fun review(c: Criterion, verdict: Verdict, note: String, now: Long): Criterion? =
        if (verdict == Verdict.PENDING) c.copy(verdict = verdict, note = null, reviewedAt = null).takeIf(::valid)
        else c.copy(verdict = verdict, note = note, reviewedAt = now).takeIf(::valid)

    fun link(c: Criterion, evidence: Evidence): Criterion? =
        c.copy(verdict = Verdict.PENDING, note = null, reviewedAt = null, evidence = evidence).takeIf(::valid)

    private fun strictLong(row: JSONObject, key: String): Long = when (val value = row.opt(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> error("invalid timestamp")
    }

    /** The exact retained runner record, not a generated summary. The log itself is never exported. */
    fun fromHistory(raw: String?, projectPath: String, runId: String): Evidence? {
        if (raw == null || raw.length > 1_000_000 || !uuid(runId) || projectPath.isBlank()) return null
        return runCatching {
            val rows = JSONArray(raw)
            require(rows.length() in 1..8)
            val matching = (0 until rows.length()).map { rows.getJSONObject(it) }.filter { it.opt("id") == runId }
            val row = matching.single()
            val project = projectId(projectPath)
            val task = row.getString("task")
            val started = strictLong(row, "startedAt")
            val duration = strictLong(row, "durationMs")
            val status = row.getString("status")
            val exit = WorkflowExecutionEvidence.strictInt(row, "exitCode")
            require(row.isNull("exitCode") || exit != null)
            val output = row.opt("output") as? String ?: error("missing retained output")
            require(output.length <= 60_000)
            val identity = JSONArray(listOf(project, runId, task, started, duration, status, exit, output)).toString()
            Evidence(project, runId, task, started, duration, status, exit, digest(identity)).takeIf(::validEvidence)
        }.getOrNull()
    }

    fun encode(c: Criterion): JSONObject = JSONObject().put("id", c.id).put("description", c.description)
        .put("verdict", c.verdict.name).also { row ->
            c.note?.let { row.put("note", it) }
            c.reviewedAt?.let { row.put("reviewedAt", it) }
            c.evidence?.let { e ->
                row.put("evidence", JSONObject().put("project", e.project).put("runId", e.runId)
                    .put("task", e.task).put("started", e.startedAt).put("duration", e.durationMs)
                    .put("status", e.status).put("exit", e.exitCode ?: JSONObject.NULL).put("digest", e.digest))
            }
        }

    fun decode(row: JSONObject): Criterion = Criterion(row.getString("id"), row.getString("description"),
        Verdict.valueOf(row.getString("verdict")), row.optString("note").takeIf { row.has("note") },
        if (row.has("reviewedAt")) strictLong(row, "reviewedAt") else null,
        if (row.has("evidence")) row.getJSONObject("evidence").let { e ->
            val exit = WorkflowExecutionEvidence.strictInt(e, "exit")
            require(e.isNull("exit") || exit != null)
            Evidence(e.getString("project"), e.getString("runId"), e.getString("task"), strictLong(e, "started"),
                strictLong(e, "duration"), e.getString("status"), exit, e.getString("digest"))
        } else null).also { require(valid(it)) }
}
