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
            "uv lock --no-build", listOf("uv.toml", ".python-version")),
        POETRY("Poetry", "pyproject.toml", "poetry.lock",
            "case \"\$(poetry --no-plugins --version)\" in \"Poetry (version 2.\"*) poetry --no-plugins -C \"\$PWD\" lock ;; " +
                "\"Poetry (version 1.8.\"*) poetry --no-plugins -C \"\$PWD\" lock --no-update ;; *) echo 'Supported Poetry versions: 1.8 or 2.x'; exit 2 ;; esac",
            listOf("poetry.toml", ".python-version", "uv.lock", "pdm.lock")),
        PDM("PDM", "pyproject.toml", "pdm.lock",
            "pdm lock -p \"\$PWD\" -L \"\$PWD/pdm.lock\" --skip=:all",
            listOf("pdm.toml", ".pdm-python", ".python-version", "poetry.lock", "uv.lock")),
        PIPENV("Pipenv", "Pipfile", "Pipfile.lock",
            "PIPENV_PIPFILE=\"\$PWD/Pipfile\" PIPENV_DONT_LOAD_ENV=1 pipenv lock",
            listOf(".python-version")),
        YARN("Yarn Modern", "package.json", "yarn.lock",
            "case \"\$(YARN_IGNORE_PATH=1 yarn --version)\" in [2-9].*) YARN_IGNORE_PATH=1 YARN_ENABLE_IMMUTABLE_INSTALLS=false yarn install --mode=update-lockfile ;; " +
                "*) echo 'Yarn Modern 2–9 required'; exit 2 ;; esac",
            listOf(".yarnrc.yml", ".yarnrc", "package-lock.json", "npm-shrinkwrap.json", "pnpm-lock.yaml", "bun.lock", "bun.lockb")),
        BUN("Bun", "package.json", "bun.lock",
            "case \"\$(bun --version)\" in 1.[2-9].*|1.[1-9][0-9].*|[2-9].*) bun install --lockfile-only --ignore-scripts ;; " +
                "*) echo 'Supported Bun versions: 1.2–1.99 or 2–9'; exit 2 ;; esac",
            listOf("bunfig.toml", ".npmrc", "bun.lockb", "package-lock.json", "npm-shrinkwrap.json", "pnpm-lock.yaml", "yarn.lock")),
        BUNDLER("Bundler", "Gemfile", "Gemfile.lock",
            "BUNDLE_GEMFILE=\"\$PWD/Gemfile\" BUNDLE_LOCKFILE=\"\$PWD/Gemfile.lock\" bundle lock --lockfile=\"\$PWD/Gemfile.lock\"",
            listOf(".bundle/config", "gems.rb", "gems.locked")),
        SHARDS("Crystal Shards", "shard.yml", "shard.lock",
            "shards lock", listOf("shard.override.yml")),
        CONAN_PY("Conan (Python recipe)", "conanfile.py", "conan.lock",
            "case \"\$(conan --version)\" in \"Conan version 2.\"*) conan lock create conanfile.py --lockfile-out=\"\$PWD/conan.lock\" ;; " +
                "*) echo 'Conan 2.x required'; exit 2 ;; esac", listOf("conanfile.txt")),
        CONAN_TXT("Conan (text recipe)", "conanfile.txt", "conan.lock",
            "case \"\$(conan --version)\" in \"Conan version 2.\"*) conan lock create conanfile.txt --lockfile-out=\"\$PWD/conan.lock\" ;; " +
                "*) echo 'Conan 2.x required'; exit 2 ;; esac", listOf("conanfile.py")),
        TERRAFORM("Terraform providers", "main.tf", ".terraform.lock.hcl",
            "terraform -chdir=\"\$PWD\" providers lock"),
        DART("Dart pub", "pubspec.yaml", "pubspec.lock",
            "dart pub get --no-precompile --no-example", listOf("pubspec_overrides.yaml")),
        FLUTTER("Flutter pub", "pubspec.yaml", "pubspec.lock",
            "flutter pub get", listOf("pubspec_overrides.yaml")),
        HELM("Helm chart dependencies", "Chart.yaml", "Chart.lock",
            "helm dependency update \"\$PWD\"", listOf("requirements.yaml", "requirements.lock")),
        NIMBLE("Nimble", "*.nimble", "nimble.lock", "nimble lock")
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
                Ecosystem.YARN -> listOf("package.json", "yarn.lock", ".yarnrc.yml")
                Ecosystem.BUN -> listOf("package.json", "bun.lock", "bun.lockb", "bunfig.toml")
                Ecosystem.DENO -> listOf("deno.json", "deno.jsonc")
                Ecosystem.GO -> listOf("go.mod", "go.work")
                Ecosystem.BUNDLER -> listOf("Gemfile", "gems.rb")
                Ecosystem.CONAN_PY, Ecosystem.CONAN_TXT -> listOf("conanfile.py", "conanfile.txt")
                Ecosystem.TERRAFORM, Ecosystem.HELM -> emptyList()
                Ecosystem.DART, Ecosystem.FLUTTER -> listOf("pubspec.yaml", "pubspec_overrides.yaml")
                Ecosystem.NIMBLE -> emptyList()
                else -> listOf(ecosystem.manifest)
            }
            var parent = if (root == boundary) null else root.parentFile
            while (parent != null) {
                val directory = parent
                require(ancestorMarkers.all { Files.notExists(File(directory, it).toPath(), LinkOption.NOFOLLOW_LINKS) })
                if (ecosystem == Ecosystem.NIMBLE) {
                    Files.newDirectoryStream(directory.toPath()).use { stream ->
                        var entries = 0
                        for (entry in stream) require(++entries <= 2000 && !entry.fileName.toString().endsWith(".nimble"))
                    }
                }
                parent = if (parent == boundary) null else parent.parentFile
            }
        }
        val manifests = if (ecosystem == Ecosystem.TERRAFORM || ecosystem == Ecosystem.NIMBLE) {
            // Both ecosystems allow varying root manifest names. Bounded directory walk;
            // do not follow aliases, and reject ambiguous Nimble manifests.
            val candidates = mutableListOf<String>()
            var entries = 0
            Files.newDirectoryStream(root.toPath()).use { stream ->
                for (entry in stream) {
                    require(++entries <= 2000)
                    val name = entry.fileName.toString()
                    val matches = if (ecosystem == Ecosystem.TERRAFORM) name.endsWith(".tf") || name.endsWith(".tf.json")
                        else name.endsWith(".nimble")
                    if (matches) {
                        require(name.matches(Regex("[A-Za-z0-9._-]{1,255}")) && candidates.size < 128)
                        candidates += name
                    }
                }
            }
            candidates.sorted().also { require(it.isNotEmpty() && (ecosystem != Ecosystem.NIMBLE || it.size == 1)) }
        } else listOf(ecosystem.manifest)
        val paths = manifests + ecosystem.lockfile + ecosystem.config
        var totalTerraformBytes = 0L
        val files = paths.associateWith { relative ->
            val file = File(root, relative)
            require(file.canonicalFile == file.absoluteFile)
            if (ecosystem == Ecosystem.TERRAFORM && Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                val size = Files.size(file.toPath())
                require(size in 0..(32L * 1024 * 1024 - totalTerraformBytes))
                totalTerraformBytes += size
            }
            if (Files.notExists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) null
            else if (Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && Files.size(file.toPath()) == 0L) {
                require(Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { it.read() } == -1 &&
                    file.canonicalFile == file.absoluteFile && Files.size(file.toPath()) == 0L)
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
            } else BoundedCaptureEvidence.digest(file, 16L * 1024 * 1024)
        }
        require(manifests.all { files[it] != null })
        if (ecosystem == Ecosystem.NPM) require(ecosystem.config.drop(1).all { files[it] == null })
        if (ecosystem == Ecosystem.PNPM) require(ecosystem.config.drop(4).all { files[it] == null })
        if (ecosystem == Ecosystem.DENO) require(files["deno.jsonc"] == null)
        if (ecosystem == Ecosystem.YARN || ecosystem == Ecosystem.BUN) require(ecosystem.config.drop(2).all { files[it] == null })
        if (ecosystem == Ecosystem.POETRY || ecosystem == Ecosystem.PDM) require(ecosystem.config.takeLast(2).all { files[it] == null })
        if (ecosystem == Ecosystem.BUNDLER) require(ecosystem.config.drop(1).all { files[it] == null })
        if (ecosystem == Ecosystem.CONAN_PY || ecosystem == Ecosystem.CONAN_TXT) require(ecosystem.config.all { files[it] == null })
        if (ecosystem == Ecosystem.HELM) require(ecosystem.config.all { files[it] == null })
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
            Ecosystem.POETRY -> "Poetry 1.8/2.x locks without syncing dependencies; source metadata resolution may execute build backends."
            Ecosystem.PDM -> "PDM locks without syncing and skips documented hooks. Source metadata may execute build backends."
            Ecosystem.PIPENV -> "Pipenv may create a virtual environment and execute source metadata build backends. Project dotenv loading is disabled."
            Ecosystem.YARN -> "Yarn Modern update-lockfile skips linking and building packages. Project plugins and registry configuration can still execute code or affect resolution."
            Ecosystem.BUN -> "Bun 1.2+ generates a text lockfile without writing node_modules; package cache and network access may occur. Lifecycle scripts are disabled."
            Ecosystem.BUNDLER -> "Bundler locks without installing gems. Gemfiles and gemspecs are executable Ruby; resolution may execute them and fetch metadata."
            Ecosystem.SHARDS -> "Shards resolves the lock without installing dependencies; Git sources and cache or network access may be used."
            Ecosystem.CONAN_PY, Ecosystem.CONAN_TXT -> "Conan 2 locks the dependency graph without building or installing binaries, but may fetch and execute Python recipes, using active profiles and settings."
            Ecosystem.TERRAFORM -> "Terraform locks provider checksums, not module versions or infrastructure plans. It may contact registries and download provider data; initialized modules and CLI settings can affect resolution."
            Ecosystem.DART -> "Dart pub get resolves dependencies and writes pubspec.lock, .dart_tool/package_config.json and caches. Precompilation and automatic example resolution are disabled."
            Ecosystem.FLUTTER -> "Flutter pub get resolves and downloads packages, and may write generated project metadata, package configuration and SDK caches. This is not lockfile-only."
            Ecosystem.HELM -> "Helm dependency update downloads charts into charts/, may refresh repository indexes, and writes Chart.lock. This is not lockfile-only and does not install a chart into a cluster."
            Ecosystem.NIMBLE -> "Nimble lock resolves dependency versions and can use network and caches. Nimble manifests are executable Nim code and may run during evaluation."
            else -> "The command requests lockfile generation without dependency installation or build scripts."
        })
        append("Project configuration and tool behavior can affect the result. Review resulting Git changes.")
    }

    fun changes(before: Snapshot, after: Snapshot?): String {
        if (after == null || before.root != after.root || before.ecosystem != after.ecosystem)
            return "Post-run root file observations unavailable. Inspect Git changes manually."
        val changed = (before.files.keys + after.files.keys).filter { before.files[it] != after.files[it] }
        return if (changed.isEmpty()) "No monitored root file fingerprints changed."
        else "Monitored root files changed: " + changed.joinToString()
    }
}
