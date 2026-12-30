package dev.clydevibe.obd

import android.content.Context
import org.json.JSONObject

/** App-private storage for explicitly user-supplied read-only Mode 22 PID definitions. */
internal class CustomPidStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("obd_custom_readonly_pids", Context.MODE_PRIVATE)

    fun all(): List<CustomPidSupport.Definition> =
        preferences.all.values.mapNotNull { value ->
            val encoded = value as? String ?: return@mapNotNull null
            runCatching { fromJson(encoded) }.getOrNull()
        }.sortedBy { it.name.lowercase() }

    fun save(definition: CustomPidSupport.Definition) {
        CustomPidSupport.validate(definition)
        val key = definition.name.lowercase()
        require(preferences.contains(key) || preferences.all.size < MAX_PROFILES) {
            "A maximum of $MAX_PROFILES custom PID definitions can be stored."
        }
        preferences.edit().putString(key, toJson(definition)).apply()
    }

    fun delete(name: String) {
        preferences.edit().remove(name.lowercase()).apply()
    }

    private fun toJson(value: CustomPidSupport.Definition): String = JSONObject()
        .put("name", value.name)
        .put("pid", value.pid.uppercase())
        .put("byteCount", value.byteCount)
        .put("signed", value.signed)
        .put("scale", value.scale)
        .put("offset", value.offset)
        .put("units", value.units)
        .put("minValue", value.minValue ?: JSONObject.NULL)
        .put("maxValue", value.maxValue ?: JSONObject.NULL)
        .toString()

    private fun fromJson(raw: String): CustomPidSupport.Definition {
        val json = JSONObject(raw)
        return CustomPidSupport.Definition(
            name = json.getString("name"),
            pid = json.getString("pid"),
            byteCount = json.getInt("byteCount"),
            signed = json.optBoolean("signed", false),
            scale = json.optDouble("scale", 1.0),
            offset = json.optDouble("offset", 0.0),
            units = json.optString("units", ""),
            minValue = json.optDouble("minValue").takeIf { json.has("minValue") && !json.isNull("minValue") },
            maxValue = json.optDouble("maxValue").takeIf { json.has("maxValue") && !json.isNull("maxValue") },
        ).also(CustomPidSupport::validate)
    }

    private companion object {
        const val MAX_PROFILES = 50
    }
}
