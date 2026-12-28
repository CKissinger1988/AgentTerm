package dev.clydevibe.env

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** User-owned agent profiles persisted independently of the Linux rootfs. */
data class AgentProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val agent: String = "OPENCODE",
    val projectPath: String = "/root",
    val model: String = "",
    val instructions: String = "",
)

class AgentProfileStore(context: Context) {
    // Retain saved profiles across the product rename.
    private val prefs = context.getSharedPreferences(listOf("agent", "term_agent_profiles").joinToString(""), Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<AgentProfile> {
        val raw = prefs.getString(KEY_PROFILES, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                AgentProfile(
                    id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    name = item.optString("name").ifBlank { "Agent profile" },
                    agent = item.optString("agent", "OPENCODE"),
                    projectPath = item.optString("projectPath", "/root"),
                    model = item.optString("model"),
                    instructions = item.optString("instructions"),
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun save(profile: AgentProfile) {
        val profiles = all().filterNot { it.id == profile.id } + profile
        val array = JSONArray()
        profiles.forEach { p ->
            array.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("agent", p.agent)
                put("projectPath", p.projectPath)
                put("model", p.model)
                put("instructions", p.instructions)
            })
        }
        prefs.edit().putString(KEY_PROFILES, array.toString()).apply()
    }

    @Synchronized
    fun delete(id: String) {
        val array = JSONArray()
        all().filterNot { it.id == id }.forEach { p ->
            array.put(JSONObject().apply {
                put("id", p.id); put("name", p.name); put("agent", p.agent)
                put("projectPath", p.projectPath); put("model", p.model)
                put("instructions", p.instructions)
            })
        }
        prefs.edit().putString(KEY_PROFILES, array.toString()).apply()
    }

    var activeId: String
        get() = prefs.getString(KEY_ACTIVE, "") ?: ""
        set(value) { prefs.edit().putString(KEY_ACTIVE, value).apply() }

    fun active(): AgentProfile? = all().firstOrNull { it.id == activeId }

    private companion object {
        const val KEY_PROFILES = "profiles_json"
        const val KEY_ACTIVE = "active_profile_id"
    }
}
