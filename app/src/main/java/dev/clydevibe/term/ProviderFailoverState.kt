package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.json.JSONObject

/**
 * Persisted manual-failover state. Stores only provider ids, timestamps and the
 * redacted checkpoint fields already accepted by [ProviderFailoverCheckpoint].
 */
internal object ProviderFailoverState {
    const val PREFS = "agent_handoffs"
    const val KEY_ORDER = "order"
    const val KEY_PAUSED = "paused"
    const val KEY_COOLDOWNS = "cooldowns"
    const val KEY_ATTEMPTED = "attempted"
    const val KEY_CHECKPOINT = "checkpoint"
    const val DEFAULT_COOLDOWN_MS = 15 * 60_000L
    const val MAX_COOLDOWN_MS = 24 * 60 * 60_000L

    data class Cooldown(val kind: SessionKind, val untilMs: Long)

    fun encodeCooldowns(values: List<Cooldown>): String {
        val obj = JSONObject()
        values.forEach { value ->
            require(value.kind != SessionKind.SHELL && value.untilMs >= 0)
            obj.put(value.kind.name, value.untilMs)
        }
        return obj.toString()
    }

    fun decodeCooldowns(value: String?): List<Cooldown> {
        if (value.isNullOrBlank()) return emptyList()
        val obj = runCatching { JSONObject(value) }.getOrNull() ?: return emptyList()
        return ProviderOrder.defaults.mapNotNull { kind ->
            val until = obj.optLong(kind.name, -1L)
            if (until >= 0) Cooldown(kind, until) else null
        }
    }

    fun activeCooldowns(values: List<Cooldown>, nowMs: Long): List<Cooldown> {
        // Persisted wall-clock expiries can be stale after clock rollback or
        // corrupted. Keep a cooldown only within its maximum possible horizon;
        // otherwise fail open instead of locking a provider out indefinitely.
        if (nowMs < 0) return emptyList()
        return values.filter {
            it.kind != SessionKind.SHELL &&
                it.untilMs > nowMs &&
                it.untilMs - nowMs <= MAX_COOLDOWN_MS
        }
    }

    fun cooldownUntil(values: List<Cooldown>, kind: SessionKind, nowMs: Long): Long? =
        activeCooldowns(values, nowMs).firstOrNull { it.kind == kind }?.untilMs

    fun recordCooldown(values: List<Cooldown>, kind: SessionKind, nowMs: Long, cooldownMs: Long = DEFAULT_COOLDOWN_MS): List<Cooldown> {
        if (kind == SessionKind.SHELL) return activeCooldowns(values, nowMs)
        val until = nowMs.coerceAtLeast(0L) + cooldownMs.coerceIn(1L, MAX_COOLDOWN_MS)
        return (activeCooldowns(values, nowMs).filter { it.kind != kind } + Cooldown(kind, until))
            .sortedBy { it.kind.name }
    }

    fun encodeAttempted(taskId: String, kinds: List<SessionKind>): String {
        require(taskId.isNotBlank() && taskId.length <= 128)
        val deduped = kinds.filter { it != SessionKind.SHELL }.distinct()
        require(deduped.size == kinds.filter { it != SessionKind.SHELL }.size)
        return JSONObject().put("taskId", taskId).put("kinds", deduped.joinToString(",") { it.name }).toString()
    }

    private const val MAX_TASK_ATTEMPTS = 32

    /** Old installs stored a single task. Preserve it when migrating to bounded task history. */
    private fun decodeAttemptHistory(value: String?): LinkedHashMap<String, String> {
        val result = linkedMapOf<String, String>()
        if (value.isNullOrBlank() || value.length > 32_768) return result
        val obj = runCatching { JSONObject(value) }.getOrNull() ?: return result
        fun add(id: Any?, kinds: Any?) {
            if (id !is String || id.isBlank() || id.length > 128 || kinds !is String) return
            val names = kinds.split(',').filter { it.isNotEmpty() }
            if (names.any { name -> ProviderOrder.defaults.none { it.name == name } } ||
                names.distinct().size != names.size) return
            result[id] = names.joinToString(",")
        }
        val tasks = obj.optJSONArray("tasks")
        if (tasks != null) {
            if (tasks.length() > MAX_TASK_ATTEMPTS) return result
            for (i in 0 until tasks.length()) {
                val row = tasks.optJSONObject(i) ?: continue
                add(row.opt("taskId"), row.opt("kinds"))
            }
        } else {
            add(obj.opt("taskId"), obj.opt("kinds"))
        }
        return result
    }

    fun decodeAttempted(value: String?, taskId: String): Set<SessionKind> =
        decodeAttemptHistory(value)[taskId].orEmpty().split(',').mapNotNull { name ->
            ProviderOrder.defaults.find { it.name == name }
        }.toSet()

    /** Update this task only. Switching tasks cannot erase the other task's attempts. */
    fun recordAttempts(value: String?, taskId: String, kinds: Set<SessionKind>): String {
        require(taskId.isNotBlank() && taskId.length <= 128 && SessionKind.SHELL !in kinds)
        val history = decodeAttemptHistory(value)
        val attempts = decodeAttempted(value, taskId) + kinds
        history.remove(taskId)
        history[taskId] = attempts.joinToString(",") { it.name }
        val tasks = org.json.JSONArray()
        history.entries.toList().takeLast(MAX_TASK_ATTEMPTS).forEach { (id, names) ->
            tasks.put(JSONObject().put("taskId", id).put("kinds", names))
        }
        return JSONObject().put("tasks", tasks).toString()
    }

    fun encodeCheckpoint(
        checkpoint: ProviderFailoverCheckpoint,
        sourceKind: SessionKind,
        snapshot: HandoffGitSnapshot? = null,
    ): String {
        val fields = JSONObject()
        checkpoint.preview().forEach { (field, value) -> fields.put(field.name, value) }
        return JSONObject()
            .put("taskId", checkpoint.taskId)
            .put("savedAtMs", checkpoint.savedAtMs)
            .put("sourceKind", sourceKind.name)
            .put("fields", fields)
            .also { if (snapshot != null) it.put("gitSnapshot", snapshot.encode()) }
            .toString()
    }

    data class StoredCheckpoint(
        val taskId: String,
        val savedAtMs: Long,
        val sourceKind: SessionKind?,
        val fields: Map<ProviderFailoverCheckpoint.Field, String>,
        val snapshot: HandoffGitSnapshot? = null,
    ) {
        fun restore(taskId: String, nowMs: Long, maxAgeMs: Long): ProviderFailoverCheckpoint? {
            if (this.taskId != taskId) return null
            return runCatching { ProviderFailoverCheckpoint.create(taskId, savedAtMs, fields) }
                .getOrNull()?.takeIf { it.isCurrent(taskId, nowMs, maxAgeMs) }
        }
    }

    private const val MAX_CHECKPOINTS = 32
    private const val MAX_CHECKPOINT_STORAGE = 2_000_000

    private fun checkpointHistory(value: String?): LinkedHashMap<String, StoredCheckpoint> {
        val history = linkedMapOf<String, StoredCheckpoint>()
        if (value.isNullOrBlank() || value.length > MAX_CHECKPOINT_STORAGE) return history
        val root = runCatching { JSONObject(value) }.getOrNull() ?: return history
        val rows = root.optJSONArray("checkpoints")
        if (rows == null) {
            decodeCheckpoint(value)?.let { history[it.taskId] = it }
        } else if (rows.length() <= MAX_CHECKPOINTS) {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                decodeCheckpoint(row.toString())?.let {
                    if (history.put(it.taskId, it) != null) return linkedMapOf()
                }
            }
        }
        return history
    }

    fun retainedCheckpoints(value: String?): Map<String, StoredCheckpoint> = checkpointHistory(value)

    fun checkpointForTask(value: String?, taskId: String?): StoredCheckpoint? =
        taskId?.let { checkpointHistory(value)[it] }

    private fun encodeHistory(history: Map<String, StoredCheckpoint>): String {
        val rows = org.json.JSONArray()
        for (entry in history.values.toList().takeLast(MAX_CHECKPOINTS)) {
            val provider = entry.sourceKind ?: continue
            val checkpoint = runCatching {
                ProviderFailoverCheckpoint.create(entry.taskId, entry.savedAtMs, entry.fields)
            }.getOrNull() ?: continue
            rows.put(JSONObject(encodeCheckpoint(checkpoint, provider, entry.snapshot)))
        }
        return JSONObject().put("checkpoints", rows).toString()
    }

    fun recordCheckpoint(value: String?, checkpoint: ProviderFailoverCheckpoint, kind: SessionKind,
                         snapshot: HandoffGitSnapshot? = null): String {
        require(kind in ProviderOrder.defaults)
        val history = checkpointHistory(value)
        history.remove(checkpoint.taskId)
        history[checkpoint.taskId] = StoredCheckpoint(checkpoint.taskId, checkpoint.savedAtMs, kind, checkpoint.preview(), snapshot)
        return encodeHistory(history)
    }

    fun removeCheckpoint(value: String?, taskId: String): String =
        encodeHistory(checkpointHistory(value).apply { remove(taskId) })

    fun decodeCheckpoint(value: String?): StoredCheckpoint? {
        if (value.isNullOrBlank() || value.length > MAX_CHECKPOINT_STORAGE) return null
        val obj = runCatching { JSONObject(value) }.getOrNull() ?: return null
        val taskId = obj.optString("taskId").takeIf { it.isNotBlank() } ?: return null
        val savedAtMs = obj.optLong("savedAtMs", -1L).takeIf { it >= 0 } ?: return null
        val source = ProviderOrder.defaults.find { it.name == obj.optString("sourceKind") }
        val fieldsObj = obj.optJSONObject("fields") ?: return null
        val fields = linkedMapOf<ProviderFailoverCheckpoint.Field, String>()
        for (field in ProviderFailoverCheckpoint.Field.values()) {
            val text = fieldsObj.optString(field.name)
            if (text.isNotBlank()) fields[field] = text
        }
        val safe = runCatching { ProviderFailoverCheckpoint.create(taskId, savedAtMs, fields) }.getOrNull() ?: return null
        val snapshot = HandoffGitSnapshot.parse(obj.optString("gitSnapshot"))
        return StoredCheckpoint(taskId, savedAtMs, source, safe.preview(), snapshot)
    }
}
