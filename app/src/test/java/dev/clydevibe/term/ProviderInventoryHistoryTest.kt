package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Assert.*
import org.junit.Test

class ProviderInventoryHistoryTest {
    @Test fun recordsChangesAndBoundsHistory() {
        val entry = ProviderLocalStatus.Entry(SessionKind.CODEX, true, "1.2.3", ProviderLocalStatus.Architecture.LAUNCHER)
        val inventory = ProviderLocalStatus.Inventory("aarch64", listOf(entry))
        val first = ProviderInventoryHistory.append(emptyList(), inventory, 100)
        assertEquals(first, ProviderInventoryHistory.append(first, inventory, 101))
        val changed = ProviderInventoryHistory.append(first, inventory.copy(entries = listOf(entry.copy(packageVersion = "1.2.4"))), 102)
        assertEquals(2, changed.size)
        assertEquals(changed, ProviderInventoryHistory.decode(ProviderInventoryHistory.encode(changed)))
        assertTrue(ProviderInventoryHistory.decode("bad").isEmpty())
    }
}
