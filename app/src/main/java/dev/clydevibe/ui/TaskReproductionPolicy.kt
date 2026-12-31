package dev.clydevibe.ui

/** Only known IDE build/test tasks may be replayed from persisted history. */
internal object TaskReproductionPolicy {
    data class RepairIdentity(val head: String, val digest: String)

    fun restoreRepairIdentity(head: String, digest: String): RepairIdentity? =
        if (head.matches(Regex("[0-9a-f]{40}|[0-9a-f]{64}")) && digest.matches(Regex("[0-9a-f]{64}")))
            RepairIdentity(head, digest) else null

    fun repairIdentity(head: String, patch: String): RepairIdentity? {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(patch.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return restoreRepairIdentity(head, digest)
    }

    fun canRerun(task: String, status: String): Boolean =
        status == "failed" && task in setOf("build", "test")
    /** Report the observed result, not a claim that the underlying defect was fixed. */
    fun rerunOutcome(status: String, exitCode: Int?): String = when {
        status == "success" && exitCode == 0 -> "Rerun exited successfully (0)."
        status == "failed" -> "Rerun failed; inspect the new output."
        status == "stopped" || status == "cancelled" -> "Rerun did not finish."
        else -> "Rerun result is inconclusive."
    }

    data class RunLink(val id: String, val task: String, val status: String, val parent: String?)

    /** History is newest first. Only unambiguous, older failures can be parents. */
    fun parentIndex(history: List<RunLink>, index: Int): Int? {
        val child = history.getOrNull(index) ?: return null
        val parent = child.parent?.takeIf { it.isNotBlank() && it != child.id } ?: return null
        if (child.id.isBlank() || history.count { it.id == child.id } != 1) return null
        val position = history.indices.singleOrNull { history[it].id == parent } ?: return null
        val original = history[position]
        return position.takeIf { it > index && original.task == child.task && canRerun(original.task, original.status) }
    }

    fun ancestors(history: List<RunLink>, index: Int): List<Int> = buildList {
        var current = index
        while (true) {
            current = parentIndex(history, current) ?: break
            add(current)
        }
    }

    fun linkedRuns(history: List<RunLink>, index: Int): List<Int> =
        history.indices.filter { index in ancestors(history, it) }
}
