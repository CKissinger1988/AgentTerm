package dev.clydevibe.ui

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Explicit root lockfile resolution commands and bounded review of their primary inputs/outputs. */
internal object LockfileResolution {
    enum class Ecosystem(val label: String, val manifest: String, val lockfile: String, val command: String,
                         val config: List<String> = emptyList()) {
        NPM("npm", "package.json", "package-lock.json",
            "npm --prefix \"\$PWD\" install --package-lock-only --ignore-scripts --no-audit --no-fund", listOf(".npmrc", "npm-shrinkwrap.json", "yarn.lock", "pnpm-lock.yaml", "bun.lock", "bun.lockb")),
        CARGO("Cargo", "Cargo.toml", "Cargo.lock",
            "workspace_manifest=$(cargo locate-project --workspace --message-format plain) && [ \"\$workspace_manifest\" = \"\$PWD/Cargo.toml\" ] && cargo generate-lockfile --manifest-path \"\$PWD/Cargo.toml\"",
            listOf(".cargo/config", ".cargo/config.toml")),
        COMPOSER("Composer", "composer.json", "composer.lock",
            "COMPOSER=composer.json composer update --no-install --no-scripts --no-plugins --no-interaction"),
        PNPM("pnpm", "package.json", "pnpm-lock.yaml",
            "pnpm install --lockfile-only --ignore-scripts --ignore-pnpmfile --no-frozen-lockfile",
            listOf("pnpm-workspace.yaml", ".npmrc", ".pnpmfile.cjs", "pnpmfile.cjs", "package-lock.json", "npm-shrinkwrap.json", "yarn.lock", "bun.lock", "bun.lockb")),
        DENO("Deno", "deno.json", "deno.lock",
            "deno install --config deno.json --lockfile-only", listOf("deno.jsonc", "package.json")),
        GO("Go", "go.mod", "go.sum",
            "GOWORK=off GOTOOLCHAIN=local go mod tidy", listOf("go.work", "go.work.sum")),
        UV("uv", "pyproject.toml", "uv.lock",
            "uv lock --no-build", listOf("uv.toml", ".python-version"))
    }

    data class Snapshot(val root: String, val ecosystem: Ecosystem, val files: Map<String, String?>)

    fun inspect(root: File, ecosystem: Ecosystem, boundary: File): Snapshot? = runCatching {
        require(root.canonicalFile == root.absoluteFile && root.isDirectory)
        require(boundary.canonicalFile == boundary.absoluteFile && boundary.isDirectory &&
            (root == boundary || root.path.startsWith(boundary.path + File.separator)))
        // A nested project may be governed by a parent workspace. Do not resolve outside the reviewed root.
        if (ecosystem != Ecosystem.COMPOSER) {
            val ancestorMarkers = when (ecosystem) {
                Ecosystem.PNPM -> listOf("package.json", "pnpm-workspace.yaml")
                Ecosystem.DENO -> listOf("deno.json", "deno.jsonc")
                Ecosystem.GO -> listOf("go.mod", "go.work")
                else -> listOf(ecosystem.manifest)
            }
            var parent = if (root == boundary) null else root.parentFile
            while (parent != null) {
                val directory = parent
                require(ancestorMarkers.all { Files.notExists(File(directory, it).toPath(), LinkOption.NOFOLLOW_LINKS) })
                parent = if (parent == boundary) null else parent.parentFile
            }
        }
        val paths = listOf(ecosystem.manifest, ecosystem.lockfile) + ecosystem.config
        val files = paths.associateWith { relative ->
            val file = File(root, relative)
            require(file.canonicalFile == file.absoluteFile)
            if (Files.notExists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) null
            else if (Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && Files.size(file.toPath()) == 0L) {
                require(Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { it.read() } == -1 &&
                    file.canonicalFile == file.absoluteFile && Files.size(file.toPath()) == 0L)
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
            } else BoundedCaptureEvidence.digest(file, 16L * 1024 * 1024)
        }
        require(files[ecosystem.manifest] != null)
        if (ecosystem == Ecosystem.NPM) require(ecosystem.config.drop(1).all { files[it] == null })
        if (ecosystem == Ecosystem.PNPM) require(ecosystem.config.drop(4).all { files[it] == null })
        if (ecosystem == Ecosystem.DENO) require(files["deno.jsonc"] == null)
        Snapshot(root.path, ecosystem, files)
    }.getOrNull()

    fun describe(snapshot: Snapshot): String = buildString {
        appendLine("Project: ${snapshot.root}")
        appendLine("Command: ${snapshot.ecosystem.command}")
        appendLine("Reviewed root files (SHA-256 prefixes):")
        snapshot.files.forEach { (path, hash) -> appendLine("$path · ${hash?.take(12) ?: "absent"}") }
        appendLine("Resolution may use configured registries or Git sources, access the network, and write files or caches.")
        appendLine(when (snapshot.ecosystem) {
            Ecosystem.GO -> "go mod tidy may update both go.mod and go.sum and download modules."
            Ecosystem.PNPM -> "pnpm may also update package.json. Lifecycle scripts and pnpmfile hooks are disabled."
            Ecosystem.UV -> "uv blocks source distribution builds where supported. First-party or editable build backends may still execute code."
            else -> "The command requests lockfile generation without dependency installation or build scripts."
        })
        append("Project configuration and tool behavior can affect the result. Review resulting Git changes.")
    }

    fun changes(before: Snapshot, after: Snapshot?): String {
        if (after == null || before.root != after.root || before.ecosystem != after.ecosystem)
            return "Post-run root file observations unavailable. Inspect Git changes manually."
        val changed = before.files.keys.filter { before.files[it] != after.files[it] }
        return if (changed.isEmpty()) "No monitored root file fingerprints changed."
        else "Monitored root files changed: " + changed.joinToString()
    }
}
