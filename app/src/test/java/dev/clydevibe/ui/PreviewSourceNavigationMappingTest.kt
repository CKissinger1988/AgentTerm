package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PreviewSourceNavigationMappingTest {
    @get:Rule val temporary = TemporaryFolder()

    private val base64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private fun encodeVLQ(value: Int): String {
        var v = if (value < 0) (-value shl 1) or 1 else (value shl 1)
        val chars = StringBuilder()
        do {
            var digit = v and 31
            v = v ushr 5
            if (v > 0) digit = digit or 32
            chars.append(base64[digit])
        } while (v > 0)
        return chars.toString()
    }

    private fun write(path: String, text: String = "test") =
        File(temporary.root, path).apply { parentFile?.mkdirs(); writeText(text) }

    @Test fun decodesStandardSourceMapVLQ() {
        val cursor = intArrayOf(0)
        assertEquals(0, SourceMapV3Mapping.decodeVLQ("A", cursor))
        assertEquals(1, cursor[0])
        cursor[0] = 0
        assertEquals(1, SourceMapV3Mapping.decodeVLQ("C", cursor))
        cursor[0] = 0
        assertEquals(-1, SourceMapV3Mapping.decodeVLQ("D", cursor))
        cursor[0] = 0
        assertEquals(4, SourceMapV3Mapping.decodeVLQ("I", cursor))
        assertNull(SourceMapV3Mapping.decodeVLQ("@", intArrayOf(0)))
    }

    @Test fun rejectsLineOrColumnOutsideUiBounds() {
        write("app.js")
        write("app.ts")
        File(temporary.root, "app.js").writeText("//# sourceMappingURL=app.js.map\n")
        File(temporary.root, "app.js.map").writeText("""{"version":3,"sources":["app.ts"],"mappings":"AAAA"}""")
        val content = File(temporary.root, "app.js").readText()
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 0, 1))
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 0))
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1_000_001, 1))
    }

    @Test fun mapsGeneratedLineAndColumnToOriginalFile() {
        write("public/src/app.ts", "original")
        File(temporary.root, "public/src/app.js").writeText("built\n//# sourceMappingURL=app.js.map\n")
        File(temporary.root, "public/src/app.js.map").writeText(
            """{"version":3,"sources":["app.ts"],"mappings":"AAAA"}"""
        )
        val content = File(temporary.root, "public/src/app.js").readText()
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("public/src/app.ts", 1),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/src/app.js", content, 1, 1),
        )
        val lineTwo = encodeVLQ(0) + encodeVLQ(0) + encodeVLQ(4) + encodeVLQ(0)
        File(temporary.root, "public/src/app.js.map").writeText(
            """{"version":3,"sources":["app.ts"],"mappings":";$lineTwo"}"""
        )
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("public/src/app.ts", 5),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/src/app.js", content, 2, 1),
        )
    }

    @Test fun preservesOriginalColumnAtMappedSegment() {
        write("app.ts")
        File(temporary.root, "app.js").writeText("//# sourceMappingURL=app.js.map\n")
        val first = "AAAA"
        val second = encodeVLQ(5) + encodeVLQ(0) + encodeVLQ(2) + encodeVLQ(7)
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sources":["app.ts"],"mappings":"$first,$second"}"""
        )
        val content = File(temporary.root, "app.js").readText()
        assertEquals(PreviewSourceNavigation.MappedOriginalPosition("app.ts", 1, 1),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 5))
        assertEquals(PreviewSourceNavigation.MappedOriginalPosition("app.ts", 3, 8),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 6))
    }

    @Test fun selectsGreatestGeneratedColumnNotExceedingRequest() {
        write("app.ts")
        val second = encodeVLQ(5) + encodeVLQ(0) + encodeVLQ(0) + encodeVLQ(0)
        File(temporary.root, "app.js").writeText("//# sourceMappingURL=app.js.map\n")
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sources":["app.ts"],"mappings":"AAAA,$second"}"""
        )
        val content = File(temporary.root, "app.js").readText()
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("app.ts", 1),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 3),
        )
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("app.ts", 1),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 6),
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 0))
    }

    @Test fun appliesSourceRootWhenPathRemainsLocal() {
        write("out/lib/util.ts")
        File(temporary.root, "out/bundle.js").writeText("//# sourceMappingURL=bundle.js.map\n")
        File(temporary.root, "out/bundle.js.map").writeText(
            """{"version":3,"sourceRoot":"lib/","sources":["util.ts"],"mappings":"AAAA"}"""
        )
        val content = File(temporary.root, "out/bundle.js").readText()
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("out/lib/util.ts", 1),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "out/bundle.js", content, 1, 1),
        )
    }

    @Test fun refusesMissingOrUnsafeSourcesAndInvalidMappings() {
        write("app.ts")
        File(temporary.root, "app.js").writeText("//# sourceMappingURL=app.js.map\n")
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sources":["../escape.ts"],"mappings":"AAAA"}"""
        )
        val content = File(temporary.root, "app.js").readText()
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sources":["gone.ts"],"mappings":"AAAA"}"""
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sources":["app.ts"],"mappings":"@"}"""
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        File(temporary.root, "app.js.map").writeText("""{"version":2,"sources":["app.ts"],"mappings":"AAAA"}""")
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        val negativeLine = encodeVLQ(0) + encodeVLQ(0) + encodeVLQ(-1) + encodeVLQ(0)
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sources":["app.ts"],"mappings":"$negativeLine"}"""
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
    }

    @Test fun mapsThroughIndexMapSections() {
        write("public/src/a.ts")
        write("public/src/b.ts")
        val sectionOne = encodeVLQ(0) + encodeVLQ(0) + encodeVLQ(2) + encodeVLQ(0)
        File(temporary.root, "public/src/app.js").writeText("//# sourceMappingURL=index.js.map\n")
        File(temporary.root, "public/src/index.js.map").writeText(
            """{"version":3,"sections":[{"offset":{"line":0,"column":0},"map":{"version":3,"sources":["a.ts"],"mappings":"AAAA"}},{"offset":{"line":10,"column":0},"map":{"version":3,"sources":["b.ts"],"mappings":"$sectionOne"}}]}"""
        )
        val content = File(temporary.root, "public/src/app.js").readText()
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("public/src/a.ts", 1),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/src/app.js", content, 1, 1),
        )
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("public/src/b.ts", 3),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/src/app.js", content, 11, 1),
        )
    }

    @Test fun keepsCumulativeStateWhenMappingSecondGeneratedLine() {
        write("public/src/a.ts")
        write("public/src/b.ts")
        val lineZero = encodeVLQ(0) + encodeVLQ(1) + encodeVLQ(0) + encodeVLQ(0)
        val lineOne = encodeVLQ(0) + encodeVLQ(0) + encodeVLQ(0) + encodeVLQ(0)
        File(temporary.root, "public/src/app.js").writeText("//# sourceMappingURL=app.js.map\n")
        File(temporary.root, "public/src/app.js.map").writeText(
            """{"version":3,"sources":["a.ts","b.ts"],"mappings":"${lineZero};${lineOne}"}"""
        )
        val content = File(temporary.root, "public/src/app.js").readText()
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("public/src/b.ts", 1),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/src/app.js", content, 2, 1),
        )
    }

    @Test fun refusesTruncatedOrTwoFieldSegments() {
        write("app.ts")
        File(temporary.root, "app.js").writeText("//# sourceMappingURL=app.js.map\n")
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sources":["app.ts"],"mappings":"AC"}"""
        )
        val content = File(temporary.root, "app.js").readText()
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sources":["app.ts"],"mappings":"ACA"}"""
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
    }

    @Test fun indexSectionUsesRelativeColumnOnlyOnOffsetLine() {
        write("public/src/target.ts")
        File(temporary.root, "public/src/app.js").writeText("//# sourceMappingURL=index.js.map\n")
        File(temporary.root, "public/src/index.js.map").writeText(
            """{"version":3,"sections":[{"offset":{"line":5,"column":4},"map":{"version":3,"sources":["target.ts"],"mappings":"AAAA"}}]}"""
        )
        val content = File(temporary.root, "public/src/app.js").readText()
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("public/src/target.ts", 1),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/src/app.js", content, 6, 5),
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/src/app.js", content, 6, 4))
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/src/app.js", content, 11, 1))
    }

    @Test fun resolvesUrlSectionMapSourcesBesideSectionMapFile() {
        write("public/chunk/maps/chunk.ts")
        File(temporary.root, "public/chunk/bundle.js").writeText("//# sourceMappingURL=index.js.map\n")
        File(temporary.root, "public/chunk/index.js.map").writeText(
            """{"version":3,"sections":[{"offset":{"line":0,"column":0},"url":"maps/part.js.map"}]}"""
        )
        File(temporary.root, "public/chunk/maps/part.js.map").writeText(
            """{"version":3,"sources":["chunk.ts"],"mappings":"AAAA"}"""
        )
        val content = File(temporary.root, "public/chunk/bundle.js").readText()
        assertEquals(
            PreviewSourceNavigation.MappedOriginalPosition("public/chunk/maps/chunk.ts", 1),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/chunk/bundle.js", content, 1, 1),
        )
    }

    @Test fun refusesDuplicateOrMissingIndexSectionOffsets() {
        write("app.ts")
        File(temporary.root, "app.js").writeText("//# sourceMappingURL=app.js.map\n")
        val content = File(temporary.root, "app.js").readText()
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sections":[{"url":"app.js.map"}]}"""
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sections":[{"offset":{"line":0},"map":{"version":3,"sources":["app.ts"],"mappings":"AAAA"}}]}"""
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sections":[{"offset":{"column":0},"map":{"version":3,"sources":["app.ts"],"mappings":"AAAA"}}]}"""
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sections":[{"offset":{"line":0,"column":0},"map":{"version":3,"sources":["app.ts"],"mappings":"AAAA"}},{"offset":{"line":0,"column":0},"map":{"version":3,"sources":["app.ts"],"mappings":"AAAA"}}]}"""
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
    }

    @Test fun refusesNestedAndRemoteIndexMapsForMapping() {
        write("app.ts")
        File(temporary.root, "app.js").writeText("//# sourceMappingURL=app.js.map\n")
        File(temporary.root, "nested.js.map").writeText(
            """{"version":3,"sections":[{"map":{"version":3,"sources":["app.ts"],"mappings":""}}]}"""
        )
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sections":[{"offset":{"line":0,"column":0},"url":"nested.js.map"}]}"""
        )
        val content = File(temporary.root, "app.js").readText()
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        File(temporary.root, "app.js.map").writeText(
            """{"version":3,"sections":[{"offset":{"line":0,"column":0},"url":"https://cdn.example.test/s.js.map"}]}"""
        )
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
        File(temporary.root, "app.js.map").writeText("""{"version":3,"sections":[],"sources":["app.ts"]}""")
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", content, 1, 1))
    }

    @Test fun listingSourceMapCandidatesRemainsUnchanged() {
        write("public/src/app.js")
        write("public/src/app.ts")
        File(temporary.root, "public/src/app.js").writeText("console.log(1)\n//# sourceMappingURL=app.js.map\n")
        File(temporary.root, "public/src/app.js.map").writeText(
            """{"version":3,"sources":["app.ts"],"mappings":"@"}"""
        )
        val content = File(temporary.root, "public/src/app.js").readText()
        assertEquals(listOf("public/src/app.ts"), PreviewSourceNavigation.sourceMapCandidates(temporary.root, "public/src/app.js", content))
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "public/src/app.js", content, 1, 1))
    }

    @Test fun generatedOnlySegmentClearsEarlierMappingUntilNextMappedSegment() {
        write("app.ts")
        val generated = write("app.js", "//# sourceMappingURL=app.js.map\n")
        val boundary = encodeVLQ(5)
        val resumed = encodeVLQ(5) + encodeVLQ(0) + encodeVLQ(2) + encodeVLQ(0)
        write("app.js.map", """{"version":3,"sources":["app.ts"],"mappings":"AAAA,$boundary,$resumed"}""")
        val text = generated.readText()
        assertNotNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", text, 1, 5))
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", text, 1, 6))
        assertNull(PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", text, 1, 10))
        assertEquals(PreviewSourceNavigation.MappedOriginalPosition("app.ts", 3),
            PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", text, 1, 11))
    }

    @Test fun rejectsOverflowNegativeAndAmbiguousMappingDeltas() {
        assertNull(SourceMapV3Mapping.decodeVLQ("ggggggE", intArrayOf(0)))
        assertNull(SourceMapV3Mapping.decodeVLQ("gggggggA", intArrayOf(0)))
        write("app.ts")
        val generated = write("app.js", "//# sourceMappingURL=app.js.map\n")
        val file = write("app.js.map")
        val negativeOriginalColumn = "AAA" + encodeVLQ(-1)
        for (mapping in listOf("AAAA,AAAA", "AAAA,DAAA", negativeOriginalColumn, "AAAA,,IAAA", "AAAAC")) {
            file.writeText("""{"version":3,"sources":["app.ts"],"names":[],"mappings":"$mapping"}""")
            assertNull(mapping, PreviewSourceNavigation.mapGeneratedPosition(temporary.root, "app.js", generated.readText(), 1, 1))
        }
    }
}
