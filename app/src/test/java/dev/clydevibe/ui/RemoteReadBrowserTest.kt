package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files
import java.util.Base64
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RemoteReadBrowserTest {
    private val profile = RemoteSshProfile("example.com", "user", remotePath = "/project")

    private fun frame(bytes: ByteArray): String =
        "CV_REMOTE_READ_BEGIN\n" + Base64.getEncoder().encodeToString(bytes) + "\nCV_REMOTE_READ_END\n"

    @Test fun commandRequiresTrustedNoninteractiveConnectionAndBounds() {
        val command = RemoteReadBrowser.command(profile, listOf("folder ' name"), false)
        assertTrue(command.contains("BatchMode=yes"))
        assertTrue(command.contains("StrictHostKeyChecking=yes"))
        assertTrue(command.contains("timeout --kill-after=2s 25s"))
        assertTrue(runCatching { RemoteReadBrowser.command(profile, listOf(".."), false) }.isFailure)
        assertTrue(runCatching { RemoteReadBrowser.command(profile, emptyList(), false, page = -1) }.isFailure)
        assertTrue(runCatching { RemoteReadBrowser.command(profile, emptyList(), false, page = RemoteReadBrowser.MAX_PAGES) }.isFailure)
        assertTrue(runCatching { RemoteReadBrowser.command(profile, emptyList(), false, query = "bad\n") }.isFailure)
        assertTrue(runCatching { RemoteReadBrowser.command(profile, listOf("a/b"), false) }.isFailure)
        assertTrue(runCatching { RemoteReadBrowser.command(profile, listOf("bad\nname"), true) }.isFailure)
    }

    @Test fun parsesBoundedRecordsAndManifestHintsWithoutRunningCommands() {
        val raw = "f\tpackage.json\u0000f\tCargo.toml\u0000f\tgo.mod\u0000d\tsrc\u0000f\tbad\nname\u0000"
        val listing = RemoteReadBrowser.listing(frame(raw.toByteArray())).getOrThrow()
        assertEquals(listOf("src", "Cargo.toml", "go.mod", "package.json"), listing.entries.map { it.name })
        assertEquals(1, listing.skipped)
        assertEquals(listOf("npm run build", "npm test", "cargo build", "cargo test", "go build ./...", "go test ./..."),
            RemoteReadBrowser.suggestedTasks(listing.entries))
        assertTrue(RemoteReadBrowser.listing("unframed response").isFailure)
        assertTrue(RemoteReadBrowser.preview(frame(byteArrayOf(0, 1, 2))).isFailure)
        val longText = "a".repeat(RemoteReadBrowser.MAX_PREVIEW_BYTES + 1)
        val preview = RemoteReadBrowser.preview(frame(longText.toByteArray())).getOrThrow()
        assertTrue(preview.truncated)
        assertEquals(RemoteReadBrowser.MAX_PREVIEW_BYTES, preview.text.length)
    }

    @Test fun declaredManifestTasksUseOnlySafeNamesAndCompleteContent() {
        val manifest = """{"packageManager":"pnpm@9.0.0","scripts":{"build":"echo secret","test:unit":"pytest","--help":"x","bad;echo":"x","other":7}}"""
        assertEquals(listOf("pnpm run build", "pnpm run test:unit"), RemoteReadBrowser.declaredTasks("package.json", RemoteReadBrowser.Preview(manifest, false)))
        assertTrue(RemoteReadBrowser.declaredTasks("package.json", RemoteReadBrowser.Preview(manifest, true)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("package.json", RemoteReadBrowser.Preview("broken", false)).isEmpty())
        assertEquals(listOf("make build", "make test"), RemoteReadBrowser.declaredTasks("Makefile",
            RemoteReadBrowser.Preview("build: test\n\techo hi\ntest: \n--bad: \n$(bad): ", false)))
        assertEquals(listOf("./gradlew assembleDemo"), RemoteReadBrowser.declaredTasks("build.gradle.kts",
            RemoteReadBrowser.Preview("tasks.register(\"assembleDemo\") {}", false)))
        assertEquals("/project/folder name", RemoteReadBrowser.taskFolder(profile, listOf("folder name")).remotePath)
        assertTrue(runCatching { RemoteReadBrowser.taskFolder(profile, listOf("..")) }.isFailure)
    }

    @Test fun nativeManifestSuggestionsNeedCompleteBoundedStaticMarkers() {
        val cargo = """
            [package]
            name = "sample"
            version = "0.1.0"
        """.trimIndent()
        val workspace = """
            [workspace]
            members = [
                "crates/one", # one member
                "crates/two",
            ]
        """.trimIndent()
        val go = "module example.com/team/project\n\ngo 1.23.0\n"
        val tabGo = "module\texample.com/team/project // comment\ngo\t1.23\n"
        val cargoTasks = RemoteReadBrowser.declaredTasks("Cargo.toml", RemoteReadBrowser.Preview(cargo, false))
        val goTasks = RemoteReadBrowser.declaredTasks("go.mod", RemoteReadBrowser.Preview(go, false))
        assertEquals(listOf("cargo build", "cargo test"), cargoTasks)
        assertEquals(listOf("cargo build", "cargo test"), RemoteReadBrowser.declaredTasks("Cargo.toml", RemoteReadBrowser.Preview(workspace, false)))
        assertEquals(listOf("go build ./...", "go test ./..."), goTasks)
        assertEquals(listOf("go build ./...", "go test ./..."), RemoteReadBrowser.declaredTasks("go.mod", RemoteReadBrowser.Preview(tabGo, false)))
        assertEquals("/project/", RemoteReadBrowser.taskFolder(profile, emptyList()).remotePath)
        assertEquals("/project/crate", RemoteReadBrowser.taskFolder(profile, listOf("crate")).remotePath)
        assertTrue(RemoteReadBrowser.declaredTasks("Cargo.toml", RemoteReadBrowser.Preview(cargo, true)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("go.mod", RemoteReadBrowser.Preview(go, true)).isEmpty())
        assertEquals(listOf("cargo build", "cargo test"), RemoteReadBrowser.declaredTasks("Cargo.toml", RemoteReadBrowser.Preview(cargo, false)))
        assertEquals(listOf("go build ./...", "go test ./..."), RemoteReadBrowser.declaredTasks("go.mod", RemoteReadBrowser.Preview(go, false)))
        assertEquals("/project/subproject", RemoteReadBrowser.taskFolder(profile, listOf("subproject")).remotePath)
        assertTrue(RemoteReadBrowser.declaredTasks("Cargo.toml", RemoteReadBrowser.Preview("[package]\nname = 1\nversion = \"0.1.0\"", false)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("Cargo.toml", RemoteReadBrowser.Preview("[workspace]\nmembers = [\"a\"", false)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("Cargo.toml", RemoteReadBrowser.Preview("[workspace]\nmembers = [\n\"a\",\n\"a\",\n]", false)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("Cargo.toml", RemoteReadBrowser.Preview("[package]\nname_extra = \"sample\"\nversion = \"0.1.0\"", false)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("go.mod", RemoteReadBrowser.Preview("module\n\ngo 1.23", false)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("go.mod", RemoteReadBrowser.Preview("module example.com/a\ngo latest", false)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("go.mod", RemoteReadBrowser.Preview("module example.com//a\ngo 1.23", false)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("go.mod", RemoteReadBrowser.Preview("module example.com/a//b\ngo 1.23", false)).isEmpty())
        assertTrue(RemoteReadBrowser.declaredTasks("go.mod", RemoteReadBrowser.Preview("modulex example.com/a\ngo 1.23", false)).isEmpty())
    }

    @Test fun previewSearchRejectsInvalidQueries() {
        assertNotNull(RemoteReadBrowser.previewSearchQueryError(""))
        assertNotNull(RemoteReadBrowser.previewSearchQueryError("   "))
        assertNotNull(RemoteReadBrowser.previewSearchQueryError("a".repeat(RemoteReadBrowser.MAX_QUERY_CHARS + 1)))
        assertNotNull(RemoteReadBrowser.previewSearchQueryError("alpha\nbeta"))
        assertNull(RemoteReadBrowser.previewSearchQueryError("needle"))
        assertNull(RemoteReadBrowser.previewSearchQueryError(" spaced "))
        assertTrue(RemoteReadBrowser.searchPreview(RemoteReadBrowser.Preview("text", false), "   ").isFailure)
    }

    @Test fun previewSearchReportsLineNumbersAndNonOverlappingMatches() {
        val preview = RemoteReadBrowser.Preview("LINE one\nTwo LINE\naaa", false)
        val result = RemoteReadBrowser.searchPreview(preview, "LINE").getOrThrow()
        assertEquals(listOf(1, 2), result.matches.map { it.line })
        assertEquals(listOf(3), RemoteReadBrowser.searchPreview(preview, "aaa").getOrThrow().matches.map { it.line })
        val caseSensitive = RemoteReadBrowser.searchPreview(preview, "line").getOrThrow()
        assertTrue(caseSensitive.matches.isEmpty())
        assertEquals("Two LINE", result.matches[1].excerpt)
        val overlapping = RemoteReadBrowser.searchPreview(RemoteReadBrowser.Preview("aaa", false), "aa").getOrThrow()
        assertEquals(1, overlapping.matches.size)
        val longLine = "a".repeat(140) + "NEEDLE" + "b".repeat(20)
        val longMatch = RemoteReadBrowser.searchPreview(RemoteReadBrowser.Preview(longLine, false), "NEEDLE").getOrThrow()
        assertEquals(1, longMatch.matches.single().line)
        assertTrue(longMatch.matches.single().excerpt.contains("NEEDLE"))
        assertTrue(longMatch.matches.single().excerpt.length <= RemoteReadBrowser.MAX_PREVIEW_SEARCH_EXCERPT)
    }

    @Test fun previewLineJumpRejectsInvalidInput() {
        val preview = RemoteReadBrowser.Preview("alpha\nbeta", false)
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("", preview))
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("0", preview))
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("-1", preview))
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError(" 2", preview))
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("2x", preview))
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("01", preview))
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("999999", preview))
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("١", preview))
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("9", preview))
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("1", RemoteReadBrowser.Preview("", false)))
        assertTrue(RemoteReadBrowser.jumpToPreviewLine(preview, "").isFailure)
    }

    @Test fun previewLineJumpReturnsLineAndExcerpt() {
        val preview = RemoteReadBrowser.Preview("LINE one\nTwo LINE\naaa", false)
        val second = RemoteReadBrowser.jumpToPreviewLine(preview, "2").getOrThrow()
        assertEquals(2, second.line)
        assertEquals("Two LINE", second.excerpt)
        assertFalse(second.previewTruncated)
        val formatted = RemoteReadBrowser.formatPreviewLineJumpResult(second)
        assertTrue(formatted.contains("Line 2: Two LINE"))
    }

    @Test fun previewLineCountIgnoresTrailingNewline() {
        assertEquals(2, RemoteReadBrowser.previewLineCount("alpha\nbeta"))
        assertEquals(2, RemoteReadBrowser.previewLineCount("alpha\nbeta\n"))
        assertEquals(1, RemoteReadBrowser.jumpToPreviewLine(RemoteReadBrowser.Preview("solo\n", false), "1").getOrThrow().line)
        assertEquals("solo", RemoteReadBrowser.jumpToPreviewLine(RemoteReadBrowser.Preview("solo\n", false), "1").getOrThrow().excerpt)
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("2", RemoteReadBrowser.Preview("solo\n", false)))
    }

    @Test fun previewLineNumberFormattingCoversDisplayedText() {
        assertEquals("", RemoteReadBrowser.formatPreviewLineNumbers(""))
        assertEquals("1", RemoteReadBrowser.formatPreviewLineNumbers("solo"))
        assertEquals("1", RemoteReadBrowser.formatPreviewLineNumbers("solo\n"))
        assertEquals("1\n2\n3", RemoteReadBrowser.formatPreviewLineNumbers("a\n\nb"))
        assertEquals("", RemoteReadBrowser.previewDisplayText(""))
        assertEquals("solo", RemoteReadBrowser.previewDisplayText("solo\n"))
        assertEquals("a\n\nb", RemoteReadBrowser.previewDisplayText("a\n\nb\n"))
    }

    @Test fun previewLineNumbersNoticeNotesTruncatedPrefix() {
        assertNull(RemoteReadBrowser.previewLineNumbersNotice(false))
        val notice = RemoteReadBrowser.previewLineNumbersNotice(true)
        assertNotNull(notice)
        assertTrue(notice!!.contains("shown preview prefix"))
        assertEquals(RemoteReadBrowser.PREVIEW_TRUNCATED_LABEL, "[Preview truncated]")
    }

    @Test fun previewLineJumpNotesTruncatedPreview() {
        val truncated = RemoteReadBrowser.Preview("alpha\nbeta", true)
        val result = RemoteReadBrowser.jumpToPreviewLine(truncated, "2").getOrThrow()
        assertTrue(result.previewTruncated)
        assertTrue(RemoteReadBrowser.formatPreviewLineJumpResult(result).contains("shown preview prefix"))
    }

    @Test fun previewLineJumpRejectsLineBeyondShownPrefix() {
        val truncated = RemoteReadBrowser.Preview("line1\nline2", true)
        assertNotNull(RemoteReadBrowser.previewLineJumpInputError("3", truncated))
        assertTrue(RemoteReadBrowser.jumpToPreviewLine(truncated, "3").isFailure)
    }

    @Test fun previewSearchCapsMatchesAndNotesTruncatedPreview() {
        val repeated = "x\n".repeat(50)
        val many = RemoteReadBrowser.Preview(repeated, false)
        val capped = RemoteReadBrowser.searchPreview(many, "x").getOrThrow()
        assertEquals(RemoteReadBrowser.MAX_PREVIEW_SEARCH_MATCHES, capped.matches.size)
        assertTrue(capped.moreMatches)
        val empty = RemoteReadBrowser.searchPreview(many, "missing").getOrThrow()
        assertTrue(empty.matches.isEmpty())
        assertFalse(empty.moreMatches)
        val truncated = RemoteReadBrowser.Preview("alpha\nbeta", true)
        val formatted = RemoteReadBrowser.formatPreviewSearchResult(
            RemoteReadBrowser.searchPreview(truncated, "beta").getOrThrow())
        assertTrue(formatted.contains("shown preview prefix"))
    }

    @Test fun previewSearchMatchOpensListedLineJump() {
        val preview = RemoteReadBrowser.Preview("LINE one\nTwo LINE\naaa", false)
        val search = RemoteReadBrowser.searchPreview(preview, "LINE").getOrThrow()
        val listed = search.matches[1]
        val fromSearch = RemoteReadBrowser.jumpToPreviewLineFromSearchMatch(preview, listed).getOrThrow()
        val fromLine = RemoteReadBrowser.jumpToPreviewLine(preview, "2").getOrThrow()
        assertEquals(fromLine, fromSearch)
        assertEquals(
            RemoteReadBrowser.formatPreviewLineJumpResult(fromLine),
            RemoteReadBrowser.formatPreviewLineJumpResult(fromSearch))
    }

    @Test fun previewSearchMatchesOnSameLineShareLineJump() {
        val preview = RemoteReadBrowser.Preview("aa needle aa\nnext", false)
        val search = RemoteReadBrowser.searchPreview(preview, "aa").getOrThrow()
        assertEquals(2, search.matches.size)
        assertEquals(listOf(1, 1), search.matches.map { it.line })
        val first = RemoteReadBrowser.jumpToPreviewLineFromSearchMatch(preview, search.matches[0]).getOrThrow()
        val second = RemoteReadBrowser.jumpToPreviewLineFromSearchMatch(preview, search.matches[1]).getOrThrow()
        assertEquals(first, second)
        assertEquals("aa needle aa", first.excerpt)
    }

    @Test fun previewSearchMatchJumpNotesTruncatedPreview() {
        val preview = RemoteReadBrowser.Preview("alpha\nbeta", true)
        val match = RemoteReadBrowser.searchPreview(preview, "beta").getOrThrow().matches.single()
        val jump = RemoteReadBrowser.jumpToPreviewLineFromSearchMatch(preview, match).getOrThrow()
        assertTrue(jump.previewTruncated)
        assertTrue(RemoteReadBrowser.formatPreviewLineJumpResult(jump).contains("shown preview prefix"))
    }

    @Test fun previewSearchWithoutMatchesHasNoJumpTargets() {
        val result = RemoteReadBrowser.searchPreview(RemoteReadBrowser.Preview("alpha", false), "missing").getOrThrow()
        assertFalse(RemoteReadBrowser.previewSearchResultHasJumpTargets(result))
        assertFalse(RemoteReadBrowser.previewSearchResultHasNavigationTargets(result))
    }

    @Test fun previewSearchNavigationWrapsListedMatches() {
        val preview = RemoteReadBrowser.Preview("LINE one\nTwo LINE\nLINE tail", false)
        val result = RemoteReadBrowser.searchPreview(preview, "LINE").getOrThrow()
        val count = result.matches.size
        assertEquals(3, count)
        assertEquals(
            0,
            RemoteReadBrowser.resolvePreviewSearchMatchIndex(
                count, null, RemoteReadBrowser.PreviewSearchNavigationDirection.NEXT))
        assertEquals(
            count - 1,
            RemoteReadBrowser.resolvePreviewSearchMatchIndex(
                count, null, RemoteReadBrowser.PreviewSearchNavigationDirection.PREVIOUS))
        assertEquals(
            1,
            RemoteReadBrowser.resolvePreviewSearchMatchIndex(
                count, 0, RemoteReadBrowser.PreviewSearchNavigationDirection.NEXT))
        assertEquals(
            count - 1,
            RemoteReadBrowser.resolvePreviewSearchMatchIndex(
                count, 0, RemoteReadBrowser.PreviewSearchNavigationDirection.PREVIOUS))
        assertEquals(
            0,
            RemoteReadBrowser.resolvePreviewSearchMatchIndex(
                count, count - 1, RemoteReadBrowser.PreviewSearchNavigationDirection.NEXT))
        val fromListNext = RemoteReadBrowser.jumpToPreviewLineFromSearchMatch(
            preview, result.matches[0]).getOrThrow()
        val fromListPrev = RemoteReadBrowser.jumpToPreviewLineFromSearchMatch(
            preview, result.matches[count - 1]).getOrThrow()
        assertEquals(fromListNext, RemoteReadBrowser.jumpToPreviewLine(preview, "1").getOrThrow())
        assertEquals(fromListPrev, RemoteReadBrowser.jumpToPreviewLine(preview, "3").getOrThrow())
        assertNull(RemoteReadBrowser.resolvePreviewSearchMatchIndex(
            0, null, RemoteReadBrowser.PreviewSearchNavigationDirection.NEXT))
        assertNull(RemoteReadBrowser.resolvePreviewSearchMatchIndex(
            count, -1, RemoteReadBrowser.PreviewSearchNavigationDirection.NEXT))
        assertNull(RemoteReadBrowser.resolvePreviewSearchMatchIndex(
            count, count, RemoteReadBrowser.PreviewSearchNavigationDirection.PREVIOUS))
    }

    @Test fun previewSearchNavigationScopeNotesMoreMatches() {
        val repeated = "x\n".repeat(50)
        val capped = RemoteReadBrowser.searchPreview(RemoteReadBrowser.Preview(repeated, false), "x").getOrThrow()
        assertTrue(capped.moreMatches)
        val notice = RemoteReadBrowser.previewSearchNavigationScopeNotice(capped)
        assertNotNull(notice)
        assertTrue(notice!!.contains("listed matches"))
        val formatted = RemoteReadBrowser.formatPreviewSearchResult(capped)
        assertTrue(formatted.contains(notice))
        assertNull(RemoteReadBrowser.previewSearchNavigationScopeNotice(
            RemoteReadBrowser.searchPreview(RemoteReadBrowser.Preview("one", false), "one").getOrThrow()))
        val truncated = RemoteReadBrowser.searchPreview(RemoteReadBrowser.Preview("alpha\nbeta", true), "beta").getOrThrow()
        assertTrue(RemoteReadBrowser.formatPreviewSearchResult(truncated).contains("shown preview prefix"))
    }

    @Test fun previewSearchMatchOutsideShownPrefixFailsClosed() {
        val preview = RemoteReadBrowser.Preview("alpha\nbeta", false)
        val bogus = RemoteReadBrowser.PreviewSearchMatch(9, "beta")
        assertNotNull(RemoteReadBrowser.previewSearchMatchJumpError(preview, bogus))
        assertTrue(RemoteReadBrowser.jumpToPreviewLineFromSearchMatch(preview, bogus).isFailure)
    }

    @Test fun actualReadOnlyScriptListsPreviewsAndRefusesSymlinkEscape() {
        assumeTrue(runCatching {
            ProcessBuilder("bash", "-c", "find --version && head --version && base64 --version")
                .redirectErrorStream(true).start().let { process ->
                    process.inputStream.bufferedReader().readText()
                    process.waitFor() == 0
                }
        }.getOrDefault(false))
        val root = Files.createTempDirectory("remote-browse").toFile()
        val outside = Files.createTempDirectory("remote-outside").toFile()
        try {
            val remote = profile.copy(remotePath = root.absolutePath)
            File(root, "folder ' name").mkdir()
            File(root, "README.txt").writeText("hello\n")
            File(outside, "private.txt").writeText("outside")
            Files.createSymbolicLink(File(root, "escape").toPath(), outside.toPath())
            Files.createSymbolicLink(File(root, "link.txt").toPath(), File(outside, "private.txt").toPath())
            fun run(segments: List<String>, file: Boolean, query: String = "", page: Int = 0, recursive: Boolean = false): Pair<Int, String> {
                val process = ProcessBuilder("bash", "-c", RemoteReadBrowser.script(remote, segments, file, query, page, recursive))
                    .redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                return process.waitFor() to output
            }
            val (listCode, listing) = run(emptyList(), false)
            assertEquals(listing, 0, listCode)
            assertEquals(setOf("folder ' name", "README.txt"), RemoteReadBrowser.listing(listing).getOrThrow().entries.map { it.name }.toSet())
            val (fileCode, content) = run(listOf("README.txt"), true)
            assertEquals(content, 0, fileCode)
            assertEquals("hello\n", RemoteReadBrowser.preview(content).getOrThrow().text)
            assertNotEquals(0, run(listOf("escape"), false).first)
            assertNotEquals(0, run(listOf("link.txt"), true).first)
            repeat(250) { File(root, "page-%03d.txt".format(it)).writeText("content") }
            File(root, "literal[star]*.txt").writeText("literal")
            File(root, "literalstarZ.txt").writeText("not a match")
            fun listing(query: String, page: Int = 0): RemoteReadBrowser.Listing {
                val (code, result) = run(emptyList(), false, query, page)
                assertEquals(result, 0, code)
                return RemoteReadBrowser.listing(result).getOrThrow()
            }
            val firstPage = listing("PAGE-")
            val secondPage = listing("page-", 1)
            val thirdPage = listing("page-", 2)
            assertEquals(120, firstPage.entries.size)
            assertTrue(firstPage.truncated)
            assertEquals(120, secondPage.entries.size)
            assertTrue(secondPage.truncated)
            assertEquals(10, thirdPage.entries.size)
            assertFalse(thirdPage.truncated)
            assertEquals(250, (firstPage.entries + secondPage.entries + thirdPage.entries).map { it.name }.toSet().size)
            assertEquals(listOf("literal[star]*.txt"), listing("[star]*").entries.map { it.name })
            assertTrue(listing("' \$(touch must-not-exist)").entries.isEmpty())
            assertFalse(File(root, "must-not-exist").exists())
            File(root, "folder ' name/nested").mkdir()
            File(root, "folder ' name/nested/match.txt").writeText("nested")
            File(root, "node_modules").mkdir()
            File(root, "node_modules/match.txt").writeText("excluded")
            val (nestedCode, nestedOutput) = run(emptyList(), false, "match", recursive = true)
            assertEquals(nestedOutput, 0, nestedCode)
            assertEquals(listOf("folder ' name/nested/match.txt"),
                RemoteReadBrowser.listing(nestedOutput, recursive = true).getOrThrow().entries.map { it.name })
            assertTrue(RemoteReadBrowser.listing(frame("f\t../escape\u0000".toByteArray()), recursive = true)
                .getOrThrow().entries.isEmpty())
            assertTrue(runCatching { RemoteReadBrowser.command(profile, emptyList(), false, recursive = true) }.isFailure)
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }
}
