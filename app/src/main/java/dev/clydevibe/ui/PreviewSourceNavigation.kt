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
        val uncommented = StringBuilder(css.length)
        var i = 0
        while (i < css.length) {
            if (css[i] == '/' && i + 1 < css.length && css[i + 1] == '*') {
                val end = css.indexOf("*/", i + 2)
                if (end < 0) return emptyList()
                i = end + 2
            } else {
                uncommented.append(css[i++])
            }
        }
        val reference = Regex(
            "(?:url\\(\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s)\"']*))\\s*\\)|@import\\s+(?:\"([^\"]*)\"|'([^']*)'))",
            RegexOption.IGNORE_CASE,
        )
        val rawReferences = reference.findAll(uncommented.toString())
            .map { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty().trim() }
            .filter { it.isNotEmpty() }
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

    fun resolve(root: File, relative: String): File? {
        val entry = ProjectIntelligence.MapEntry(relative, "Preview source candidate", relative)
        return ProjectIntelligence.resolveMapFile(root, entry)?.takeIf {
            it.extension.lowercase() in textExtensions && it.length() <= 512 * 1024
        }
    }
}
