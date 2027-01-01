package dev.clydevibe.ui

/** Bounded, review-gated Git text, binary, and file operations. No agent-supplied shell is executed. */
internal object ReviewedRepairPatch {
    const val MAX_CHARS = 24_000
    private val header = Regex("diff --git .*")
    private val index = Regex("index [0-9a-f]+\\.\\.[0-9a-f]+(?: 100(?:644|755)| 120000)?")
    private val hunk = Regex("@@ -([0-9]+)(?:,([0-9]+))? \\+([0-9]+)(?:,([0-9]+))? @@.*")
    private val binaryBlock = Regex("(literal|delta) (0|[1-9][0-9]{0,6})")
    private val headPattern = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

    enum class Operation { MODIFY, CREATE, CREATE_EXECUTABLE, DELETE, RENAME, RENAME_EDIT, COPY, COPY_EDIT, MODE, MODE_EDIT, TYPECHANGE }
    data class Change(
        val operation: Operation,
        val source: String?,
        val destination: String?,
        val fromMode: String? = null,
        val toMode: String? = null,
        val binary: Boolean = false,
        val symlink: Boolean = false,
        val symlinkTarget: String? = null,
    ) {
        val destructive: Boolean get() = binary || symlink || operation in setOf(
            Operation.CREATE_EXECUTABLE, Operation.DELETE, Operation.RENAME, Operation.RENAME_EDIT,
            Operation.COPY, Operation.COPY_EDIT, Operation.MODE, Operation.MODE_EDIT, Operation.TYPECHANGE)
        val description: String get() = when (operation) {
            Operation.MODIFY -> when {
                binary -> "Modify binary $source"
                symlink -> " retarget symlink $source → $symlinkTarget".trimStart()
                else -> "Modify $source"
            }
            Operation.CREATE -> when {
                binary -> "Create binary $destination"
                symlink -> "Create symlink $destination → $symlinkTarget"
                else -> "Create $destination"
            }
            Operation.CREATE_EXECUTABLE -> if (binary) "Create executable binary $destination" else "Create executable $destination"
            Operation.DELETE -> when {
                binary -> "Delete binary $source"
                symlink -> "Delete symlink $source"
                else -> "Delete $source"
            }
            Operation.RENAME -> if (toMode != null) "Rename $source → $destination and change mode $fromMode → $toMode" else "Rename $source → $destination"
            Operation.RENAME_EDIT -> when {
                binary && toMode != null -> "Rename and edit binary $source → $destination and change mode $fromMode → $toMode"
                binary -> "Rename and edit binary $source → $destination"
                toMode != null -> "Rename and edit $source → $destination and change mode $fromMode → $toMode"
                else -> "Rename and edit $source → $destination"
            }
            Operation.COPY -> if (toMode != null) "Copy $source → $destination and change mode $fromMode → $toMode" else "Copy $source → $destination"
            Operation.COPY_EDIT -> when {
                binary && toMode != null -> "Copy and edit binary $source → $destination and change mode $fromMode → $toMode"
                binary -> "Copy and edit binary $source → $destination"
                toMode != null -> "Copy and edit $source → $destination and change mode $fromMode → $toMode"
                else -> "Copy and edit $source → $destination"
            }
            Operation.MODE -> "Change mode $source $fromMode → $toMode"
            Operation.MODE_EDIT -> if (binary) "Change mode and edit binary $source $fromMode → $toMode" else "Change mode and edit $source $fromMode → $toMode"
            Operation.TYPECHANGE -> when {
                toMode == "120000" -> "Change $source from a file to symlink $symlinkTarget"
                binary -> "Change binary $source from a symlink to a file"
                else -> "Change $source from a symlink to a file"
            }
        }
    }
    data class Patch internal constructor(val text: String, val changes: List<Change>) {
        val paths: List<String> get() = changes.flatMap { listOfNotNull(it.source, it.destination).distinct() }
        val destructive: Boolean get() = changes.any { it.destructive }
    }

    fun parse(raw: String): Result<Patch> = runCatching {
        require(raw.length <= MAX_CHARS) { "Patch exceeds the 24,000 character limit." }
        val normalized = raw.replace("\r\n", "\n")
        // Git binary patches end with a blank line after the final literal or delta block.
        val text = normalized.trimEnd('\n') + if ("GIT binary patch" in normalized) "\n\n" else "\n"
        require(text.none { it.isISOControl() && it != '\n' && it != '\t' }) { "Patch contains unsupported control characters." }
        val lines = text.dropLast(1).split('\n')
        val paths = linkedSetOf<String>()
        val changes = mutableListOf<Change>()
        var i = 0
        while (i < lines.size) {
            while (i < lines.size && lines[i].isEmpty()) i++
            if (i == lines.size) break
            val headerLine = lines[i++]
            require(header.matches(headerLine)) { "Expected a standard diff --git header." }
            val (source, destination) = parseDiffGitHeader(headerLine, lines, i)
            require(safePath(source) && safePath(destination)) { "Only safe repository-relative paths are supported." }
            val change = when {
                source != destination -> {
                    var fromMode: String? = null
                    var toMode: String? = null
                    if (lines.getOrNull(i)?.startsWith("old mode ") == true) {
                        fromMode = lines[i].removePrefix("old mode ")
                        toMode = lines.getOrNull(i + 1)?.removePrefix("new mode ").orEmpty()
                        require(lines.getOrNull(i + 1) == "new mode $toMode") { "Expected matching old and new file modes." }
                        require(fromMode in supportedModes && toMode in supportedModes && fromMode != toMode) {
                            "Only 100644 and 100755 mode changes are supported."
                        }
                        i += 2
                    }
                    val similarity = Regex("similarity index (0|[1-9][0-9]?|100)%")
                        .matchEntire(lines.getOrNull(i++).orEmpty())?.groupValues?.get(1)?.toInt()
                        ?: error("Expected a valid Git similarity index.")
                    val from = lines.getOrNull(i)
                    val to = lines.getOrNull(i + 1)
                    when {
                        pathAfter(from, "rename from ") == source && pathAfter(to, "rename to ") == destination -> {
                            i += 2
                            Change(if (similarity == 100) Operation.RENAME else Operation.RENAME_EDIT, source, destination, fromMode, toMode)
                        }
                        pathAfter(from, "copy from ") == source && pathAfter(to, "copy to ") == destination -> {
                            i += 2
                            Change(if (similarity == 100) Operation.COPY else Operation.COPY_EDIT, source, destination, fromMode, toMode)
                        }
                        else -> error("Expected matching rename or copy source and destination.")
                    }
                }
                lines.getOrNull(i) == "new file mode 100644" -> {
                    i++
                    Change(Operation.CREATE, null, destination)
                }
                lines.getOrNull(i) == "new file mode 100755" -> {
                    i++
                    Change(Operation.CREATE_EXECUTABLE, null, destination)
                }
                lines.getOrNull(i) == "new file mode 120000" -> {
                    i++
                    Change(Operation.CREATE, null, destination, symlink = true)
                }
                lines.getOrNull(i)?.startsWith("new file mode ") == true -> error(
                    "Only nonexecutable, executable, and symlink new-file modes are supported.")
                lines.getOrNull(i) in setOf("deleted file mode 100644", "deleted file mode 100755") -> {
                    val fromMode = lines[i].removePrefix("deleted file mode ")
                    i++
                    Change(Operation.DELETE, source, null, fromMode = fromMode)
                }
                lines.getOrNull(i) == "deleted file mode 120000" -> {
                    i++
                    Change(Operation.DELETE, source, null, fromMode = "120000", symlink = true)
                }
                lines.getOrNull(i)?.startsWith("old mode ") == true -> {
                    val fromMode = lines[i].removePrefix("old mode ")
                    val toMode = lines.getOrNull(i + 1)?.removePrefix("new mode ").orEmpty()
                    require(lines.getOrNull(i + 1) == "new mode $toMode") { "Expected matching old and new file modes." }
                    require(fromMode in supportedModes && toMode in supportedModes && fromMode != toMode) {
                        "Only 100644 and 100755 mode changes are supported."
                    }
                    i += 2
                    val next = lines.getOrNull(i)
                    val edited = next != null && !next.startsWith("diff --git ")
                    Change(if (edited) Operation.MODE_EDIT else Operation.MODE, source, destination, fromMode, toMode)
                }
                else -> Change(Operation.MODIFY, source, destination)
            }
            changes += change
            require(changes.size <= 20) { "Patch touches more than 20 file operations." }
            val pendingTypeChange = changes.size >= 2 && typeChangePair(changes[changes.lastIndex - 1], change)
            listOfNotNull(change.source, change.destination).distinct().forEach { path ->
                if (pendingTypeChange && path == change.destination) return@forEach
                require(paths.none { it == path || it.startsWith("$path/") || path.startsWith("$it/") }) {
                    "Duplicate or overlapping file paths in patch."
                }
                paths += path
            }
            // Pure renames, copies, and mode-only changes have no text hunks.
            if (change.operation == Operation.RENAME || change.operation == Operation.COPY || change.operation == Operation.MODE) continue
            if (i < lines.size && index.matches(lines[i])) {
                val symlinkIndex = lines[i].endsWith(" 120000")
                i++
                if (symlinkIndex || change.symlink) {
                    require(!change.binary && change.operation in setOf(Operation.MODIFY, Operation.CREATE, Operation.DELETE)) {
                        "Symlink patches are supported only for create, modify, and delete."
                    }
                    require(!symlinkIndex || change.operation == Operation.MODIFY || change.symlink) {
                        "A symlink patch must use mode 120000."
                    }
                    require(change.operation != Operation.MODIFY || symlinkIndex) { "A symlink patch must use mode 120000." }
                    changes[changes.lastIndex] = change.copy(symlink = true)
                    require(lines.getOrNull(i) != "GIT binary patch") { "Symlink patches cannot contain a Git binary patch." }
                }
                if (lines.getOrNull(i) == "GIT binary patch") {
                    require(change.operation in setOf(
                        Operation.MODIFY, Operation.CREATE, Operation.CREATE_EXECUTABLE, Operation.DELETE,
                        Operation.MODE_EDIT, Operation.RENAME_EDIT, Operation.COPY_EDIT,
                    )) {
                        "Binary patches are not supported for this file operation."
                    }
                    i = consumeBinaryPatch(lines, i + 1)
                    changes[changes.lastIndex] = change.copy(binary = true)
                    continue
                }
            }
            require(lines.getOrNull(i) != "GIT binary patch" && !lines.getOrNull(i).orEmpty().startsWith("Binary files ")) {
                "Binary patches require a Git index line and a GIT binary patch section."
            }
            require(matchesFileHeader(lines.getOrNull(i++), "---", change.source) &&
                matchesFileHeader(lines.getOrNull(i++), "+++", change.destination)) {
                "Expected matching text headers; binary and mode changes are not supported."
            }
            var hunks = 0
            var hasTextChange = false
            var removedTarget: String? = null
            var addedTarget: String? = null
            var sawNoNewline = false
            while (i < lines.size && lines[i].startsWith("@@ ")) {
                val range = hunk.matchEntire(lines[i++]) ?: error("Invalid hunk header.")
                var old = count(range.groupValues[2])
                var new = count(range.groupValues[4])
                require(old + new > 0) { "Empty hunk." }
                if (change.operation in setOf(Operation.CREATE, Operation.CREATE_EXECUTABLE)) {
                    require(old == 0 && range.groupValues[1] == "0")
                }
                if (change.operation == Operation.DELETE) require(new == 0 && range.groupValues[3] == "0")
                hunks++
                while (old > 0 || new > 0) {
                    val line = lines.getOrNull(i++) ?: error("Incomplete hunk.")
                    when (line.firstOrNull()) {
                        ' ' -> { old--; new-- }
                        '-' -> { old--; hasTextChange = true; removedTarget = line.substring(1) }
                        '+' -> { new--; hasTextChange = true; addedTarget = line.substring(1) }
                        else -> error("Invalid hunk content.")
                    }
                    require(old >= 0 && new >= 0) { "Hunk length mismatch." }
                    if (lines.getOrNull(i) == "\\ No newline at end of file") {
                        sawNoNewline = true
                        i++
                    }
                }
            }
            require(hunks > 0 && hasTextChange) { "Edited file operations must contain a text change." }
            val parsed = changes.last()
            if (parsed.symlink) {
                require(hunks == 1 && sawNoNewline) { "A symlink patch must contain one target line without a trailing newline." }
                val target = when (parsed.operation) {
                    Operation.CREATE -> {
                        require(removedTarget == null) { "A symlink create must add one target." }
                        addedTarget
                    }
                    Operation.DELETE -> {
                        require(addedTarget == null) { "A symlink delete must remove one target." }
                        removedTarget
                    }
                    else -> {
                        require(removedTarget != null && addedTarget != null && removedTarget != addedTarget) {
                            "A symlink change must replace one target."
                        }
                        addedTarget
                    }
                }
                changes[changes.lastIndex] = parsed.copy(symlinkTarget = safeSymlinkTarget(requireNotNull(target)))
            }
            if (change.operation == Operation.MODE_EDIT) {
                require(change.fromMode in supportedModes && change.toMode in supportedModes)
            }
        }
        var index = 1
        while (index < changes.size) {
            if (typeChangePair(changes[index - 1], changes[index])) {
                changes[index - 1] = mergeTypeChange(changes[index - 1], changes[index])
                changes.removeAt(index)
            } else {
                index++
            }
        }
        require(paths.isNotEmpty()) { "Paste a unified Git diff first." }
        Patch(text, changes.toList())
    }

    private val supportedModes = setOf("100644", "100755")

    private fun typeChangePair(delete: Change, create: Change): Boolean {
        if (delete.operation != Operation.DELETE || create.operation !in setOf(Operation.CREATE, Operation.CREATE_EXECUTABLE)) return false
        if (delete.source == null || delete.source != create.destination) return false
        return delete.symlink != create.symlink
    }

    private fun mergeTypeChange(delete: Change, create: Change): Change {
        val fromMode = requireNotNull(delete.fromMode)
        val toMode = when {
            create.symlink -> "120000"
            create.operation == Operation.CREATE_EXECUTABLE -> "100755"
            else -> "100644"
        }
        require(fromMode in supportedModes + "120000" && toMode in supportedModes + "120000")
        require((fromMode == "120000") != (toMode == "120000")) { "A type change must switch between a file and a symlink." }
        return Change(
            Operation.TYPECHANGE,
            delete.source,
            create.destination,
            fromMode,
            toMode,
            binary = delete.binary || create.binary,
            symlink = create.symlink,
            symlinkTarget = create.symlinkTarget,
        )
    }

    private fun consumeBinaryPatch(lines: List<String>, start: Int): Int {
        var i = start
        repeat(2) { block ->
            require(binaryBlock.matches(lines.getOrNull(i).orEmpty())) {
                "Expected a Git binary literal or delta block."
            }
            i++
            var payload = 0
            while (i < lines.size && lines[i].isNotEmpty() && !lines[i].startsWith("diff --git ") &&
                !binaryBlock.matches(lines[i])) {
                val line = lines[i]
                require(line.length in 2..80 && line.all { it.code in 33..126 }) {
                    "Invalid Git binary patch payload."
                }
                payload++
                i++
            }
            require(payload > 0) { "Git binary patch block is empty." }
            if (lines.getOrNull(i) == "") i++
            require(block == 0 || i == lines.size || lines[i].startsWith("diff --git ")) {
                "Expected the next file after a Git binary patch."
            }
        }
        return i
    }

    private fun count(value: String): Int =
        if (value.isEmpty()) 1 else value.toIntOrNull()?.takeIf { it in 0..MAX_CHARS }
            ?: error("Unsupported hunk length.")

    /** Same bounded relative-target rule used when reviewing a symlink patch. */
    private const val SAFE_SYMLINK_TARGET = """
import sys
target = sys.argv[1]
if not target or len(target) > 240 or target.startswith("/") or any(ord(char) < 32 for char in target):
    raise SystemExit(1)
parts = target.split("/")
if any(part in ("", ".", "..") or part.lower() == ".git" for part in parts):
    raise SystemExit(1)
"""

    private fun safeSymlinkTarget(target: String): String {
        require(target.isNotEmpty() && target.length <= 240 && !target.startsWith("/") && target.none { it.isISOControl() }) {
            "Only a bounded relative symlink target is supported."
        }
        require(target.split('/').all { it.isNotEmpty() && it != "." && it != ".." && !it.equals(".git", ignoreCase = true) }) {
            "Only a bounded relative symlink target is supported."
        }
        return target
    }

    private fun safePath(path: String): Boolean =
        path.length <= 240 && path.none { it.isISOControl() } && path.split('/').all {
            it.isNotEmpty() && it != "." && it != ".." && !it.equals(".git", ignoreCase = true)
        }

    private fun parseDiffGitHeader(line: String, lines: List<String>, start: Int): Pair<String, String> {
        require(line.startsWith("diff --git ")) { "Expected a standard diff --git header." }
        val rest = line.removePrefix("diff --git ")
        val paths = when {
            rest.startsWith("\"") -> {
                val first = readQuotedPath(rest, 0)
                require(first.second < rest.length && rest[first.second] == ' ') { "Expected a standard diff --git header." }
                first.first to readHeaderPath(rest, first.second + 1)
            }
            rest.contains(" \"") -> {
                val quoted = rest.indexOf(" \"")
                require(quoted > 0) { "Expected a standard diff --git header." }
                rest.substring(0, quoted) to readQuotedPath(rest, quoted + 1).also {
                    require(it.second == rest.length) { "Expected a standard diff --git header." }
                }.first
            }
            else -> return resolveUnquotedHeader(rest, lines, start)
        }
        return stripSide(paths.first, "a/") to stripSide(paths.second, "b/")
    }

    private fun resolveUnquotedHeader(rest: String, lines: List<String>, start: Int): Pair<String, String> {
        require(rest.startsWith("a/")) { "Expected a standard diff --git header." }
        val candidates = mutableListOf<Pair<String, String>>()
        var split = rest.indexOf(" b/")
        while (split >= 0) {
            val source = rest.substring(2, split)
            val destination = rest.substring(split + 3)
            if (safePath(source) && safePath(destination)) candidates += source to destination
            split = rest.indexOf(" b/", split + 1)
        }
        require(candidates.isNotEmpty()) { "Expected a standard diff --git header." }
        if (candidates.size == 1) return candidates.single()
        val hinted = headerHints(lines, start)
        val matched = candidates.filter { candidate ->
            (hinted.first == null || hinted.first == candidate.first) &&
                (hinted.second == null || hinted.second == candidate.second)
        }
        if (matched.size == 1 && (hinted.first != null || hinted.second != null)) return matched.single()
        val samePath = candidates.filter { it.first == it.second }
        require(samePath.size == 1 && hinted.first == null && hinted.second == null) {
            "Expected a standard diff --git header."
        }
        return samePath.single()
    }

    private fun headerHints(lines: List<String>, start: Int): Pair<String?, String?> {
        var source: String? = null
        var destination: String? = null
        var index = start
        while (index < lines.size && !lines[index].startsWith("diff --git ")) {
            val line = lines[index]
            pathAfter(line, "rename from ")?.let { source = it }
            pathAfter(line, "copy from ")?.let { source = it }
            pathAfter(line, "rename to ")?.let { destination = it }
            pathAfter(line, "copy to ")?.let { destination = it }
            fileHeaderPath(line, "---")?.let { source = it }
            fileHeaderPath(line, "+++")?.let { destination = it }
            index++
        }
        return source to destination
    }

    private fun readQuotedPath(text: String, start: Int): Pair<String, Int> {
        require(start < text.length && text[start] == '"') { "Expected a standard diff --git header." }
        var index = start + 1
        while (index < text.length) {
            when (text[index]) {
                '"' -> return unquoteGitPath(text.substring(start, index + 1)) to index + 1
                '\\' -> {
                    require(index + 1 < text.length) { "Unterminated quoted Git path." }
                    index += 2
                }
                else -> index++
            }
        }
        error("Unterminated quoted Git path.")
    }

    private fun readHeaderPath(text: String, start: Int): String {
        require(start < text.length) { "Expected a standard diff --git header." }
        return if (text[start] == '"') {
            val quoted = readQuotedPath(text, start)
            require(quoted.second == text.length) { "Expected a standard diff --git header." }
            quoted.first
        } else text.substring(start)
    }

    private fun stripSide(token: String, prefix: String): String {
        require(token.startsWith(prefix)) { "Expected a standard diff --git header." }
        return token.removePrefix(prefix)
    }

    private fun pathAfter(line: String?, prefix: String): String? {
        if (line == null || !line.startsWith(prefix)) return null
        val token = line.removePrefix(prefix)
        return if (token.startsWith("\"")) unquoteGitPath(token) else token
    }

    private fun matchesFileHeader(line: String?, marker: String, path: String?): Boolean {
        if (line == null) return false
        val trimmed = if (line.endsWith('\t')) line.dropLast(1) else line
        if (path == null) return trimmed == "$marker /dev/null"
        return fileHeaderPath(trimmed, marker) == path
    }

    private fun fileHeaderPath(line: String, marker: String): String? {
        val trimmed = if (line.endsWith('\t')) line.dropLast(1) else line
        if (!trimmed.startsWith("$marker ")) return null
        val token = trimmed.removePrefix("$marker ")
        if (token == "/dev/null") return null
        val prefix = if (marker == "---") "a/" else "b/"
        val decoded = if (token.startsWith("\"")) unquoteGitPath(token) else token
        return decoded.removePrefix(prefix).takeIf { decoded.startsWith(prefix) }
    }

    private fun unquoteGitPath(token: String): String {
        require(token.length >= 2 && token.first() == '"' && token.last() == '"') { "Invalid quoted Git path." }
        val bytes = ArrayList<Byte>()
        var index = 1
        val end = token.length - 1
        while (index < end) {
            val char = token[index++]
            if (char != '\\') {
                require(char.code <= 0x7f) { "Invalid quoted Git path." }
                bytes += char.code.toByte()
                continue
            }
            require(index < end) { "Invalid quoted Git path." }
            when (val escaped = token[index++]) {
                '"' -> bytes += '"'.code.toByte()
                '\\' -> bytes += '\\'.code.toByte()
                't' -> bytes += '\t'.code.toByte()
                'n' -> bytes += '\n'.code.toByte()
                'r' -> bytes += '\r'.code.toByte()
                in '0'..'7' -> {
                    var value = escaped - '0'
                    var digits = 1
                    while (digits < 3 && index < end && token[index] in '0'..'7') {
                        value = value * 8 + (token[index++] - '0')
                        digits++
                    }
                    require(value <= 0xff) { "Invalid quoted Git path." }
                    bytes += value.toByte()
                }
                else -> error("Invalid quoted Git path.")
            }
        }
        val decoded = bytes.toByteArray().toString(Charsets.UTF_8)
        require(decoded.toByteArray(Charsets.UTF_8).contentEquals(bytes.toByteArray())) { "Invalid quoted Git path." }
        return decoded
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Same checks run again immediately before apply. No staging, commits, hooks or task execution. */
    fun command(patch: Patch, expectedHead: String? = null): String = buildString {
        require(expectedHead == null || headPattern.matches(expectedHead))
        appendLine("set -eu")
        appendLine("export LC_ALL=C GIT_OPTIONAL_LOCKS=0")
        appendLine("prefix=\$(git rev-parse --show-prefix)")
        appendLine("test -z \"\$prefix\" || { echo 'Open the Git repository root.'; exit 1; }")
        appendLine("head=\$(git rev-parse --verify HEAD)")
        if (expectedHead != null) {
            appendLine("test \"\$head\" = ${quote(expectedHead)} || { echo 'HEAD changed; review the patch again.'; exit 1; }")
        }
        appendLine("status=\$(git status --porcelain=v1 --untracked-files=all)")
        appendLine("test -z \"\$status\" || { echo 'Working tree is not clean; commit or save changes separately.'; exit 1; }")
        // Do not traverse directory aliases, even if Git itself would reject the path.
        for (path in patch.paths) {
            val parents = path.split('/').dropLast(1)
            for (length in 1..parents.size) {
                val parent = quote(parents.take(length).joinToString("/"))
                appendLine("test ! -L $parent && { test ! -e $parent || test -d $parent; } || { echo 'Unsafe parent directory.'; exit 1; }")
            }
        }
        for (change in patch.changes) {
            change.source?.let { path ->
                appendLine("entry=\$(git --literal-pathspecs ls-files --stage -- ${quote(path)})")
                val expectedMode = change.fromMode
                if (change.operation == Operation.TYPECHANGE) {
                    val fromMode = requireNotNull(change.fromMode)
                    appendLine("case \"\$entry\" in $fromMode\\ *) ;; *) echo 'Patch source type does not match the reviewed old type.'; exit 1;; esac")
                    if (fromMode == "120000") {
                        appendLine("test -L ${quote(path)} || { echo 'Patch source is not a symlink.'; exit 1; }")
                        appendLine("python3 -I -c ${quote(SAFE_SYMLINK_TARGET)} \"\$(readlink -- ${quote(path)})\" || { echo 'Only a bounded relative symlink target is supported.'; exit 1; }")
                    } else {
                        appendLine("test -f ${quote(path)} && test ! -L ${quote(path)} || { echo 'Patch source is not a regular file.'; exit 1; }")
                        if (fromMode == "100755") {
                            appendLine("test -x ${quote(path)} || { echo 'Patch source mode does not match the reviewed old mode.'; exit 1; }")
                        } else {
                            appendLine("test ! -x ${quote(path)} || { echo 'Patch source mode does not match the reviewed old mode.'; exit 1; }")
                        }
                    }
                } else if (change.symlink) {
                    appendLine("case \"\$entry\" in 120000\\ *) ;; *) echo 'Patch source is not a tracked symlink.'; exit 1;; esac")
                    appendLine("test -L ${quote(path)} || { echo 'Patch source is not a symlink.'; exit 1; }")
                } else if (expectedMode != null) {
                    appendLine("case \"\$entry\" in $expectedMode\\ *) ;; *) echo 'Patch source mode does not match the reviewed old mode.'; exit 1;; esac")
                    if (expectedMode == "100755") {
                        appendLine("test -x ${quote(path)} || { echo 'Patch source mode does not match the reviewed old mode.'; exit 1; }")
                    } else {
                        appendLine("test ! -x ${quote(path)} || { echo 'Patch source mode does not match the reviewed old mode.'; exit 1; }")
                    }
                } else if (change.operation == Operation.RENAME || change.operation == Operation.COPY) {
                    // Git records a 100% symlink rename or copy without a mode line.
                    appendLine("case \"\$entry\" in")
                    appendLine("  100644\\ *|100755\\ *) test -f ${quote(path)} && test ! -L ${quote(path)} || { echo 'Patch source is not a regular file.'; exit 1; } ;;")
                    appendLine("  120000\\ *)")
                    appendLine("    test -L ${quote(path)} || { echo 'Patch source is not a symlink.'; exit 1; }")
                    appendLine("    target=\$(readlink -- ${quote(path)}) || { echo 'Patch source symlink target is unreadable.'; exit 1; }")
                    appendLine("    python3 -I -c ${quote(SAFE_SYMLINK_TARGET)} \"\$target\" || { echo 'Only a bounded relative symlink target is supported.'; exit 1; }")
                    appendLine("    ;;")
                    appendLine("  *) echo 'Patch source is not a tracked regular file or symlink.'; exit 1 ;;")
                    appendLine("esac")
                } else {
                    appendLine("case \"\$entry\" in 100644\\ *|100755\\ *) ;; *) echo 'Patch source is not a tracked regular file.'; exit 1;; esac")
                    appendLine("test -f ${quote(path)} && test ! -L ${quote(path)} || { echo 'Patch source is not a regular file.'; exit 1; }")
                }
            }
            if (change.operation in setOf(Operation.CREATE, Operation.CREATE_EXECUTABLE, Operation.RENAME, Operation.RENAME_EDIT, Operation.COPY, Operation.COPY_EDIT)) {
                val target = quote(requireNotNull(change.destination))
                appendLine("test ! -e $target && test ! -L $target || { echo 'Patch destination already exists.'; exit 1; }")
                appendLine("test -z \"\$(git --literal-pathspecs ls-files -- $target)\" || { echo 'Patch destination is already tracked.'; exit 1; }")
                appendLine("if git check-ignore -q -- ./$target; then echo 'Patch destination is ignored by Git.'; exit 1; else code=\$?; test \"\$code\" -eq 1 || exit 1; fi")
            }
        }
        val input = "printf '%s' ${quote(patch.text)}"
        // git apply --index compares the cached stat and rejects a clean file whose ctime second changed.
        appendLine("git update-index -q --refresh || { echo 'Working tree does not match the index.'; exit 1; }")
        appendLine("$input | git apply --check --index -")
        if (expectedHead == null) appendLine("printf 'CV_PATCH_HEAD:%s\\n' \"\$head\"")
        else appendLine("$input | git apply -")
    }

    /** Refuse verification if HEAD changed or the reviewed text cannot be reverse-checked. */
    fun verificationPrefix(patch: Patch, head: String): String = buildString {
        require(headPattern.matches(head))
        appendLine("set -eu")
        appendLine("export LC_ALL=C GIT_OPTIONAL_LOCKS=0")
        appendLine("test \"\$(git rev-parse --show-prefix)\" = '' || { echo 'Verification requires the Git root.'; exit 2; }")
        appendLine("test \"\$(git rev-parse --verify HEAD)\" = ${quote(head)} || { echo 'Verification blocked: HEAD changed.'; exit 2; }")
        // Verification must use the same confined parent paths as apply.
        for (path in patch.paths) {
            val parents = path.split('/').dropLast(1)
            for (length in 1..parents.size) {
                val parent = quote(parents.take(length).joinToString("/"))
                appendLine("test ! -L $parent && { test ! -e $parent || test -d $parent; } || { echo 'Verification blocked: unsafe parent directory.'; exit 2; }")
            }
        }
        val copies = patch.changes.filter { it.operation == Operation.COPY || it.operation == Operation.COPY_EDIT }
        if (copies.isEmpty()) {
            appendLine("printf '%s' ${quote(patch.text)} | git apply --reverse --check - || { echo 'Verification blocked: reviewed patch not present.'; exit 2; }")
        } else {
            // git apply --reverse treats this copy form as recreating the source, which already exists.
            if (copies.size != patch.changes.size) {
                appendLine("echo 'Verification blocked: copy verification cannot be combined with other file operations.'; exit 2")
            }
            for (change in copies) {
                val source = quote(requireNotNull(change.source))
                val destination = quote(requireNotNull(change.destination))
                appendLine("case \"\$(git --literal-pathspecs ls-tree HEAD -- $source)\" in")
                appendLine("  120000\\ *) test -L $source && test \"\$(readlink -- $source)\" = \"\$(git cat-file blob HEAD:$source)\" || { echo 'Verification blocked: reviewed copy source changed.'; exit 2; } ;;")
                appendLine("  100644\\ *) test -f $source && test ! -L $source && test ! -x $source || { echo 'Verification blocked: reviewed copy source changed.'; exit 2; } ;;")
                appendLine("  100755\\ *) test -f $source && test ! -L $source && test -x $source || { echo 'Verification blocked: reviewed copy source changed.'; exit 2; } ;;")
                appendLine("  *) echo 'Verification blocked: reviewed copy source missing from HEAD.'; exit 2 ;;")
                appendLine("esac")
                appendLine("if test ! -L $source; then git cat-file -e HEAD:$source && git cat-file blob HEAD:$source | cmp -s -- - $source || { echo 'Verification blocked: reviewed copy source changed.'; exit 2; }; fi")
                appendLine("if test -L $source; then")
                appendLine("  test -L $destination || { echo 'Verification blocked: reviewed copy not present.'; exit 2; }")
                appendLine("  test \"\$(readlink -- $source)\" = \"\$(readlink -- $destination)\" || { echo 'Verification blocked: reviewed copy not present.'; exit 2; }")
                appendLine("  python3 -I -c ${quote(SAFE_SYMLINK_TARGET)} \"\$(readlink -- $destination)\" || { echo 'Verification blocked: reviewed copy not present.'; exit 2; }")
                appendLine("else")
                appendLine("  test -f $source && test ! -L $source && test -f $destination && test ! -L $destination || { echo 'Verification blocked: reviewed copy not present.'; exit 2; }")
                if (change.toMode == null) {
                    appendLine("  test \"\$(stat -c %a -- $source)\" = \"\$(stat -c %a -- $destination)\" || { echo 'Verification blocked: reviewed copy not present.'; exit 2; }")
                } else {
                    val toMode = change.toMode
                    if (toMode == "100755") {
                        appendLine("  test -x $destination || { echo 'Verification blocked: reviewed copy mode not present.'; exit 2; }")
                    } else {
                        appendLine("  test ! -x $destination || { echo 'Verification blocked: reviewed copy mode not present.'; exit 2; }")
                    }
                }
                if (change.operation == Operation.COPY) {
                    appendLine("  cmp -s -- $source $destination || { echo 'Verification blocked: reviewed copy not present.'; exit 2; }")
                } else if (change.binary) {
                    appendLine("  printf '%s' ${quote(patch.text)} | python3 -I -c ${quote(BINARY_COPY_EDIT_VERIFY)} $source $destination || { echo 'Verification blocked: reviewed copy edit not present.'; exit 2; }")
                } else {
                    appendLine("  printf '%s' ${quote(patch.text)} | python3 -I -c ${quote(COPY_EDIT_VERIFY)} $source $destination || { echo 'Verification blocked: reviewed copy edit not present.'; exit 2; }")
                }
                appendLine("fi")
            }
        }
        for (change in patch.changes) {
            val renamed = change.operation in setOf(Operation.RENAME, Operation.RENAME_EDIT, Operation.COPY, Operation.COPY_EDIT)
            if (change.operation != Operation.MODE && change.operation != Operation.MODE_EDIT && !(renamed && change.toMode != null)) continue
            val path = quote(requireNotNull(if (renamed) change.destination else change.source))
            val toMode = requireNotNull(change.toMode)
            appendLine("test -f $path && test ! -L $path || { echo 'Verification blocked: reviewed mode change not present.'; exit 2; }")
            if (toMode == "100755") {
                appendLine("test -x $path || { echo 'Verification blocked: reviewed mode change not present.'; exit 2; }")
            } else {
                appendLine("test ! -x $path || { echo 'Verification blocked: reviewed mode change not present.'; exit 2; }")
            }
            if (change.operation == Operation.MODE) {
                appendLine("git cat-file blob HEAD:$path | cmp -s -- - $path || { echo 'Verification blocked: reviewed mode change not present.'; exit 2; }")
            }
        }
        for (change in patch.changes.filter { it.operation == Operation.TYPECHANGE }) {
            val path = quote(requireNotNull(change.source))
            val toMode = requireNotNull(change.toMode)
            if (toMode == "120000") {
                val target = quote(requireNotNull(change.symlinkTarget))
                appendLine("test -L $path && test \"\$(readlink -- $path)\" = $target || { echo 'Verification blocked: reviewed type change not present.'; exit 2; }")
                appendLine("python3 -I -c ${quote(SAFE_SYMLINK_TARGET)} \"\$(readlink -- $path)\" || { echo 'Verification blocked: reviewed type change not present.'; exit 2; }")
            } else {
                appendLine("test -f $path && test ! -L $path || { echo 'Verification blocked: reviewed type change not present.'; exit 2; }")
                if (toMode == "100755") {
                    appendLine("test -x $path || { echo 'Verification blocked: reviewed type change not present.'; exit 2; }")
                } else {
                    appendLine("test ! -x $path || { echo 'Verification blocked: reviewed type change not present.'; exit 2; }")
                }
            }
        }
        for (change in patch.changes.filter { it.symlink && it.operation != Operation.TYPECHANGE }) {
            if (change.operation == Operation.DELETE) {
                val path = quote(requireNotNull(change.source))
                appendLine("test ! -e $path && test ! -L $path || { echo 'Verification blocked: reviewed symlink change not present.'; exit 2; }")
            } else {
                val path = quote(requireNotNull(if (change.operation == Operation.CREATE) change.destination else change.source))
                val target = quote(requireNotNull(change.symlinkTarget))
                appendLine("test -L $path && test \"\$(readlink -- $path)\" = $target || { echo 'Verification blocked: reviewed symlink change not present.'; exit 2; }")
            }
        }
        // Git reverse-check can succeed after a renamed symlink is retargeted or replaced with a file.
        for (change in patch.changes.filter { it.operation == Operation.RENAME }) {
            val source = quote(requireNotNull(change.source))
            val destination = quote(requireNotNull(change.destination))
            appendLine("case \"\$(git --literal-pathspecs ls-tree HEAD -- $source)\" in")
            appendLine("  120000\\ *)")
            appendLine("    test ! -e $source && test ! -L $source && test -L $destination || { echo 'Verification blocked: reviewed symlink rename not present.'; exit 2; }")
            appendLine("    test \"\$(readlink -- $destination)\" = \"\$(git cat-file blob HEAD:$source)\" || { echo 'Verification blocked: reviewed symlink rename not present.'; exit 2; }")
            appendLine("    python3 -I -c ${quote(SAFE_SYMLINK_TARGET)} \"\$(readlink -- $destination)\" || { echo 'Verification blocked: reviewed symlink rename not present.'; exit 2; }")
            appendLine("    ;;")
            appendLine("esac")
        }
        appendLine("echo 'Reviewed repair preflight passed; starting configured task.'")
    }

    /** Apply one reviewed copy-edit section to the current source and require the destination to match. */
    private const val COPY_EDIT_VERIFY = """
import pathlib, sys
source, destination = sys.argv[1], sys.argv[2]
text = sys.stdin.read().replace("\r\n", "\n")
lines = text.split("\n")
def unquote(token):
    if not token.startswith('"'):
        return token
    if len(token) < 2 or not token.endswith('"'):
        raise SystemExit(2)
    out = bytearray()
    index = 1
    end = len(token) - 1
    while index < end:
        char = token[index]
        index += 1
        if char != '\\':
            code = ord(char)
            if code > 127:
                raise SystemExit(2)
            out.append(code)
            continue
        if index >= end:
            raise SystemExit(2)
        escaped = token[index]
        index += 1
        if escaped in '"\\':
            out.append(ord(escaped))
        elif escaped == 't':
            out.append(9)
        elif escaped == 'n':
            out.append(10)
        elif escaped == 'r':
            out.append(13)
        elif escaped in '01234567':
            value = ord(escaped) - 48
            digits = 1
            while digits < 3 and index < end and token[index] in '01234567':
                value = value * 8 + ord(token[index]) - 48
                index += 1
                digits += 1
            if value > 255:
                raise SystemExit(2)
            out.append(value)
        else:
            raise SystemExit(2)
    return out.decode('utf-8')

def read_quoted(text, start):
    if start >= len(text) or text[start] != '"':
        raise SystemExit(2)
    index = start + 1
    while index < len(text):
        if text[index] == '"':
            return unquote(text[start:index + 1]), index + 1
        if text[index] == '\\':
            index += 2
        else:
            index += 1
    raise SystemExit(2)

def header_paths(line):
    if not line.startswith("diff --git "):
        return None
    rest = line[len("diff --git "):]
    try:
        if rest.startswith('"'):
            first, index = read_quoted(rest, 0)
            if index >= len(rest) or rest[index] != ' ':
                return None
            second = unquote(rest[index + 1:]) if rest[index + 1:].startswith('"') else rest[index + 1:]
        elif ' "' in rest:
            split = rest.index(' "')
            first = rest[:split]
            second, index = read_quoted(rest, split + 1)
            if index != len(rest):
                return None
        else:
            marker = " b/"
            found = []
            split = rest.find(marker)
            while split >= 0:
                left = rest[2:split] if rest.startswith("a/") else ""
                right = rest[split + 3:]
                if left and right:
                    found.append((left, right))
                split = rest.find(marker, split + 1)
            exact = [pair for pair in found if pair == (source, destination)]
            if len(exact) == 1:
                return exact[0]
            if len(found) == 1:
                return found[0]
            return None
        if first.startswith("a/") and second.startswith("b/"):
            return first[2:], second[2:]
    except Exception:
        return None
    return None

def file_header(line, marker, side, path):
    trimmed = line[:-1] if line.endswith('\t') else line
    if not trimmed.startswith(marker + " "):
        return False
    token = trimmed[len(marker) + 1:]
    decoded = unquote(token) if token.startswith('"') else token
    return decoded == side + "/" + path

start = next((i for i, line in enumerate(lines) if header_paths(line) == (source, destination)), None)
if start is None:
    raise SystemExit(2)
end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith("diff --git ")), len(lines))
section = lines[start:end]
header = next((i for i, line in enumerate(section) if file_header(line, "---", "a", source)), None)
if header is None:
    raise SystemExit(2)
if header + 1 >= len(section) or not file_header(section[header + 1], "+++", "b", destination):
    raise SystemExit(2)
body = pathlib.Path(source).read_bytes()
if b"\r" in body:
    raise SystemExit(2)
source_ended = body.endswith(b"\n")
source_lines = body.split(b"\n")
if source_ended:
    source_lines = source_lines[:-1]
source_lines = [line.decode("utf-8") for line in source_lines]
result = []
cursor = 0
index = header + 2
saw_hunk = False
dest_ended = True
while index < len(section) and section[index].startswith("@@ "):
    saw_hunk = True
    try:
        old_start = int(section[index].split(" ")[1][1:].split(",")[0])
    except Exception:
        raise SystemExit(2)
    index += 1
    old_index = 0 if old_start == 0 else old_start - 1
    if old_index < cursor or old_index > len(source_lines):
        raise SystemExit(2)
    result.extend(source_lines[cursor:old_index])
    cursor = old_index
    last_old = None
    while index < len(section) and not section[index].startswith("@@ ") and not section[index].startswith("diff --git "):
        line = section[index]
        index += 1
        if line == "":
            break
        if line == "\\ No newline at end of file":
            if last_old is None:
                raise SystemExit(2)
            if last_old:
                if cursor != len(source_lines) or source_ended:
                    raise SystemExit(2)
            else:
                dest_ended = False
            continue
        if not line or line[0] not in " +-":
            raise SystemExit(2)
        payload = line[1:]
        if line[0] in " -":
            if cursor >= len(source_lines) or source_lines[cursor] != payload:
                raise SystemExit(2)
            cursor += 1
            last_old = True
            if line[0] == " ":
                result.append(payload)
                dest_ended = True
        else:
            result.append(payload)
            last_old = False
            dest_ended = True
result.extend(source_lines[cursor:])
if cursor < len(source_lines):
    dest_ended = source_ended
if not saw_hunk:
    raise SystemExit(2)
encoded = b"\n".join(item.encode("utf-8") for item in result)
if result and dest_ended:
    encoded += b"\n"
if pathlib.Path(destination).read_bytes() != encoded:
    raise SystemExit(2)
"""

    /** Apply the first Git binary block to the current source and require the destination bytes to match. */
    private const val BINARY_COPY_EDIT_VERIFY = """
import pathlib, sys, zlib
source, destination = sys.argv[1], sys.argv[2]
text = sys.stdin.read().replace("\r\n", "\n")
lines = text.split("\n")
def unquote(token):
    if not token.startswith('"'):
        return token
    if len(token) < 2 or not token.endswith('"'):
        raise SystemExit(2)
    out = bytearray()
    index = 1
    end = len(token) - 1
    while index < end:
        char = token[index]
        index += 1
        if char != '\\':
            code = ord(char)
            if code > 127:
                raise SystemExit(2)
            out.append(code)
            continue
        if index >= end:
            raise SystemExit(2)
        escaped = token[index]
        index += 1
        if escaped in '"\\':
            out.append(ord(escaped))
        elif escaped == 't':
            out.append(9)
        elif escaped == 'n':
            out.append(10)
        elif escaped == 'r':
            out.append(13)
        elif escaped in '01234567':
            value = ord(escaped) - 48
            digits = 1
            while digits < 3 and index < end and token[index] in '01234567':
                value = value * 8 + ord(token[index]) - 48
                index += 1
                digits += 1
            if value > 255:
                raise SystemExit(2)
            out.append(value)
        else:
            raise SystemExit(2)
    return out.decode('utf-8')

def read_quoted(text, start):
    if start >= len(text) or text[start] != '"':
        raise SystemExit(2)
    index = start + 1
    while index < len(text):
        if text[index] == '"':
            return unquote(text[start:index + 1]), index + 1
        if text[index] == '\\':
            index += 2
        else:
            index += 1
    raise SystemExit(2)

def header_paths(line):
    if not line.startswith("diff --git "):
        return None
    rest = line[len("diff --git "):]
    try:
        if rest.startswith('"'):
            first, index = read_quoted(rest, 0)
            if index >= len(rest) or rest[index] != ' ':
                return None
            second = unquote(rest[index + 1:]) if rest[index + 1:].startswith('"') else rest[index + 1:]
        elif ' "' in rest:
            split = rest.index(' "')
            first = rest[:split]
            second, index = read_quoted(rest, split + 1)
            if index != len(rest):
                return None
        else:
            marker = " b/"
            found = []
            split = rest.find(marker)
            while split >= 0:
                left = rest[2:split] if rest.startswith("a/") else ""
                right = rest[split + 3:]
                if left and right:
                    found.append((left, right))
                split = rest.find(marker, split + 1)
            exact = [pair for pair in found if pair == (source, destination)]
            if len(exact) == 1:
                return exact[0]
            if len(found) == 1:
                return found[0]
            return None
        if first.startswith("a/") and second.startswith("b/"):
            return first[2:], second[2:]
    except Exception:
        return None
    return None

start = next((i for i, line in enumerate(lines) if header_paths(line) == (source, destination)), None)
if start is None:
    raise SystemExit(2)
end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith("diff --git ")), len(lines))
section = lines[start:end]
try:
    patch_at = section.index("GIT binary patch")
except ValueError:
    raise SystemExit(2)
alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz!#$%&()*+-;<=>?@^_" + chr(96) + "{|}~"
decode = {char: index for index, char in enumerate(alphabet)}

def line_length(char):
    if "A" <= char <= "Z":
        return ord(char) - ord("A") + 1
    if "a" <= char <= "z":
        return ord(char) - ord("a") + 27
    raise SystemExit(2)

def decode_line(line):
    if len(line) < 2:
        raise SystemExit(2)
    size = line_length(line[0])
    payload = line[1:]
    out = bytearray()
    index = 0
    while len(out) < size:
        chunk = payload[index:index + 5]
        index += 5
        if len(chunk) < 4:
            raise SystemExit(2)
        acc = 0
        for offset in range(5):
            acc = acc * 85 + (decode[chunk[offset]] if offset < len(chunk) else 84)
        for shift in (24, 16, 8, 0):
            if len(out) < size:
                out.append((acc >> shift) & 0xff)
    return bytes(out)

def inflate(block):
    kind, size_text = block[0].split()
    size = int(size_text)
    raw = b"".join(decode_line(line) for line in block[1:])
    data = zlib.decompress(raw)
    if len(data) != size:
        raise SystemExit(2)
    return kind, data

def varint(buf, index):
    shift = 0
    value = 0
    while True:
        if index >= len(buf):
            raise SystemExit(2)
        byte = buf[index]
        index += 1
        value |= (byte & 0x7f) << shift
        if byte & 0x80 == 0:
            return value, index
        shift += 7
        if shift > 28:
            raise SystemExit(2)

def apply_delta(base, delta):
    src_size, index = varint(delta, 0)
    dst_size, index = varint(delta, index)
    if src_size != len(base) or dst_size > 8 * 1024 * 1024:
        raise SystemExit(2)
    out = bytearray()
    while index < len(delta):
        command = delta[index]
        index += 1
        if command & 0x80:
            offset = 0
            size = 0
            if command & 0x01:
                offset = delta[index]; index += 1
            if command & 0x02:
                offset |= delta[index] << 8; index += 1
            if command & 0x04:
                offset |= delta[index] << 16; index += 1
            if command & 0x08:
                offset |= delta[index] << 24; index += 1
            if command & 0x10:
                size = delta[index]; index += 1
            if command & 0x20:
                size |= delta[index] << 8; index += 1
            if command & 0x40:
                size |= delta[index] << 16; index += 1
            if size == 0:
                size = 0x10000
            piece = base[offset:offset + size]
            if len(piece) != size:
                raise SystemExit(2)
            out.extend(piece)
        elif command:
            out.extend(delta[index:index + command])
            index += command
        else:
            raise SystemExit(2)
        if len(out) > dst_size:
            raise SystemExit(2)
    if len(out) != dst_size:
        raise SystemExit(2)
    return bytes(out)

block = []
index = patch_at + 1
if index >= len(section) or not (section[index].startswith("literal ") or section[index].startswith("delta ")):
    raise SystemExit(2)
block.append(section[index])
index += 1
while index < len(section) and section[index]:
    block.append(section[index])
    index += 1
kind, data = inflate(block)
base = pathlib.Path(source).read_bytes()
result = apply_delta(base, data) if kind == "delta" else data
if pathlib.Path(destination).read_bytes() != result:
    raise SystemExit(2)
"""

    fun checkedHead(output: String): String? = output.lineSequence()
        .mapNotNull { it.trim().takeIf { line -> line.startsWith("CV_PATCH_HEAD:") }?.substringAfter(':') }
        .filter { headPattern.matches(it) }.singleOrNull()
}
