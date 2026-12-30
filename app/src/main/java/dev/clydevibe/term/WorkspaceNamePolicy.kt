package dev.clydevibe.term

/** Workspace labels are metadata, not shell commands. Reserved groups keep their semantics. */
internal object WorkspaceNamePolicy {
    val reserved: Set<String> = setOf("Default", "Remote")
    fun normalize(raw: String): String? = raw.trim().takeIf {
        it.length in 1..48 && it.none { ch -> ch.isISOControl() || Character.getType(ch) == Character.FORMAT.toInt() }
    }
    fun isReserved(name: String): Boolean = reserved.any { it.equals(name, ignoreCase = true) }
    fun canRename(old: String, new: String, known: Collection<String>): Boolean =
        old in known && !isReserved(old) && normalize(new) == new && !isReserved(new) &&
            new != old && known.none { it != old && it.equals(new, ignoreCase = true) }
    fun canRemove(name: String, known: Collection<String>, live: Int, pending: Int): Boolean =
        name in known && !isReserved(name) && live == 0 && pending == 0
}
