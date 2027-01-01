package dev.clydevibe.ui

import dev.clydevibe.term.TaskAcceptance
import org.json.JSONObject
import java.security.MessageDigest

/** Explicit owner-selected baseline; compares observed runner outcomes, not defect causation. */
internal object TaskRegressionWatch {
    data class Run(val evidence: TaskAcceptance.Evidence, val commandDigest: String?,
                   val before: WorkspaceResourceContext.Sample?, val after: WorkspaceResourceContext.Sample?)
    enum class Outcome { REGRESSION_WARNING, RECOVERY_OBSERVED, SAME_RESULT, INCONCLUSIVE }
    private val hash = Regex("[0-9a-f]{64}")

    fun commandDigest(command: String): String = MessageDigest.getInstance("SHA-256")
        .digest(command.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun valid(run: Run): Boolean = TaskAcceptance.validEvidence(run.evidence) &&
        (run.commandDigest == null || hash.matches(run.commandDigest))

    fun compare(baseline: Run, current: Run): Outcome? {
        if (!valid(baseline) || !valid(current)) return null
        val a = baseline.evidence
        val b = current.evidence
        if (a.project != b.project || a.task != b.task || a.runId == b.runId || b.startedAt <= a.startedAt) return null
        return when {
            a.status !in setOf("success", "failed") || b.status !in setOf("success", "failed") -> Outcome.INCONCLUSIVE
            a.status == "success" && b.status == "failed" -> Outcome.REGRESSION_WARNING
            a.status == "failed" && b.status == "success" -> Outcome.RECOVERY_OBSERVED
            else -> Outcome.SAME_RESULT
        }
    }

    fun render(baseline: Run, current: Run): String? {
        val outcome = compare(baseline, current) ?: return null
        val a = baseline.evidence
        val b = current.evidence
        val command = when {
            baseline.commandDigest == null || current.commandDigest == null -> "Unknown (older or unavailable capture)"
            baseline.commandDigest == current.commandDigest -> "Same recorded command fingerprint"
            else -> "Changed recorded command fingerprint"
        }
        return buildString {
            appendLine(when (outcome) {
                Outcome.REGRESSION_WARNING -> "Regression warning: previously successful run now failed."
                Outcome.RECOVERY_OBSERVED -> "Recovery observed: previously failed run now succeeded."
                Outcome.SAME_RESULT -> "Same recorded result category."
                Outcome.INCONCLUSIVE -> "Inconclusive: a run did not complete normally."
            })
            appendLine("Baseline: ${a.runId.take(8)} · ${a.status} · exit ${a.exitCode ?: "unknown"} · ${a.durationMs} ms")
            appendLine("Compared: ${b.runId.take(8)} · ${b.status} · exit ${b.exitCode ?: "unknown"} · ${b.durationMs} ms")
            appendLine("Elapsed difference: ${b.durationMs - a.durationMs} ms")
            appendLine("Command: $command")
            appendLine("Tool versions and other environment changes are not established by a command hash.")
            appendLine()
            appendLine("Baseline resources")
            appendLine(WorkspaceResourceContext.report(baseline.before, baseline.after))
            appendLine()
            appendLine("Compared resources")
            appendLine(WorkspaceResourceContext.report(current.before, current.after))
            append("These observations do not prove a code regression, a fix, or the cause of an outcome.")
        }
    }

    fun encode(run: Run): String {
        require(valid(run))
        val e = run.evidence
        return JSONObject().put("project", e.project).put("runId", e.runId).put("task", e.task)
            .put("started", e.startedAt).put("duration", e.durationMs).put("status", e.status)
            .put("exit", e.exitCode ?: JSONObject.NULL).put("digest", e.digest).apply {
                run.commandDigest?.let { put("commandDigest", it) }
                run.before?.let { put("before", WorkspaceResourceContext.encode(it)) }
                run.after?.let { put("after", WorkspaceResourceContext.encode(it)) }
            }.toString()
    }

    fun decode(raw: String?, project: String, task: String): Run? {
        if (raw == null || raw.length > 8192) return null
        return runCatching {
            val row = JSONObject(raw)
            fun string(key: String): String = row.opt(key) as? String ?: error("Invalid $key")
            fun long(key: String): Long = when (val value = row.opt(key)) {
                is Int -> value.toLong()
                is Long -> value
                else -> error("Invalid $key")
            }
            val exit = WorkflowExecutionEvidence.strictInt(row, "exit")
            require(row.has("exit") && (row.isNull("exit") || exit != null))
            fun sample(key: String) = if (row.has(key))
                WorkspaceResourceContext.decode(row.optJSONObject(key)) ?: error("Invalid sample") else null
            Run(TaskAcceptance.Evidence(string("project"), string("runId"), string("task"), long("started"),
                long("duration"), string("status"), exit, string("digest")),
                if (row.has("commandDigest")) string("commandDigest") else null, sample("before"), sample("after"))
                .takeIf { valid(it) && it.evidence.project == project && it.evidence.task == task }
        }.getOrNull()
    }
}
