package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Workspace preferences rank already-eligible alternates; they never enable a provider. */
internal object WorkspaceAgentOrder {
    fun valid(order: List<SessionKind>): Boolean =
        order.all { it in ProviderOrder.defaults } && order.distinct().size == order.size

    fun rank(eligible: List<SessionKind>, preferred: List<SessionKind>): List<SessionKind> {
        if (!valid(eligible)) return emptyList()
        if (!valid(preferred)) return eligible
        return preferred.filter { it in eligible } + eligible.filter { it !in preferred }
    }

    fun export(preferred: List<SessionKind>): String? =
        preferred.takeIf(::valid)?.let {
            WorkspaceProfileV3.encode(WorkspaceProfileV3.Profile(preferredAgents = it))
        }

    fun decodePreferences(text: String): List<SessionKind>? =
        WorkspaceProfileV3.decode(text)?.takeIf {
            it.layout == WorkspaceProfileV3.LayoutPreference.DEFAULT &&
                it.failoverOrder.isEmpty() && it.toolSettings.isEmpty() && valid(it.preferredAgents)
        }?.preferredAgents
}
