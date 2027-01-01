package dev.clydevibe.ui

import org.json.JSONObject
import java.io.File

/** Version-3 source map `mappings` decode and generated-position lookup. Internal to preview navigation. */
internal object SourceMapV3Mapping {
    private const val BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    data class MappedOriginal(val sourceRelative: String, val lineOneBased: Int, val columnOneBased: Int)

    fun decodeVLQ(mappings: String, startIndex: IntArray): Int? {
        var result = 0L
        var shift = 0
        var index = startIndex.getOrNull(0) ?: return null
        if (index < 0) return null
        while (true) {
            if (index >= mappings.length || shift > 30) return null
            val digit = BASE64.indexOf(mappings[index++])
            if (digit < 0) return null
            result = result or ((digit and 31).toLong() shl shift)
            if (digit and 32 == 0) break
            shift += 5
        }
        val magnitude = result ushr 1
        if (magnitude > Int.MAX_VALUE || (magnitude == 0L && result and 1L != 0L)) return null
        startIndex[0] = index
        return if (result and 1L != 0L) -magnitude.toInt() else magnitude.toInt()
    }

    fun lookupInRegularMap(
        map: JSONObject,
        mapRelative: String,
        root: File,
        generatedLine: Int,
        generatedColumn: Int,
        resolveSource: (JSONObject, String, Int, File) -> String?,
    ): MappedOriginal? {
        if (WorkflowExecutionEvidence.strictInt(map, "version") != 3 || map.has("sections")) return null
        val mappings = map.opt("mappings") as? String ?: return null
        if (mappings.length > 512 * 1024) return null
        val sources = map.optJSONArray("sources") ?: return null
        val names = map.optJSONArray("names")
        if (map.has("names") && names == null) return null
        val match = findMapping(mappings, generatedLine, generatedColumn, sources.length(), names?.length() ?: 0) ?: return null
        val relative = resolveSource(map, mapRelative, match.sourceIndex, root) ?: return null
        return MappedOriginal(relative, match.originalLine + 1, match.originalColumn + 1)
    }

    private data class MappingMatch(val sourceIndex: Int, val originalLine: Int, val originalColumn: Int)

    private fun segmentDelimiter(mappings: String, index: Int): Boolean =
        index >= mappings.length || mappings[index] == ',' || mappings[index] == ';'

    private fun addWithin(value: Int, delta: Int, maximum: Int): Int? =
        (value.toLong() + delta).takeIf { it in 0L..maximum.toLong() }?.toInt()

    /** Greatest lower bound applies to all segments, including generated-only (unmapped) spans. */
    private fun findMapping(mappings: String, generatedLine: Int, generatedColumn: Int,
                            sourceCount: Int, nameCount: Int): MappingMatch? {
        if (generatedLine < 0 || generatedColumn < 0 || sourceCount <= 0) return null
        var line = 0
        var generated = 0
        var source = 0
        var originalLine = 0
        var originalColumn = 0
        var name = 0
        var hasSegment = false
        var best: MappingMatch? = null
        val cursor = intArrayOf(0)
        while (cursor[0] < mappings.length && line <= generatedLine) {
            when (mappings[cursor[0]]) {
                ';' -> {
                    cursor[0]++
                    line++
                    generated = 0
                    hasSegment = false
                    continue
                }
                ',' -> return null // a comma is consumed only after a complete segment
            }
            val delta = decodeVLQ(mappings, cursor) ?: return null
            if (delta < 0 || (hasSegment && delta == 0)) return null
            generated = addWithin(generated, delta, Int.MAX_VALUE) ?: return null
            hasSegment = true
            var mapped: MappingMatch? = null
            if (!segmentDelimiter(mappings, cursor[0])) {
                source = addWithin(source, decodeVLQ(mappings, cursor) ?: return null, sourceCount - 1) ?: return null
                originalLine = addWithin(originalLine, decodeVLQ(mappings, cursor) ?: return null, 1_000_000) ?: return null
                originalColumn = addWithin(originalColumn, decodeVLQ(mappings, cursor) ?: return null, 1_000_000) ?: return null
                if (!segmentDelimiter(mappings, cursor[0])) {
                    name = addWithin(name, decodeVLQ(mappings, cursor) ?: return null, nameCount - 1) ?: return null
                    if (!segmentDelimiter(mappings, cursor[0])) return null
                }
                mapped = MappingMatch(source, originalLine, originalColumn)
            }
            if (line == generatedLine && generated <= generatedColumn) best = mapped
            if (cursor[0] < mappings.length && mappings[cursor[0]] == ',') {
                cursor[0]++
                if (segmentDelimiter(mappings, cursor[0])) return null
            }
        }
        return if (line < generatedLine) null else best
    }

    data class SectionOffset(val line: Int, val column: Int)

    data class IndexSection(val offset: SectionOffset, val map: JSONObject, val mapRelative: String)

    fun selectIndexSection(sections: List<IndexSection>, generatedLine: Int, generatedColumn: Int): IndexSection? {
        if (indexSectionsHaveDuplicateOffsets(sections)) return null
        var chosen: IndexSection? = null
        for (entry in sections) {
            val offset = entry.offset
            if (offset.line > generatedLine) continue
            if (offset.line == generatedLine && offset.column > generatedColumn) continue
            val current = chosen?.offset
            if (current == null ||
                offset.line > current.line ||
                (offset.line == current.line && offset.column > current.column)
            ) {
                chosen = entry
            }
        }
        return chosen
    }

    fun sectionLookupCoordinates(
        offset: SectionOffset,
        generatedLine: Int,
        generatedColumn: Int,
    ): Pair<Int, Int>? {
        val relativeLine = generatedLine - offset.line
        if (relativeLine < 0) return null
        val relativeColumn = if (generatedLine == offset.line) generatedColumn - offset.column else generatedColumn
        if (relativeColumn < 0) return null
        return relativeLine to relativeColumn
    }

    fun indexSectionsHaveDuplicateOffsets(sections: List<IndexSection>): Boolean {
        val seen = hashSetOf<Pair<Int, Int>>()
        for (section in sections) {
            val key = section.offset.line to section.offset.column
            if (!seen.add(key)) return true
        }
        return false
    }
}
