package dev.clydevibe.ui

import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLDecoder

/** Existing local file and bounded route candidates; never claim rendered preview mapping. */
internal object PreviewSourceNavigation {
    private val textExtensions = setOf("html", "htm", "css", "js", "jsx", "ts", "tsx", "vue", "svelte", "json", "md", "svg")
    private val routeExtensions = listOf("tsx", "ts", "jsx", "js")
    private val routeRoots = listOf(emptyList(), listOf("public"), listOf("pages"), listOf("src", "pages"), listOf("app"), listOf("src", "app"))
    private val dynamicSegment = Regex("[0-9]{1,18}|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val parameterName = Regex("\\[[A-Za-z_][A-Za-z0-9_]{0,40}]")
    private val mappedExtensions = setOf("css", "js", "jsx", "ts", "tsx")
    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private val mappingComment = Regex(
        """(?:(?://|/\*)[#@]\s*sourceMappingURL=([^\s*]+)\s*(?:\*/)?)\s*$"""
    )

    /** Read actual opening-tag attributes, skipping comments and raw script/style text. */
    private fun htmlAssetReferences(html: String): Sequence<String> = sequence {
        var cursor = 0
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
            if (i == nameStart) { cursor = open + 1; continue }
            val tag = html.substring(nameStart, i).lowercase()
            var rawEnd = i
            var foundEnd = false
            var assetValue: String? = null
            while (rawEnd < html.length) {
                val c = html[rawEnd]
                if (c == '>') { rawEnd++; foundEnd = true; break }
                if (c.isWhitespace() || c == '/') { rawEnd++; continue }
                val attrStart = rawEnd
                while (rawEnd < html.length && !html[rawEnd].isWhitespace() && html[rawEnd] != '=' && html[rawEnd] != '>' && html[rawEnd] != '/') rawEnd++
                if (rawEnd == attrStart) { rawEnd++; continue }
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
                val isAssetAttribute = (tag == "link" && attr == "href") ||
                    (tag in setOf("script", "img", "source") && attr == "src")
                if (isAssetAttribute && assetValue == null) assetValue = value
            }
            if (foundEnd) assetValue?.let { yield(it) }
            cursor = rawEnd.coerceAtLeast(open + 1)
            if (foundEnd && tag in setOf("script", "style", "textarea", "title", "xmp", "iframe", "noembed", "noframes")) {
                val close = Regex("</${Regex.escape(tag)}(?=[\\s/>])", RegexOption.IGNORE_CASE).find(html, cursor)
                if (close == null) break
                val closeEnd = html.indexOf('>', close.range.first)
                if (closeEnd < 0) break
                cursor = closeEnd + 1
            }
        }
    }

    private fun validSegment(segment: String): Boolean = segment.isNotEmpty() && segment.length <= 200 &&
        segment != "." && segment != ".." && !segment.startsWith(".") &&
        segment.none { it == '/' || it == '\\' || it.isISOControl() || it == '\uFFFD' ||
            Character.getType(it) == Character.FORMAT.toInt() }

    fun candidates(root: File, currentUrl: String): List<String> = runCatching {
        val uri = URI(currentUrl)
        if (uri.scheme !in setOf("http", "https") || uri.host?.lowercase() !in setOf("localhost", "127.0.0.1") ||
            uri.userInfo != null || uri.port == 0 || uri.port > 65535) return emptyList()
        val rawPath = uri.rawPath.orEmpty()
        if (rawPath.length > 2048 || Regex("%(?:2f|5c|25)", RegexOption.IGNORE_CASE).containsMatchIn(rawPath)) return emptyList()
        val path = uri.path.orEmpty()
        if (!path.startsWith("/") && path.isNotEmpty()) return emptyList()
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.size > 24 || segments.any { it == "." || it == ".." || it.startsWith(".") ||
                it.any { ch -> ch.isISOControl() || ch == '\\' || Character.getType(ch) == Character.FORMAT.toInt() } }) return emptyList()
        val relative = segments.joinToString("/")
        val leaf = segments.lastOrNull().orEmpty()
        val choices = linkedSetOf<String>()
        if (leaf.substringAfterLast('.', "").lowercase() in textExtensions) {
            choices += relative
            choices += "public/$relative"
        } else if (leaf.isEmpty() || !leaf.contains('.')) {
            val base = relative.takeIf { it.isNotEmpty() }?.plus("/").orEmpty()
            choices += "${base}index.html"
            choices += "public/${base}index.html"
        }
        val direct = choices.filter { resolve(root, it) != null }
        if (direct.isNotEmpty() || leaf.contains('.')) direct
        else routeCandidates(root, segments)
    }.getOrDefault(emptyList())

    /**
     * Existing files for an extensionless preview path. A single numeric or UUID segment may match
     * exactly one `[param]` file or directory. This does not map rendered pages or framework routers.
     */
    private fun routeCandidates(root: File, segments: List<String>): List<String> {
        val exact = routeFiles(root, segments)
        if (exact.isNotEmpty()) return exact
        val dynamic = segments.withIndex().filter { (_, segment) -> dynamicSegment.matches(segment) }
        if (dynamic.size != 1) return emptyList()
        val index = dynamic.single().index
        val parent = segments.take(index)
        val names = linkedSetOf<String>()
        for (prefix in routeRoots) {
            val directory = confinedDirectory(root, (prefix + parent).joinToString("/")) ?: continue
            val children = directory.listFiles() ?: continue
            if (children.size > 400) return emptyList()
            children.forEach { child ->
                if (java.nio.file.Files.isSymbolicLink(child.toPath())) return@forEach
                val name = child.name
                val bare = name.substringBeforeLast('.', name)
                if (parameterName.matches(bare) && (child.isDirectory || child.isFile)) names += bare
            }
        }
        val parameter = names.singleOrNull() ?: return emptyList()
        return routeFiles(root, segments.toMutableList().also { it[index] = parameter })
    }

    private fun routeFiles(root: File, segments: List<String>): List<String> {
        if (segments.isEmpty() || segments.size > 24) return emptyList()
        val relative = segments.joinToString("/")
        val choices = linkedSetOf<String>()
        choices += "$relative.html"
        choices += "$relative.htm"
        choices += "public/$relative.html"
        choices += "public/$relative.htm"
        choices += "$relative/index.html"
        choices += "public/$relative/index.html"
        for (extension in routeExtensions) {
            choices += "pages/$relative.$extension"
            choices += "src/pages/$relative.$extension"
            choices += "app/$relative/page.$extension"
            choices += "src/app/$relative/page.$extension"
        }
        return choices.filter { resolve(root, it) != null }.take(8)
    }

    private fun confinedDirectory(root: File, relative: String): File? = runCatching {
        val base = root.canonicalFile
        val target = if (relative.isEmpty()) base else File(base, relative)
        if (!target.isDirectory || java.nio.file.Files.isSymbolicLink(target.toPath())) return null
        val canonical = target.canonicalFile
        if (canonical != base && !canonical.path.startsWith(base.path + File.separator)) return null
        canonical
    }.getOrNull()

    /** Existing local text files referenced by an HTML source; ignores remote and unsafe URLs. */
    fun linkedCandidates(root: File, sourceRelative: String, html: String): List<String> {
        if (html.length > 512 * 1024) return emptyList()
        val sourceSegments = sourceRelative.split('/')
        if (sourceSegments.isEmpty() || sourceSegments.size > 24 || sourceSegments.any { !validSegment(it) }) return emptyList()
        if (sourceSegments.last().substringAfterLast('.', "").lowercase() !in setOf("html", "htm")) return emptyList()
        val baseSegments = sourceSegments.dropLast(1)
        val choices = linkedSetOf<String>()
        var references = 0
        for (rawReference in htmlAssetReferences(html)) {
            if (references++ >= 200 || choices.size >= 40) break
            val raw = rawReference.trim()
            if (raw.isEmpty() || raw.length > 1024 || raw.startsWith("//") || raw.contains('\\')) continue
            val pathOnly = raw.substringBefore('#').substringBefore('?')
            if (pathOnly.isEmpty() || scheme.containsMatchIn(pathOnly) ||
                Regex("%(?:2f|5c|25|00)", RegexOption.IGNORE_CASE).containsMatchIn(pathOnly)) continue
            if (pathOnly.any { it.isISOControl() || it == '<' || it == '>' || Character.getType(it) == Character.FORMAT.toInt() }) continue
            val decoded = runCatching { URLDecoder.decode(pathOnly.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: continue
            if (decoded.contains('\\') || decoded.any { it.isISOControl() || it == '\uFFFD' || Character.getType(it) == Character.FORMAT.toInt() }) continue
            val parts = decoded.split('/').filter { it.isNotEmpty() }
            if (parts.isEmpty() || parts.size > 24 || parts.any { !validSegment(it) }) continue
            val joined = parts.joinToString("/")
            val paths = if (decoded.startsWith("/")) listOf("public/$joined", joined)
            else listOf((baseSegments + parts).joinToString("/"), joined, "public/$joined")
            for (candidate in paths.distinct()) {
                if (choices.size >= 40) break
                val file = resolve(root, candidate) ?: continue
                if (file.extension.lowercase() in textExtensions) {
                    choices += candidate
                    break
                }
            }
        }
        return choices.toList()
    }

    /** Existing local text assets referenced by a CSS source; ignores remote, data and unsafe URLs. */
    fun linkedCssCandidates(root: File, sourceRelative: String, css: String): List<String> {
        if (css.length > 512 * 1024) return emptyList()
        val sourceSegments = sourceRelative.split('/')
        if (sourceSegments.isEmpty() || sourceSegments.size > 24 || sourceSegments.any { !validSegment(it) } ||
            sourceSegments.last().substringAfterLast('.', "").lowercase() != "css") return emptyList()
        val baseSegments = sourceSegments.dropLast(1)
        val rawReferences = cssReferences(css)
        val choices = linkedSetOf<String>()
        var references = 0
        for (raw in rawReferences) {
            if (references++ >= 200 || choices.size >= 40) break
            if (raw.length > 1024 || raw.startsWith("//") || raw.contains('\\')) continue
            val pathOnly = raw.substringBefore('#').substringBefore('?')
            if (pathOnly.isEmpty() || scheme.containsMatchIn(pathOnly) || pathOnly.startsWith("data:", ignoreCase = true) ||
                Regex("%(?:2f|5c|25|00)", RegexOption.IGNORE_CASE).containsMatchIn(pathOnly)) continue
            if (pathOnly.any { it.isISOControl() || it == '<' || it == '>' || Character.getType(it) == Character.FORMAT.toInt() }) continue
            val decoded = runCatching { URLDecoder.decode(pathOnly.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: continue
            if (decoded.contains('\\') || decoded.any { it.isISOControl() || it == '\uFFFD' || Character.getType(it) == Character.FORMAT.toInt() }) continue
            val parts = decoded.split('/').filter { it.isNotEmpty() }
            if (parts.isEmpty() || parts.size > 24 || parts.any { !validSegment(it) }) continue
            val joined = parts.joinToString("/")
            val paths = if (decoded.startsWith("/")) listOf("public/$joined", joined)
            else listOf((baseSegments + parts).joinToString("/"), joined, "public/$joined")
            for (candidate in paths.distinct()) {
                if (choices.size >= 40) break
                val file = resolve(root, candidate) ?: continue
                if (file.extension.lowercase() in textExtensions) {
                    choices += candidate
                    break
                }
            }
        }
        return choices.toList()
    }

    /** Conservative CSS token scan. Escaped names/URLs are deliberately not resolved. */
    private fun cssReferences(css: String): List<String> {
        val refs = mutableListOf<String>()
        var i = 0
        fun isName(c: Char) = c.isLetterOrDigit() || c == '_' || c == '-' || c.code >= 128
        fun isSpace(c: Char) = c in " \t\r\n\u000c"
        fun skipEscape() {
            i++ // backslash
            if (i >= css.length) return
            var digits = 0
            while (i < css.length && digits < 6 && css[i].digitToIntOrNull(16) != null) {
                i++
                digits++
            }
            if (digits == 0) {
                if (css[i++] == '\r' && css.getOrNull(i) == '\n') i++
            } else if (i < css.length && isSpace(css[i])) {
                if (css[i++] == '\r' && css.getOrNull(i) == '\n') i++
            }
        }
        fun skipTrivia(): Boolean {
            while (i < css.length) {
                if (isSpace(css[i])) i++
                else if (css.startsWith("/*", i)) {
                    val end = css.indexOf("*/", i + 2)
                    if (end < 0) return false
                    i = end + 2
                } else break
            }
            return true
        }
        fun readQuoted(): String? {
            val quote = css[i++]
            val start = i
            var escaped = false
            while (i < css.length) {
                val c = css[i]
                if (c == quote) {
                    val value = if (!escaped && i - start <= 1024) css.substring(start, i) else null
                    i++
                    return value
                }
                if (c == '\\') {
                    escaped = true
                    skipEscape()
                } else if (c == '\r' || c == '\n' || c == '\u000c') {
                    i++
                    return null
                } else i++
            }
            return null
        }
        fun readName(): String {
            val start = i
            while (i < css.length) {
                if (isName(css[i])) i++
                else if (css[i] == '\\') skipEscape()
                else break
            }
            return if (i - start <= 7) css.substring(start, i) else ""
        }
        fun remember(value: String?) {
            if (!value.isNullOrEmpty()) refs += value
        }

        while (i < css.length && refs.size < 200) {
            if (!skipTrivia()) return emptyList()
            if (i == css.length) break
            when (css[i]) {
                '\'', '"' -> readQuoted()
                '#' -> {
                    i++
                    readName()
                }
                '@' -> {
                    i++
                    val name = readName()
                    if (name.equals("import", ignoreCase = true)) {
                        if (!skipTrivia()) return emptyList()
                        if (css.getOrNull(i) == '\'' || css.getOrNull(i) == '"') remember(readQuoted())
                    }
                }
                else -> {
                    if (!isName(css[i]) && css[i] != '\\') {
                        i++
                        continue
                    }
                    val name = readName()
                    if (!name.equals("url", ignoreCase = true) || css.getOrNull(i) != '(') continue
                    i++
                    // CSS url tokens allow leading/trailing whitespace, but not internal comments.
                    while (i < css.length && isSpace(css[i])) i++
                    val quoted = css.getOrNull(i) == '\'' || css.getOrNull(i) == '"'
                    val raw = if (quoted) readQuoted() else {
                        val start = i
                        var valid = true
                        while (i < css.length && css[i] != ')' && !isSpace(css[i])) {
                            if (css[i] == '\\') {
                                valid = false
                                skipEscape()
                            } else {
                                if (css[i] in "'\"(" || css[i].isISOControl() || css.startsWith("/*", i)) valid = false
                                i++
                            }
                        }
                        if (valid && i - start <= 1024) css.substring(start, i) else null
                    }
                    while (i < css.length && isSpace(css[i])) i++
                    if (css.getOrNull(i) == ')') {
                        i++
                        remember(raw)
                    } else {
                        // Consume the malformed token without treating its contents as more references.
                        while (i < css.length && css[i] != ')') {
                            if (css[i] == '\\') skipEscape()
                            else if (css[i] == '\'' || css[i] == '"') readQuoted()
                            else i++
                        }
                        if (i < css.length) i++
                    }
                }
            }
        }
        return refs
    }

    /**
     * Existing local text files named by a local source map for a JS/CSS/TS source.
     * Does not map a preview coordinate to a source line, and does not execute scripts.
     * Remote maps, inline data maps, unsafe paths, and malformed index maps are refused.
     * Bounded version-3 index maps list existing originals from embedded or local section maps.
     */
    fun sourceMapCandidates(root: File, sourceRelative: String, content: String): List<String> {
        if (content.length > 512 * 1024) return emptyList()
        val sourceSegments = sourceRelative.split('/')
        if (sourceSegments.isEmpty() || sourceSegments.size > 24 || sourceSegments.any { !validSegment(it) }) return emptyList()
        if (sourceSegments.last().substringAfterLast('.', "").lowercase() !in mappedExtensions) return emptyList()
        val tail = content.trimEnd().takeLast(1024)
        val mapReference = mappingComment.find(tail)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (mapReference.isEmpty() || mapReference.length > 1024 || mapReference.startsWith("//") ||
            mapReference.startsWith("data:", ignoreCase = true) || scheme.containsMatchIn(mapReference) ||
            mapReference.contains('\\')) return emptyList()
        val mapRelative = resolveLocalPath(sourceSegments.dropLast(1), mapReference, allowAbsolute = true) ?: return emptyList()
        val mapFile = resolveMap(root, mapRelative) ?: return emptyList()
        val mapText = runCatching { BoundedCaptureEvidence.read(mapFile, 512L * 1024) }.getOrNull() ?: return emptyList()
        if (mapText.length > 512 * 1024) return emptyList()
        val map = runCatching { JSONObject(mapText) }.getOrNull() ?: return emptyList()
        if (WorkflowExecutionEvidence.strictInt(map, "version") != 3) return emptyList()
        val choices = linkedSetOf<String>()
        val scanBudget = intArrayOf(0)
        if (map.has("sections")) {
            if (map.has("sources")) return emptyList()
            val sections = map.optJSONArray("sections") ?: return emptyList()
            if (sections.length() == 0 || sections.length() > 40) return emptyList()
            val indexBase = mapRelative.split('/').dropLast(1)
            for (sectionIndex in 0 until sections.length()) {
                val section = sections.optJSONObject(sectionIndex) ?: return emptyList()
                val hasMap = section.has("map")
                val hasUrl = section.has("url")
                if (hasMap == hasUrl) return emptyList()
                val (sectionMap, sectionMapRelative) = if (hasMap) {
                    val embedded = section.optJSONObject("map") ?: return emptyList()
                    embedded to mapRelative
                } else {
                    val urlRaw = section.optString("url", "")
                    if (urlRaw.isEmpty()) return emptyList()
                    val sectionRelative = resolveLocalPath(indexBase, urlRaw, allowAbsolute = false) ?: return emptyList()
                    val sectionFile = resolveMap(root, sectionRelative) ?: return emptyList()
                    val sectionText = runCatching { BoundedCaptureEvidence.read(sectionFile, 512L * 1024) }.getOrNull() ?: return emptyList()
                    if (sectionText.length > 512 * 1024) return emptyList()
                    val parsed = runCatching { JSONObject(sectionText) }.getOrNull() ?: return emptyList()
                    parsed to sectionRelative
                }
                if (!collectSourcesFromRegularMap(root, sectionMap, sectionMapRelative, choices, scanBudget)) {
                    return emptyList()
                }
            }
            return choices.toList()
        }
        if (!collectSourcesFromRegularMap(root, map, mapRelative, choices, scanBudget)) return emptyList()
        return choices.toList()
    }

    private fun collectSourcesFromRegularMap(
        root: File,
        map: JSONObject,
        mapRelative: String,
        choices: LinkedHashSet<String>,
        sourcesScanned: IntArray,
    ): Boolean {
        if (WorkflowExecutionEvidence.strictInt(map, "version") != 3 || map.has("sections")) return false
        val sources = map.optJSONArray("sources") ?: return false
        val sourceRoot = map.optString("sourceRoot", "")
        val mapBase = mapRelative.split('/').dropLast(1)
        val rootSegments = when {
            sourceRoot.isEmpty() -> emptyList()
            sourceRoot.length > 1024 || sourceRoot.startsWith("//") || scheme.containsMatchIn(sourceRoot) ||
                sourceRoot.contains('\\') || sourceRoot.startsWith("/") -> return false
            else -> resolveRelativeSegments(emptyList(), sourceRoot) ?: return false
        }
        val remaining = 200 - sourcesScanned[0]
        if (remaining <= 0) return true
        val limit = minOf(sources.length(), remaining)
        for (index in 0 until limit) {
            sourcesScanned[0]++
            if (choices.size >= 40) break
            val raw = sources.optString(index, "")
            if (raw.isEmpty() || raw.length > 1024 || raw.startsWith("//") || scheme.containsMatchIn(raw) ||
                raw.contains('\\') || raw.any { it.isISOControl() }) continue
            val joinedRoot = if (raw.startsWith("/")) {
                resolveLocalPath(emptyList(), raw, allowAbsolute = true)
            } else {
                val sourceParts = resolveRelativeSegments(emptyList(), raw) ?: continue
                val combined = mapBase + rootSegments + sourceParts
                if (combined.size > 24 || combined.any { !validSegment(it) }) null
                else combined.joinToString("/")
            } ?: continue
            val file = resolve(root, joinedRoot) ?: resolve(root, "public/$joinedRoot") ?: continue
            val relative = runCatching { file.relativeTo(root.canonicalFile).invariantSeparatorsPath }.getOrNull()
            if (!relative.isNullOrEmpty()) choices += relative
        }
        return true
    }

    fun mappedExtensions(): Set<String> = mappedExtensions

    private fun resolveLocalPath(baseSegments: List<String>, raw: String, allowAbsolute: Boolean): String? {
        val pathOnly = raw.substringBefore('#').substringBefore('?').trim()
        if (pathOnly.isEmpty() || pathOnly.length > 1024 || pathOnly.startsWith("//") || pathOnly.contains('\\') ||
            scheme.containsMatchIn(pathOnly) ||
            Regex("%(?:2f|5c|25|00)", RegexOption.IGNORE_CASE).containsMatchIn(pathOnly)) return null
        if (pathOnly.any { it.isISOControl() || it == '<' || it == '>' || Character.getType(it) == Character.FORMAT.toInt() }) return null
        val decoded = runCatching { URLDecoder.decode(pathOnly.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return null
        if (decoded.contains('\\') || decoded.any { it.isISOControl() || it == '\uFFFD' || Character.getType(it) == Character.FORMAT.toInt() }) return null
        if (decoded.startsWith("/")) {
            if (!allowAbsolute) return null
            val parts = decoded.split('/').filter { it.isNotEmpty() }
            if (parts.isEmpty() || parts.size > 24 || parts.any { !validSegment(it) }) return null
            return parts.joinToString("/")
        }
        val parts = resolveRelativeSegments(baseSegments, decoded) ?: return null
        return parts.joinToString("/")
    }

    private fun resolveRelativeSegments(baseSegments: List<String>, raw: String): List<String>? {
        val parts = baseSegments.toMutableList()
        for (segment in raw.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> continue
                segment == ".." -> {
                    if (parts.isEmpty()) return null
                    parts.removeAt(parts.lastIndex)
                }
                !validSegment(segment) -> return null
                else -> parts += segment
            }
        }
        return parts.takeIf { it.isNotEmpty() && it.size <= 24 }
    }

    private fun resolveMap(root: File, relative: String): File? {
        val entry = ProjectIntelligence.MapEntry(relative, "Preview source map", relative)
        return ProjectIntelligence.resolveMapFile(root, entry)?.takeIf {
            it.extension.lowercase() in setOf("map", "json") && it.length() <= 512 * 1024
        }
    }

    fun resolve(root: File, relative: String): File? {
        val entry = ProjectIntelligence.MapEntry(relative, "Preview source candidate", relative)
        return ProjectIntelligence.resolveMapFile(root, entry)?.takeIf {
            it.extension.lowercase() in textExtensions && it.length() <= 512 * 1024
        }
    }

    data class MappedOriginalPosition(val sourceRelative: String, val line: Int, val column: Int = 1)

    /**
     * Maps a 1-based generated line/column through a trailing local version-3 source map.
     * Does not map rendered preview pixels or dynamic routes. Fails closed on malformed maps.
     */
    fun mapGeneratedPosition(
        root: File,
        sourceRelative: String,
        content: String,
        generatedLineOneBased: Int,
        generatedColumnOneBased: Int,
    ): MappedOriginalPosition? {
        if (generatedLineOneBased !in 1..1_000_000 || generatedColumnOneBased !in 1..1_000_000) return null
        val generatedLine = generatedLineOneBased - 1
        val generatedColumn = generatedColumnOneBased - 1
        val loaded = loadTrailingSourceMap(root, sourceRelative, content) ?: return null
        return mapInLoadedContext(root, loaded, generatedLine, generatedColumn)
    }

    /** True when [sourceRelative] has a local trailing version-3 map that can be loaded for mapping. */
    fun hasUsableLocalSourceMap(root: File, sourceRelative: String, content: String): Boolean =
        loadTrailingSourceMap(root, sourceRelative, content) != null

    private data class LoadedSourceMap(val map: JSONObject, val mapRelative: String)

    private fun loadTrailingSourceMap(root: File, sourceRelative: String, content: String): LoadedSourceMap? {
        if (content.length > 512 * 1024) return null
        val sourceSegments = sourceRelative.split('/')
        if (sourceSegments.isEmpty() || sourceSegments.size > 24 || sourceSegments.any { !validSegment(it) }) return null
        if (sourceSegments.last().substringAfterLast('.', "").lowercase() !in mappedExtensions) return null
        val tail = content.trimEnd().takeLast(1024)
        val mapReference = mappingComment.find(tail)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (mapReference.isEmpty() || mapReference.length > 1024 || mapReference.startsWith("//") ||
            mapReference.startsWith("data:", ignoreCase = true) || scheme.containsMatchIn(mapReference) ||
            mapReference.contains('\\')) return null
        val mapRelative = resolveLocalPath(sourceSegments.dropLast(1), mapReference, allowAbsolute = true) ?: return null
        val mapFile = resolveMap(root, mapRelative) ?: return null
        val mapText = runCatching { BoundedCaptureEvidence.read(mapFile, 512L * 1024) }.getOrNull() ?: return null
        if (mapText.length > 512 * 1024) return null
        val map = runCatching { JSONObject(mapText) }.getOrNull() ?: return null
        if (WorkflowExecutionEvidence.strictInt(map, "version") != 3) return null
        return LoadedSourceMap(map, mapRelative)
    }

    private fun mapInLoadedContext(
        root: File,
        loaded: LoadedSourceMap,
        generatedLine: Int,
        generatedColumn: Int,
    ): MappedOriginalPosition? {
        val map = loaded.map
        if (map.has("sections")) {
            if (map.has("sources")) return null
            val sections = map.optJSONArray("sections") ?: return null
            if (sections.length() == 0 || sections.length() > 40) return null
            val indexBase = loaded.mapRelative.split('/').dropLast(1)
            val parsed = mutableListOf<SourceMapV3Mapping.IndexSection>()
            for (sectionIndex in 0 until sections.length()) {
                val section = sections.optJSONObject(sectionIndex) ?: return null
                val hasMap = section.has("map")
                val hasUrl = section.has("url")
                if (hasMap == hasUrl) return null
                if (!section.has("offset")) return null
                val offsetJson = section.optJSONObject("offset") ?: return null
                if (!offsetJson.has("line") || !offsetJson.has("column")) return null
                val offsetLine = jsonWholeInt(offsetJson, "line") ?: return null
                val offsetColumn = jsonWholeInt(offsetJson, "column") ?: return null
                if (offsetLine < 0 || offsetColumn < 0 || offsetLine > 1_000_000 || offsetColumn > 1_000_000) return null
                val sectionMapRelative = if (hasMap) {
                    loaded.mapRelative
                } else {
                    val urlRaw = section.optString("url", "")
                    if (urlRaw.isEmpty()) return null
                    resolveLocalPath(indexBase, urlRaw, allowAbsolute = false) ?: return null
                }
                val sectionMap = if (hasMap) {
                    section.optJSONObject("map") ?: return null
                } else {
                    val sectionFile = resolveMap(root, sectionMapRelative) ?: return null
                    val sectionText = runCatching { BoundedCaptureEvidence.read(sectionFile, 512L * 1024) }.getOrNull() ?: return null
                    if (sectionText.length > 512 * 1024) return null
                    runCatching { JSONObject(sectionText) }.getOrNull() ?: return null
                }
                if (WorkflowExecutionEvidence.strictInt(sectionMap, "version") != 3 || sectionMap.has("sections")) return null
                parsed += SourceMapV3Mapping.IndexSection(
                    SourceMapV3Mapping.SectionOffset(offsetLine, offsetColumn),
                    sectionMap,
                    sectionMapRelative,
                )
            }
            val chosen = SourceMapV3Mapping.selectIndexSection(parsed, generatedLine, generatedColumn) ?: return null
            val sectionCoords = SourceMapV3Mapping.sectionLookupCoordinates(
                chosen.offset,
                generatedLine,
                generatedColumn,
            ) ?: return null
            val mapped = SourceMapV3Mapping.lookupInRegularMap(
                chosen.map,
                chosen.mapRelative,
                root,
                sectionCoords.first,
                sectionCoords.second,
                ::resolveMappedSource,
            ) ?: return null
            return MappedOriginalPosition(mapped.sourceRelative, mapped.lineOneBased, mapped.columnOneBased)
        }
        val mapped = SourceMapV3Mapping.lookupInRegularMap(
            map,
            loaded.mapRelative,
            root,
            generatedLine,
            generatedColumn,
            ::resolveMappedSource,
        ) ?: return null
        return MappedOriginalPosition(mapped.sourceRelative, mapped.lineOneBased, mapped.columnOneBased)
    }

    private fun jsonWholeInt(json: JSONObject, key: String): Int? {
        val value = json.opt(key) ?: return null
        return when (value) {
            is Int -> value
            is Long -> value.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
            else -> null
        }
    }

    private fun resolveMappedSource(map: JSONObject, mapRelative: String, sourceIndex: Int, root: File): String? {
        if (sourceIndex < 0) return null
        val sources = map.optJSONArray("sources") ?: return null
        if (sourceIndex >= sources.length()) return null
        val raw = sources.optString(sourceIndex, "")
        if (raw.isEmpty() || raw.length > 1024 || raw.startsWith("//") || scheme.containsMatchIn(raw) ||
            raw.contains('\\') || raw.any { it.isISOControl() }) return null
        val sourcesContent = map.optJSONArray("sourcesContent")
        val mapBase = mapRelative.split('/').dropLast(1)
        val sourceRoot = map.optString("sourceRoot", "")
        val rootSegments = when {
            sourceRoot.isEmpty() -> emptyList()
            sourceRoot.length > 1024 || sourceRoot.startsWith("//") || scheme.containsMatchIn(sourceRoot) ||
                sourceRoot.contains('\\') || sourceRoot.startsWith("/") -> return null
            else -> resolveRelativeSegments(emptyList(), sourceRoot) ?: return null
        }
        val joinedRoot = if (raw.startsWith("/")) {
            resolveLocalPath(emptyList(), raw, allowAbsolute = true)
        } else {
            val sourceParts = resolveRelativeSegments(emptyList(), raw) ?: return null
            val combined = mapBase + rootSegments + sourceParts
            if (combined.size > 24 || combined.any { !validSegment(it) }) null
            else combined.joinToString("/")
        } ?: return null
        val file = resolve(root, joinedRoot) ?: resolve(root, "public/$joinedRoot")
        if (file != null) {
            val relative = runCatching { file.relativeTo(root.canonicalFile).invariantSeparatorsPath }.getOrNull()
            if (!relative.isNullOrEmpty()) return relative
        }
        if (sourcesContent != null && sourceIndex < sourcesContent.length() &&
            sourcesContent.isNull(sourceIndex).not() && file == null
        ) {
            return null
        }
        return null
    }
}
