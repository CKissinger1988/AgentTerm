package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.json.JSONArray
import org.json.JSONObject

/** Local inventory changes only. No authentication, prompt, or provider health claims. */
internal object ProviderInventoryHistory {
    const val LIMIT = 64
    data class Observation(val at: Long, val kind: SessionKind, val found: Boolean,
                           val version: String?, val architecture: ProviderLocalStatus.Architecture)
    fun append(history: List<Observation>, inventory: ProviderLocalStatus.Inventory, now: Long): List<Observation> {
        if (now <= 0) return history
        val changes = inventory.entries.mapNotNull { entry ->
            val previous = history.firstOrNull { it.kind == entry.kind }
            val current = Observation(now, entry.kind, entry.found, entry.packageVersion, entry.architecture)
            current.takeUnless { previous?.copy(at = now) == current }
        }
        return (changes + history).take(LIMIT)
    }
    fun encode(history: List<Observation>): String = JSONArray(history.take(LIMIT).map {
        JSONObject().put("at", it.at).put("kind", it.kind.name).put("found", it.found)
            .put("version", it.version ?: JSONObject.NULL).put("architecture", it.architecture.name)
    }).toString()
    fun decode(raw: String?): List<Observation> {
        if (raw == null || raw.length > 32768) return emptyList()
        val rows = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        if (rows.length() > LIMIT) return emptyList()
        return (0 until rows.length()).mapNotNull { index -> runCatching {
            val row = rows.getJSONObject(index)
            val at = row.getLong("at").also { require(it > 0) }
            val kind = SessionKind.valueOf(row.getString("kind")).also { require(AgentActivityJournal.isAgent(it)) }
            val found = row.get("found") as? Boolean ?: error("Invalid state")
            val version = if (row.isNull("version")) null else row.get("version") as? String ?: error("Invalid version")
            require(version == null || (version.length <= 80 && version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:[-+][0-9A-Za-z.-]+)*"))))
            val arch = ProviderLocalStatus.Architecture.valueOf(row.getString("architecture"))
            require(found || (version == null && arch == ProviderLocalStatus.Architecture.UNKNOWN))
            Observation(at, kind, found, version, arch)
        }.getOrNull() }
    }
}
