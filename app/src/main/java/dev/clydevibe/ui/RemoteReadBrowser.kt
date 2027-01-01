package dev.clydevibe.ui

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64

/** Bounded read-only browsing using already-trusted SSH hosts and noninteractive authentication. */
internal object RemoteReadBrowser {
    const val MAX_ENTRIES = 120
    const val MAX_PAGES = 5
    const val MAX_QUERY_CHARS = 80
    const val MAX_SEARCH_DEPTH = 8
    private const val MAX_RELATIVE_BYTES = 320
    const val MAX_PREVIEW_BYTES = 16_000
    const val MAX_OUTPUT_CHARS = 64_000
    private const val BEGIN = "CV_REMOTE_READ_BEGIN"
    private const val END = "CV_REMOTE_READ_END"

    data class Entry(val name: String, val directory: Boolean)
    data class Listing(val entries: List<Entry>, val truncated: Boolean, val skipped: Int)
    data class Preview(val text: String, val truncated: Boolean)
    data class PreviewSearchMatch(val line: Int, val excerpt: String)
    data class PreviewSearchResult(val matches: List<PreviewSearchMatch>, val previewTruncated: Boolean, val moreMatches: Boolean)
    data class PreviewLineJumpResult(val line: Int, val excerpt: String, val previewTruncated: Boolean)

    const val MAX_PREVIEW_SEARCH_MATCHES = 40
    const val MAX_PREVIEW_SEARCH_EXCERPT = 120

    /** Rejects blank, overlong, whitespace-only, or control-character preview search queries. */
    fun previewSearchQueryError(query: String): String? = when {
        query.isEmpty() -> "Enter search text."
        query.isBlank() -> "Search text cannot be only blank characters."
        query.length > MAX_QUERY_CHARS -> "Search text is limited to $MAX_QUERY_CHARS characters."
        query.any { it.isISOControl() || it == '\uFFFD' || Character.getType(it) == Character.FORMAT.toInt() } ->
            "Search text cannot include control characters."
        else -> null
    }

    /** Literal case-sensitive search in an already parsed preview; no remote I/O. */
    fun searchPreview(preview: Preview, query: String): Result<PreviewSearchResult> = runCatching {
        previewSearchQueryError(query)?.let { error(it) }
        val needle = query
        val text = preview.text
        val matches = mutableListOf<PreviewSearchMatch>()
        var index = 0
        var total = 0
        while (index <= text.length - needle.length) {
            val found = text.indexOf(needle, index)
            if (found < 0) break
            total++
            if (matches.size < MAX_PREVIEW_SEARCH_MATCHES) {
                matches += PreviewSearchMatch(lineNumberAt(text, found), matchExcerpt(text, found, needle.length))
            }
            index = found + needle.length
        }
        PreviewSearchResult(matches, preview.truncated, total > MAX_PREVIEW_SEARCH_MATCHES)
    }

    fun formatPreviewSearchResult(result: PreviewSearchResult): String = buildString {
        append("Literal, case-sensitive matches in the displayed preview only.\n\n")
        if (result.previewTruncated) append("Search covered only the shown preview prefix, not the whole remote file.\n\n")
        if (result.matches.isEmpty()) append("No matches.")
        else {
            result.matches.forEach { append("Line ${it.line}: ${it.excerpt}\n") }
            if (result.moreMatches) {
                append("\nShowing $MAX_PREVIEW_SEARCH_MATCHES matches. More matches exist.")
                previewSearchNavigationScopeNotice(result)?.let { append("\n").append(it) }
            }
        }
    }

    fun previewSearchResultHasJumpTargets(result: PreviewSearchResult): Boolean = result.matches.isNotEmpty()

    fun previewSearchResultHasNavigationTargets(result: PreviewSearchResult): Boolean = result.matches.isNotEmpty()

    enum class PreviewSearchNavigationDirection { NEXT, PREVIOUS }

    /**
     * Index of the listed match to open for Next or Previous.
     * [listedMatchIndex] is null on the search-results list (before a line jump); Next opens the first
     * listed match and Previous opens the last. From a line jump opened from search, indices wrap within
     * [matchCount] only.
     */
    fun resolvePreviewSearchMatchIndex(
        matchCount: Int,
        listedMatchIndex: Int?,
        direction: PreviewSearchNavigationDirection,
    ): Int? {
        if (matchCount <= 0) return null
        if (listedMatchIndex != null && listedMatchIndex !in 0 until matchCount) return null
        return when (listedMatchIndex) {
            null -> when (direction) {
                PreviewSearchNavigationDirection.NEXT -> 0
                PreviewSearchNavigationDirection.PREVIOUS -> matchCount - 1
            }
            else -> when (direction) {
                PreviewSearchNavigationDirection.NEXT -> (listedMatchIndex + 1) % matchCount
                PreviewSearchNavigationDirection.PREVIOUS ->
                    (listedMatchIndex - 1 + matchCount) % matchCount
            }
        }
    }

    /** When more matches exist than are listed, navigation must not imply whole-file or uncapped coverage. */
    fun previewSearchNavigationScopeNotice(result: PreviewSearchResult): String? =
        if (result.moreMatches && result.matches.isNotEmpty()) {
            "Next and Previous move only through the listed matches, not additional matches beyond the cap or outside the shown preview prefix."
        } else null

    fun formatPreviewSearchMatchOption(match: PreviewSearchMatch): String = "Line ${match.line}: ${match.excerpt}"

    /** Reuses line-jump validation for a search-listed 1-based line; no remote I/O. */
    fun previewSearchMatchJumpError(preview: Preview, match: PreviewSearchMatch): String? =
        previewLineJumpInputError(match.line.toString(), preview)

    fun jumpToPreviewLineFromSearchMatch(preview: Preview, match: PreviewSearchMatch): Result<PreviewLineJumpResult> =
        jumpToPreviewLine(preview, match.line.toString())

    const val PREVIEW_TRUNCATED_LABEL = "[Preview truncated]"

    /** Line count for preview text; a trailing newline does not add an extra line. */
    fun previewLineCount(text: String): Int = when {
        text.isEmpty() -> 0
        else -> text.count { it == '\n' } + 1 - if (text.endsWith('\n')) 1 else 0
    }

    /** 1-based line labels for display beside preview text only; empty when the preview has no lines. */
    fun formatPreviewLineNumbers(text: String): String {
        val count = previewLineCount(text)
        return if (count == 0) "" else (1..count).joinToString("\n")
    }

    /** Display text with one row per counted line. A trailing newline does not add a blank row. */
    fun previewDisplayText(text: String): String {
        val count = previewLineCount(text)
        if (count == 0) return ""
        return (1..count).joinToString("\n") { lineTextAt(text, it) }
    }

    /** Notice when displayed line numbers do not cover the whole remote file. */
    fun previewLineNumbersNotice(truncated: Boolean): String? =
        if (truncated) "Line numbers cover only the shown preview prefix, not the whole remote file." else null

    /** Rejects blank, non-digit, zero, leading-zero, or out-of-range line jump input. */
    fun previewLineJumpInputError(input: String, preview: Preview): String? = when {
        input.isEmpty() -> "Enter a line number."
        !input.all { it in '0'..'9' } -> "Line number must contain only digits."
        input.length > 1 && input.startsWith('0') -> "Line number cannot start with zero."
        input.length > 5 -> "Line number is beyond the displayed preview."
        else -> {
            val line = input.toInt()
            if (line < 1) "Line number must be at least 1."
            else {
                val count = previewLineCount(preview.text)
                when {
                    count == 0 -> "The preview has no lines."
                    line > count -> "Line number is beyond the displayed preview."
                    else -> null
                }
            }
        }
    }

    /** Jump to one 1-based line in an already parsed preview; no remote I/O. */
    fun jumpToPreviewLine(preview: Preview, lineInput: String): Result<PreviewLineJumpResult> = runCatching {
        previewLineJumpInputError(lineInput, preview)?.let { error(it) }
        val line = lineInput.toInt()
        val excerpt = lineExcerpt(lineTextAt(preview.text, line))
        PreviewLineJumpResult(line, excerpt, preview.truncated)
    }

    fun formatPreviewLineJumpResult(result: PreviewLineJumpResult): String = buildString {
        append("Line jump in the displayed preview only.\n\n")
        if (result.previewTruncated) append("Jump covered only the shown preview prefix, not the whole remote file.\n\n")
        append("Line ${result.line}: ${result.excerpt}")
    }

    private fun lineTextAt(text: String, lineNumber: Int): String {
        require(lineNumber >= 1 && lineNumber <= previewLineCount(text))
        var current = 1
        var start = 0
        for (index in text.indices) {
            if (text[index] == '\n') {
                if (current == lineNumber) return text.substring(start, index)
                current++
                start = index + 1
            }
        }
        return text.substring(start)
    }

    private fun lineExcerpt(line: String): String {
        val normalized = line.trimEnd('\r')
        if (normalized.length <= MAX_PREVIEW_SEARCH_EXCERPT) return normalized
        return normalized.take(MAX_PREVIEW_SEARCH_EXCERPT - 1) + '…'
    }

    private fun lineNumberAt(text: String, index: Int): Int = text.take(index).count { it == '\n' } + 1

    private fun matchExcerpt(text: String, start: Int, length: Int): String {
        val lineStart = text.lastIndexOf('\n', startIndex = start - 1).let { if (it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        val line = text.substring(lineStart, lineEnd).trimEnd('\r')
        if (line.length <= MAX_PREVIEW_SEARCH_EXCERPT) return line
        val matchStart = (start - lineStart).coerceIn(0, line.length)
        val matchEnd = (matchStart + length).coerceAtMost(line.length)
        val lead = if (matchStart > 0) 1 else 0
        val trail = if (matchEnd < line.length) 1 else 0
        val budget = (MAX_PREVIEW_SEARCH_EXCERPT - lead - trail).coerceAtLeast(matchEnd - matchStart)
        var from = matchStart
        var to = matchEnd
        var spare = budget - (to - from)
        val left = minOf(spare / 2, from)
        from -= left
        spare -= left
        to = (to + spare).coerceAtMost(line.length)
        spare = budget - (to - from)
        if (spare > 0) from = (from - spare).coerceAtLeast(0)
        return buildString {
            if (from > 0) append('…')
            append(line.substring(from, to))
            if (to < line.length) append('…')
        }
    }

    /** Manifest hints only; the user reviews the command and explicitly runs it. */
    fun suggestedTasks(entries: List<Entry>): List<String> = buildList {
        val files = entries.filterNot { it.directory }.map { it.name }.toSet()
        if ("gradlew" in files) addAll(listOf("./gradlew assembleDebug", "./gradlew test"))
        if ("package.json" in files) addAll(listOf("npm run build", "npm test"))
        if ("Cargo.toml" in files) addAll(listOf("cargo build", "cargo test"))
        if ("go.mod" in files) addAll(listOf("go build ./...", "go test ./..."))
        if ("pyproject.toml" in files) add("python -m pytest")
    }

    /** Read complete bounded manifests and suggest only literal task names, never script bodies. */
    fun declaredTasks(name: String, preview: Preview): List<String> {
        if (preview.truncated || preview.text.length > MAX_PREVIEW_BYTES || preview.text.contains('\u0000')) return emptyList()
        val safeName = Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}")
        val tasks = linkedSetOf<String>()
        fun add(prefix: String, target: String) {
            if (safeName.matches(target) && tasks.size < 40) tasks += "$prefix $target"
        }
        when (name) {
            "package.json" -> {
                val manifest = runCatching { org.json.JSONObject(preview.text) }.getOrNull() ?: return emptyList()
                val scripts = manifest.optJSONObject("scripts") ?: return emptyList()
                val manager = manifest.optString("packageManager").substringBefore('@')
                    .takeIf { it in setOf("npm", "pnpm", "yarn", "bun") } ?: "npm"
                scripts.keys().asSequence().filter { scripts.opt(it) is String }
                    .forEach { add("$manager run", it) }
            }
            "Makefile", "makefile", "GNUmakefile" -> {
                val target = Regex("""^([A-Za-z0-9][A-Za-z0-9_.-]{0,63}):(?:[ \t]|$)""")
                preview.text.lineSequence().forEach { line ->
                    target.find(line)?.groupValues?.get(1)?.let { add("make", it) }
                }
            }
            "build.gradle", "build.gradle.kts" -> {
                val registered = Regex("""tasks\.register(?:<[^>\n]+>)?\s*\(\s*["']([A-Za-z0-9][A-Za-z0-9_.-]{0,63})["']""")
                val legacy = Regex("""(?m)^\s*task\s+([A-Za-z][A-Za-z0-9_.-]{0,63})\b""")
                (registered.findAll(preview.text) + legacy.findAll(preview.text)).forEach { add("./gradlew", it.groupValues[1]) }
            }
            "Cargo.toml" -> if (hasCargoStaticMarkers(preview.text)) tasks.addAll(listOf("cargo build", "cargo test"))
            "go.mod" -> if (hasGoModuleStaticMarkers(preview.text)) tasks.addAll(listOf("go build ./...", "go test ./..."))
        }
        return tasks.toList().sorted()
    }

    /** Conservative static markers only; this does not validate all TOML or Cargo semantics. */
    private fun hasCargoStaticMarkers(text: String): Boolean {
        val header = Regex("""^\[([A-Za-z0-9_.-]+)]\s*(?:#.*)?$""")
        val packageName = Regex("""^name\s*=\s*\"([A-Za-z][A-Za-z0-9_-]{0,63})\"\s*(?:#.*)?$""")
        val packageVersion = Regex("""^version\s*=\s*\"((?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?)\"\s*(?:#.*)?$""")
        var table = ""
        var sawPackage = false
        var sawWorkspace = false
        var name: String? = null
        var version: String? = null
        var workspaceMembership = false
        var sawMembers = false
        val lines = text.lineSequence().toList()
        var index = 0
        while (index < lines.size) {
            val raw = lines[index++]
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            if (line.startsWith("[[")) {
                if (!Regex("""^\[\[[A-Za-z0-9_.-]+]]\s*(?:#.*)?$""").matches(line)) return false
                table = ""
                continue
            }
            if (line.startsWith("[")) {
                val match = header.matchEntire(line) ?: return false
                table = match.groupValues[1]
                if (table == "package") {
                    if (sawPackage) return false
                    sawPackage = true
                }
                if (table == "workspace") {
                    if (sawWorkspace) return false
                    sawWorkspace = true
                }
                continue
            }
            if (table == "package") {
                val key = line.substringBefore('=', "").trim()
                if (key == "name") {
                    val match = packageName.matchEntire(line) ?: return false
                    if (name != null) return false
                    name = match.groupValues[1]
                }
                if (key == "version") {
                    val match = packageVersion.matchEntire(line) ?: return false
                    if (version != null) return false
                    version = match.groupValues[1]
                }
            }
            val key = line.substringBefore('=', "").trim()
            if (table == "workspace" && key == "members") {
                if (sawMembers) return false
                val rhs = line.substringAfter('=', "")
                val parsed = readTomlStringArray(lines, index, rhs) ?: return false
                val (members, nextIndex) = parsed
                if (members.isEmpty() || members.toSet().size != members.size) return false
                index = nextIndex
                sawMembers = true
                workspaceMembership = true
            }
        }
        val packageValid = sawPackage && name != null && version != null
        return packageValid || (sawWorkspace && workspaceMembership)
    }

    private fun readTomlStringArray(lines: List<String>, nextLine: Int, rhs: String): Pair<List<String>, Int>? {
        if (rhs.length > 8 * 1024) return null
        val array = StringBuilder(rhs)
        var quote: Char? = null
        var escaped = false
        var comment = false
        var opened = false
        var closed = false
        var lineCount = 1
        fun scan(fragment: String) {
            for (char in fragment) {
                if (closed) break
                if (comment) {
                    if (char == '\n') comment = false
                } else if (quote != null) {
                    if (quote == '"' && char == '\\' && !escaped) escaped = true
                    else if (char == quote && !escaped) quote = null
                    else escaped = false
                } else when (char) {
                    '#' -> comment = true
                    '"', '\'' -> quote = char
                    '[' -> { if (opened) throw IllegalArgumentException(); opened = true }
                    ']' -> { if (!opened) throw IllegalArgumentException(); closed = true }
                }
            }
        }
        try { scan(rhs) } catch (_: IllegalArgumentException) { return null }
        var index = nextLine
        while (!closed && index < lines.size) {
            if (lineCount >= 64 || array.length >= 8 * 1024) return null
            val line = lines[index++]
            if (array.length + 1 + line.length > 8 * 1024) return null
            array.append('\n').append(line)
            lineCount++
            try { scan("\n$line") } catch (_: IllegalArgumentException) { return null }
        }
        if (!closed || quote != null || array.length > 8 * 1024) return null
        val value = array.toString()
        val opening = value.indexOfFirst { !it.isWhitespace() }
        if (opening < 0 || value[opening] != '[') return null
        val members = mutableListOf<String>()
        var position = opening + 1
        var afterValue = false
        while (position < value.length) {
            while (position < value.length && value[position].isWhitespace()) position++
            if (position < value.length && value[position] == '#') {
                while (position < value.length && value[position] != '\n') position++
                continue
            }
            if (position >= value.length) return null
            if (value[position] == ']') {
                if (value.substring(position + 1).trim().let { it.isNotEmpty() && !it.startsWith('#') }) return null
                return members to index
            }
            if (afterValue) {
                if (value[position] != ',') return null
                position++
                afterValue = false
                continue
            }
            val delimiter = value[position]
            if (delimiter != '"' && delimiter != '\'') return null
            position++
            val start = position
            while (position < value.length && value[position] != delimiter) {
                if (value[position] == '\n' || value[position] == '\r' || value[position] == '\\') return null
                position++
            }
            if (position >= value.length || position == start) return null
            members += value.substring(start, position)
            position++
            afterValue = true
        }
        return null
    }

    private fun hasGoModuleStaticMarkers(text: String): Boolean {
        /** Static markers only; other go.mod directives are not fully parsed. */
        val moduleLine = Regex("""^module[ \t]+([A-Za-z0-9][A-Za-z0-9._~-]*(?:/[A-Za-z0-9][A-Za-z0-9._~-]*)*)[ \t]*$""")
        val goLine = Regex("""^go[ \t]+(1\.[0-9]+(?:\.[0-9]+)?)[ \t]*$""")
        var module: String? = null
        var goVersion: String? = null
        for (raw in text.lineSequence()) {
            val commentAt = raw.indexOf("//")
            val code = if (commentAt >= 0 && (commentAt == 0 || raw[commentAt - 1].isWhitespace())) raw.substring(0, commentAt) else raw
            val line = code.trim()
            if (line.isEmpty()) continue
            if (line == "module" || line.startsWith("module ") || line.startsWith("module\t")) {
                val match = moduleLine.matchEntire(line) ?: return false
                if (module != null) return false
                module = match.groupValues[1]
            } else if (line == "go" || line.startsWith("go ") || line.startsWith("go\t")) {
                val match = goLine.matchEntire(line) ?: return false
                if (goVersion != null) return false
                goVersion = match.groupValues[1]
            }
        }
        return module != null && goVersion != null
    }

    /** The suggested task must target the folder containing the inspected manifest. */
    fun taskFolder(profile: RemoteSshProfile, segments: List<String>): RemoteSshProfile {
        require(segments.size <= 32 && segments.all(::validComponent))
        return profile.copy(remotePath = profile.remotePath.trimEnd('/') + "/" + segments.joinToString("/"))
            .also { require(it.validationError() == null) }
    }

    private fun validComponent(value: String): Boolean =
        value.isNotEmpty() && value.length <= 255 && value !in setOf(".", "..") &&
            value.none { it == '/' || it.isISOControl() || it == '\uFFFD' || Character.getType(it) == Character.FORMAT.toInt() }

    internal fun script(
        profile: RemoteSshProfile, segments: List<String>, file: Boolean,
        query: String = "", page: Int = 0, recursive: Boolean = false,
    ): String = buildString {
        require(page in 0 until MAX_PAGES && query.length <= MAX_QUERY_CHARS &&
            query.none { it.isISOControl() || it == '\uFFFD' || Character.getType(it) == Character.FORMAT.toInt() }) {
            "Invalid directory search or page."
        }
        require(!recursive || (!file && query.isNotBlank() && segments.size < 32)) { "Recursive search needs a filename query and a searchable folder." }
        // GNU find -iname accepts glob syntax; escape user input so search is literal.
        val pattern = "*" + query.map { if (it in "\\*?[]") "\\$it" else it.toString() }.joinToString("") + "*"
        require(profile.validationError() == null) { "Invalid SSH profile." }
        require(segments.size <= 32 && segments.all(::validComponent) && (!file || segments.isNotEmpty())) {
            "Invalid remote browse path."
        }
        val folders = if (file) segments.dropLast(1) else segments
        appendLine("set -eu")
        appendLine("export CDPATH= LC_ALL=C")
        appendLine("cd -- ${profile.shellQuote(profile.remotePath)}")
        appendLine("root=\$(pwd -P)")
        appendLine("prefix=\"\${root%/}/\"")
        appendLine("cd -- ${profile.shellQuote("./" + folders.joinToString("/"))}")
        appendLine("actual=\$(pwd -P)")
        appendLine("case \"\$actual\" in \"\$root\"|\"\$prefix\"*) ;; *) echo 'Path is outside the remote project.'; exit 1;; esac")
        appendLine("printf '%s\\n' $BEGIN")
        if (file) {
            val target = profile.shellQuote("./" + segments.last())
            appendLine("test -f $target && test ! -L $target || { echo 'Not a regular file.'; exit 1; }")
            appendLine("set -o pipefail")
            appendLine("head -c ${MAX_PREVIEW_BYTES + 1} -- $target | base64 -w0")
        } else {
            appendLine("test -r . && test -x . || { echo 'Directory is not readable.'; exit 1; }")
            appendLine("set +e")
            val filter = if (query.isEmpty()) "" else " -iname ${profile.shellQuote(pattern)}"
            val first = page * MAX_ENTRIES + 1
            // Bound the sorted candidate set, then page through it. The extra record indicates more matches.
            val find = if (recursive) {
                val depth = minOf(MAX_SEARCH_DEPTH, 32 - segments.size)
                "find -P . -regextype posix-extended -mindepth 1 -maxdepth $depth " +
                    "\\( -type d \\( -name .git -o -name node_modules -o -name .gradle -o -name build -o -name .cxx \\) \\) -prune -o " +
                    "\\( -type d -o -type f \\)$filter -regex './.{1,$MAX_RELATIVE_BYTES}' -printf '%y\\t%P\\0'"
            } else "find -P . -mindepth 1 -maxdepth 1 \\( -type d -o -type f \\)$filter -printf '%y\\t%f\\0'"
            appendLine("$find | head -z -n ${MAX_ENTRIES * MAX_PAGES + 1} | sort -z | tail -z -n +$first | head -z -n ${MAX_ENTRIES + 1} | base64 -w0")
            appendLine("codes=(\"\${PIPESTATUS[@]}\")")
            appendLine("set -e")
            appendLine("(( ( codes[0] == 0 || codes[0] == 141 ) && codes[1] == 0 && ( codes[2] == 0 || codes[2] == 141 ) && ( codes[3] == 0 || codes[3] == 141 ) && codes[4] == 0 && codes[5] == 0 )) || exit 1")
        }
        appendLine("printf '\\n%s\\n' $END")
    }

    fun command(
        profile: RemoteSshProfile, segments: List<String>, file: Boolean,
        query: String = "", page: Int = 0, recursive: Boolean = false,
    ): String {
        val remote = "bash -c " + profile.shellQuote(script(profile, segments, file, query, page, recursive))
        return "timeout --kill-after=2s 25s ssh -T -p ${profile.port} " +
            "-o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=8 -o ConnectionAttempts=1 " +
            "-o ServerAliveInterval=5 -o ServerAliveCountMax=2 -o ClearAllForwardings=yes -o ForwardAgent=no " +
            "-o PermitLocalCommand=no ${profile.shellQuote(profile.destination)} ${profile.shellQuote(remote)}"
    }

    private fun frame(output: String): ByteArray {
        require(output.length <= MAX_OUTPUT_CHARS) { "Remote output exceeded the limit." }
        val lines = output.lineSequence().map { it.trimEnd('\r') }.toList()
        val start = lines.indexOf(BEGIN)
        require(start >= 0 && lines.count { it == BEGIN } == 1 && lines.count { it == END } == 1 &&
            lines.getOrNull(start + 2) == END) { "Remote response was missing or incomplete." }
        return Base64.getDecoder().decode(lines[start + 1])
    }

    private fun decode(bytes: ByteArray): String =
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()

    fun listing(output: String, recursive: Boolean = false): Result<Listing> = runCatching {
        val raw = frame(output)
        val records = decode(raw).split('\u0000').filter { it.isNotEmpty() }
        require(records.size <= MAX_ENTRIES + 1) { "Remote listing exceeded the limit." }
        val entries = records.take(MAX_ENTRIES).mapNotNull { record ->
            val type = record.getOrNull(0)
            val name = record.drop(2)
            val validName = if (recursive) name.toByteArray(Charsets.UTF_8).size <= MAX_RELATIVE_BYTES &&
                name.split('/').let { it.size <= MAX_SEARCH_DEPTH && it.all(::validComponent) } else validComponent(name)
            if (record.getOrNull(1) == '\t' && type in setOf('d', 'f') && validName)
                Entry(name, type == 'd') else null
        }.distinctBy { it.name }
        Listing(entries.sortedWith(compareByDescending<Entry> { it.directory }.thenBy { it.name.lowercase() }),
            records.size > MAX_ENTRIES, minOf(records.size, MAX_ENTRIES) - entries.size)
    }

    fun preview(output: String): Result<Preview> = runCatching {
        val bytes = frame(output)
        require(bytes.size <= MAX_PREVIEW_BYTES + 1) { "Remote file exceeded the preview limit." }
        val truncated = bytes.size > MAX_PREVIEW_BYTES
        // A byte limit can cut a UTF-8 sequence; remove at most three trailing bytes only when truncated.
        val limit = minOf(bytes.size, MAX_PREVIEW_BYTES)
        val text = (0..(if (truncated) minOf(3, limit) else 0)).firstNotNullOfOrNull { trim ->
            runCatching { decode(bytes.copyOf(limit - trim)) }.getOrNull()
        } ?: error("File is not valid UTF-8 text.")
        require(text.none { it.isISOControl() && it !in setOf('\n', '\r', '\t') }) { "Binary or control-character content is not displayed." }
        Preview(text, truncated)
    }
}
