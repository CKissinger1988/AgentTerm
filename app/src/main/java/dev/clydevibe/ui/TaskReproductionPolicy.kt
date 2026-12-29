package dev.clydevibe.ui

/** Only known IDE build/test tasks may be replayed from persisted history. */
internal object TaskReproductionPolicy {
    fun canRerun(task: String, status: String): Boolean =
        status == "failed" && task in setOf("build", "test")
}
