package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files

/** Read-only, bounded project inspection. It never executes project code or edits files. */
internal object ProjectIntelligence {
    const val MAX_DIRECTORY_ENTRIES = 8_000
    data class MapEntry(val label: String, val category: String, val path: String? = null)

    internal data class Report(
        val name: String,
        val root: String,
        val stack: List<String>,
        val languages: List<String>,
        val manifests: List<String>,
        val dependencies: List<String>,
        val entryPoints: List<String>,
        val runTargets: List<String>,
        val filesInspected: Int,
        val projectMap: List<MapEntry>,
        val scanLimited: Boolean,
    )

    private val ignoredDirectories = setOf(
        ".git", ".gradle", ".idea", ".next", ".nuxt", ".venv", "build",
        "dist", "node_modules", "target", "vendor", "__pycache__",
    )

    private val languageByExtension = mapOf(
        "kt" to "Kotlin", "kts" to "Kotlin", "java" to "Java",
        "py" to "Python", "js" to "JavaScript", "jsx" to "JavaScript/JSX",
        "ts" to "TypeScript", "tsx" to "TypeScript/React",
        "go" to "Go", "rs" to "Rust", "rb" to "Ruby", "php" to "PHP",
        "swift" to "Swift", "c" to "C", "h" to "C/C++ headers",
        "cc" to "C++", "cpp" to "C++", "cs" to "C#", "html" to "HTML",
        "css" to "CSS", "scss" to "SCSS", "sh" to "Shell",
    )
    private val entryFileNames = setOf(
        "main.kt", "main.java", "main.py", "main.go", "main.rs", "lib.rs",
        "index.js", "index.ts", "index.jsx", "index.tsx", "app.js", "app.ts",
        "app.jsx", "app.tsx", "App.kt", "App.java", "Main.kt", "Main.java",
        "Program.cs", "manage.py", "wsgi.py", "asgi.py",
    )

    fun scan(root: File, maxFiles: Int = 2_000): Report {
        val project = root.canonicalFile
        val topNames = boundedChildren(project, MAX_DIRECTORY_ENTRIES).first
            .filter { it.canonicalFile == it.absoluteFile }.map { it.name }.toSet()
        val stack = buildList {
            if ("settings.gradle" in topNames || "settings.gradle.kts" in topNames ||
                "build.gradle" in topNames || "build.gradle.kts" in topNames) add("Gradle")
            if ("pom.xml" in topNames) add("Maven")
            if ("package.json" in topNames) add("Node.js")
            if ("pnpm-lock.yaml" in topNames) add("pnpm")
            if ("yarn.lock" in topNames) add("Yarn")
            if ("bun.lockb" in topNames || "bun.lock" in topNames) add("Bun")
            if ("Cargo.toml" in topNames) add("Rust / Cargo")
            if ("go.mod" in topNames) add("Go modules")
            if ("pyproject.toml" in topNames || "requirements.txt" in topNames || "Pipfile" in topNames) add("Python")
            if ("Gemfile" in topNames) add("Ruby / Bundler")
            if ("composer.json" in topNames) add("PHP / Composer")
            if (topNames.any { it.endsWith(".sln") || it.endsWith(".csproj") }) add(".NET")
            if ("CMakeLists.txt" in topNames) add("CMake")
            if ("Makefile" in topNames) add("Make")
        }
        val manifestNames = listOf(
            "package.json", "pnpm-lock.yaml", "yarn.lock", "bun.lock", "bun.lockb",
            "Cargo.toml", "go.mod", "pyproject.toml", "requirements.txt", "Pipfile",
            "Gemfile", "composer.json", "pom.xml", "build.gradle", "build.gradle.kts",
            "settings.gradle", "settings.gradle.kts", "CMakeLists.txt", "Makefile",
        )
        val manifests = manifestNames.filter { it in topNames }.toMutableList()
        manifests += topNames.filter { it.endsWith(".sln") || it.endsWith(".csproj") }.sorted()

        val counts = linkedMapOf<String, Int>()
        val entryPoints = linkedSetOf<String>()
        var inspected = 0
        var entriesLeft = MAX_DIRECTORY_ENTRIES
        var limited = false
        val limit = maxFiles.coerceIn(1, 2_000)
        val map = mutableListOf<MapEntry>()
        val pending = ArrayDeque<File>()
        pending.add(project)
        while (pending.isNotEmpty() && inspected < limit && entriesLeft > 0) {
            val directory = pending.removeFirst()
            val (children, truncated) = boundedChildren(directory, entriesLeft)
            entriesLeft -= children.size
            if (truncated) limited = true
            for (child in children.sortedBy { it.name }) {
                if (inspected >= limit) { limited = true; break }
                if (child.name.startsWith(".")) continue
                val canonical = runCatching { child.canonicalFile }.getOrNull() ?: continue
                // Reject aliases even within the project: the map must not duplicate or expose linked files.
                if (canonical != child.absoluteFile) continue
                if (child.isDirectory) {
                    if (child.name !in ignoredDirectories) pending.add(child)
                } else if (child.isFile) {
                    inspected++
                    val language = languageByExtension[child.extension.lowercase()]
                    language?.let { counts[it] = (counts[it] ?: 0) + 1 }
                    val path = child.relativeTo(project).invariantSeparatorsPath
                    val entry = child.name in entryFileNames
                    if (entry && entryPoints.size < 12) entryPoints += path
                    val category = when {
                        entry -> "Entry point"
                        child.name in manifestNames || child.name.endsWith(".csproj") || child.name.endsWith(".sln") -> "Manifest"
                        language != null -> language
                        else -> "File"
                    }
                    map += MapEntry(path, category, path)
                }
            }
        }
        if (pending.isNotEmpty() || inspected >= limit || entriesLeft == 0) limited = true
        val languages = counts.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }
        ).map { "${it.key} (${it.value})" }

        val dependencies = parseDependencies(project)
        val targets = parseRunTargets(project)

        return Report(
            name = project.name.ifBlank { project.path },
            root = project.path,
            stack = stack.distinct(),
            languages = languages,
            manifests = manifests.distinct(),
            dependencies = dependencies,
            entryPoints = entryPoints.toList(),
            runTargets = targets,
            filesInspected = inspected,
            projectMap = map + targets.map { MapEntry(it, "Declared target") },
            scanLimited = limited,
        )
    }

    private fun boundedChildren(directory: File, limit: Int): Pair<List<File>, Boolean> =
        runCatching {
            Files.newDirectoryStream(directory.toPath()).use { stream ->
                val iterator = stream.iterator()
                val children = ArrayList<File>()
                while (children.size < limit && iterator.hasNext()) children.add(iterator.next().toFile())
                children to iterator.hasNext()
            }
        }.getOrDefault(emptyList<File>() to false)

    fun searchMap(entries: List<MapEntry>, query: String): List<MapEntry> {
        val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return entries.filter { entry ->
            terms.all { term -> entry.label.contains(term, true) || entry.category.contains(term, true) }
        }
    }

    fun resolveMapFile(root: File, entry: MapEntry): File? {
        val path = entry.path ?: return null
        return runCatching {
            val project = root.canonicalFile
            val file = File(project, path).absoluteFile
            val canonical = file.canonicalFile
            canonical.takeIf { it == file && it.path.startsWith(project.path + File.separator) && it.isFile }
        }.getOrNull()
    }

    /** Parse declared run/test targets only; never execute a build tool during project analysis. */
    private fun parseRunTargets(project: File): List<String> {
        val found = linkedSetOf<String>()
        fun read(name: String): String? {
            val file = File(project, name)
            if (runCatching { file.canonicalFile != file.absoluteFile }.getOrDefault(true) || !file.isFile || file.length() > 256 * 1024) return null
            return runCatching { BoundedCaptureEvidence.read(file, 256L * 1024) }.getOrNull()
        }
        fun add(command: String, source: String) {
            if (command.isNotBlank() && found.size < 30) found += command + " — " + DebugAssist.redact(source)
        }

        read("package.json")?.let { content ->
            val body = Regex("\"scripts\"\\s*:\\s*\\{([^}]*)}", RegexOption.DOT_MATCHES_ALL)
                .find(content)?.groupValues?.getOrNull(1).orEmpty()
            Regex("\"([A-Za-z0-9:_-]{1,64})\"\\s*:\\s*\"([^\"]{1,240})\"")
                .findAll(body).forEach { add("npm run " + it.groupValues[1], it.groupValues[2]) }
        }
        read("Makefile")?.lineSequence()?.forEach { line ->
            val match = Regex("^([A-Za-z0-9_.-]{1,64}):(?:\\s|$)").find(line.trimEnd())
            val name = match?.groupValues?.getOrNull(1).orEmpty()
            if (name.isNotBlank() && !name.startsWith(".") && name != "all") add("make " + name, "Makefile target")
        }
        listOf("build.gradle", "build.gradle.kts").forEach { name ->
            read(name)?.let { content ->
                Regex("tasks\\.register(?:<[^>]+>)?\\s*\\(\\s*[\"']([A-Za-z0-9_.-]{1,64})[\"']")
                    .findAll(content).forEach { add("./gradlew " + it.groupValues[1], "Gradle task") }
                Regex("(?m)^\\s*task\\s+([A-Za-z][A-Za-z0-9_.-]{0,63})\\b")
                    .findAll(content).forEach { add("./gradlew " + it.groupValues[1], "Gradle task") }
            }
        }
        read("pyproject.toml")?.let { content ->
            val body = Regex("(?ms)^\\[project\\.scripts]\\s*(.*?)(?=^\\[|\\z)")
                .find(content)?.groupValues?.getOrNull(1).orEmpty()
            Regex("(?m)^([A-Za-z0-9_.-]{1,64})\\s*=\\s*[\"']([A-Za-z0-9_.-]+)(?::[^\"']*)?[\"']")
                .findAll(body).forEach { add(it.groupValues[1], "Python entry: " + it.groupValues[2]) }
        }
        read("Cargo.toml")?.let { content ->
            val body = Regex("(?ms)^\\[alias]\\s*(.*?)(?=^\\[|\\z)")
                .find(content)?.groupValues?.getOrNull(1).orEmpty()
            Regex("(?m)^([A-Za-z0-9_-]{1,64})\\s*=").findAll(body)
                .forEach { add("cargo " + it.groupValues[1], "Cargo alias") }
        }
        return found.take(30)
    }

    private fun parseDependencies(project: File): List<String> {
        val found = linkedSetOf<String>()
        fun read(name: String): String? {
            val file = File(project, name)
            if (runCatching { file.canonicalFile != file.absoluteFile }.getOrDefault(true) || !file.isFile || file.length() > 256 * 1024) return null
            return runCatching { BoundedCaptureEvidence.read(file, 256L * 1024) }.getOrNull()
        }
        fun add(name: String, source: String) {
            if (name.isNotBlank() && found.size < 40) found += "$name — $source"
        }

        read("package.json")?.let { content ->
            for (section in listOf("dependencies", "devDependencies", "peerDependencies")) {
                val body = Regex("\"${section}\"\\s*:\\s*\\{([^}]*)}", RegexOption.DOT_MATCHES_ALL)
                    .find(content)?.groupValues?.getOrNull(1) ?: continue
                Regex("\"([^\"]+)\"\\s*:\\s*\"([^\"]+)\"").findAll(body).forEach {
                    add(it.groupValues[1], "npm ${it.groupValues[2]}")
                }
            }
        }
        read("requirements.txt")?.lineSequence()?.forEach { line ->
            val value = line.substringBefore("#").trim()
            if (value.isNotEmpty() && !value.startsWith("-") && !value.startsWith("http")) {
                val delimiter = Regex("[<>=!~;\\[]").find(value)?.range?.first ?: value.length
                add(value.substring(0, delimiter).trim(), "Python")
            }
        }
        read("Cargo.toml")?.let { content ->
            val body = Regex("(?ms)^\\[dependencies]\\s*(.*?)(?=^\\[|\\z)").find(content)?.groupValues?.get(1).orEmpty()
            Regex("(?m)^([A-Za-z0-9_-]+)\\s*=").findAll(body).forEach { add(it.groupValues[1], "Cargo") }
        }
        read("go.mod")?.let { content ->
            Regex("(?m)^\\s*([A-Za-z0-9._/-]+)\\s+v[0-9]").findAll(content)
                .forEach { add(it.groupValues[1], "Go module") }
        }
        read("build.gradle")?.plus("\\n" + (read("build.gradle.kts") ?: ""))?.let { content ->
            Regex("(?:implementation|api|runtimeOnly|testImplementation|classpath)\\s*\\(?\\s*[\"']([^\"']+)[\"']")
                .findAll(content).forEach { add(it.groupValues[1], "Gradle") }
        }
        read("pyproject.toml")?.let { content ->
            val body = Regex("(?ms)^dependencies\\s*=\\s*\\[(.*?)]").find(content)?.groupValues?.get(1).orEmpty()
            Regex("[\"']([A-Za-z0-9_.-]+)(?:[<>=!~][^\"']*)?[\"']").findAll(body)
                .forEach { add(it.groupValues[1], "Python") }
        }
        return found.toList().sorted()
    }
}
