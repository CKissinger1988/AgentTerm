package dev.clydevibe.term

import dev.clydevibe.ui.WorkflowChangeBudget

/** Sampled advisory limits for external sessions. No terminal control or process enforcement. */
internal object AgentBudgetPolicy {
    data class Sample(val repository: String, val measurement: WorkflowChangeBudget.Measurement)
    data class Identity(val profile: String, val startedAt: Long, val directory: String)
    data class Observation(val identity: Identity, val config: WorkflowChangeBudget.Config,
                           val at: Long, val sample: Sample?, val reasons: List<String>)

    fun parse(raw: String): Sample? {
        if (raw.length > 512) return null
        val fields = raw.trim().split(' ')
        if (fields.size != 8 || fields[0] != "CV_AGENT_BUDGET_1" ||
            !fields[1].matches(Regex("[a-f0-9]{64}"))) return null
        val measurement = WorkflowChangeBudget.parse("CV_CHANGE_BUDGET_1 " + fields.drop(2).joinToString(" "))
            ?: return null
        return Sample(fields[1], measurement)
    }

    fun observe(identity: Identity, config: WorkflowChangeBudget.Config, at: Long, sample: Sample?,
                expectedRepository: String?): Observation {
        val reasons = when {
            !WorkflowChangeBudget.valid(config) || !config.enabled -> listOf("Budget configuration unavailable")
            sample == null -> listOf("Git sample unavailable")
            expectedRepository != null && sample.repository != expectedRepository -> listOf("Repository binding changed")
            else -> WorkflowChangeBudget.reasons(config, sample.measurement)
        }
        return Observation(identity, config, at, sample, reasons)
    }

    /** Acknowledgement covers only the exact sampled state and configuration. */
    fun token(observation: Observation): String? {
        val sample = observation.sample ?: return null
        if (observation.reasons.isEmpty() || observation.reasons.any { it == "Repository binding changed" }) return null
        return sample.repository + ":" + sample.measurement.fingerprint + ":" + WorkflowChangeBudget.encode(observation.config)
    }

    fun needsReview(observation: Observation, acknowledged: String?): Boolean =
        observation.reasons.isNotEmpty() && (token(observation) == null || token(observation) != acknowledged)
}
