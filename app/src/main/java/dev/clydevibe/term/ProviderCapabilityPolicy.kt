package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/**
 * Pure, local metadata policy for provider/task recommendations.
 *
 * This never executes providers, contacts services, or claims live capability.
 * Recommendations are based only on explicitly verified capability records.
 */
internal object ProviderCapabilityPolicy {
    enum class TaskDomain(val label: String) {
        VISUAL("Visual"),
        ANDROID("Android"),
        RESEARCH("Research"),
        CODING("Coding"),
    }

    /**
     * Explicit capability record for one provider kind.
     *
     * [verified] means the capability set was confirmed by local evidence reviewed
     * by the owner/developer workflow. It is not a live probe result.
     */
    data class CapabilityRecord(
        val kind: SessionKind,
        val verified: Boolean = false,
        val domains: Set<TaskDomain> = emptySet(),
    ) {
        init {
            require(kind in ProviderOrder.defaults) { "Capability records are only for agent providers" }
            require(!verified || domains.isNotEmpty()) { "Verified capability records must declare domains" }
            require(verified || domains.isEmpty()) { "Unverified capability records must not declare domains" }
        }
    }

    data class Recommendation(
        val domain: TaskDomain,
        val recommended: SessionKind?,
        /** Human-readable reason; never includes prompts, credentials, or live claims. */
        val reason: String,
        /** Eligible providers in recommendation order. Empty when no verified match exists. */
        val ranked: List<SessionKind>,
        val verifiedEvidenceUsed: Boolean,
        val ownerOverride: SessionKind? = null,
    )

    /**
     * Default records are intentionally unverified and empty.
     * No live provider/model capability verification evidence exists on this device.
     */
    val defaultCapabilities: Map<SessionKind, CapabilityRecord> =
        ProviderOrder.defaults.associateWith { kind ->
            CapabilityRecord(kind = kind, verified = false, domains = emptySet())
        }

    fun normalizeCapabilities(records: Collection<CapabilityRecord>): Map<SessionKind, CapabilityRecord> {
        val byKind = linkedMapOf<SessionKind, CapabilityRecord>()
        records.forEach { record ->
            require(record.kind !in byKind) { "Duplicate capability record: ${record.kind}" }
            byKind[record.kind] = record
        }
        // Missing agent kinds remain at the conservative unverified default.
        ProviderOrder.defaults.forEach { kind ->
            byKind.putIfAbsent(kind, defaultCapabilities.getValue(kind))
        }
        return byKind.filterKeys { it in ProviderOrder.defaults }
    }

    /**
     * Rank enabled providers for [domain] using only verified capability records.
     *
     * [enabledOrder] is the saved ProviderOrder (enabled agents in owner order).
     * Providers outside ProviderOrder defaults, disabled providers, and unverified
     * records are never recommended. Ordering among verified matches preserves the
     * owner's enabled order for determinism.
     */
    fun recommend(
        domain: TaskDomain,
        enabledOrder: List<SessionKind>,
        capabilities: Map<SessionKind, CapabilityRecord> = defaultCapabilities,
        ownerOverride: SessionKind? = null,
    ): Recommendation {
        val safeEnabled = sanitizeEnabledOrder(enabledOrder)
        val safeCapabilities = sanitizeCapabilities(capabilities)
        val ranked = safeEnabled.filter { kind ->
            val record = safeCapabilities[kind] ?: defaultCapabilities.getValue(kind)
            record.verified && domain in record.domains
        }

        val override = ownerOverride?.takeIf { isEligibleOverride(it, safeEnabled) }
        if (override != null) {
            val reason = if (ownerOverride != override) {
                "Owner override unavailable; ${ownerOverride.name} is not an enabled agent provider."
            } else {
                "Owner override selected ${override.displayName} for ${domain.label}. " +
                    "Capability evidence was not used to choose this provider."
            }
            return Recommendation(
                domain = domain,
                recommended = override,
                reason = reason,
                ranked = ranked,
                verifiedEvidenceUsed = false,
                ownerOverride = override,
            )
        }

        if (ownerOverride != null) {
            return Recommendation(
                domain = domain,
                recommended = null,
                reason = "Owner override unavailable; ${ownerOverride.name} is not an enabled agent provider. " +
                    noEvidenceReason(domain),
                ranked = ranked,
                verifiedEvidenceUsed = false,
                ownerOverride = null,
            )
        }

        if (ranked.isEmpty()) {
            return Recommendation(
                domain = domain,
                recommended = null,
                reason = noEvidenceReason(domain),
                ranked = emptyList(),
                verifiedEvidenceUsed = false,
                ownerOverride = null,
            )
        }

        val recommended = ranked.first()
        val alternatives = ranked.drop(1)
        val reason = buildString {
            append("Recommended ")
            append(recommended.displayName)
            append(" for ")
            append(domain.label)
            append(" based on explicitly verified local capability metadata.")
            if (alternatives.isNotEmpty()) {
                append(" Verified alternatives: ")
                append(alternatives.joinToString(", ") { it.displayName })
                append(".")
            }
            append(" Owner may override.")
        }
        return Recommendation(
            domain = domain,
            recommended = recommended,
            reason = reason,
            ranked = ranked,
            verifiedEvidenceUsed = true,
            ownerOverride = null,
        )
    }

    /**
     * Apply an explicit owner selection. This does not create or upgrade capability evidence.
     */
    fun applyOwnerOverride(
        domain: TaskDomain,
        enabledOrder: List<SessionKind>,
        capabilities: Map<SessionKind, CapabilityRecord> = defaultCapabilities,
        ownerOverride: SessionKind?,
    ): Recommendation = recommend(
        domain = domain,
        enabledOrder = enabledOrder,
        capabilities = capabilities,
        ownerOverride = ownerOverride,
    )

    internal fun noEvidenceReason(domain: TaskDomain): String =
        "Unverified; no recommendation for ${domain.label}. " +
            "No verified provider/model capability evidence is recorded on this device. " +
            "Owner chooses."

    private fun sanitizeEnabledOrder(enabledOrder: List<SessionKind>): List<SessionKind> {
        val filtered = enabledOrder.filter { it in ProviderOrder.defaults }
        if (filtered.distinct().size != filtered.size) return emptyList()
        return filtered
    }

    private fun sanitizeCapabilities(
        capabilities: Map<SessionKind, CapabilityRecord>,
    ): Map<SessionKind, CapabilityRecord> {
        val safe = linkedMapOf<SessionKind, CapabilityRecord>()
        capabilities.forEach { (kind, record) ->
            if (kind !in ProviderOrder.defaults) return@forEach
            if (record.kind != kind) return@forEach
            val normalized = runCatching {
                CapabilityRecord(kind = kind, verified = record.verified, domains = record.domains.toSet())
            }.getOrNull() ?: return@forEach
            safe[kind] = normalized
        }
        ProviderOrder.defaults.forEach { kind ->
            safe.putIfAbsent(kind, defaultCapabilities.getValue(kind))
        }
        return safe
    }

    private fun isEligibleOverride(kind: SessionKind, enabledOrder: List<SessionKind>): Boolean =
        kind in ProviderOrder.defaults && kind in enabledOrder && AgentActivityJournal.isAgent(kind)
}
