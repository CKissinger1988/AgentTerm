package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Only explicit, unambiguous agent names can become handoff destinations. */
internal object ProviderOrder {
    val defaults = SessionKind.menuOrder.filter { it != SessionKind.SHELL }

    fun encode(enabled: List<SessionKind>): String {
        require(enabled.all { it in defaults } && enabled.distinct().size == enabled.size)
        return enabled.joinToString(",") { it.name }
    }

    fun decode(value: String?): List<SessionKind> {
        if (value == null) return defaults
        if (value.isEmpty() || value.length > 256) return emptyList()
        val enabled = value.split(',').map { name ->
            defaults.find { it.name == name } ?: return emptyList()
        }
        return if (enabled.distinct().size == enabled.size) enabled else emptyList()
    }

    fun targets(enabled: List<SessionKind>, current: SessionKind): List<SessionKind> {
        if (enabled.any { it !in defaults }) return emptyList()
        val order = enabled.map { ProviderFailoverPolicy.Provider(it) }
        val result = linkedSetOf<SessionKind>()
        while (true) {
            val next = ProviderFailoverPolicy.next(order, current, 0L, result) ?: break
            result.add(next)
        }
        return result.toList()
    }
}
