package dev.clydevibe.service

import android.content.Context
import dev.clydevibe.term.TaskAttentionPolicy

internal class TaskAttentionPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("task_attention", Context.MODE_PRIVATE)
    fun load() = TaskAttentionPolicy.Settings(
        TaskAttentionPolicy.Event.entries.filter { it.name in prefs.getStringSet("events", emptySet()).orEmpty() }.toSet(),
        prefs.getInt("quiet_start", -1).takeIf { it in 0..1439 },
        prefs.getInt("quiet_end", -1).takeIf { it in 0..1439 },
    )
    fun save(settings: TaskAttentionPolicy.Settings) {
        prefs.edit().putStringSet("events", settings.events.map { it.name }.toSet())
            .putInt("quiet_start", settings.quietStart ?: -1).putInt("quiet_end", settings.quietEnd ?: -1).apply()
    }
    fun delivered(): Set<String> = prefs.getStringSet("delivered", emptySet()).orEmpty().toSet()
    fun recordDelivered(keys: Set<String>) {
        if (keys != delivered()) prefs.edit().putStringSet("delivered", keys).apply()
    }
}
