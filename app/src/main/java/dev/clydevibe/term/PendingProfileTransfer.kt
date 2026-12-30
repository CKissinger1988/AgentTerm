package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.json.JSONObject

/** All-or-nothing metadata transfer. No process, command, credential or file is copied. */
internal object PendingProfileTransfer {
    data class Moved(val id: String, val kind: SessionKind)
    data class Result(val profiles: Set<String>, val moved: List<Moved>)

    fun plan(
        profiles: Set<String>,
        attachedIds: Set<String>,
        selectedIds: Set<String>,
        source: String,
        destination: String,
        knownWorkspaces: Collection<String>,
    ): Result? {
        if (selectedIds.isEmpty() || source == destination || source !in knownWorkspaces ||
            destination !in knownWorkspaces || WorkspaceNamePolicy.normalize(destination) != destination ||
            selectedIds.any { it.isBlank() || it in attachedIds }) return null
        val moved = mutableListOf<Moved>()
        val changed = linkedSetOf<String>()
        for (raw in profiles) {
            val profile = runCatching { JSONObject(raw) }.getOrNull()
            val id = profile?.optString("id")
            if (profile == null || id == null || id !in selectedIds) {
                // Preserve unrelated and even unreadable records byte-for-byte.
                changed.add(raw)
                continue
            }
            val workspace = profile.optString("workspaceName").take(48).ifBlank { "Default" }
            val kind = runCatching { SessionKind.valueOf(profile.optString("kind")) }.getOrNull() ?: return null
            if (workspace != source || moved.any { it.id == id }) return null
            val name = profile.optString("customName").take(64).ifBlank { kind.label }
            val requiresReview = SessionRecoveryPolicy.needsRemoteReconnect(
                profile.optBoolean("remoteLaunchRequiresReview", false), workspace, name)
            profile.put("workspaceName", destination)
            if (requiresReview) profile.put("remoteLaunchRequiresReview", true)
            changed.add(profile.toString())
            moved.add(Moved(id, kind))
        }
        if (moved.map { it.id }.toSet() != selectedIds || changed.size != profiles.size) return null
        return Result(changed, moved)
    }
}
