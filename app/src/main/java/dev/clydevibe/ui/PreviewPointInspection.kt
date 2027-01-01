package dev.clydevibe.ui

import org.json.JSONObject
import java.io.File

/**
 * Maps a rendered preview element id to one local HTML line only when the preview URL,
 * source candidate, and id attribute are all uniquely determined. Does not map every pixel,
 * dynamic route, or generated page.
 */
object PreviewPointInspection {
    private val safeElementId = Regex("^[A-Za-z][A-Za-z0-9_.:-]{0,127}$")
    private val safeTagName = Regex("^[A-Za-z][A-Za-z0-9:-]{0,31}$")
    private const val maxBytes = 512 * 1024
    private const val maxCssPx = 1_000_000.0

    data class MappedElementId(val sourceRelative: String, val line: Int)

    data class ViewportElementBounds(
        val left: Double,
        val top: Double,
        val width: Double,
        val height: Double,
    )

    /** Parses hit-element bounds from one preview-point JSON object. Display evidence only; not source mapping. */
    fun parseHitElementViewportBounds(inspection: JSONObject?): ViewportElementBounds? {
        val bounds = inspection?.optJSONObject("bounds") ?: return null
        return parseBoundsObject(bounds)
    }

    internal fun parseBoundsObject(bounds: JSONObject): ViewportElementBounds? =
        validateViewportBounds(
            (bounds.opt("left") as? Number)?.toDouble() ?: Double.NaN,
            (bounds.opt("top") as? Number)?.toDouble() ?: Double.NaN,
            (bounds.opt("width") as? Number)?.toDouble() ?: Double.NaN,
            (bounds.opt("height") as? Number)?.toDouble() ?: Double.NaN,
        )

    internal fun validateViewportBounds(
        left: Double,
        top: Double,
        width: Double,
        height: Double,
    ): ViewportElementBounds? {
        if (!left.isFinite() || !top.isFinite() || !width.isFinite() || !height.isFinite()) return null
        if (width < 0.0 || height < 0.0) return null
        if (left < -maxCssPx || left > maxCssPx || top < -maxCssPx || top > maxCssPx) return null
        if (width > maxCssPx || height > maxCssPx) return null
        return ViewportElementBounds(left, top, width, height)
    }

    fun mapElementId(
        root: File,
        currentUrl: String,
        elementId: String,
        tagName: String,
    ): MappedElementId? {
        if (!safeElementId.matches(elementId) || !safeTagName.matches(tagName)) return null
        val candidates = PreviewSourceNavigation.candidates(root, currentUrl)
        if (candidates.size != 1) return null
        val relative = candidates.single()
        val file = PreviewSourceNavigation.resolve(root, relative) ?: return null
        if (file.extension.lowercase() !in setOf("html", "htm")) return null
        if (file.length() > maxBytes) return null
        val html = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        if (html.length > maxBytes) return null
        val (count, line) = countExactIdAttributes(html, elementId, tagName.lowercase())
        if (count != 1 || line == null) return null
        return MappedElementId(relative, line)
    }

    /** Conservative HTML scan: skips comments and raw script/style-like element text. */
    internal fun countExactIdAttributes(html: String, elementId: String, expectedTag: String): Pair<Int, Int?> {
        var count = 0
        var firstLine: Int? = null
        var cursor = 0
        fun lineAt(position: Int): Int = html.substring(0, position).count { it == '\n' } + 1

        while (cursor < html.length) {
            val open = html.indexOf('<', cursor)
            if (open < 0) break
            if (html.startsWith("<!--", open)) {
                val end = html.indexOf("-->", open + 4)
                if (end < 0) break
                cursor = end + 3
                continue
            }
            var i = open + 1
            if (i >= html.length || html[i] == '/' || html[i] == '!' || html[i] == '?') {
                cursor = i + 1
                continue
            }
            val nameStart = i
            while (i < html.length && (html[i].isLetterOrDigit() || html[i] == '-' || html[i] == ':')) i++
            if (i == nameStart) {
                cursor = open + 1
                continue
            }
            val tag = html.substring(nameStart, i).lowercase()
            var rawEnd = i
            var foundEnd = false
            while (rawEnd < html.length) {
                val c = html[rawEnd]
                if (c == '>') {
                    rawEnd++
                    foundEnd = true
                    break
                }
                if (c.isWhitespace() || c == '/') {
                    rawEnd++
                    continue
                }
                val attrStart = rawEnd
                while (rawEnd < html.length && !html[rawEnd].isWhitespace() && html[rawEnd] != '=' &&
                    html[rawEnd] != '>' && html[rawEnd] != '/'
                ) {
                    rawEnd++
                }
                if (rawEnd == attrStart) {
                    rawEnd++
                    continue
                }
                val attr = html.substring(attrStart, rawEnd).lowercase()
                while (rawEnd < html.length && html[rawEnd].isWhitespace()) rawEnd++
                if (rawEnd >= html.length || html[rawEnd] != '=') continue
                rawEnd++
                while (rawEnd < html.length && html[rawEnd].isWhitespace()) rawEnd++
                if (rawEnd >= html.length) break
                val quote = html[rawEnd].takeIf { it == '"' || it == '\'' }
                val value: String
                if (quote != null) {
                    val valueStart = ++rawEnd
                    while (rawEnd < html.length && html[rawEnd] != quote) rawEnd++
                    value = html.substring(valueStart, rawEnd)
                    if (rawEnd < html.length) rawEnd++
                } else {
                    val valueStart = rawEnd
                    while (rawEnd < html.length && !html[rawEnd].isWhitespace() && html[rawEnd] != '>') rawEnd++
                    value = html.substring(valueStart, rawEnd)
                }
                if (attr == "id" && value == elementId) {
                    count++
                    if (firstLine == null && tag == expectedTag) firstLine = lineAt(open)
                }
            }
            cursor = rawEnd.coerceAtLeast(open + 1)
            if (foundEnd && tag in setOf("script", "style", "textarea", "title", "xmp", "iframe", "noembed", "noframes")) {
                val close = Regex("</${Regex.escape(tag)}(?=[\\s/>])", RegexOption.IGNORE_CASE).find(html, cursor)
                if (close == null) break
                val closeEnd = html.indexOf('>', close.range.first)
                if (closeEnd < 0) break
                cursor = closeEnd + 1
            }
        }
        return count to firstLine
    }
}