package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

/** Pure preview of the existing IDE runner wrappers; never starts a shell or provider. */
internal object WorkflowRecipePreview {
    enum class Presence { REGULAR, DIRECTORY, MISSING, LINKED_OR_UNAVAILABLE }
    data class PathEvidence(val path: String, val presence: Presence)
    data class Step(val task: String, val command: String, val requiresApproval: Boolean)
    data class Plan(val project: String, val recipe: WorkflowRecipe.Recipe, val steps: List<Step>,
                    val candidates: List<PathEvidence>, val editorDirty: Boolean, val taskBusy: Boolean)

    private val paths = listOf("package.json", "pnpm-lock.yaml", "yarn.lock", "pyproject.toml", "pytest.ini",
        "setup.cfg", "tests", "go.mod", "Cargo.toml", "gradlew", "build.gradle", "build.gradle.kts",
        "pom.xml", "CMakeLists.txt", "build", "app/src/main/AndroidManifest.xml")

    fun inspect(root: File, recipe: WorkflowRecipe.Recipe, dirty: Boolean, busy: Boolean): Plan? {
        if (WorkflowRecipe.validate(recipe.id, recipe.name, recipe.steps, recipe.reviewBetweenSteps) == null) return null
        val project = runCatching { root.canonicalFile }.getOrNull() ?: return null
        if (root.absoluteFile != project || !project.isDirectory) return null
        val evidence = paths.map { relative ->
            val file = File(project, relative)
            val presence = runCatching {
                if (file.canonicalFile != file.absoluteFile) Presence.LINKED_OR_UNAVAILABLE
                else {
                    val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    when {
                        attrs.isRegularFile -> Presence.REGULAR
                        attrs.isDirectory -> Presence.DIRECTORY
                        else -> Presence.LINKED_OR_UNAVAILABLE
                    }
                }
            }.getOrElse { if (it is java.nio.file.NoSuchFileException) Presence.MISSING else Presence.LINKED_OR_UNAVAILABLE }
            PathEvidence(relative, presence)
        }
        return Plan(project.path, recipe.copy(steps = recipe.steps.toList()),
            recipe.steps.mapIndexed { index, task -> Step(task, command(task), index == 0 || recipe.reviewBetweenSteps) },
            evidence, dirty, busy)
    }

    fun render(plan: Plan): String = buildString {
        appendLine("Project: ${plan.project}")
        appendLine("Provider: none — local IDE runner, no AI dispatch.")
        appendLine("Editor: " + if (plan.editorDirty) "unsaved changes" else "clean")
        appendLine("Runner: " + if (plan.taskBusy) "busy" else "idle")
        appendLine()
        plan.steps.forEachIndexed { index, step ->
            appendLine("${index + 1}. ${WorkflowRecipe.label(step.task)} · " +
                if (step.requiresApproval) "owner approval required" else "continues only after successful previous step")
            appendLine(step.command)
            appendLine()
        }
        appendLine("Known candidate paths (presence only):")
        plan.candidates.forEach { appendLine("${it.path}: ${it.presence.name.lowercase().replace('_', ' ')}") }
        appendLine()
        appendLine("The shell selects tools and branches at execution. File contents, tool versions, command output, generated files and indirect script effects are not predicted. Builds and tests may write project files, run project code or contact networks.")
        append("No shell, build, provider, file edit, or upload ran during this preview.")
    }

    fun command(task: String): String = when (task) {
        "bundle" -> "clydevibe-android bundle ."
        "build" -> "if command -v clydevibe-test >/dev/null 2>&1; then clydevibe-test build; elif [ -x ./gradlew ]; then ./gradlew assembleDebug; elif [ -f package.json ]; then npm run build; elif [ -f Cargo.toml ]; then cargo build; elif [ -f go.mod ]; then go build ./...; elif [ -f CMakeLists.txt ]; then cmake -S . -B build && cmake --build build; else echo 'No supported build target detected'; exit 2; fi"
        "test" -> "if command -v clydevibe-test >/dev/null 2>&1; then clydevibe-test test; elif [ -x ./gradlew ]; then ./gradlew test; elif [ -f package.json ]; then npm test; elif [ -f pyproject.toml ] || [ -d tests ]; then python3 -m pytest; elif [ -f Cargo.toml ]; then cargo test; elif [ -f go.mod ]; then go test ./...; else echo 'No supported test target detected'; exit 2; fi"
        else -> "echo 'Unknown IDE task'; exit 2"
    }
}
