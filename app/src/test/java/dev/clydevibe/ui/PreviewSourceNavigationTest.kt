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

    @Test fun findsExistingRouteFilesWithoutGuessingAmbiguousParameters() {
        write("about.html")
        write("pages/profile/[id].tsx")
        write("src/app/docs/[slug]/page.tsx")
        assertEquals(listOf("about.html"), PreviewSourceNavigation.candidates(temporary.root, "http://localhost/about"))
        assertEquals(listOf("pages/profile/[id].tsx"), PreviewSourceNavigation.candidates(temporary.root, "http://localhost/profile/123"))
        assertEquals(listOf("src/app/docs/[slug]/page.tsx"),
            PreviewSourceNavigation.candidates(temporary.root, "http://localhost/docs/550e8400-e29b-41d4-a716-446655440000"))
        assertTrue(PreviewSourceNavigation.candidates(temporary.root, "http://localhost/profile/name").isEmpty())
        write("pages/profile/[slug].tsx")
        assertTrue(PreviewSourceNavigation.candidates(temporary.root, "http://localhost/profile/123").isEmpty())
        write("pages/profile/123.tsx")
        assertEquals(listOf("pages/profile/123.tsx"), PreviewSourceNavigation.candidates(temporary.root, "http://localhost/profile/123"))
    }

    @Test fun refusesDynamicRouteLookupInAnOversizedDirectory() {
        write("pages/wide/[id].tsx")
        repeat(401) { write("pages/wide/file$it.txt") }
        assertTrue(PreviewSourceNavigation.candidates(temporary.root, "http://localhost/wide/123").isEmpty())
    }

    @Test fun findsDeterministicLocalAssetsLinkedByHtml() {
        write("public/index.html")
        write("public/styles/site.css")
        write("public/src/app.js")
        write("assets/logo.svg")
        write("docs/docs.css")
        write("public/other.html")
        val html = """
            <!doctype html>
            <link rel="stylesheet" href="/styles/site.css?v=2">
            <script type="module" src="src/app.js#start"></script>
            <img src="/assets/logo.svg" alt="logo">
            <a href="/other.html">other page</a>
            <script src="https://cdn.example.test/lib.js"></script>
            <script src="//cdn.example.test/proto.js"></script>
            <script src="../escape.js"></script>
            <script src="%2e%2e/escape.js"></script>
            <img src="missing.png">
            <link href="styles/site.css">
        """.trimIndent()
        assertEquals(listOf("public/styles/site.css", "public/src/app.js", "assets/logo.svg"),
            PreviewSourceNavigation.linkedCandidates(temporary.root, "public/index.html", html))
        assertEquals(listOf("docs/docs.css"),
            PreviewSourceNavigation.linkedCandidates(temporary.root, "docs/index.html", "<link href='docs.css'>"))
        assertEquals(listOf("public/styles/site.css"),
            PreviewSourceNavigation.linkedCandidates(temporary.root, "public/index.html", "<link href='/styles/site.css'>"))
        assertTrue(PreviewSourceNavigation.linkedCandidates(temporary.root, "../index.html", "<script src='x.js'>").isEmpty())
        assertTrue(PreviewSourceNavigation.linkedCandidates(temporary.root, "public/index.html", "x".repeat(512 * 1024 + 1)).isEmpty())
        assertTrue(PreviewSourceNavigation.linkedCandidates(temporary.root, ".hidden/index.html", "<script src='x.js'>").isEmpty())
    }

    @Test fun htmlAssetParserIgnoresCommentsScriptTextAndLookalikeAttributes() {
        write("real.js")
        write("comment.js")
        write("string.js")
        write("lookalike.js")
        val html = """
            <!-- <script src="comment.js"></script> -->
            <script>const fake = '<img src="string.js">';</script>
            <script data-src="lookalike.js" type="module"></script>
            <script type="module" src="real.js"></script>
            <img alt="a > b" data-href="lookalike.js" src='real.js'>
            <div src="lookalike.js"></div>
            <textarea><img src="lookalike.js"></textarea>
            <script src="real.js" src="lookalike.js"></script>
            <script src="lookalike.js"
        """.trimIndent()
        assertEquals(listOf("real.js"), PreviewSourceNavigation.linkedCandidates(temporary.root, "index.html", html))
    }

    @Test fun findsDeterministicLocalAssetsLinkedByCss() {
        write("public/styles/site.css")
        write("public/styles/theme.css")
        write("public/fonts/site.svg")
        write("assets/bg.svg")
        write("extra.css")
        val css = """
            @import "theme.css";
            @import url('/extra.css');
            /* url(missing-from-comment.svg) */
            .a { background: url("/assets/bg.svg?v=1#x"); }
            .b { src: url(fonts/site.svg) format("svg"); }
            .c { background: url(data:image/svg+xml,abc); }
            .d { background: url(https://cdn.example.test/a.svg); }
            .e { background: url(../escape.svg); }
        """.trimIndent()
        assertEquals(listOf("public/styles/theme.css", "extra.css", "assets/bg.svg", "public/fonts/site.svg"),
            PreviewSourceNavigation.linkedCssCandidates(temporary.root, "public/styles/site.css", css))
        assertTrue(PreviewSourceNavigation.linkedCssCandidates(temporary.root, "public/styles/site.css", "/* open").isEmpty())
        assertTrue(PreviewSourceNavigation.linkedCssCandidates(temporary.root, "../site.css", "a{}").isEmpty())
        assertTrue(PreviewSourceNavigation.linkedCssCandidates(temporary.root, "public/styles/site.css", "a{}".repeat(200000)).isEmpty())
    }

    @Test fun cssSkipsStringsCommentsEscapesAndIdentifierLookalikes() {
        write("styles/site.css")
        write("styles/real.svg")
        write("styles/theme.css")
        write("styles/false.svg")
        write("styles/escaped.svg")
        val css = """
            @import /* spacing */ "theme.css";
            .a { content: "url(false.svg) @import 'false.svg' /*"; }
            .b { value: noturl(false.svg); }
            .c { value: -url(false.svg); }
            .d { value: u/**/rl(false.svg); }
            .e { value: url(false.svg extra); }
            .f { value: url("escaped\.svg"); }
            .g { value: url("false.svg" extra); }
            .h { value: URL( 'real.svg' ); }
            /* url(false.svg) */
        """.trimIndent()
        assertEquals(listOf("styles/theme.css", "styles/real.svg"),
            PreviewSourceNavigation.linkedCssCandidates(temporary.root, "styles/site.css", css))
        assertTrue(PreviewSourceNavigation.linkedCssCandidates(temporary.root, "styles/site.css",
            "a{background:url(real.svg)} /* unterminated").isEmpty())
        val continued = "a{content:\"first\\\r\nurl(false.svg)\";background:url(real.svg)}"
        assertEquals(listOf("styles/real.svg"),
            PreviewSourceNavigation.linkedCssCandidates(temporary.root, "styles/site.css", continued))
    }

    @Test fun listsExistingLocalSourcesFromTrailingSourceMaps() {
        write("public/src/app.js")
        write("public/src/app.ts")
        write("public/src/util.ts")
        write("src/missing.ts")
        File(temporary.root, "public/src/app.js").writeText("console.log(1)\n//# sourceMappingURL=app.js.map\n")
        File(temporary.root, "public/src/app.js.map").writeText(
            """{"version":3,"file":"app.js","sourceRoot":"","sources":["app.ts","util.ts","../missing.ts","https://cdn.example.test/x.ts","gone.ts"],"names":[],"mappings":"AAAA"}"""
        )
        assertEquals(
            listOf("public/src/app.ts", "public/src/util.ts"),
            PreviewSourceNavigation.sourceMapCandidates(
                temporary.root,
                "public/src/app.js",
                File(temporary.root, "public/src/app.js").readText()
            )
        )
        File(temporary.root, "public/styles").mkdirs()
        File(temporary.root, "public/styles/site.css").writeText("body{}\n/*# sourceMappingURL=site.css.map */\n")
        write("public/styles/site.orig.css")
        File(temporary.root, "public/styles/site.css.map").writeText(
            """{"version":3,"sources":["site.orig.css"],"mappings":"AAAA"}"""
        )
        assertEquals(
            listOf("public/styles/site.orig.css"),
            PreviewSourceNavigation.sourceMapCandidates(
                temporary.root,
                "public/styles/site.css",
                File(temporary.root, "public/styles/site.css").readText()
            )
        )
    }

    @Test fun listsExistingLocalSourcesFromIndexSourceMaps() {
        write("public/src/app.ts")
        write("public/src/util.ts")
        File(temporary.root, "public/src/app.js").writeText("console.log(1)\n//# sourceMappingURL=app.index.js.map\n")
        File(temporary.root, "public/src/app.index.js.map").writeText(
            """{"version":3,"sections":[{"map":{"version":3,"sources":["app.ts"],"mappings":"AAAA"}},{"map":{"version":3,"sources":["util.ts"],"mappings":"AAAA"}}]}"""
        )
        assertEquals(
            listOf("public/src/app.ts", "public/src/util.ts"),
            PreviewSourceNavigation.sourceMapCandidates(
                temporary.root,
                "public/src/app.js",
                File(temporary.root, "public/src/app.js").readText()
            )
        )
        write("public/chunk/chunk.ts")
        File(temporary.root, "public/chunk/chunk.js.map").writeText(
            """{"version":3,"sources":["chunk.ts"],"mappings":"AAAA"}"""
        )
        File(temporary.root, "public/chunk/index.js.map").writeText(
            """{"version":3,"sections":[{"url":"chunk.js.map"}]}"""
        )
        File(temporary.root, "public/chunk/bundle.js").writeText("//# sourceMappingURL=index.js.map\n")
        assertEquals(
            listOf("public/chunk/chunk.ts"),
            PreviewSourceNavigation.sourceMapCandidates(
                temporary.root,
                "public/chunk/bundle.js",
                File(temporary.root, "public/chunk/bundle.js").readText()
            )
        )
    }

    @Test fun rejectsUnsafeOrUnsupportedSourceMaps() {
        write("app.js")
        write("app.ts")
        File(temporary.root, "app.js.map").writeText("""{"version":3,"sources":["app.ts"],"mappings":"AAAA"}""")
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "console.log(1)\n//# sourceMappingURL=https://cdn.example.test/app.js.map\n").isEmpty())
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "console.log(1)\n//# sourceMappingURL=data:application/json,{} \n").isEmpty())
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "console.log(1)\n//# sourceMappingURL=../app.js.map\n").isEmpty())
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "const x = '//# sourceMappingURL=app.js.map';\nconsole.log(x)\n").isEmpty())
        File(temporary.root, "app.js.map").writeText("""{"version":3,"sections":[],"sources":["app.ts"]}""")
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "//# sourceMappingURL=app.js.map\n").isEmpty())
        File(temporary.root, "app.js.map").writeText("""{"version":3,"sections":[{"url":"app.ts"}],"sources":["app.ts"]}""")
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "//# sourceMappingURL=app.js.map\n").isEmpty())
        File(temporary.root, "app.js.map").writeText("""{"version":3,"sections":[{"url":"https://cdn.example.test/section.js.map"}]}""")
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "//# sourceMappingURL=app.js.map\n").isEmpty())
        File(temporary.root, "app.js.map").writeText("""{"version":3,"sections":[{"url":"data:application/json,{}"}]}""")
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "//# sourceMappingURL=app.js.map\n").isEmpty())
        File(temporary.root, "app.js.map").writeText("""{"version":3,"sections":[{"url":"../nested.js.map"}]}""")
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "//# sourceMappingURL=app.js.map\n").isEmpty())
        File(temporary.root, "nested.js.map").writeText(
            """{"version":3,"sections":[{"map":{"version":3,"sources":["app.ts"],"mappings":""}}]}"""
        )
        File(temporary.root, "app.js.map").writeText("""{"version":3,"sections":[{"url":"nested.js.map"}]}""")
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "//# sourceMappingURL=app.js.map\n").isEmpty())
        File(temporary.root, "app.js.map").writeText("""{"version":2,"sources":["app.ts"],"mappings":""}""")
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "//# sourceMappingURL=app.js.map\n").isEmpty())
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "index.html", "//# sourceMappingURL=app.js.map\n").isEmpty())
        assertTrue(PreviewSourceNavigation.sourceMapCandidates(temporary.root, "app.js", "x".repeat(512 * 1024 + 1)).isEmpty())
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
