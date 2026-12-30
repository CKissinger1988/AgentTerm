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
}
