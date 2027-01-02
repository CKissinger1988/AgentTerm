package dev.clydevibe.ui

import dev.clydevibe.term.WorkspaceProfileV3

/** Exact allowlist for portable project-level preferences; no path, model or arbitrary environment. */
internal object ProjectPortablePreferences {
    data class Settings(
        val split: Boolean,
        val captureTools: Boolean,
        val required: Set<String>,
        val target: RunEnvironmentObservation.Target
    )

    fun encode(settings: Settings): String? {
        if (!RunEnvironmentObservation.tools.containsAll(settings.required)) return null
        val profile = WorkspaceProfileV3.Profile(
            layout = if (settings.split) WorkspaceProfileV3.LayoutPreference.WORKBENCH else WorkspaceProfileV3.LayoutPreference.IDE,
            toolSettings = mapOf(
                "capture_tools" to if (settings.captureTools) "yes" else "no",
                "required_tools" to settings.required.sorted().joinToString(".").ifEmpty { "none" },
                "declared_target" to settings.target.name
            )
        )
        return WorkspaceProfileV3.encode(profile)
    }

    fun decode(text: String): Settings? {
        val profile = WorkspaceProfileV3.decode(text) ?: return null
        val split = when (profile.layout) {
            WorkspaceProfileV3.LayoutPreference.WORKBENCH -> true
            WorkspaceProfileV3.LayoutPreference.IDE -> false
            else -> return null
        }
        if (profile.toolSettings.keys != setOf("capture_tools", "required_tools", "declared_target") ||
            profile.preferredAgents.isNotEmpty() || profile.failoverOrder.isNotEmpty()) return null
        val capture = when (profile.toolSettings["capture_tools"]) {
            "yes" -> true
            "no" -> false
            else -> return null
        }
        val raw = profile.toolSettings.getValue("required_tools")
        val required = if (raw == "none") emptyList() else raw.split('.')
        if (required.distinct().size != required.size || !RunEnvironmentObservation.tools.containsAll(required)) return null
        val target = RunEnvironmentObservation.Target.entries.firstOrNull { it.name == profile.toolSettings["declared_target"] }
            ?: return null
        return Settings(split, capture, required.toSet(), target)
    }
}
