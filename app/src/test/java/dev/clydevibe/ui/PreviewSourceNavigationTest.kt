package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PreviewSourceNavigationTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun write(path: String) = File(temporary.root, path).apply { parentFile?.mkdirs(); writeText("test") }

    @Test fun findsExistingLocalCandidatesWithoutGuessingDynamicRoutes() {
        write("index.html")
        write("public/index.html")
        write("src/App.tsx")
        write("docs/index.html")
        write("public/about us.html")
        assertEquals(listOf("index.html", "public/index.html"), PreviewSourceNavigation.candidates(temporary.root, "http://127.0.0.1:5173/"))
        assertEquals(listOf("src/App.tsx"), PreviewSourceNavigation.candidates(temporary.root, "http://localhost:5173/src/App.tsx?t=2#preview"))
        assertEquals(listOf("docs/index.html"), PreviewSourceNavigation.candidates(temporary.root, "http://localhost:8000/docs/"))
        assertEquals(listOf("public/about us.html"), PreviewSourceNavigation.candidates(temporary.root, "http://localhost/about%20us.html"))
        assertTrue(PreviewSourceNavigation.candidates(temporary.root, "http://localhost/profile/123").isEmpty())
    }

    @Test fun excludesRemoteTraversalHiddenAndLinkedFiles() {
        val normal = write("source.html")
        write(".hidden/test.html")
        Files.createSymbolicLink(File(temporary.root, "alias.html").toPath(), normal.toPath())
        for (url in listOf("https://example.com/source.html", "http://user@localhost/source.html",
            "http://localhost/%2e%2e/source.html", "http://localhost/%2fsource.html",
            "http://localhost/.hidden/test.html", "http://localhost/alias.html",
            "http://localhost:99999/source.html", "file:///source.html")) {
            assertTrue(url, PreviewSourceNavigation.candidates(temporary.root, url).isEmpty())
        }
        assertNull(PreviewSourceNavigation.resolve(temporary.root, "alias.html"))
    }
}
