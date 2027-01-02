package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/**
 * Pure, local metadata-only policy for model selection guidance.
 *
 * This never auto-selects a model, never contacts a provider, and never
 * claims cost savings or verified cost evidence. Guidance is bounded,
 * contains no credentials or prompt content, and fails closed for
 * unsupported kinds or empty usage classes. All default assumptions are
 * intentionally unverified.
 */
internal object UsageAwareModelPolicy {
    enum class UsageClass(val label: String) {
        ROUTINE("Routine"),
        COMPLEX("Complex"),
        RESEARCH("Research"),
        VISUAL("Visual"),
    }

    /**
     * Metadata-only model preference for one session kind.
     *
     * [verified] means the cost/assumption was confirmed by local evidence
     * reviewed by the owner/developer workflow. Defaults are intentionally
     * unverified: no verified cost/assumption claims exist on this device.
     */
    data class ModelPreference(
        val kind: SessionKind,
        val preferredModel: String?,
        val costAssumption: String,
        val verified: Boolean = false,
    ) {
        init {
            require(kind in ProviderOrder.defaults) {
                "Model preference is only for agent providers: ${kind.name}"
            }
            require(costAssumption.isNotEmpty()) { "costAssumption must not be empty for ${kind.name}" }
        }
    }

    data class Guidance(
        val kind: SessionKind,
        val usageClass: UsageClass,
        val manualOverride: String?,
        /** Bounded guidance text; never contains credentials, prompt content, or cost-savings claims. */
        val text: String,
        val usesManualOverride: Boolean,
        val verified: Boolean,
    )

    /** All defaults unverified with no configured model. */
    val defaultPreferences: Map<SessionKind, ModelPreference> =
        ProviderOrder.defaults.associateWith { kind ->
            ModelPreference(kind = kind, preferredModel = null, costAssumption = "unverified", verified = false)
        }

    /**
     * Returns bounded model selection guidance for [kind] and [usageClass].
     *
     * Never auto-selects, never contacts a provider, never claims cost savings.
     * [manualOverride] takes precedence and is reported with no verification claim.
     * Fails closed for unsupported kinds or empty usage classes.
     */
    fun selectModelGuidance(
        kind: SessionKind,
        usageClass: UsageClass?,
        manualOverride: String?,
    ): String {
        require(kind in ProviderOrder.defaults) {
            "Unsupported session kind for model guidance: ${kind.name}"
        }

        requireNotNull(usageClass) { "Usage class must not be empty" }
        require(manualOverride == null || manualOverride.length <= 80 &&
            manualOverride.matches(Regex("[A-Za-z0-9][A-Za-z0-9._:/-]*"))) { "Invalid model override" }

        // Manual override takes precedence and never carries a verification claim.
        if (manualOverride?.isNotBlank() ?: false) {
            return "Owner override: $manualOverride — no verification claim"
        }

        val preference = defaultPreferences[kind]

        if (preference == null) {
            return "No configured model for ${kind.name}; choose inside CLI"
        }

        if (preference.verified) {
            // Verified model available — bounded recommendation.
            val model = preference.preferredModel ?: "no configured model"
            return "Verified model guidance for ${kind.name} (${usageClass.label}): $model — " +
                "${preference.costAssumption}; owner chooses inside CLI."
        }

        // Unverified model — routine work gets a strong hint; others get bounded text.
        if (usageClass == UsageClass.ROUTINE) {
            return "No verified low-cost model for ${kind.name}; choose inside CLI"
        }

        // Bounded recommendation with an explicit unverified label; owner chooses.
        val model = preference.preferredModel ?: "no configured model"
        return "Unverified model guidance for ${kind.name} (${usageClass.label}): $model " +
            "— ${preference.costAssumption}; owner chooses inside CLI. No cost-savings claim."
    }

    /**
     * Builds a [Guidance] record from the same inputs as [selectModelGuidance].
     */
    fun guidance(
        kind: SessionKind,
        usageClass: UsageClass?,
        manualOverride: String?,
    ): Guidance {
        val text = selectModelGuidance(kind, usageClass, manualOverride)
        val effectiveUsageClass = if (usageClass != null) usageClass else UsageClass.ROUTINE
        return Guidance(
            kind = kind,
            usageClass = effectiveUsageClass,
            manualOverride = manualOverride,
            text = text,
            usesManualOverride = manualOverride?.isNotBlank() ?: false,
            verified = false,
        )
    }
}
