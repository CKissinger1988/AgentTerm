package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PreviewPointInspectionTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun write(path: String, content: String) =
        File(temporary.root, path).apply { parentFile?.mkdirs(); writeText(content) }

    @Test fun uniqueIdInSingleHtmlCandidateMapsToLine() {
        write(
            "index.html",
            """
            <!doctype html>
            <html>
            <body>
            <p>intro</p>
            <div id="hero-panel">Hello</div>
            </body>
            </html>
            """.trimIndent(),
        )
        val mapped = PreviewPointInspection.mapElementId(
            temporary.root,
            "http://127.0.0.1:5173/",
            "hero-panel",
            "div",
        )
        assertEquals(PreviewPointInspection.MappedElementId("index.html", 5), mapped)
    }

    @Test fun duplicateIdsFailClosed() {
        write(
            "index.html",
            """
            <div id="dup">a</div>
            <span id='dup'>b</span>
            """.trimIndent(),
        )
        assertNull(PreviewPointInspection.mapElementId(temporary.root, "http://localhost/", "dup", "div"))
    }

    @Test fun longerIdDoesNotMatchShorterId() {
        write("index.html", """<div id="foobar"></div>""")
        assertNull(PreviewPointInspection.mapElementId(temporary.root, "http://localhost/", "foo", "div"))
    }

    @Test fun zeroOrMultipleSourceCandidatesFailClosed() {
        write("index.html", """<div id="only"></div>""")
        write("public/index.html", """<div id="only"></div>""")
        assertNull(
            PreviewPointInspection.mapElementId(temporary.root, "http://localhost/", "only", "div"),
        )
        assertNull(
            PreviewPointInspection.mapElementId(temporary.root, "http://localhost/profile/1", "only", "div"),
        )
    }

    @Test fun unsafeElementIdFailsClosed() {
        write("index.html", """<div id="x"></div>""")
        assertNull(PreviewPointInspection.mapElementId(temporary.root, "http://localhost/", "", "div"))
        assertNull(PreviewPointInspection.mapElementId(temporary.root, "http://localhost/", "1bad", "div"))
        assertNull(
            PreviewPointInspection.mapElementId(
                temporary.root,
                "http://localhost/",
                "a".repeat(129),
                "div",
            ),
        )
    }

    @Test fun commentAndScriptIdsAreNotMapped() {
        write(
            "index.html",
            """
            <!-- <div id="hero"></div> -->
            <script>var sample = '<div id="hero"></div>';</script>
            <div id="hero"></div>
            """.trimIndent(),
        )
        val mapped = PreviewPointInspection.mapElementId(temporary.root, "http://localhost/", "hero", "div")
        assertEquals(PreviewPointInspection.MappedElementId("index.html", 3), mapped)
    }

    @Test fun nonHtmlCandidateFailsClosed() {
        write("src/App.tsx", """export const id = "hero";""")
        assertNull(PreviewPointInspection.mapElementId(temporary.root, "http://localhost/src/App.tsx", "hero", "div"))
    }
}