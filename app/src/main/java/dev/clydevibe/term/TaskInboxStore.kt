package dev.clydevibe.term

import android.content.Context

/** All callers use exact-entry compare-and-replace; malformed data is never replaced. */
internal object TaskInboxStore {
    private fun prefs(context: Context) = context.getSharedPreferences("task_inbox", Context.MODE_PRIVATE)

    fun load(context: Context): List<TaskInbox.Entry>? = TaskInbox.decode(prefs(context).getString("entries", null))

    @Synchronized
    fun importQueued(context: Context, expected: List<TaskInbox.Entry>, rows: List<PortableTaskMetadata.Row>, now: Long): Boolean {
        val existing = load(context) ?: return false
        if (existing != expected) return false
        val imported = PortableTaskMetadata.instantiate(rows, now) ?: return false
        if (existing.size + imported.size > TaskInbox.MAX_ITEMS) return false
        return runCatching { prefs(context).edit().putString("entries", TaskInbox.encode(existing + imported)).commit() }.getOrDefault(false)
    }

    @Synchronized
    fun replace(context: Context, expected: TaskInbox.Entry?, replacement: TaskInbox.Entry?): Boolean {
        val entries = load(context) ?: return false
        val updated = if (expected == null) {
            if (replacement == null || entries.size >= TaskInbox.MAX_ITEMS) return false
            entries + replacement
        } else {
            if (entries.none { it == expected } || (replacement != null && replacement.id != expected.id)) return false
            entries.mapNotNull { if (it.id == expected.id) replacement else it }
        }
        return runCatching { prefs(context).edit().putString("entries", TaskInbox.encode(updated)).commit() }.getOrDefault(false)
    }
}
