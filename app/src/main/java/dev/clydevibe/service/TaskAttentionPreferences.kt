package dev.clydevibe.service

import android.content.Context
import dev.clydevibe.term.TaskAttentionPolicy

internal class TaskAttentionPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("task_attention", Context.MODE_PRIVATE)
    fun load(): TaskAttentionPolicy.Settings {
        val events = TaskAttentionPolicy.Event.entries.filter {
            it.name in prefs.getStringSet("events", emptySet()).orEmpty()
        }.toSet()
        val routes = if (!prefs.contains("routes")) emptyMap() else events.associateWith { event ->
            TaskAttentionPolicy.Surface.entries.filter {
                "${event.name}:${it.name}" in prefs.getStringSet("routes", emptySet()).orEmpty()
            }.toSet()
        }
        return TaskAttentionPolicy.Settings(events, prefs.getInt("quiet_start", -1).takeIf { it in 0..1439 },
            prefs.getInt("quiet_end", -1).takeIf { it in 0..1439 }, routes)
    }
    fun save(settings: TaskAttentionPolicy.Settings) {
        val routes = settings.events.flatMap { event ->
            settings.routesFor(event).map { "${event.name}:${it.name}" }
        }.toSet()
        prefs.edit().putStringSet("events", settings.events.map { it.name }.toSet())
            .putStringSet("routes", routes)
            .putInt("quiet_start", settings.quietStart ?: -1).putInt("quiet_end", settings.quietEnd ?: -1).apply()
    }
    fun delivered(): Set<String> = prefs.getStringSet("delivered", emptySet()).orEmpty().toSet()
    fun recordDelivered(keys: Set<String>) {
        if (keys != delivered()) prefs.edit().putStringSet("delivered", keys).apply()
    }
}
