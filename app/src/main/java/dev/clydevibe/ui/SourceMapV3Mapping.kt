package dev.clydevibe.ui

import org.json.JSONObject
import java.io.File

/** Version-3 source map `mappings` decode and generated-position lookup. Internal to preview navigation. */
internal object SourceMapV3Mapping {
    private const val BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    data class MappedOriginal(val sourceRelative: String, val lineOneBased: Int)

    fun decodeVLQ(mappings: String, startIndex: IntArray): Int? {
        var result = 0
        var shift = 0
        var index = startIndex[0]
        var continuation = true
        while (continuation) {
            if (index >= mappings.length) return null
            val char = mappings[index++]
            val digit = BASE64.indexOf(char)
            if (digit < 0) return null
            continuation = digit and 32 != 0
            result += (digit and 31) shl shift
            shift += 5
            if (shift > 35) return null
        }
        startIndex[0] = index
        val negate = result and 1 != 0
        result = result ushr 1
        return if (negate) -result else result
    }

    fun lookupInRegularMap(
        map: JSONObject,
        mapRelative: String,
        root: File,
        generatedLine: Int,
        generatedColumn: Int,
        resolveSource: (JSONObject, String, Int, File) -> String?,
    ): MappedOriginal? {
        if (map.optInt("version", -1) != 3 || map.has("sections")) return null
        val mappings = map.optString("mappings", "")
        if (mappings.length > 512 * 1024) return null
        val match = findMapping(mappings, generatedLine, generatedColumn) ?: return null
        if (match.originalLine < 0 || match.originalLine > 1_000_000) return null
        val relative = resolveSource(map, mapRelative, match.sourceIndex, root) ?: return null
        return MappedOriginal(relative, match.originalLine + 1)
    }

    private data class MappingMatch(val sourceIndex: Int, val originalLine: Int)

    private fun segmentDelimiter(mappings: String, index: Int): Boolean =
        index >= mappings.length || mappings[index] == ',' || mappings[index] == ';'

    private fun parseSegment(
        mappings: String,
        cursor: IntArray,
        stateGeneratedColumn: IntArray,
        stateSourceIndex: IntArray,
        stateOriginalLine: IntArray,
        stateOriginalColumn: IntArray,
    ): Boolean? {
        if (segmentDelimiter(mappings, cursor[0])) return true
        val generatedDelta = decodeVLQ(mappings, cursor) ?: return null
        stateGeneratedColumn[0] += generatedDelta
        if (stateGeneratedColumn[0] < 0) return null
        if (segmentDelimiter(mappings, cursor[0])) return true
        val sourceDelta = decodeVLQ(mappings, cursor) ?: return null
        if (segmentDelimiter(mappings, cursor[0])) return null
        stateSourceIndex[0] += sourceDelta
        val originalLineDelta = decodeVLQ(mappings, cursor) ?: return null
        if (segmentDelimiter(mappings, cursor[0])) return null
        stateOriginalLine[0] += originalLineDelta
        val originalColumnDelta = decodeVLQ(mappings, cursor) ?: return null
        stateOriginalColumn[0] += originalColumnDelta
        if (!segmentDelimiter(mappings, cursor[0])) {
            decodeVLQ(mappings, cursor) ?: return null
            if (!segmentDelimiter(mappings, cursor[0])) return null
        }
        return false
    }

    private fun findMapping(mappings: String, generatedLine: Int, generatedColumn: Int): MappingMatch? {
        if (generatedLine < 0 || generatedColumn < 0) return null
        var index = 0
        var lineIndex = 0
        val stateGeneratedColumn = intArrayOf(0)
        val stateSourceIndex = intArrayOf(0)
        val stateOriginalLine = intArrayOf(0)
        val stateOriginalColumn = intArrayOf(0)
        var best: MappingMatch? = null
        var bestGeneratedColumn = Int.MIN_VALUE

        while (lineIndex <= generatedLine) {
            if (index < mappings.length && mappings[index] == ',') {
                index++
                continue
            }
            if (index < mappings.length && mappings[index] == ';') {
                index++
                lineIndex++
                stateGeneratedColumn[0] = 0
                continue
            }
            if (index >= mappings.length) return if (lineIndex < generatedLine) null else best
            val cursor = intArrayOf(index)
            when (val onlyGeneratedColumn = parseSegment(mappings, cursor, stateGeneratedColumn, stateSourceIndex, stateOriginalLine, stateOriginalColumn)) {
                null -> return null
                true -> Unit
                false -> if (lineIndex == generatedLine &&
                    stateGeneratedColumn[0] <= generatedColumn &&
                    stateGeneratedColumn[0] >= bestGeneratedColumn
                ) {
                    bestGeneratedColumn = stateGeneratedColumn[0]
                    best = MappingMatch(stateSourceIndex[0], stateOriginalLine[0])
                }
            }
            index = cursor[0]
        }
        return best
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