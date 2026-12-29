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
        var inspected = 0
        val limit = maxFiles.coerceAtLeast(1)
        val pending = ArrayDeque<File>()
        pending.add(project)
        while (pending.isNotEmpty() && inspected < limit) {
            val directory = pending.removeFirst()
            val children = directory.listFiles()?.sortedBy { it.name } ?: continue
            for (child in children) {
                if (inspected >= limit) break
                if (child.isDirectory) {
                    if (child.name !in ignoredDirectories && !child.name.startsWith(".")) pending.add(child)
                } else if (child.isFile) {
                    inspected++
                    languageByExtension[child.extension.lowercase()]?.let { counts[it] = (counts[it] ?: 0) + 1 }
                }
            }
        }
        val languages = counts.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }
        ).map { "${it.key} (${it.value})" }

        return Report(
            name = project.name.ifBlank { project.path },
            root = project.path,
            stack = stack.distinct(),
            languages = languages,
            manifests = manifests.distinct(),
            filesInspected = inspected,
        )
    }
}
