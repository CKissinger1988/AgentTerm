package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test

class ToolchainPacksTest {
    @Test fun catalogContainsOnlyExplicitSupportedInstallCommands() {
        val expected = setOf("core", "web", "python", "native", "go", "rust", "java", "database", "mcp", "llama", "cloud", "remote")
        assertEquals(expected, ToolchainPacks.all.map { it.id }.toSet())
        assertEquals(expected.size, ToolchainPacks.all.size)
        for (id in expected) assertEquals("clydevibe-tools install $id", ToolchainPacks.installCommand(id))
        for (id in listOf("", "all", "unknown", "web; touch file", " remote", "web\nremote"))
            assertNull(ToolchainPacks.installCommand(id))
    }
}
