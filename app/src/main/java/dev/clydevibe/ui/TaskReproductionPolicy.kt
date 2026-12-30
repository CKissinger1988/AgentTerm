package dev.clydevibe.ui

/** Only known IDE build/test tasks may be replayed from persisted history. */
internal object TaskReproductionPolicy {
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
