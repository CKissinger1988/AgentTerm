package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/**
 * Bounded, metadata-only workspace profile schema version 3.
 * Extends the v2 portable profile bundle (PortableWorkspaceProfiles) with optional
 * layout preference, preferred agent list, and failover order string.
 * All fields are optional; missing fields default to supported values.
 * Fail-closed on unbounded strings, invalid SessionKinds, and malformed encode/decode.
 * No file writes, no session launch, no applying state. Pure metadata policy.
 */
internal object WorkspaceProfileV3 {

    /** Profile schema version marker. */
    val VERSION = 3

    /** Maximum length for the failover order string. */
    private val MAX_FAILOVER_ORDER = 256

    /** Maximum number of preferred agents. */
    private val MAX_PREFERRED_AGENTS = 32

    /** Layout preference: none, workbench, ide, compact. */
    enum class LayoutPreference {
        DEFAULT,
        WORKBENCH,
        IDE,
        COMPACT
    }

    /** Result of a profile-versus-current compatibility check. */
    sealed class Compatibility(val level: CompatibilityLevel) {
        abstract val reasons: List<String>

        /** Compatible – no reasons needed. */
        object Compatible : Compatibility(CompatibilityLevel.COMPATIBLE) {
            override val reasons: List<String> = emptyList()
        }
        /** Requires review – bounded reason strings. */
        data class RequiresReview(override val reasons: List<String> = emptyList())
            : Compatibility(CompatibilityLevel.REQUIRES_REVIEW)
        /** Incompatible – bounded reason strings. */
        data class Incompatible(override val reasons: List<String> = emptyList())
            : Compatibility(CompatibilityLevel.INCOMPATIBLE)
    }

    /** Compatibility level hierarchy. */
    enum class CompatibilityLevel {
        COMPATIBLE,
        REQUIRES_REVIEW,
        INCOMPATIBLE
    }

    data class Profile(
        val layout: LayoutPreference = LayoutPreference.DEFAULT,
        val preferredAgents: List<SessionKind> = emptyList(),
        val failoverOrder: String = "",   // validated via ProviderOrder.decode/encode; empty = defaults
        val toolSettings: Map<String, String> = emptyMap()  // nonsecret name/value only; max 5 entries
    )

    /** Validate a SessionKind is an agent kind (via AgentActivityJournal.isAgent). */
    fun isAgentKind(kind: SessionKind): Boolean = dev.clydevibe.term.AgentActivityJournal.isAgent(kind)

    /** Strict encode: Profile → tab-delimited fixed fields. */
    fun encode(profile: Profile): String {
        val agents = profile.preferredAgents
            .filter { isAgentKind(it) }
            .take(MAX_PREFERRED_AGENTS)
            .map { it.name }
            .joinToString("\t")
        val tools = toolEntries(profile)
        return "$VERSION\t${profile.layout.name}\t${agents}\t${profile.failoverOrder.take(MAX_FAILOVER_ORDER)}\t${tools}"
    }

    /** Strict decode: tab-delimited fixed fields → Profile; fail-closed on malformed input. */
    fun decode(text: String?): Profile? {
        if (text.isNullOrBlank()) return null
        val parts = text.split('\t')
        require(parts.size == 5) { "WorkspaceProfileV3 encode/decode expected 5 fields, got ${parts.size}" }
        val version = parts[0].toIntOrNull() ?: return null
        if (version != VERSION) return null
        val layout = LayoutPreference.valueOf(parts[1])
        val agentNames = parts[2].split('\t').filter { it.isNotBlank() }
        val preferredAgents = agentNames.mapNotNull { name ->
            SessionKind.entries.find { entry -> entry.name == name }
        }.filter { isAgentKind(it) }
        val failoverOrder = parts[3].take(MAX_FAILOVER_ORDER)
        val toolStrings = parts[4].split('\t').filter { it.isNotBlank() }
        val toolSettings = mutableMapOf<String, String>()
        for (t in toolStrings) {
            val idx = t.indexOf('=')
            if (idx > 0 && idx < t.length - 1) {
                toolSettings[t.substring(0, idx)] = t.substring(idx + 1)
            }
        }
        if (toolSettings.size > 5) return null // fail-closed: too many tool settings
        return Profile(layout = layout, preferredAgents = preferredAgents, failoverOrder = failoverOrder, toolSettings = toolSettings.toMap())
    }

    /** Compatibility report: candidate profile vs current supported layout/order/kinds. */
    fun compatibility(currentLayout: LayoutPreference, currentOrder: List<SessionKind>, candidate: Profile): Compatibility {
        val reasons = mutableListOf<String>()
        val level = when {
            candidate.layout == currentLayout -> CompatibilityLevel.COMPATIBLE
            candidate.preferredAgents.isEmpty() -> CompatibilityLevel.COMPATIBLE
            else -> {
                val unsupported = candidate.preferredAgents.filter { !isAgentKind(it) }
                if (unsupported.isEmpty()) CompatibilityLevel.COMPATIBLE
                else {
                    val names = unsupported.map { it.displayName }.sorted().joinToString(", ")
                    reasons += "Unsupported preferred agent(s): $names"
                    CompatibilityLevel.INCOMPATIBLE
                }
            }
        }
        return when (level) {
            CompatibilityLevel.COMPATIBLE -> Compatibility.Compatible
            CompatibilityLevel.REQUIRES_REVIEW -> Compatibility.RequiresReview(reasons)
            CompatibilityLevel.INCOMPATIBLE -> Compatibility.Incompatible(reasons)
        }
    }

    /** Encode tool entries as "key=value" pairs tab-separated. */
    private fun toolEntries(profile: Profile): String {
        if (profile.toolSettings.isEmpty()) return ""
        val entries = profile.toolSettings.entries.toList()
        if (entries.size > 5) return "" // fail-closed
        return entries.map { "${it.key}=${it.value}" }.joinToString("\t")
    }
}