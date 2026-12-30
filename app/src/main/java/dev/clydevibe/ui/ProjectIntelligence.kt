package dev.clydevibe.ui

import java.io.File

/** Read-only, bounded project inspection. It never executes project code or edits files. */
internal object ProjectIntelligence {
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
        val topNames = project.list()?.toSet().orEmpty()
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
        val limit = maxFiles.coerceAtLeast(1)
        val projectPath = project.path
        val projectPrefix = if (projectPath.endsWith(File.separator)) projectPath else projectPath + File.separator
        val visitedDirectories = mutableSetOf(projectPath)
        val pending = ArrayDeque<File>()
        pending.add(project)
        while (pending.isNotEmpty() && inspected < limit) {
            val directory = pending.removeFirst()
            val children = directory.listFiles()?.sortedBy { it.name } ?: continue
            for (child in children) {
                if (inspected >= limit) break
                if (child.isDirectory) {
                    val canonicalPath = runCatching { child.canonicalPath }.getOrNull() ?: continue
                    val staysInsideProject = canonicalPath == projectPath || canonicalPath.startsWith(projectPrefix)
                    if (staysInsideProject && canonicalPath != projectPath &&
                        child.name !in ignoredDirectories && !child.name.startsWith(".") &&
                        visitedDirectories.add(canonicalPath)
                    ) pending.add(File(canonicalPath))
                } else if (child.isFile) {
                    val canonicalPath = runCatching { child.canonicalPath }.getOrNull() ?: continue
                    if (canonicalPath != projectPath && !canonicalPath.startsWith(projectPrefix)) continue
                    inspected++
                    languageByExtension[child.extension.lowercase()]?.let { counts[it] = (counts[it] ?: 0) + 1 }
                    if (child.name in entryFileNames && entryPoints.size < 12) {
                        entryPoints += child.relativeTo(project).invariantSeparatorsPath
                    }
                }
            }
        }
        val languages = counts.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }
        ).map { "${it.key} (${it.value})" }

        val dependencies = parseDependencies(project)

        return Report(
            name = project.name.ifBlank { project.path },
            root = project.path,
            stack = stack.distinct(),
            languages = languages,
            manifests = manifests.distinct(),
            dependencies = dependencies,
            entryPoints = entryPoints.toList(),
            runTargets = parseRunTargets(project),
            filesInspected = inspected,
        )
    }

    /** Parse declared run/test targets only; never execute a build tool during project analysis. */
    private fun parseRunTargets(project: File): List<String> {
        val found = linkedSetOf<String>()
        fun read(name: String): String? {
            val file = File(project, name)
            if (!file.isFile || file.length() > 256 * 1024) return null
            return runCatching { file.readText().take(256 * 1024) }.getOrNull()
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
            if (!file.isFile || file.length() > 256 * 1024) return null
            return runCatching { file.readText().take(256 * 1024) }.getOrNull()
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
