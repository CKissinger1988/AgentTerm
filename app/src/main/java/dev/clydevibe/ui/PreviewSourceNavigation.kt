package dev.clydevibe.ui

import java.io.File
import java.net.URI
import java.net.URLDecoder

/** Only deterministic, existing local file candidates; never claim dynamic route source mapping. */
internal object PreviewSourceNavigation {
    private val textExtensions = setOf("html", "htm", "css", "js", "jsx", "ts", "tsx", "vue", "svelte", "json", "md", "svg")
    private val assetTag = Regex(
        "<(script|link|img|source)\\b[^>]*?\\b(?:src|href)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`]+))",
        RegexOption.IGNORE_CASE,
    )
    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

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
        choices.filter { resolve(root, it) != null }
    }.getOrDefault(emptyList())

    /** Existing local text files referenced by an HTML source; ignores remote and unsafe URLs. */
    fun linkedCandidates(root: File, sourceRelative: String, html: String): List<String> {
        if (html.length > 512 * 1024) return emptyList()
        val sourceSegments = sourceRelative.split('/')
        if (sourceSegments.isEmpty() || sourceSegments.size > 24 || sourceSegments.any { !validSegment(it) }) return emptyList()
        if (sourceSegments.last().substringAfterLast('.', "").lowercase() !in setOf("html", "htm")) return emptyList()
        val baseSegments = sourceSegments.dropLast(1)
        val choices = linkedSetOf<String>()
        var references = 0
        for (match in assetTag.findAll(html)) {
            if (references++ >= 200 || choices.size >= 40) break
            val raw = match.groupValues[2].ifEmpty { match.groupValues[3] }.ifEmpty { match.groupValues[4] }.trim()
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

    fun resolve(root: File, relative: String): File? {
        val entry = ProjectIntelligence.MapEntry(relative, "Preview source candidate", relative)
        return ProjectIntelligence.resolveMapFile(root, entry)?.takeIf {
            it.extension.lowercase() in textExtensions && it.length() <= 512 * 1024
        }
    }
}
