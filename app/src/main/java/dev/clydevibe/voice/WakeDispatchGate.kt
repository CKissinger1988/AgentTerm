package dev.clydevibe.voice

/** One final recognition can be claimed by just one focused app window; no raw speech stored. */
internal class WakeDispatchGate {
    private data class Ticket(val id: String, val expiresAt: Long)
    private var ticket: Ticket? = null

    @Synchronized fun issue(now: Long): String {
        require(now >= 0 && now <= Long.MAX_VALUE - 12_000)
        val next = Ticket(java.util.UUID.randomUUID().toString(), now + 12_000)
        ticket = next
        return next.id
    }

    @Synchronized fun claim(id: String?, focused: Boolean, now: Long): Boolean {
        val pending = ticket ?: return false
        if (now < 0 || now > pending.expiresAt) { ticket = null; return false }
        if (!focused || id != pending.id) return false
        ticket = null
        return true
    }

    @Synchronized fun invalidate() { ticket = null }
}
