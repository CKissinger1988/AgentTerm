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

    private val toolKey = Regex("[A-Za-z][A-Za-z0-9_]{0,31}")
    private val toolValue = Regex("[A-Za-z0-9._-]{1,64}")
    private const val MAX_TEXT = 2048

    private fun valid(profile: Profile): Boolean =
        profile.preferredAgents.size <= MAX_PREFERRED_AGENTS &&
            profile.preferredAgents.all(::isAgentKind) &&
            profile.preferredAgents.distinct().size == profile.preferredAgents.size &&
            (profile.failoverOrder.isEmpty() ||
                (profile.failoverOrder.length <= MAX_FAILOVER_ORDER &&
                    ProviderOrder.decode(profile.failoverOrder).let {
                        it.isNotEmpty() && ProviderOrder.encode(it) == profile.failoverOrder
                    })) &&
            profile.toolSettings.size <= 5 &&
            profile.toolSettings.all { (key, value) -> toolKey.matches(key) && toolValue.matches(value) }

    /** Five tab-separated fields. Lists within a field use commas. Reject invalid input. */
    fun encode(profile: Profile): String? {
        if (!valid(profile)) return null
        val agents = profile.preferredAgents.joinToString(",") { it.name }
        val tools = profile.toolSettings.toSortedMap().entries.joinToString(",") { "${it.key}=${it.value}" }
        return listOf(VERSION.toString(), profile.layout.name, agents, profile.failoverOrder, tools)
            .joinToString("\t").takeIf { it.length <= MAX_TEXT }
    }

    /** Reject malformed, unknown and duplicate fields instead of silently dropping data. */
    fun decode(text: String?): Profile? {
        if (text == null || text.length > MAX_TEXT) return null
        val parts = text.split('\t')
        if (parts.size != 5 || parts[0] != VERSION.toString()) return null
        val layout = LayoutPreference.entries.find { it.name == parts[1] } ?: return null
        val agents = if (parts[2].isEmpty()) emptyList() else parts[2].split(',').map { name ->
            SessionKind.entries.find { it.name == name } ?: return null
        }
        val tools = linkedMapOf<String, String>()
        if (parts[4].isNotEmpty()) for (entry in parts[4].split(',')) {
            val index = entry.indexOf('=')
            if (index <= 0 || index != entry.lastIndexOf('=')) return null
            val key = entry.substring(0, index)
            if (tools.put(key, entry.substring(index + 1)) != null) return null
        }
        return Profile(layout, agents, parts[3], tools).takeIf(::valid)
    }

    /** Portable handoff preferences never contain arbitrary tool settings or project data.
     * An empty encoded order means unspecified in v3, so disabled-all cannot be exported.
     */
    fun handoffPreferences(order: List<SessionKind>): Profile? =
        order.takeIf { it.isNotEmpty() && it.all { kind -> kind in ProviderOrder.defaults } &&
            it.distinct().size == it.size }?.let {
            Profile(preferredAgents = it, failoverOrder = ProviderOrder.encode(it))
        }

    /** Only apply the supported, explicitly supplied order. Other profile fields are advisory. */
    fun reviewedHandoffOrder(profile: Profile): List<SessionKind>? =
        profile.takeIf(::valid)?.failoverOrder?.takeIf { it.isNotEmpty() }
            ?.let(ProviderOrder::decode)?.takeIf { it.isNotEmpty() }

    /** Layout or enabled-order differences require review before applying a profile. */
    fun compatibility(currentLayout: LayoutPreference, currentOrder: List<SessionKind>, candidate: Profile): Compatibility {
        if (!valid(candidate)) return Compatibility.Incompatible(listOf("Unsupported or invalid profile settings"))
        val reasons = mutableListOf<String>()
        if (candidate.layout != currentLayout) reasons += "Layout preference differs"
        if (candidate.failoverOrder.isNotEmpty() && ProviderOrder.decode(candidate.failoverOrder) != currentOrder)
            reasons += "Failover order differs"
        if (candidate.preferredAgents.any { it !in currentOrder })
            reasons += "Preferred agent is outside the current enabled order"
        return if (reasons.isEmpty()) Compatibility.Compatible else Compatibility.RequiresReview(reasons)
    }
}
