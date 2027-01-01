package dev.clydevibe.term

import org.json.JSONArray
import org.json.JSONObject

/** Export-only review artifact. No importer, command replay, session authority, or project files. */
internal object TaskRecoveryBundle {
    const val MAX_CHECKPOINTS = 16
    const val MAX_EVIDENCE = 32
    const val MAX_BYTES = 512 * 1024
    data class EvidenceSelection(val taskId: String, val criterionId: String)
    data class ArtifactSelection(val taskId: String, val digest: String)

    fun encode(
        all: List<TaskInbox.Entry>, tasks: Set<String>, includeNotes: Boolean,
        checkpoints: Map<String, ProviderFailoverState.StoredCheckpoint>,
        evidence: Set<EvidenceSelection>,
        artifacts: Set<ArtifactSelection> = emptySet(),
        includeReviews: Boolean = false,
    ): String? = runCatching {
        require(checkpoints.size <= MAX_CHECKPOINTS && evidence.size <= MAX_EVIDENCE && artifacts.size <= MAX_EVIDENCE)
        val rows = requireNotNull(PortableTaskMetadata.select(all, tasks, includeNotes))
        val chosen = all.filter { it.id in tasks }
        val evidenceRows = evidence.map { selection ->
            val index = chosen.indexOfFirst { it.id == selection.taskId }
            require(index >= 0)
            val task = chosen[index]
            val criterion = task.criteria.single { it.id == selection.criterionId }
            val record = requireNotNull(criterion.evidence)
            require(TaskAcceptance.validEvidence(record) && TaskAcceptance.valid(criterion))
            JSONObject().put("taskIndex", index).put("criterion", criterion.description)
                .put("verdict", criterion.verdict.name)
                .put("reviewedAt", criterion.reviewedAt ?: JSONObject.NULL)
                .put("runnerMetadata", JSONObject().put("projectFingerprint", record.project)
                    .put("runId", record.runId).put("task", record.task).put("startedAt", record.startedAt)
                    .put("durationMs", record.durationMs).put("status", record.status)
                    .put("exitCode", record.exitCode ?: JSONObject.NULL).put("recordFingerprint", record.digest))
        }
        val artifactRows = artifacts.map { selection ->
            val index = chosen.indexOfFirst { it.id == selection.taskId }
            require(index >= 0)
            val receipt = chosen[index].artifacts.single { it.digest == selection.digest }
            TaskArtifactReceipt.encode(receipt).put("taskIndex", index)
        }
        val reviewRows = if (!includeReviews) emptyList() else chosen.flatMapIndexed { index, task ->
            task.independentReviews.map { IndependentReview.encode(it).put("taskIndex", index) }
        }
        val checkpointRows = checkpoints.map { (id, stored) ->
            require(id == stored.taskId && stored.savedAtMs > 0L)
            require(stored.sourceKind == null || AgentActivityJournal.isAgent(stored.sourceKind))
            val summary = ProviderFailoverCheckpoint.create(id, stored.savedAtMs, stored.fields)
            val fields = JSONObject()
            summary.preview().forEach { (key, value) -> fields.put(key.name, value) }
            JSONObject().put("savedAt", stored.savedAtMs).put("sourceProvider", stored.sourceKind?.name ?: JSONObject.NULL)
                .put("ownerReviewedNotes", fields).also { row ->
                    stored.snapshot?.let {
                        require(HandoffGitSnapshot.parse(it.encode()) == it)
                        row.put("gitFingerprint", it.encode())
                    }
                }
        }
        JSONObject().put("format", "clydevibe-recovery-review-1")
            .put("taskMetadata", JSONObject(PortableTaskMetadata.encode(rows)))
            .put("selectedCheckpointNotes", JSONArray(checkpointRows))
            .put("selectedRunnerEvidence", JSONArray(evidenceRows))
            .put("selectedArtifactReceipts", JSONArray(artifactRows))
            .put("ownerReportedIndependentReviews", JSONArray(reviewRows)).toString(2).also {
                require(it.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
            }
    }.getOrNull()

    fun unchanged(selected: Map<String, ProviderFailoverState.StoredCheckpoint>, current: Map<String, ProviderFailoverState.StoredCheckpoint>): Boolean =
        selected.all { (id, checkpoint) -> current[id] == checkpoint }
}
