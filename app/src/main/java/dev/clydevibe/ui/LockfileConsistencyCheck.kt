package dev.clydevibe.ui

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption

/** Static, read-only comparison of root manifest declarations with lockfile entries. No resolver. */
internal object LockfileConsistencyCheck {
    const val MANIFEST_BYTES = 256 * 1024
    const val LOCK_BYTES = 2 * 1024 * 1024
    private const val MAX_DECLARATIONS = 2_000
    private const val MAX_LOCK_ENTRIES = 20_000
    private const val MAX_PYPROJECT_ARRAY_CHARS = 8 * 1024
    private const val MAX_PYPROJECT_ARRAY_LINES = 64

    enum class Status { MATCH, DIFFERENT, MISSING_FROM_LOCK, UNCHECKED }
    data class Row(val ecosystem: String, val section: String, val name: String, val status: Status)
    data class Report(val notes: List<String>, val rows: List<Row>)
    private data class Outcome(val rows: List<Row>, val note: String)

    private val composerName = Regex("""[a-zA-Z0-9][a-zA-Z0-9_.-]{0,98}/[a-zA-Z0-9][a-zA-Z0-9_.-]{0,98}""")
    private val cargoName = Regex("""[A-Za-z][A-Za-z0-9_-]{0,63}""")
    private val cargoVersion = Regex("""(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?""")
    private val stableSemver = Regex("""(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)""")
    private val pepName = Regex("""[A-Za-z0-9](?:[A-Za-z0-9._-]{0,211}[A-Za-z0-9])?""")
    private val pepVersion = Regex("""(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))*(?:(?:a|b|rc)(?:0|[1-9][0-9]*))?(?:\.post(?:0|[1-9][0-9]*))?(?:\.dev(?:0|[1-9][0-9]*))?""")
    private val pepNormalize = Regex("""[-_.]+""")
    private val gemName = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,99}""")
    private val gemExact = Regex("""[0-9]+(?:\.[0-9A-Za-z]+)+""")
    private val poetryVersion = Regex("""[0-9]+(?:\.[0-9]+){0,3}(?:(?:a|b|rc|\.post|\.dev)[0-9]+)?(?:\+[0-9A-Za-z.-]+)?""")
    private val poetryLockVersion = Regex("""[A-Za-z0-9][A-Za-z0-9.+!_-]{0,127}""")
    private val lockValue = Regex("""[A-Za-z0-9][A-Za-z0-9._+~:-]{0,127}""")

    fun inspectAll(root: File): Report {
        val project = runCatching { root.canonicalFile }.getOrElse {
            return Report(listOf("Comparison unavailable: invalid project path."), emptyList())
        }
        val outcomes = mutableListOf<Outcome>()
        val notes = mutableListOf<String>()
        val checks = listOf(
            Triple("composer.json", "Composer", ::checkComposer),
            Triple("Cargo.toml", "Cargo", ::checkCargo),
            Triple("Pipfile", "Pipfile", ::checkPipfile),
            Triple("Gemfile", "Bundler", ::checkBundler),
            Triple("pyproject.toml", "Poetry", ::checkPoetry),
        )
        for ((manifest, label, check) in checks) {
            val file = File(project, manifest)
            if (!present(file)) continue
            val outcome = runCatching { check(project) }.getOrElse {
                Outcome(emptyList(), "$label: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (outcomes.isEmpty()) {
            return Report(listOf("No supported root manifest was found (composer.json, Cargo.toml, Pipfile, Gemfile, pyproject.toml)."), emptyList())
        }
        return Report(notes, outcomes.flatMap { it.rows })
    }

    private fun summary(ecosystem: String, rows: List<Row>, detail: String): Outcome {
        val counts = Status.entries.associateWith { status -> rows.count { it.status == status } }
        return Outcome(rows, "$ecosystem: ${counts[Status.MATCH]} matching, ${counts[Status.DIFFERENT]} different, " +
            "${counts[Status.MISSING_FROM_LOCK]} missing from lock, ${counts[Status.UNCHECKED]} unchecked. $detail")
    }

    private fun checkComposer(project: File): Outcome {
        val manifestFile = File(project, "composer.json")
        val lockFile = File(project, "composer.lock")
        if (!present(lockFile)) return Outcome(emptyList(), "Composer: no composer.lock present.")
        val manifest = readJsonObject(manifestFile, MANIFEST_BYTES)
        val lock = readJsonObject(lockFile, LOCK_BYTES)
        val locked = mapOf(
            "require" to composerLockSection(lock, "packages"),
            "require-dev" to composerLockSection(lock, "packages-dev"),
        )
        val rows = mutableListOf<Row>()
        for (section in listOf("require", "require-dev")) {
            if (!manifest.has(section)) continue
            val declared = manifest.getJSONObject(section)
            if (rows.size + declared.length() > MAX_DECLARATIONS) error("Too many declarations")
            for (name in declared.keys().asSequence().sorted()) {
                val value = declared.get(name)
                require(value is String && value.length <= 256)
                if (!name.contains('/')) continue
                require(name.length <= 214 && composerName.matches(name))
                // A dev requirement may already be part of the production lock graph.
                val lockVersion = locked.getValue(section)[name]
                    ?: if (section == "require-dev") locked.getValue("require")[name] else null
                val status = when {
                    lockVersion == null -> Status.MISSING_FROM_LOCK
                    !ComposerDependencyMutation.validVersion(value) -> Status.UNCHECKED
                    lockVersion.removePrefix("v") == value.removePrefix("v") -> Status.MATCH
                    else -> Status.DIFFERENT
                }
                rows += Row("Composer", section, name, status)
            }
        }
        return summary("Composer", rows.sortedWith(compareBy<Row> { it.section }.thenBy { it.name }),
            "Exact plain requirements compare with composer.lock; platform requirements and ranges are not resolved. Lock-only transitive packages are not listed. No Composer command was executed.")
    }

    private fun composerLockSection(lock: JSONObject, key: String): Map<String, String> {
        if (!lock.has(key)) return emptyMap()
        val array = lock.getJSONArray(key)
        require(array.length() <= MAX_LOCK_ENTRIES)
        val result = linkedMapOf<String, String>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val name = item.getString("name")
            val version = item.getString("version")
            require(name.length <= 214 && composerName.matches(name) && version.length <= 128 && lockValue.matches(version))
            require(result.put(name, version) == null)
        }
        return result
    }

    private data class CargoRequirement(val kind: Kind, val version: String?) {
        enum class Kind { EXACT, CARET, UNCHECKED }
    }

    private fun cargoRequirement(raw: String): CargoRequirement {
        val value = raw.trim()
        if (value.startsWith("=")) {
            val version = value.substring(1).trim()
            return if (cargoVersion.matches(version) && '+' !in version)
                CargoRequirement(CargoRequirement.Kind.EXACT, version)
            else CargoRequirement(CargoRequirement.Kind.UNCHECKED, null)
        }
        val plain = value.removePrefix("^")
        return if (stableSemver.matches(plain)) CargoRequirement(CargoRequirement.Kind.CARET, plain)
        else CargoRequirement(CargoRequirement.Kind.UNCHECKED, null)
    }

    private fun checkCargo(project: File): Outcome {
        val manifestFile = File(project, "Cargo.toml")
        val lockFile = File(project, "Cargo.lock")
        if (!present(lockFile)) return Outcome(emptyList(), "Cargo: no Cargo.lock present.")
        val declared = parseCargoManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseCargoLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { (section, name, raw) ->
            val requirement = cargoRequirement(raw)
            val versions = locked[name]
            val status = when {
                versions.isNullOrEmpty() -> Status.MISSING_FROM_LOCK
                requirement.kind == CargoRequirement.Kind.UNCHECKED -> Status.UNCHECKED
                requirement.kind == CargoRequirement.Kind.EXACT -> if (versions.any { it.substringBefore('+') == requirement.version }) Status.MATCH else Status.DIFFERENT
                else -> if (versions.any { cargoCaretMatches(requirement.version!!, it) }) Status.MATCH else Status.DIFFERENT
            }
            Row("Cargo", section, name, status)
        }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
        return summary("Cargo", rows,
            "Only simple string dependency declarations are evaluated; exact =versions and plain stable caret versions are compared with Cargo.lock. Lock-only transitive crates, features, target rules, workspaces, patches and replacements are not evaluated. No Cargo command was executed.")
    }

    private fun cargoCaretMatches(required: String, locked: String): Boolean {
        val req = stableSemver.matchEntire(required)?.groupValues ?: return false
        val lock = stableSemver.matchEntire(locked.substringBefore('+'))?.groupValues ?: return false
        val r = listOf(req[1].toLong(), req[2].toLong(), req[3].toLong())
        val l = listOf(lock[1].toLong(), lock[2].toLong(), lock[3].toLong())
        if (r[0] > 0) return l[0] == r[0] && compareTriple(l, r) >= 0
        if (r[1] > 0) return l[0] == 0L && l[1] == r[1] && compareTriple(l, r) >= 0
        return l == r
    }

    private fun compareTriple(a: List<Long>, b: List<Long>): Int {
        for (i in 0..2) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return 0
    }

    private fun parseCargoManifest(text: String): List<Triple<String, String, String>> {
        require(!text.contains("\"\"\"") && !text.contains("'''"))
        val sections = setOf("dependencies", "dev-dependencies", "build-dependencies")
        val header = Regex("""^\s*\[(?!\[)\s*([^\[\]]*?)\s*\]\s*(?:#.*)?$""")
        val entry = Regex("""^\s*(?:"([^"]+)"|([A-Za-z][A-Za-z0-9_-]*))\s*=\s*"([^"\\]*)"\s*(?:#.*)?$""")
        val result = mutableListOf<Triple<String, String, String>>()
        val seen = mutableSetOf<String>()
        var table: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            val head = header.matchEntire(raw)
            if (head != null) { table = head.groupValues[1]; continue }
            if (raw.trimStart().startsWith("[[")) { table = null; continue }
            val section = table ?: continue
            if (section !in sections) continue
            val hit = entry.matchEntire(raw) ?: error("Unsupported Cargo dependency entry")
            val name = hit.groupValues[1].ifEmpty { hit.groupValues[2] }
            val key = section + "\u0000" + name.lowercase()
            require(name.length <= 64 && cargoName.matches(name) && seen.add(key))
            result += Triple(section, name, hit.groupValues[3])
            require(result.size <= MAX_DECLARATIONS)
        }
        return result
    }

    private fun parseCargoLock(text: String): Map<String, List<String>> {
        val result = linkedMapOf<String, MutableList<String>>()
        var inPackage = false
        var name: String? = null
        var version: String? = null
        var count = 0
        fun flush() {
            if (!inPackage) return
            val pkg = name
            val ver = version
            require(pkg != null && ver != null && cargoName.matches(pkg) && cargoVersion.matches(ver))
            if (++count > MAX_LOCK_ENTRIES) error("Too many Cargo.lock packages")
            val versions = result.getOrPut(pkg) { mutableListOf() }
            require(ver !in versions)
            versions += ver
        }
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line == "[[package]]" -> { flush(); inPackage = true; name = null; version = null }
                line.startsWith("[") -> { flush(); inPackage = false; name = null; version = null }
                inPackage -> {
                    val n = Regex("""^name\s*=\s*"([^"]+)"\s*$""").matchEntire(line)
                    val v = Regex("""^version\s*=\s*"([^"]+)"\s*$""").matchEntire(line)
                    if (n != null) { require(name == null); name = n.groupValues[1] }
                    else if (v != null) { require(version == null); version = v.groupValues[1] }
                }
            }
        }
        flush()
        return result
    }

    private fun checkPipfile(project: File): Outcome {
        val manifestFile = File(project, "Pipfile")
        val lockFile = File(project, "Pipfile.lock")
        if (!present(lockFile)) return Outcome(emptyList(), "Pipfile: no Pipfile.lock present.")
        val declared = parsePipfile(readText(manifestFile, MANIFEST_BYTES))
        val lock = readJsonObject(lockFile, LOCK_BYTES)
        val defaultLocked = pipfileLockSection(lock, "default")
        val developLocked = pipfileLockSection(lock, "develop")
        val rows = mutableListOf<Row>()
        for ((section, name, constraint) in declared) {
            val lockedName = pepNormalize.replace(name, "-").lowercase()
            val locked = (if (section == "packages") defaultLocked else developLocked)[lockedName]
            val status = when {
                locked == null -> Status.MISSING_FROM_LOCK
                constraint == "*" -> Status.MATCH
                constraint.startsWith("==") && pepVersion.matches(constraint.substring(2)) ->
                    if (locked == constraint) Status.MATCH else Status.DIFFERENT
                else -> Status.UNCHECKED
            }
            rows += Row("Pipfile", section, name, status)
        }
        return summary("Pipfile", rows.sortedWith(compareBy<Row> { it.section }.thenBy { it.name }),
            "Exact ==version and wildcard declarations are compared with Pipfile.lock; other constraints are unchecked. Lock-only transitive packages are not listed. No pipenv or pip command was executed.")
    }

    private fun pipfileLockSection(lock: JSONObject, key: String): Map<String, String> {
        if (!lock.has(key)) return emptyMap()
        val obj = lock.getJSONObject(key)
        require(obj.length() <= MAX_LOCK_ENTRIES)
        val result = linkedMapOf<String, String>()
        for (name in obj.keys()) {
            val norm = pepNormalize.replace(name, "-").lowercase()
            require(norm.isNotEmpty() && norm.length <= 214 && lockValue.matches(name))
            val item = obj.getJSONObject(name)
            val version = item.getString("version")
            require(version.startsWith("==") && version.length <= 130 && version.substring(2).let { pepVersion.matches(it) })
            require(result.put(norm, version) == null)
        }
        return result
    }

    private fun parsePipfile(text: String): List<Triple<String, String, String>> {
        require(!text.contains("\"\"\"") && !text.contains("'''"))
        val sections = listOf("packages", "dev-packages")
        val header = Regex("""^\s*\[\[?\s*([^\[\]]*?)\s*\]\]?\s*(?:#.*)?$""")
        val entry = Regex("""^\s*([A-Za-z0-9][A-Za-z0-9._-]{0,211})\s*=\s*(?:"([^"\\]*)"|'([^'\\]*)')\s*(?:#.*)?$""")
        val result = mutableListOf<Triple<String, String, String>>()
        val seen = mutableSetOf<String>()
        var table: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            if (line.startsWith("[")) {
                val hit = header.matchEntire(raw) ?: error("Unsupported Pipfile table")
                table = hit.groupValues[1].takeIf { it in sections }
                continue
            }
            val section = table ?: continue
            val hit = entry.matchEntire(raw) ?: error("Unsupported Pipfile dependency entry")
            val name = hit.groupValues[1]
            val constraint = hit.groupValues[2].ifEmpty { hit.groupValues[3] }
            require(pepName.matches(name) && constraint.length <= 256)
            val key = section + "\u0000" + pepNormalize.replace(name, "-").lowercase()
            require(seen.add(key))
            result += Triple(section, name, constraint)
            require(result.size <= MAX_DECLARATIONS)
        }
        return result
    }

    private fun checkBundler(project: File): Outcome {
        val manifestFile = File(project, "Gemfile")
        val lockFile = File(project, "Gemfile.lock")
        if (!present(lockFile)) return Outcome(emptyList(), "Bundler: no Gemfile.lock present.")
        val declared = parseGemfile(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseGemfileLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { (name, constraint) ->
            val versions = locked[name]
            val status = when {
                versions.isNullOrEmpty() -> Status.MISSING_FROM_LOCK
                constraint == null -> Status.UNCHECKED
                constraint == "*" -> Status.MATCH
                gemExact.matches(constraint) -> if (versions.any { it == constraint }) Status.MATCH else Status.DIFFERENT
                else -> Status.UNCHECKED
            }
            Row("Bundler", "gem", name, status)
        }.sortedBy { it.name }
        return summary("Bundler", rows,
            "Only simple Gemfile gem declarations with an exact version are compared with Gemfile.lock; options, groups and ranges are unchecked or ignored. Lock-only transitive gems are not listed. No Bundler command was executed.")
    }

    private fun parseGemfile(text: String): List<Pair<String, String?>> {
        val lineStart = Regex("""^\s*gem\s*(\(?)\s*(?:"([^"]+)"|'([^']+)')(.*)$""")
        val simpleRest = Regex("""^(?:#.*)?$""")
        val constraintOnly = Regex("""^,\s*(?:"([^"]+)"|'([^']+)')\s*(?:#.*)?$""")
        val result = mutableListOf<Pair<String, String?>>()
        val seen = mutableSetOf<String>()
        var blockComment = false
        for (raw in text.lineSequence()) {
            if (raw.startsWith("=begin") && (raw.length == 6 || raw[6].isWhitespace())) {
                blockComment = true
                continue
            }
            if (blockComment) {
                if (raw.startsWith("=end") && (raw.length == 4 || raw[4].isWhitespace())) blockComment = false
                continue
            }
            val hit = lineStart.matchEntire(raw) ?: continue
            val name = hit.groupValues[2].ifEmpty { hit.groupValues[3] }
            var rest = hit.groupValues[4].trim()
            if (hit.groupValues[1] == "(") {
                // Only a complete simple parenthesized call, optionally followed by a comment.
                val closing = rest.lastIndexOf(')')
                if (closing < 0 || !simpleRest.matches(rest.substring(closing + 1).trim())) continue
                rest = rest.substring(0, closing).trim()
            }
            val constraint: String = when {
                simpleRest.matches(rest) -> "*"
                else -> {
                    val c = constraintOnly.matchEntire(rest) ?: continue
                    c.groupValues[1].ifEmpty { c.groupValues[2] }.takeIf { it.length <= 128 } ?: error("Invalid gem constraint")
                }
            }
            require(name.length <= 100 && gemName.matches(name) && seen.add(name))
            result += name to constraint
            require(result.size <= MAX_DECLARATIONS)
        }
        require(!blockComment)
        return result
    }

    private fun parseGemfileLock(text: String): Map<String, List<String>> {
        val spec = Regex("""^ {4}([A-Za-z0-9][A-Za-z0-9._-]{0,99}) \(([^)]+)\)\s*$""")
        val result = linkedMapOf<String, MutableList<String>>()
        var count = 0
        for (raw in text.lineSequence()) {
            val hit = spec.matchEntire(raw) ?: continue
            val name = hit.groupValues[1]
            val version = hit.groupValues[2]
            require(lockValue.matches(version))
            if (++count > MAX_LOCK_ENTRIES) error("Too many Gemfile.lock specs")
            val versions = result.getOrPut(name) { mutableListOf() }
            require(version !in versions)
            versions += version
        }
        return result
    }

    private fun present(file: File): Boolean = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun readText(file: File, limit: Int): String {
        val path = file.toPath()
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && file.canonicalFile == file.absoluteFile && file.length() <= limit)
        val bytes = ByteArrayOutputStream()
        Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(count > 0 && bytes.size() + count <= limit)
                bytes.write(buffer, 0, count)
            }
        }
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
        require('\u0000' !in text)
        return text
    }

    private fun readJsonObject(file: File, limit: Int): JSONObject = JSONObject(readText(file, limit))

    private data class PythonDecl(val section: String, val name: String, val requirement: String?)
    private data class PoetryLockVersion(val version: String, val source: Boolean)

    /** Supports only literal project dependency strings and simple Poetry dependency assignments. */
    private fun checkPoetry(project: File): Outcome {
        val manifestFile = File(project, "pyproject.toml")
        val lockFile = File(project, "poetry.lock")
        if (!present(lockFile)) return Outcome(emptyList(), "Poetry: no poetry.lock present.")
        val declared = parsePyprojectDependencies(readText(manifestFile, MANIFEST_BYTES))
        val locked = parsePoetryLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val versions = locked[pepNormalize.replace(dep.name, "-").lowercase()]
            val exact = dep.requirement?.let { requirement ->
                when {
                    requirement.startsWith("==") -> requirement.substring(2).takeIf { poetryVersion.matches(it) }
                    dep.section == "tool.poetry.dependencies" && requirement.startsWith("=") -> requirement.substring(1).takeIf { poetryVersion.matches(it) }
                    dep.section == "tool.poetry.dependencies" && requirement.startsWith("literal:") -> requirement.substringAfter("literal:").takeIf { poetryVersion.matches(it) }
                    else -> null
                }
            }
            val status = when {
                exact == null -> Status.UNCHECKED
                versions.isNullOrEmpty() -> Status.MISSING_FROM_LOCK
                versions.size != 1 || versions.single().source -> Status.UNCHECKED
                poetryVersionsEquivalent(versions.single().version, exact) == true -> Status.MATCH
                poetryVersionsEquivalent(versions.single().version, exact) == false -> Status.DIFFERENT
                else -> Status.UNCHECKED
            }
            Row("Poetry", dep.section, dep.name, status)
        }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
        return summary("Poetry", rows,
            "Only supported exact pins with one source-free Poetry lock record are compared. Ranges, markers, extras, path/git/source dependencies and ambiguous or unsupported version forms are unchecked. No Poetry, pip or resolver command was executed.")
    }

    private fun parsePyprojectDependencies(text: String): List<PythonDecl> {
        require(!text.contains("\"\"\"") && !text.contains("'''"))
        val tableHeader = Regex("""^\s*\[([^\[\]]+)\]\s*(?:#.*)?$""")
        val assignment = Regex("""^\s*([A-Za-z0-9][A-Za-z0-9._-]{0,211})\s*=\s*(.*?)\s*(?:#.*)?$""")
        val quoted = Regex("""^(?:\"([^\"\\\\]*)\"|'([^'\\\\]*)')$""")
        val result = mutableListOf<PythonDecl>()
        val seen = mutableSetOf<String>()
        var table: String? = null
        val lines = text.lineSequence().toList()
        var index = 0
        while (index < lines.size) {
            val raw = lines[index++]
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            val head = tableHeader.matchEntire(raw)
            if (head != null) { table = head.groupValues[1].trim(); continue }
            if (line.startsWith("[[")) { table = null; continue }
            if (table == "project" && Regex("""^dependencies\s*=""").containsMatchIn(line)) {
                val equal = raw.indexOf('=')
                require(equal > 0 && raw.substring(0, equal).trim() == "dependencies")
                val rhs = StringBuilder(raw.substring(equal + 1))
                var quote: Char? = null
                var escaped = false
                var comment = false
                var opened = false
                var closed = false
                var arrayLines = 0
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
                            '[' -> { require(!opened); opened = true }
                            ']' -> { require(opened); closed = true }
                        }
                    }
                }
                arrayLines++
                require(rhs.length <= MAX_PYPROJECT_ARRAY_CHARS)
                scan(rhs.toString())
                while (!closed && index < lines.size) {
                    require(arrayLines < MAX_PYPROJECT_ARRAY_LINES && rhs.length + 1 < MAX_PYPROJECT_ARRAY_CHARS)
                    val next = lines[index++]
                    require(rhs.length + 1 + next.length <= MAX_PYPROJECT_ARRAY_CHARS)
                    rhs.append('\n').append(next)
                    arrayLines++
                    scan("\n$next")
                }
                require(closed && quote == null && rhs.length <= MAX_PYPROJECT_ARRAY_CHARS)
                for (requirement in parseTomlStringArray(rhs.toString())) {
                    val match = Regex("""^([A-Za-z0-9](?:[A-Za-z0-9._-]{0,211}[A-Za-z0-9])?)(.*)$""").matchEntire(requirement) ?: continue
                    addPythonDecl(result, seen, PythonDecl("project.dependencies", match.groupValues[1], match.groupValues[2].trim()))
                }
                continue
            }
            if (table != "tool.poetry.dependencies") continue
            val hit = assignment.matchEntire(raw) ?: error("Unsupported Poetry dependency entry")
            val name = hit.groupValues[1]
            if (name.equals("python", true)) continue
            val value = hit.groupValues[2].trim()
            val parsed = quoted.matchEntire(value)
            val requirement = when {
                parsed != null -> parsed.groupValues[1].ifEmpty { parsed.groupValues[2] }
                value.startsWith("{") -> null
                else -> error("Unsupported Poetry dependency value")
            }
            val exact = requirement?.let {
                when {
                    it.startsWith("==") || it.startsWith("=") -> it
                    poetryVersion.matches(it) -> "literal:$it"
                    else -> null
                }
            }
            addPythonDecl(result, seen, PythonDecl("tool.poetry.dependencies", name, exact))
        }
        return result
    }

    private fun addPythonDecl(result: MutableList<PythonDecl>, seen: MutableSet<String>, dep: PythonDecl) {
        require(pepName.matches(dep.name))
        val key = dep.section + "\u0000" + pepNormalize.replace(dep.name, "-").lowercase()
        require(seen.add(key))
        result += dep
        require(result.size <= MAX_DECLARATIONS)
    }

    private fun parseTomlStringArray(value: String): List<String> {
        val opening = value.indexOfFirst { !it.isWhitespace() }
        require(opening >= 0 && value[opening] == '[')
        val result = mutableListOf<String>()
        var index = opening + 1
        var afterValue = false
        while (index < value.length) {
            while (index < value.length && value[index].isWhitespace()) index++
            if (index < value.length && value[index] == '#') {
                while (index < value.length && value[index] != '\n') index++
                continue
            }
            if (index >= value.length || value[index] == ']') break
            if (afterValue) {
                require(value[index] == ',')
                index++
                afterValue = false
                continue
            }
            val quote = value[index]
            require(quote == '"' || quote == '\'')
            index++
            val start = index
            while (index < value.length && value[index] != quote) {
                require(value[index] != '\n' && value[index] != '\r')
                require(!(quote == '"' && value[index] == '\\'))
                index++
            }
            require(index < value.length)
            result += value.substring(start, index)
            index++
            afterValue = true
        }
        require(index < value.length && value[index] == ']')
        require(value.substring(index + 1).trim().let { it.isEmpty() || it.startsWith('#') })
        return result
    }

    private fun poetryVersionsEquivalent(a: String, b: String): Boolean? {
        if (a == b) return true
        val numeric = Regex("""^([0-9]+(?:\.[0-9]+)*)(.*)$""")
        val left = numeric.matchEntire(a) ?: return null
        val right = numeric.matchEntire(b) ?: return null
        if (left.groupValues[2] != right.groupValues[2]) return null
        fun release(value: String): List<String>? {
            val parts = value.split('.')
            if (parts.any { it.length > 1 && it.startsWith('0') }) return null
            return parts.dropLastWhile { it == "0" }
        }
        val leftRelease = release(left.groupValues[1]) ?: return null
        val rightRelease = release(right.groupValues[1]) ?: return null
        return leftRelease == rightRelease
    }

    private fun parsePoetryLock(text: String): Map<String, List<PoetryLockVersion>> {
        val result = linkedMapOf<String, MutableList<PoetryLockVersion>>()
        var inPackage = false
        var name: String? = null
        var version: String? = null
        var source = false
        var packageRoot = false
        var count = 0
        fun flush() {
            if (!inPackage) return
            val pkg = name ?: error("Poetry lock package has no name")
            val ver = version ?: error("Poetry lock package has no version")
            require(pepName.matches(pkg) && ver.length <= 128 && poetryLockVersion.matches(ver))
            if (++count > MAX_LOCK_ENTRIES) error("Too many Poetry lock packages")
            result.getOrPut(pepNormalize.replace(pkg, "-").lowercase()) { mutableListOf() }
                .add(PoetryLockVersion(ver, source))
        }
        val stringField = Regex("""^\s*(name|version)\s*=\s*\"([^\"\\\\]*)\"\s*(?:#.*)?$""")
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line == "[[package]]" -> { flush(); inPackage = true; packageRoot = true; name = null; version = null; source = false }
                line.startsWith("[[") -> error("Unsupported Poetry lock package table")
                inPackage && Regex("""^\[\s*package\.source\s*]\s*(?:#.*)?$""").matches(line) -> { packageRoot = false; source = true }
                inPackage && line.startsWith("[") -> {
                    require(Regex("""^\[[A-Za-z0-9_.-]+(?:\.[A-Za-z0-9_.-]+)*]\s*(?:#.*)?$""").matches(line))
                    packageRoot = false
                }
                inPackage && packageRoot && Regex("""^source\s*=""").containsMatchIn(line) -> source = true
                inPackage && packageRoot && Regex("""^markers?\s*=""").containsMatchIn(line) -> source = true
                inPackage && packageRoot -> {
                    val hit = stringField.matchEntire(raw)
                    if (hit != null) {
                        when (hit.groupValues[1]) {
                            "name" -> { require(name == null); name = hit.groupValues[2] }
                            "version" -> { require(version == null); version = hit.groupValues[2] }
                        }
                    }
                }
            }
        }
        flush()
        return result
    }
}
