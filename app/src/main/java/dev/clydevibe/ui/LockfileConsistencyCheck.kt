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
    private const val MAX_PDM_ARRAY_CHARS = 256 * 1024
    private const val MAX_PDM_ARRAY_LINES = 4_096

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
    private val npmPackageName = Regex("(@[a-zA-Z0-9._-]+/)?[a-zA-Z0-9._-]{1,214}")
    private val yarnUnquotedLockKey = Regex("""^(@[a-zA-Z0-9._-]+/)?([a-zA-Z0-9._-]{1,214})@(.+)$""")
    private val yarnQuotedLockKey = Regex("""^"((?:@[a-zA-Z0-9._-]+/)?[a-zA-Z0-9._-]{1,214})@([^"]+)"$""")
    private val npmSections = listOf("dependencies", "devDependencies", "optionalDependencies", "peerDependencies")
    private val pnpmLockVersions = setOf("5.4", "6.0", "9.0")
    /** Documented supported Bun text lockfile `lockfileVersion` integers when the field is present. */
    private val bunLockfileVersions = setOf(0, 1, 2)
    private val nugetPackageId = Regex("""(?:[A-Za-z0-9])[A-Za-z0-9._-]{0,127}""")
    private val nugetExactVersion = Regex("""(?:0|[1-9][0-9]*)(?:\.[0-9A-Za-z-]+)*(?:\+[0-9A-Za-z.-]+)?""")
    private val nugetLockRequestedOpen = Regex("""^\[([^,\]]+),\s*\)$""")
    private val nugetLockRequestedExact = Regex("""^\[([^,\]]+)\]$""")
    private val csprojAttrPattern = Regex("""([A-Za-z_][A-Za-z0-9_.:-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val csprojAllowedAttributes = setOf(
        "Include", "Version", "Condition", "PrivateAssets", "IncludeAssets", "ExcludeAssets",
        "GeneratePathProperty", "Aliases",
    )
    private val gradleGroovyDeclaration = Regex(
        """^\s*(implementation|api|compileOnly|runtimeOnly|testImplementation|annotationProcessor|kapt)\s+(['"])([^'"]*)\2\s*$""",
    )
    private val gradleKotlinDeclaration = Regex(
        """^\s*(implementation|api|compileOnly|runtimeOnly|testImplementation|annotationProcessor|kapt)\s*\(\s*"([^"]*)"\s*\)\s*$""",
    )
    private val gradleCoordinateToken = Regex("""\S+""")
    private val gradleLockConfigurations = Regex("""[A-Za-z0-9_.:-]+(?:\s*,\s*[A-Za-z0-9_.:-]+)*""")
    private val gradleDeclarationStart = Regex(
        """^(implementation|api|compileOnly|runtimeOnly|testImplementation|annotationProcessor|kapt)\b""",
    )
    private val gradleKotlinCatalog = Regex(
        """^\s*(implementation|api|compileOnly|runtimeOnly|testImplementation|annotationProcessor|kapt)\s*\(\s*(libs(?:\.[A-Za-z_][A-Za-z0-9_]*)+)\s*\)\s*$""",
    )
    private val gradleGroovyCatalog = Regex(
        """^\s*(implementation|api|compileOnly|runtimeOnly|testImplementation|annotationProcessor|kapt)\s+(libs(?:\.[A-Za-z_][A-Za-z0-9_]*)+)\s*$""",
    )
    private val gradleKotlinProjectOrFile = Regex(
        """^\s*(implementation|api|compileOnly|runtimeOnly|testImplementation|annotationProcessor|kapt)\s*\(\s*(?:project|files|fileTree)\s*\(.*\)\s*\)\s*$""",
    )
    private val gradleGroovyProjectOrFile = Regex(
        """^\s*(implementation|api|compileOnly|runtimeOnly|testImplementation|annotationProcessor|kapt)\s+(?:project|files|fileTree)\s*\(.*\)\s*$""",
    )
    private val pubspecPackageName = Regex("""[a-z][a-z0-9_]{0,63}""")
    private val pubspecExactVersion = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:[-+][0-9A-Za-z.-]+)?""")
    private val cocoapodNamePart = Regex("""[A-Za-z0-9][A-Za-z0-9+._-]*""")
    private val cocoapodExactVersion = Regex("""[0-9]+(?:\.[0-9A-Za-z]+)+(?:[-+][0-9A-Za-z.-]+)?""")
    private val podfileLineStart = Regex("""^pod\b""")
    private val podfileIgnoredLine = Regex(
        """^(?:target(?:\s|\()|platform(?:\s|\(|:)|source(?:\s|\(|:)|use_frameworks!|end|do)\b?.*$""",
    )
    private val podLockEntry = Regex("""^  - ([^(\s]+(?:/[^(\s]+)?)(?: \(([^)]+)\))?(?::)?\s*$""")
    private val mixDepName = Regex("""[a-z][a-z0-9_]{0,63}""")
    private val mixExactVersion = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:[-+][0-9A-Za-z.-]+)?""")
    private val mixDepsFn = Regex("""\b(defp|def)\s+deps\b""")
    private val mixDepsInline = Regex("""\b(?:defp|def)\s+deps\s*,\s*do:\s*(.+)$""")
    private val mixDepExactTuple = Regex(
        """^\s*\{:([a-z][a-z0-9_]{0,63})\s*,\s*"([0-9]+\.[0-9]+\.[0-9]+(?:[-+][0-9A-Za-z.-]+)?)"\s*\},?\s*$""",
    )
    private val mixDepEqTuple = Regex(
        """^\s*\{:([a-z][a-z0-9_]{0,63})\s*,\s*"==\s+([0-9]+\.[0-9]+\.[0-9]+(?:[-+][0-9A-Za-z.-]+)?)"\s*\},?\s*$""",
    )
    private val mixDepTwoString = Regex("""^\s*\{:([a-z][a-z0-9_]{0,63})\s*,\s*"([^"]*)"\s*\},?\s*$""")
    private val mixDepOptionTuple = Regex("""^\s*\{:([a-z][a-z0-9_]{0,63})\s*,\s*"[^"]*"\s*,.+},?\s*$""")
    private val mixDepSourceTuple = Regex(
        """^\s*\{:([a-z][a-z0-9_]{0,63})\s*,\s*(github|path|git):\s*.+},?\s*$""",
    )
    private val mixDepTupleStart = Regex("""^\s*\{:\s*[a-z]""")
    private val mixLockEntry = Regex("""^"([a-z][a-z0-9_]{0,63})"\s*:\s*(\{.+)\s*,?\s*$""")
    private val mixLockHexValue = Regex("""^\{:hex,\s*:([a-z][a-z0-9_]{0,63}),\s*"([^"]+)"\s*[,]""")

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
            Triple("gems.rb", "Bundler", ::checkGemsLocked),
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
        if (present(File(project, "package.json")) && present(File(project, "pnpm-lock.yaml"))) {
            val outcome = runCatching { checkPnpm(project) }.getOrElse {
                Outcome(emptyList(), "pnpm: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "package.json")) && present(File(project, "yarn.lock"))) {
            val outcome = runCatching { checkYarn(project) }.getOrElse {
                Outcome(emptyList(), "yarn: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "package.json")) && present(File(project, "bun.lock"))) {
            val outcome = runCatching { checkBun(project) }.getOrElse {
                Outcome(emptyList(), "bun: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        } else if (present(File(project, "package.json")) && present(File(project, "bun.lockb"))) {
            notes += "bun: binary bun.lockb is not compared with package.json; no rows were produced."
        }
        if (present(File(project, "pyproject.toml")) && present(File(project, "uv.lock"))) {
            val outcome = runCatching { checkUv(project) }.getOrElse {
                Outcome(emptyList(), "uv: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "pdm.lock"))) {
            val outcome = runCatching { checkPdm(project) }.getOrElse {
                Outcome(emptyList(), "PDM: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "packages.lock.json"))) {
            val outcome = runCatching { checkNuGet(project) }.getOrElse {
                Outcome(emptyList(), "NuGet: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "gradle.lockfile"))) {
            val outcome = runCatching { checkGradle(project) }.getOrElse {
                Outcome(emptyList(), "Gradle: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "pubspec.lock"))) {
            val outcome = runCatching { checkPubspec(project) }.getOrElse {
                Outcome(emptyList(), "Pubspec: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Podfile.lock"))) {
            val outcome = runCatching { checkCocoaPods(project) }.getOrElse {
                Outcome(emptyList(), "CocoaPods: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "mix.lock"))) {
            val outcome = runCatching { checkMix(project) }.getOrElse {
                Outcome(emptyList(), "Mix: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Package.resolved"))) {
            val outcome = runCatching { checkSwiftPm(project) }.getOrElse {
                Outcome(emptyList(), "SwiftPM: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "deno.lock"))) {
            val outcome = runCatching { checkDeno(project) }.getOrElse {
                Outcome(emptyList(), "Deno: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "conan.lock"))) {
            val outcome = runCatching { checkConan(project) }.getOrElse {
                Outcome(emptyList(), "Conan: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Cartfile.resolved"))) {
            val outcome = runCatching { checkCarthage(project) }.getOrElse {
                Outcome(emptyList(), "Carthage: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "paket.lock"))) {
            val outcome = runCatching { checkPaket(project) }.getOrElse {
                Outcome(emptyList(), "Paket: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Chart.lock"))) {
            val outcome = runCatching { checkHelm(project) }.getOrElse {
                Outcome(emptyList(), "Helm: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "shard.lock"))) {
            val outcome = runCatching { checkCrystal(project) }.getOrElse {
                Outcome(emptyList(), "Crystal: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "cabal.project.freeze"))) {
            val outcome = runCatching { checkCabal(project) }.getOrElse {
                Outcome(emptyList(), "Cabal: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or freeze file).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "stack.yaml.lock"))) {
            val outcome = runCatching { checkStack(project) }.getOrElse {
                Outcome(emptyList(), "Stack: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Manifest.toml"))) {
            val outcome = runCatching { checkJulia(project) }.getOrElse {
                Outcome(emptyList(), "Julia: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "manifest.toml"))) {
            val outcome = runCatching { checkGleam(project) }.getOrElse {
                Outcome(emptyList(), "Gleam: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "nimble.lock"))) {
            val outcome = runCatching { checkNimble(project) }.getOrElse {
                Outcome(emptyList(), "Nimble: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "rebar.lock"))) {
            val outcome = runCatching { checkRebar(project) }.getOrElse {
                Outcome(emptyList(), "Rebar: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "dub.selections.json"))) {
            val outcome = runCatching { checkDub(project) }.getOrElse {
                Outcome(emptyList(), "DUB: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "renv.lock"))) {
            val outcome = runCatching { checkRenv(project) }.getOrElse {
                Outcome(emptyList(), "renv: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "packrat/packrat.lock"))) {
            val outcome = runCatching { checkPackrat(project) }.getOrElse {
                Outcome(emptyList(), "Packrat: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (rootOpamLocks(project).isNotEmpty()) {
            val outcome = runCatching { checkOpam(project) }.getOrElse {
                Outcome(emptyList(), "opam: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "cpanfile.snapshot"))) {
            val outcome = runCatching { checkCpanfile(project) }.getOrElse {
                Outcome(emptyList(), "cpanfile: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        } else if (present(File(project, "carton.lock"))) {
            val outcome = runCatching { checkCartonLock(project) }.getOrElse {
                Outcome(emptyList(), "carton: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Brewfile.lock.json"))) {
            val outcome = runCatching { checkBrewfile(project) }.getOrElse {
                Outcome(emptyList(), "Homebrew: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "conda-lock.yml"))) {
            val outcome = runCatching { checkCondaLock(project) }.getOrElse {
                Outcome(emptyList(), "conda-lock: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "flake.lock"))) {
            val outcome = runCatching { checkFlakeLock(project) }.getOrElse {
                Outcome(emptyList(), "flake.lock: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "pixi.lock"))) {
            val outcome = runCatching { checkPixiLock(project) }.getOrElse {
                Outcome(emptyList(), "pixi: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "requirements.in"))) {
            val outcome = runCatching { checkPipTools(project) }.getOrElse {
                Outcome(emptyList(), "pip-tools: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "requirements.lock"))) {
            val outcome = runCatching {
                require(!present(File(project, "requirements.in"))) { "requirements.in and requirements.lock are both present" }
                checkRequirementsLock(project)
            }.getOrElse {
                Outcome(emptyList(), "requirements.lock: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "xmake-requires.lock"))) {
            val outcome = runCatching { checkXmakeLock(project) }.getOrElse {
                Outcome(emptyList(), "xmake: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "spack.lock"))) {
            val outcome = runCatching { checkSpackLock(project) }.getOrElse {
                Outcome(emptyList(), "spack: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "channels-lock.scm")) || present(File(project, "channels.locked.scm"))) {
            val outcome = runCatching { checkGuixChannels(project) }.getOrElse {
                Outcome(emptyList(), "guix: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, ".terraform.lock.hcl"))) {
            val outcome = runCatching { checkTerraformLock(project) }.getOrElse {
                Outcome(emptyList(), "terraform: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "pylock.toml"))) {
            val outcome = runCatching { checkPylock(project) }.getOrElse {
                Outcome(emptyList(), "pylock: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "mise.lock"))) {
            val outcome = runCatching { checkMiseLock(project) }.getOrElse {
                Outcome(emptyList(), "mise: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "helmfile.lock"))) {
            val outcome = runCatching { checkHelmfileLock(project) }.getOrElse {
                Outcome(emptyList(), "helmfile: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "jsonnetfile.lock.json"))) {
            val outcome = runCatching { checkJsonnetLock(project) }.getOrElse {
                Outcome(emptyList(), "jsonnet: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "vendir.lock.yml")) || present(File(project, "vendir.lock.yaml"))) {
            val outcome = runCatching { checkVendirLock(project) }.getOrElse {
                Outcome(emptyList(), "vendir: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Scarb.lock"))) {
            val outcome = runCatching { checkScarbLock(project) }.getOrElse {
                Outcome(emptyList(), "scarb: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Berksfile.lock"))) {
            val outcome = runCatching { checkBerkshelfLock(project) }.getOrElse {
                Outcome(emptyList(), "berkshelf: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "dependencies.lock"))) {
            val outcome = runCatching { checkIdfLock(project) }.getOrElse {
                Outcome(emptyList(), "idf: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "alire.lock"))) {
            val outcome = runCatching { checkAlireLock(project) }.getOrElse {
                Outcome(emptyList(), "alire: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "soldeer.lock"))) {
            val outcome = runCatching { checkSoldeerLock(project) }.getOrElse {
                Outcome(emptyList(), "soldeer: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "esy.lock.json"))) {
            val outcome = runCatching { checkEsyLock(project) }.getOrElse {
                Outcome(emptyList(), "esy: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "lake-manifest.json"))) {
            val outcome = runCatching { checkLakeLock(project) }.getOrElse {
                Outcome(emptyList(), "lake: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "spago.lock"))) {
            val outcome = runCatching { checkSpagoLock(project) }.getOrElse {
                Outcome(emptyList(), "spago: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "buf.lock"))) {
            val outcome = runCatching { checkBufLock(project) }.getOrElse {
                Outcome(emptyList(), "buf: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Gopkg.lock"))) {
            val outcome = runCatching { checkGopkgLock(project) }.getOrElse {
                Outcome(emptyList(), "dep: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "glide.lock"))) {
            val outcome = runCatching { checkGlideLock(project) }.getOrElse {
                Outcome(emptyList(), "glide: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Puppetfile.lock"))) {
            val outcome = runCatching { checkPuppetfileLock(project) }.getOrElse {
                Outcome(emptyList(), "Puppetfile: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "Cheffile.lock"))) {
            val outcome = runCatching { checkCheffileLock(project) }.getOrElse {
                Outcome(emptyList(), "Cheffile: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "luarocks.lock"))) {
            val outcome = runCatching { checkLuarocksLock(project) }.getOrElse {
                Outcome(emptyList(), "luarocks: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (present(File(project, "deps-lock.json"))) {
            val outcome = runCatching { checkDepsLock(project) }.getOrElse {
                Outcome(emptyList(), "deps: comparison unavailable (invalid, linked, unreadable, oversized, or unsupported manifest or lockfile).")
            }
            notes += outcome.note
            outcomes += outcome
        }
        if (outcomes.isEmpty()) {
            val fallback = "No supported root manifest was found (composer.json, Cargo.toml, Pipfile, Gemfile, pyproject.toml, " +
                "pyproject.toml with poetry.lock, uv.lock, or pdm.lock, package.json with pnpm-lock.yaml, yarn.lock, or bun.lock, " +
                "root build.gradle or build.gradle.kts with gradle.lockfile, a root *.csproj with packages.lock.json, " +
                "pubspec.yaml with pubspec.lock, Podfile with Podfile.lock, mix.exs with mix.lock, " +
                "Package.swift with Package.resolved, deno.json with deno.lock, conanfile.txt with conan.lock, " +
                "Cartfile with Cartfile.resolved, paket.dependencies with paket.lock, Chart.yaml with Chart.lock, " +
                "shard.yml with shard.lock, cabal.project with cabal.project.freeze, stack.yaml with stack.yaml.lock, " +
                "Project.toml with Manifest.toml, gleam.toml with manifest.toml, a root .nimble file with nimble.lock, rebar.config with rebar.lock, dub.json with dub.selections.json, DESCRIPTION with renv.lock, DESCRIPTION with packrat/packrat.lock, a root *.opam with a matching *.opam.locked, cpanfile with cpanfile.snapshot or carton.lock, Brewfile with Brewfile.lock.json, environment.yml with conda-lock.yml, flake.nix with flake.lock, pixi.toml with pixi.lock, requirements.in with requirements.txt, requirements.txt with requirements.lock, xmake.lua with xmake-requires.lock, spack.yaml with spack.lock, channels.scm with channels-lock.scm or channels.locked.scm, root .tf files with .terraform.lock.hcl, pyproject.toml with pylock.toml, mise.toml with mise.lock, helmfile.yaml with helmfile.lock, jsonnetfile.json with jsonnetfile.lock.json, vendir.yml with vendir.lock.yml, Scarb.toml with Scarb.lock, Berksfile with Berksfile.lock, idf_component.yml with dependencies.lock, alire.toml with alire.lock, foundry.toml with soldeer.lock, esy.json with esy.lock.json, lakefile.toml with lake-manifest.json, spago.yaml with spago.lock, buf.yaml with buf.lock, Gopkg.toml with Gopkg.lock, glide.yaml with glide.lock, gems.rb with gems.locked, Puppetfile with Puppetfile.lock, Cheffile with Cheffile.lock, a root *.rockspec with luarocks.lock, or deps.edn with deps-lock.json)."
            return Report(if (notes.isEmpty()) listOf(fallback) else notes.toList(), emptyList())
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

    private fun checkGemsLocked(project: File): Outcome {
        require(!present(File(project, "Gemfile"))) { "Gemfile and gems.rb are both present" }
        val lockFile = File(project, "gems.locked")
        if (!present(lockFile)) return Outcome(emptyList(), "Bundler: no gems.locked present.")
        val declared = parseGemfile(readText(File(project, "gems.rb"), MANIFEST_BYTES))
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
            "Only simple gems.rb gem declarations with an exact version are compared with gems.locked; options, groups and ranges are unchecked or ignored. Lock-only transitive gems are not listed. No Bundler command was executed.")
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

    private fun parsePyprojectDependencies(text: String, projectOnly: Boolean = false): List<PythonDecl> {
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
            if (projectOnly || table != "tool.poetry.dependencies") continue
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

    private data class UvRootLock(
        val requiresDist: Map<String, String>?,
        val ambiguousRequiresDist: Set<String>,
        val dependencyNames: Set<String>,
    )

    private data class PdmLockEntry(val version: String, val nonRegistry: Boolean)

    /** Compares only `[project] dependencies` with `[[package]]` registry versions in pdm.lock. */
    private fun checkPdm(project: File): Outcome {
        val manifestFile = File(project, "pyproject.toml")
        if (!present(manifestFile)) return Outcome(emptyList(), "PDM: no pyproject.toml present.")
        val lockFile = File(project, "pdm.lock")
        val declared = parsePyprojectDependencies(readText(manifestFile, MANIFEST_BYTES), projectOnly = true)
            .filter { it.section == "project.dependencies" }
        val locked = parsePdmLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val norm = pepNormalize.replace(dep.name, "-").lowercase()
            val exact = pdmExactPin(dep.requirement)
            val entry = locked[norm]
            val status = when {
                pdmDeclarationUnchecked(dep.requirement) -> Status.UNCHECKED
                exact == null -> Status.UNCHECKED
                entry == null -> Status.MISSING_FROM_LOCK
                entry.nonRegistry -> Status.UNCHECKED
                else -> pdmCompareVersions(entry.version, exact)
            }
            Row("PDM", dep.section, dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "PDM",
            rows,
            "Only `[project] dependencies` with exact `==` pins compare with registry `[[package]]` versions in " +
                "pdm.lock. Ranges, markers, extras, direct references, optional and dev dependency groups, and " +
                "path, git or URL lock entries stay unchecked. Lock-only packages, hashes, transitive dependencies " +
                "and full resolution are not compared. No pdm, pip or resolver command was executed.",
        )
    }

    private fun pdmDeclarationUnchecked(requirement: String?): Boolean {
        if (requirement == null) return true
        val trimmed = requirement.trim()
        if (trimmed.isEmpty()) return true
        if (';' in trimmed) return true
        if ('[' in trimmed) return true
        if ('@' in trimmed) return true
        return false
    }

    private fun pdmExactPin(requirement: String?): String? {
        val trimmed = requirement?.trim() ?: return null
        if (!trimmed.startsWith("==")) return null
        return trimmed.substring(2).trim().takeIf { poetryVersion.matches(it) }
    }

    private fun pdmCompareVersions(locked: String, declared: String): Status {
        when (poetryVersionsEquivalent(locked, declared)) {
            true -> return Status.MATCH
            false -> return Status.DIFFERENT
            null -> Unit
        }
        return if (locked == declared) Status.MATCH else Status.DIFFERENT
    }

    private fun parsePdmLock(text: String): Map<String, PdmLockEntry> {
        require(!text.contains("\"\"\"") && !text.contains("'''"))
        val lines = text.lineSequence().toList()
        var lockVersion: String? = null
        var inMetadata = false
        var inTargets = false
        val result = linkedMapOf<String, PdmLockEntry>()
        val assignment = Regex("""^\s*[A-Za-z0-9_.-]+\s*=\s*.+$""")
        var inPackage = false
        var packageRoot = false
        var name: String? = null
        var version: String? = null
        var nonRegistry = false
        var count = 0
        val packageNameVersion = Regex("""^\s*(name|version)\s*=\s*\"([^\"\\\\]*)\"\s*(?:#.*)?$""")
        val metadataLockVersion = Regex("""^\s*lock_version\s*=\s*\"([^\"\\\\]*)\"\s*(?:#.*)?$""")
        fun flush() {
            if (!inPackage) return
            val pkg = name ?: error("PDM lock package has no name")
            val ver = version ?: error("PDM lock package has no version")
            require(pepName.matches(pkg) && ver.length <= 128 && poetryLockVersion.matches(ver))
            val norm = pepNormalize.replace(pkg, "-").lowercase()
            val existing = result[norm]
            if (existing != null) {
                // PDM records a base package and each extras variant as separate tables with the same version.
                require(existing.version == ver && existing.nonRegistry == nonRegistry) { "Conflicting PDM lock package" }
            } else {
                if (++count > MAX_LOCK_ENTRIES) error("Too many PDM lock packages")
                result[norm] = PdmLockEntry(ver, nonRegistry)
            }
        }
        var index = 0
        while (index < lines.size) {
            val raw = lines[index++]
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            when {
                line == "[metadata]" -> {
                    flush()
                    inPackage = false
                    packageRoot = false
                    inMetadata = true
                    inTargets = false
                }
                line == "[[package]]" -> {
                    flush()
                    inMetadata = false
                    inTargets = false
                    inPackage = true
                    packageRoot = true
                    name = null
                    version = null
                    nonRegistry = false
                }
                line == "[[metadata.targets]]" -> {
                    flush()
                    inMetadata = false
                    inPackage = false
                    packageRoot = false
                    inTargets = true
                }
                line.startsWith("[") -> error("Unsupported PDM lock table")
                inMetadata || inTargets -> {
                    val hit = metadataLockVersion.matchEntire(raw)
                    if (inMetadata && hit != null) {
                        val value = hit.groupValues[1]
                        require(value.isNotEmpty())
                        require(lockVersion == null || lockVersion == value)
                        lockVersion = value
                    } else if (Regex("""^\s*[A-Za-z0-9_.-]+\s*=\s*\[""").containsMatchIn(line)) {
                        index = skipPdmTomlArray(lines, index - 1)
                    } else {
                        require(assignment.matches(line)) { "Unsupported PDM lock metadata field" }
                    }
                }
                inPackage && packageRoot && Regex("""^\s*(git|path|url)\s*=""").containsMatchIn(line) ->
                    nonRegistry = true
                inPackage && packageRoot && Regex("""^\s*(dependencies|files|groups|extras)\s*=\s*\[""").containsMatchIn(line) ->
                    index = skipPdmTomlArray(lines, index - 1)
                inPackage && packageRoot -> {
                    val hit = packageNameVersion.matchEntire(raw)
                    if (hit != null) {
                        when (hit.groupValues[1]) {
                            "name" -> {
                                require(name == null)
                                name = hit.groupValues[2]
                            }
                            "version" -> {
                                require(version == null)
                                version = hit.groupValues[2]
                            }
                        }
                    } else {
                        require(assignment.matches(line)) { "Unsupported PDM lock package field" }
                    }
                }
                else -> error("Unsupported PDM lock line")
            }
        }
        flush()
        val metadataVersion = lockVersion ?: error("Missing PDM lock_version")
        require(metadataVersion.substringBefore('.') == "4") { "Unsupported PDM lock_version" }
        require(poetryLockVersion.matches(metadataVersion)) { "Unsupported PDM lock_version" }
        return result
    }

    private fun skipPdmTomlArray(lines: List<String>, lineIndex: Int): Int {
        val raw = lines[lineIndex]
        val equal = raw.indexOf('=')
        require(equal > 0)
        val rhs = StringBuilder(raw.substring(equal + 1))
        var quote: Char? = null
        var escaped = false
        var comment = false
        var opened = false
        var closed = false
        var arrayLines = 0
        var index = lineIndex + 1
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
                    '[' -> {
                        require(!opened)
                        opened = true
                    }
                    ']' -> {
                        require(opened)
                        closed = true
                    }
                }
            }
        }
        arrayLines++
        require(rhs.length <= MAX_PDM_ARRAY_CHARS)
        scan(rhs.toString())
        while (!closed && index < lines.size) {
            require(arrayLines < MAX_PDM_ARRAY_LINES && rhs.length + 1 < MAX_PDM_ARRAY_CHARS)
            val next = lines[index++]
            require(rhs.length + 1 + next.length <= MAX_PDM_ARRAY_CHARS)
            rhs.append('\n').append(next)
            arrayLines++
            scan("\n$next")
        }
        require(closed && quote == null)
        return index
    }

    /** Compares only `[project] dependencies` with root virtual/editable package metadata in uv.lock. */
    private fun checkUv(project: File): Outcome {
        val manifestFile = File(project, "pyproject.toml")
        val lockFile = File(project, "uv.lock")
        val declared = parsePyprojectDependencies(readText(manifestFile, MANIFEST_BYTES), projectOnly = true)
            .filter { it.section == "project.dependencies" }
        val root = parseUvLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val status = uvCompare(dep, root)
            Row("uv", dep.section, dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "uv",
            rows,
            "Only `[project] dependencies` compare with root package `[package.metadata] requires-dist` specifier " +
                "strings when present; otherwise root `dependencies` name presence is checked without specifier " +
                "comparison. Specifier comparison ignores whitespace and clause order. `tool.poetry` sections, " +
                "markers, direct references, extras, lock-only packages, resolved versions, transitive dependencies " +
                "and full resolution are not compared. No uv, pip or resolver command was executed.",
        )
    }

    private fun uvDeclarationUnchecked(requirement: String?): Boolean {
        if (requirement == null) return false
        val trimmed = requirement.trim()
        if (trimmed.isEmpty()) return false
        if (';' in trimmed) return true
        if ('[' in trimmed) return true
        if ('@' in trimmed) return true
        return false
    }

    private fun normalizeUvSpecifier(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if ('@' in trimmed || ';' in trimmed || '[' in trimmed) return null
        val clauses = trimmed.split(',').map { clause -> clause.filterNot { it.isWhitespace() } }
        if (clauses.any { it.isEmpty() }) return null
        if (clauses.any { clause -> clause.none { it.isDigit() } && !clause.startsWith("==") && !clause.startsWith("!=") }) return null
        return clauses.sorted().joinToString(",")
    }

    private fun uvCompare(dep: PythonDecl, root: UvRootLock): Status {
        if (uvDeclarationUnchecked(dep.requirement)) return Status.UNCHECKED
        val specifier = dep.requirement?.trim() ?: ""
        val norm = pepNormalize.replace(dep.name, "-").lowercase()
        val requiresDist = root.requiresDist
        if (requiresDist != null) {
            if (norm in root.ambiguousRequiresDist) return Status.UNCHECKED
            if (norm !in requiresDist) return Status.MISSING_FROM_LOCK
            val declaredSpec = normalizeUvSpecifier(specifier) ?: return Status.UNCHECKED
            val lockSpec = normalizeUvSpecifier(requiresDist.getValue(norm)) ?: return Status.UNCHECKED
            return if (declaredSpec == lockSpec) Status.MATCH else Status.DIFFERENT
        }
        return if (norm in root.dependencyNames) Status.UNCHECKED else Status.MISSING_FROM_LOCK
    }

    private fun parseUvLock(text: String): UvRootLock {
        var versionLines = 0
        var inPackage = false
        var packageBody = false
        var inPackageTable = false
        var inMetadata = false
        var sawRequiresDist = false
        var sawDependencies = false
        var isRoot = false
        var name: String? = null
        var rootPackages = 0
        var currentRequiresDist: Map<String, String>? = null
        var currentAmbiguous: Set<String> = emptySet()
        var currentDependencyNames: Set<String>? = null
        var savedRequiresDist: Map<String, String>? = null
        var savedAmbiguous: Set<String> = emptySet()
        var savedDependencyNames: Set<String> = emptySet()
        val lines = text.lineSequence().toList()
        var index = 0
        fun flushPackage() {
            if (!inPackage) return
            if (isRoot) {
                rootPackages++
                savedRequiresDist = currentRequiresDist
                savedAmbiguous = currentAmbiguous
                savedDependencyNames = currentDependencyNames ?: emptySet()
            }
            inPackage = false
            packageBody = false
            inPackageTable = false
            inMetadata = false
            sawRequiresDist = false
            sawDependencies = false
            isRoot = false
            name = null
            currentRequiresDist = null
            currentAmbiguous = emptySet()
            currentDependencyNames = null
        }
        while (index < lines.size) {
            val raw = lines[index]
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                index++
                continue
            }
            val indent = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            if (indent == 0 && !inPackage && trimmed.startsWith("version")) {
                val hit = Regex("""^version\s*=\s*(\d+)\s*(?:#.*)?$""").matchEntire(trimmed)
                    ?: error("Unsupported uv.lock version line")
                require(hit.groupValues[1] == "1") { "Unsupported uv lock version" }
                versionLines++
                index++
                continue
            }
            if (indent == 0 && trimmed == "[[package]]") {
                flushPackage()
                inPackage = true
                packageBody = true
                inPackageTable = true
                isRoot = false
                sawRequiresDist = false
                sawDependencies = false
                name = null
                currentRequiresDist = null
                currentAmbiguous = emptySet()
                currentDependencyNames = null
                index++
                continue
            }
            if (indent == 0 && trimmed.startsWith("[[")) error("Unsupported uv lock package table")
            if (!inPackage) {
                index++
                continue
            }
            if (trimmed.startsWith("[") && !trimmed.startsWith("[[")) {
                // Optional, dev, and group tables can appear before [package.metadata].
                inMetadata = Regex("""^\[\s*package\.metadata\s*]\s*(?:#.*)?$""").matches(trimmed)
                packageBody = !inMetadata
                inPackageTable = false
                index++
                continue
            }
            if (!packageBody && !inMetadata) {
                index++
                continue
            }
            val virtualRoot = Regex("""^source\s*=\s*\{\s*virtual\s*=\s*"\."\s*}\s*(?:#.*)?$""").matches(trimmed)
            val editableRoot = Regex("""^source\s*=\s*\{\s*editable\s*=\s*"\."\s*}\s*(?:#.*)?$""").matches(trimmed)
            if (virtualRoot || editableRoot) {
                require(!isRoot) { "Duplicate root source in uv lock package" }
                isRoot = true
                index++
                continue
            }
            if (Regex("""^source\s*=""").containsMatchIn(trimmed)) {
                isRoot = false
                index++
                continue
            }
            val pkgName = Regex("""^name\s*=\s*"([^"]+)"\s*(?:#.*)?$""").matchEntire(trimmed)
            if (pkgName != null) {
                require(name == null)
                name = pkgName.groupValues[1]
                require(pepName.matches(name!!))
                index++
                continue
            }
            if (inMetadata && Regex("""^requires-dist\s*=""").containsMatchIn(trimmed)) {
                if (!isRoot) {
                    index = parseUvLockInlineArray(lines, index, raw, "requires-dist").nextIndex
                    continue
                }
                require(!sawRequiresDist) { "Duplicate uv requires-dist assignment" }
                sawRequiresDist = true
                val parsed = parseUvLockInlineArray(lines, index, raw, "requires-dist")
                index = parsed.nextIndex
                currentRequiresDist = parsed.requiresDist
                currentAmbiguous = parsed.ambiguousRequiresDist
                continue
            }
            if (inPackageTable && isRoot && Regex("""^dependencies\s*=""").containsMatchIn(trimmed)) {
                require(!sawDependencies) { "Duplicate uv dependencies assignment" }
                sawDependencies = true
                val parsed = parseUvLockInlineArray(lines, index, raw, "dependencies")
                index = parsed.nextIndex
                currentDependencyNames = parsed.dependencyNames
                continue
            }
            index++
        }
        flushPackage()
        require(versionLines == 1) { "Unsupported uv lock version" }
        require(rootPackages == 1) { "Root uv lock package missing or ambiguous" }
        return UvRootLock(savedRequiresDist, savedAmbiguous, savedDependencyNames)
    }

    private data class UvLockArrayParse(
        val requiresDist: Map<String, String>? = null,
        val ambiguousRequiresDist: Set<String> = emptySet(),
        val dependencyNames: Set<String>? = null,
        val nextIndex: Int,
    )

    private fun parseUvLockInlineArray(
        lines: List<String>,
        start: Int,
        startRaw: String,
        field: String,
    ): UvLockArrayParse {
        val arrayCollected = collectTomlArrayRhs(lines, start, startRaw, field)
        val tables = extractUvInlineTables(arrayCollected.text)
        if (field == "requires-dist") {
            val result = linkedMapOf<String, String>()
            val ambiguous = linkedSetOf<String>()
            for (table in tables) {
                val fields = parseUvInlineTable(table)
                val pkg = fields["name"] ?: error("Missing uv requires-dist name")
                require(pepName.matches(pkg))
                val norm = pepNormalize.replace(pkg, "-").lowercase()
                if (!fields["marker"].isNullOrBlank()) {
                    if (norm !in result) ambiguous += norm
                    require(result.size + ambiguous.size <= MAX_LOCK_ENTRIES)
                    continue
                }
                ambiguous -= norm
                val specifier = fields["specifier"] ?: ""
                val previous = result.putIfAbsent(norm, specifier)
                if (previous != null && previous != specifier) ambiguous += norm
                require(result.size <= MAX_LOCK_ENTRIES)
            }
            return UvLockArrayParse(
                requiresDist = result,
                ambiguousRequiresDist = ambiguous,
                nextIndex = start + arrayCollected.lineCount,
            )
        }
        val names = linkedSetOf<String>()
        for (table in tables) {
            val fields = parseUvInlineTable(table)
            val pkg = fields["name"] ?: error("Missing uv dependency name")
            require(pepName.matches(pkg))
            val norm = pepNormalize.replace(pkg, "-").lowercase()
            names += norm
            require(names.size <= MAX_LOCK_ENTRIES)
        }
        return UvLockArrayParse(dependencyNames = names, nextIndex = start + arrayCollected.lineCount)
    }

    private data class CollectedArray(val text: String, val lineCount: Int)

    private fun collectTomlArrayRhs(lines: List<String>, start: Int, startRaw: String, field: String): CollectedArray {
        val equal = startRaw.indexOf('=')
        require(equal > 0 && startRaw.substring(0, equal).trim() == field)
        val builder = StringBuilder(startRaw.substring(equal + 1))
        var lineCount = 1
        var depth = 0
        var inString = false
        fun scan(fragment: String) {
            for (char in fragment) {
                if (inString) {
                    if (char == '"') inString = false
                    continue
                }
                when (char) {
                    '"' -> inString = true
                    '[' -> depth++
                    ']' -> {
                        depth--
                        require(depth >= 0)
                    }
                }
            }
        }
        scan(builder.toString())
        var index = start + 1
        while (depth > 0 && index < lines.size) {
            val next = lines[index++]
            lineCount++
            require(builder.length + 1 + next.length <= LOCK_BYTES)
            builder.append('\n').append(next)
            scan("\n$next")
        }
        require(depth == 0 && !inString)
        return CollectedArray(builder.toString(), lineCount)
    }

    private fun extractUvInlineTables(arrayText: String): List<String> {
        val opening = arrayText.indexOfFirst { !it.isWhitespace() }
        require(opening >= 0 && arrayText[opening] == '[')
        val tables = mutableListOf<String>()
        var index = opening + 1
        while (index < arrayText.length) {
            while (index < arrayText.length && (arrayText[index].isWhitespace() || arrayText[index] == ',')) index++
            if (index < arrayText.length && arrayText[index] == ']') break
            require(index < arrayText.length && arrayText[index] == '{')
            val start = index + 1
            var depth = 1
            index++
            var inString = false
            while (index < arrayText.length && depth > 0) {
                val char = arrayText[index]
                if (inString) {
                    if (char == '"') inString = false
                } else when (char) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> depth--
                }
                index++
            }
            require(depth == 0 && !inString)
            tables += arrayText.substring(start, index - 1)
        }
        return tables
    }

    private fun parseUvInlineTable(body: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var index = 0
        while (index < body.length) {
            while (index < body.length && (body[index].isWhitespace() || body[index] == ',')) index++
            if (index >= body.length) break
            val keyStart = index
            while (index < body.length && body[index] != '=') index++
            require(index < body.length)
            val key = body.substring(keyStart, index).trim()
            require(key.matches(Regex("""[A-Za-z0-9_-]+""")))
            index++
            while (index < body.length && body[index].isWhitespace()) index++
            if (index < body.length && body[index] == '"') {
                index++
                val valueStart = index
                while (index < body.length && body[index] != '"') {
                    require(body[index] != '\n' && body[index] != '\r')
                    index++
                }
                require(index < body.length)
                val value = body.substring(valueStart, index)
                index++
                require(result.put(key, value) == null) { "Duplicate uv inline table key" }
            } else if (index < body.length && body[index] == '{') {
                var depth = 0
                var inString = false
                while (index < body.length) {
                    val char = body[index]
                    if (inString) {
                        if (char == '"') inString = false
                    } else when (char) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                index++
                                break
                            }
                        }
                    }
                    index++
                }
                require(depth == 0 && !inString) { "Unterminated uv inline table value" }
            } else {
                // Real uv entries can include array fields such as extras or hashes.
                require(index < body.length && body[index] == '[') { "Unsupported uv inline table value" }
                var depth = 0
                var inString = false
                while (index < body.length) {
                    val char = body[index]
                    if (inString) {
                        if (char == '"') inString = false
                    } else when (char) {
                        '"' -> inString = true
                        '[' -> depth++
                        ']' -> {
                            depth--
                            if (depth == 0) {
                                index++
                                break
                            }
                        }
                    }
                    index++
                }
                require(depth == 0 && !inString) { "Unterminated uv inline table array" }
            }
        }
        return result
    }

    private fun checkBun(project: File): Outcome {
        val manifestFile = File(project, "package.json")
        val lockFile = File(project, "bun.lock")
        val manifest = readJsonObject(manifestFile, MANIFEST_BYTES)
        val lockText = readText(lockFile, LOCK_BYTES)
        val locked = parseBunLockWorkspace(lockText)
        val declared = pnpmDeclarations(manifest)
        val lockbPresent = present(File(project, "bun.lockb"))
        val rows = declared.map { (section, name, spec) ->
            val lockSpec = locked[section to name]
            val status = bunCompare(spec, lockSpec)
            Row("bun", section, name, status)
        }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
        val detail = buildString {
            append("Declared dependencies are compared with root workspace (\"\") specifier strings in bun.lock only; ")
            append("the packages map, resolved versions, lock-only packages and transitive dependencies are not compared. ")
            append("Supported lockfileVersion integers when present are ${bunLockfileVersions.sorted()}. ")
            if (lockbPresent) {
                append("Binary bun.lockb was not compared. ")
            }
            append("No bun command was executed.")
        }
        return summary("bun", rows, detail)
    }

    private fun bunCompare(declared: String, lockSpecifier: String?): Status {
        if (lockSpecifier == null) return Status.MISSING_FROM_LOCK
        return if (declared == lockSpecifier) Status.MATCH else Status.DIFFERENT
    }

    private fun parseBunLockWorkspace(text: String): Map<Pair<String, String>, String> {
        val stripped = stripBunJsonc(text)
        assertJsonUniqueObjectKeys(stripped)
        val root = JSONObject(removeBunTrailingCommas(stripped))
        if (root.has("lockfileVersion")) {
            val raw = root.get("lockfileVersion")
            val version = when (raw) {
                is Int -> raw
                is Long -> raw.toInt()
                is Double -> {
                    require(raw.isFinite() && raw == raw.toLong().toDouble())
                    raw.toInt()
                }
                else -> error("Unsupported lockfileVersion type")
            }
            require(version in bunLockfileVersions) { "Unsupported lockfileVersion" }
        }
        require(root.has("workspaces")) { "Missing workspaces in bun.lock" }
        val workspaces = root.getJSONObject("workspaces")
        require(workspaces.has("")) { "Missing root workspace in bun.lock" }
        val rootWorkspace = workspaces.getJSONObject("")
        val locked = linkedMapOf<Pair<String, String>, String>()
        var count = 0
        for (section in npmSections) {
            if (!rootWorkspace.has(section)) continue
            val values = rootWorkspace.getJSONObject(section)
            require(values.length() + count <= MAX_LOCK_ENTRIES)
            for (name in values.keys()) {
                require(name.length <= 214 && npmPackageName.matches(name))
                val value = values.get(name)
                require(value is String && value.length <= 4096)
                val key = section to name
                require(locked.put(key, value) == null)
                if (++count > MAX_LOCK_ENTRIES) error("Too many bun lock entries")
            }
        }
        return locked
    }

    private fun stripBunJsonc(text: String): String {
        val out = StringBuilder(text.length)
        var index = 0
        var inString = false
        var escape = false
        var quote = '\u0000'
        while (index < text.length) {
            val char = text[index]
            if (inString) {
                out.append(char)
                if (escape) {
                    escape = false
                } else when (char) {
                    '\\' -> escape = true
                    quote -> inString = false
                }
                index++
                continue
            }
            when (char) {
                '"' -> {
                    inString = true
                    quote = char
                    out.append(char)
                    index++
                }
                '/' -> {
                    if (index + 1 >= text.length) error("Incomplete comment in bun.lock")
                    when (text[index + 1]) {
                        '/' -> {
                            index += 2
                            while (index < text.length && text[index] != '\n' && text[index] != '\r') index++
                        }
                        '*' -> {
                            index += 2
                            while (index + 1 < text.length && !(text[index] == '*' && text[index + 1] == '/')) index++
                            require(index + 1 < text.length) { "Unterminated block comment in bun.lock" }
                            index += 2
                        }
                        else -> {
                            out.append(char)
                            index++
                        }
                    }
                }
                else -> {
                    out.append(char)
                    index++
                }
            }
        }
        require(!inString) { "Unterminated string in bun.lock" }
        return out.toString()
    }

    /** Bun writes JSONC, including a trailing comma before a closing brace or bracket. */
    private fun removeBunTrailingCommas(text: String): String {
        val out = StringBuilder(text.length)
        var index = 0
        var inString = false
        var escape = false
        while (index < text.length) {
            val char = text[index]
            if (inString) {
                out.append(char)
                if (escape) escape = false
                else if (char == '\\') escape = true
                else if (char == '"') inString = false
                index++
                continue
            }
            if (char == '"') {
                inString = true
                out.append(char)
                index++
                continue
            }
            if (char == ',') {
                var next = index + 1
                while (next < text.length && text[next].isWhitespace()) next++
                if (next < text.length && (text[next] == '}' || text[next] == ']')) {
                    index++
                    continue
                }
            }
            out.append(char)
            index++
        }
        require(!inString) { "Unterminated string in bun.lock" }
        return out.toString()
    }

    private fun assertJsonUniqueObjectKeys(json: String) {
        BunLockJsonUniqueKeyValidator(json).validate()
    }

    private class BunLockJsonUniqueKeyValidator(private val json: String) {
        private var index = 0

        fun validate() {
            skipWs()
            parseObject()
            skipWs()
            require(index == json.length) { "Trailing content in bun.lock" }
        }

        private fun skipWs() {
            while (index < json.length && json[index].isWhitespace()) index++
        }

        private fun parseString(): String {
            skipWs()
            require(index < json.length)
            require(json[index] == '"')
            index++
            val start = index
            var escaped = false
            while (index < json.length) {
                val c = json[index]
                if (escaped) {
                    escaped = false
                    index++
                    continue
                }
                if (c == '\\') {
                    escaped = true
                    index++
                    continue
                }
                if (c == '"') {
                    val value = json.substring(start, index)
                    index++
                    return value
                }
                index++
            }
            error("Unterminated JSON string")
        }

        private fun parseValue() {
            skipWs()
            require(index < json.length)
            when (json[index]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                else -> {
                    while (index < json.length && ",]}".indexOf(json[index]) < 0) index++
                }
            }
        }

        private fun parseArray() {
            skipWs()
            require(json[index] == '[')
            index++
            skipWs()
            if (index < json.length && json[index] == ']') {
                index++
                return
            }
            while (true) {
                parseValue()
                skipWs()
                require(index < json.length)
                when (json[index]) {
                    ',' -> {
                        index++
                        skipWs()
                        if (index < json.length && json[index] == ']') {
                            index++
                            return
                        }
                    }
                    ']' -> {
                        index++
                        return
                    }
                    else -> error("Expected , or ] in JSON array")
                }
            }
        }

        private fun parseObject() {
            skipWs()
            require(json[index] == '{')
            index++
            skipWs()
            if (index < json.length && json[index] == '}') {
                index++
                return
            }
            val seen = linkedSetOf<String>()
            while (true) {
                skipWs()
                val key = parseString()
                require(seen.add(key)) { "Duplicate JSON key" }
                skipWs()
                require(index < json.length && json[index] == ':')
                index++
                parseValue()
                skipWs()
                require(index < json.length)
                when (json[index]) {
                    ',' -> {
                        index++
                        skipWs()
                        if (index < json.length && json[index] == '}') {
                            index++
                            return
                        }
                    }
                    '}' -> {
                        index++
                        return
                    }
                    else -> error("Expected , or } in JSON object")
                }
            }
        }
    }

    private fun checkYarn(project: File): Outcome {
        val manifestFile = File(project, "package.json")
        val lockFile = File(project, "yarn.lock")
        val manifest = readJsonObject(manifestFile, MANIFEST_BYTES)
        val lockText = readText(lockFile, LOCK_BYTES)
        if (yarnBerryLock(lockText)) {
            val berry = parseYarnBerryLock(lockText)
            val declared = pnpmDeclarations(manifest)
            val rows = declared.map { (section, name, spec) ->
                val status = yarnBerryCompare(name, spec, berry)
                Row("yarn", section, name, status)
            }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
            return summary(
                "yarn",
                rows,
                "Declared dependencies are compared with root Yarn Berry lock descriptors name@npm:specifier only; " +
                    "workspace, file, link, portal, patch, virtual, git and URL descriptor forms remain unchecked. Resolved " +
                    "version fields, lock-only packages and transitive dependencies are not compared. No yarn " +
                    "command was executed.",
            )
        }
        val lockKeys = parseYarnClassicLock(lockText)
        val declared = pnpmDeclarations(manifest)
        val rows = declared.map { (section, name, spec) ->
            val status = yarnCompare(name, spec, lockKeys)
            Row("yarn", section, name, status)
        }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
        return summary(
            "yarn",
            rows,
            "Declared dependencies are matched only by Yarn Classic lock keys name@specifier; resolved version fields, " +
                "lock-only packages and transitive dependencies are not compared. Specifier forms that cannot form a " +
                "safe lock key remain unchecked. No yarn command was executed.",
        )
    }

    private fun yarnBerryLock(text: String): Boolean {
        for (raw in text.lineSequence()) {
            require(!raw.any { it == '\t' })
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
            val indent = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            if (indent != 0) continue
            return trimmed == "__metadata:"
        }
        return false
    }

    private data class YarnBerryLockIndex(
        val specsByName: Map<String, Set<String>>,
        val hasDescriptor: Set<String>,
    )

    private fun yarnBerryCompare(name: String, declared: String, index: YarnBerryLockIndex): Status {
        if (!yarnSafeSpecifier(declared) || yarnBerryDeclaredUnchecked(declared)) return Status.UNCHECKED
        val specs = index.specsByName[name]
        return when {
            specs != null && declared in specs -> Status.MATCH
            specs != null -> Status.DIFFERENT
            name in index.hasDescriptor -> Status.UNCHECKED
            else -> Status.MISSING_FROM_LOCK
        }
    }

    private fun yarnBerryDeclaredUnchecked(spec: String): Boolean {
        val trimmed = spec.trim()
        return trimmed.startsWith("portal:") || trimmed.startsWith("patch:") || trimmed.startsWith("virtual:")
    }

    private fun parseYarnBerryLock(text: String): YarnBerryLockIndex {
        val entryHeader = Regex("""^[^\s#].*:\s*$""")
        val specsByName = linkedMapOf<String, MutableSet<String>>()
        val hasDescriptor = linkedSetOf<String>()
        val seenHeaderBodies = linkedSetOf<String>()
        var count = 0
        var sawMetadata = false
        var sawEntry = false
        var inMetadata = false
        for (raw in text.lineSequence()) {
            require(!raw.any { it == '\t' })
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
            val indent = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            if (indent > 0) {
                if (inMetadata) {
                    require(indent == 2) { "Unsupported yarn Berry metadata indentation" }
                    require(':' in trimmed) { "Unsupported yarn Berry metadata field" }
                    val field = trimmed.substringBefore(':').trim()
                    val value = yamlScalarValue(trimmed.substringAfter(':').trim())
                    when (field) {
                        "version" -> {
                            val parsed = value.toLongOrNull() ?: error("Unsupported yarn Berry metadata version")
                            require(parsed in 1..Int.MAX_VALUE.toLong()) { "Unsupported yarn Berry metadata version" }
                        }
                        "cacheKey" -> require(value.length <= 64)
                        else -> require(value.length <= 4096) { "Unsupported yarn Berry metadata field" }
                    }
                    continue
                }
                require(sawEntry) { "Yarn lock content before the first entry" }
                continue
            }
            inMetadata = false
            if (trimmed == "__metadata:") {
                require(!sawMetadata) { "Duplicate yarn Berry metadata" }
                sawMetadata = true
                inMetadata = true
                continue
            }
            require(sawMetadata) { "Missing yarn Berry metadata" }
            if (!entryHeader.matches(raw)) error("Unsupported yarn.lock top-level line")
            sawEntry = true
            val body = raw.trim().removeSuffix(":").trim()
            require(seenHeaderBodies.add(body)) { "Duplicate yarn Berry lock descriptor header" }
            for (descriptor in yarnBerryHeaderDescriptors(body)) {
                val parsed = parseYarnBerryDescriptor(descriptor)
                when (parsed.kind) {
                    BerryDescriptorKind.UNCHECKED -> {
                        require(parsed.name.length <= 214 && npmPackageName.matches(parsed.name))
                        hasDescriptor += parsed.name
                    }
                    BerryDescriptorKind.COMPARABLE -> {
                        require(parsed.name.length <= 214 && npmPackageName.matches(parsed.name))
                        require(parsed.spec.isNotEmpty() && parsed.spec.length <= 4096)
                        hasDescriptor += parsed.name
                        specsByName.getOrPut(parsed.name) { linkedSetOf() } += parsed.spec
                    }
                }
                if (++count > MAX_LOCK_ENTRIES) error("Too many yarn Berry lock descriptors")
            }
        }
        require(sawMetadata) { "Missing yarn Berry metadata" }
        return YarnBerryLockIndex(
            specsByName.mapValues { it.value.toSet() },
            hasDescriptor.toSet(),
        )
    }

    private enum class BerryDescriptorKind { UNCHECKED, COMPARABLE }

    private data class ParsedBerryDescriptor(val kind: BerryDescriptorKind, val name: String, val spec: String)

    private fun yarnBerryHeaderDescriptors(body: String): List<String> {
        val inner = when {
            body.startsWith('"') && body.endsWith('"') && body.length >= 2 ->
                body.substring(1, body.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
            body.startsWith('\'') && body.endsWith('\'') && body.length >= 2 ->
                body.substring(1, body.length - 1).replace("''", "'")
            else -> body
        }
        val segments = inner.split(',')
        return segments.map { it.trim() }.also { list ->
            require(list.isNotEmpty() && list.all { it.isNotEmpty() })
        }
    }

    private fun parseYarnBerryDescriptor(descriptor: String): ParsedBerryDescriptor {
        val trimmed = descriptor.trim()
        require(trimmed.isNotEmpty())
        val unquoted = when {
            trimmed.startsWith('"') && trimmed.endsWith('"') && trimmed.length >= 2 ->
                trimmed.substring(1, trimmed.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
            trimmed.startsWith('\'') && trimmed.endsWith('\'') && trimmed.length >= 2 ->
                trimmed.substring(1, trimmed.length - 1).replace("''", "'")
            else -> trimmed
        }
        val separator = berryDescriptorSeparator(unquoted)
        require(separator > 0) { "Invalid yarn Berry descriptor" }
        val name = unquoted.substring(0, separator)
        val rest = unquoted.substring(separator + 1)
        require(name.isNotEmpty() && rest.isNotEmpty()) { "Invalid yarn Berry descriptor" }
        require(name.length <= 214 && npmPackageName.matches(name)) { "Invalid yarn Berry descriptor" }
        val colon = rest.indexOf(':')
        require(colon > 0 && colon < rest.lastIndex) { "Invalid yarn Berry descriptor" }
        val protocol = rest.substring(0, colon)
        val spec = rest.substring(colon + 1)
        require(protocol.matches(Regex("""[a-z][a-z0-9+.-]*"""))) { "Invalid yarn Berry descriptor" }
        require(spec.isNotEmpty() && spec.length <= 4096) { "Invalid yarn Berry descriptor" }
        return if (protocol == "npm") {
            ParsedBerryDescriptor(BerryDescriptorKind.COMPARABLE, name, spec)
        } else {
            ParsedBerryDescriptor(BerryDescriptorKind.UNCHECKED, name, spec)
        }
    }

    private fun berryDescriptorSeparator(descriptor: String): Int {
        if (descriptor.startsWith("@")) {
            val slash = descriptor.indexOf('/')
            if (slash <= 1) return -1
            return descriptor.indexOf('@', slash + 1)
        }
        return descriptor.indexOf('@')
    }

    private fun yarnSafeSpecifier(spec: String): Boolean {
        val trimmed = spec.trim()
        if (trimmed.isEmpty() || trimmed.length > 4096) return false
        if (trimmed.any { it == '\n' || it == '\r' || it == '\t' }) return false
        if (trimmed.contains("||")) return false
        if (
            trimmed.startsWith("workspace:") || trimmed.startsWith("file:") ||
            trimmed.startsWith("link:") || trimmed.startsWith("npm:") || "://" in trimmed
        ) {
            return false
        }
        return true
    }

    private fun yarnCompare(name: String, spec: String, lockKeys: Set<String>): Status {
        if (!yarnSafeSpecifier(spec)) return Status.UNCHECKED
        val unquoted = "$name@$spec"
        val quoted = "\"$name@$spec\""
        return if (unquoted in lockKeys || quoted in lockKeys) Status.MATCH else Status.MISSING_FROM_LOCK
    }

    private fun parseYarnClassicLock(text: String): Set<String> {
        val keys = linkedSetOf<String>()
        var count = 0
        var sawClassicShape = false
        var sawEntry = false
        val entryHeader = Regex("""^[^\s#].*:\s*$""")
        val v1Header = Regex("""^#\s*yarn\s+lockfile\s+v1\s*$""")
        for (raw in text.lineSequence()) {
            require(!raw.any { it == '\t' })
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) {
                if (v1Header.matches(trimmed)) sawClassicShape = true
                continue
            }
            val indent = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            if (indent > 0) {
                require(sawEntry) { "Yarn lock content before the first entry" }
                continue
            }
            if (!entryHeader.matches(raw)) error("Unsupported yarn.lock top-level line")
            sawClassicShape = true
            sawEntry = true
            val body = raw.trim().removeSuffix(":").trim()
            for (segment in body.split(',')) {
                val key = segment.trim()
                require(key.isNotEmpty())
                require(keys.add(key)) { "Duplicate yarn lock key" }
                yarnClassicKeyParts(key)
                if (++count > MAX_LOCK_ENTRIES) error("Too many yarn lock entries")
            }
        }
        require(sawClassicShape) { "Unsupported yarn.lock format" }
        return keys
    }

    private fun yarnClassicKeyParts(key: String) {
        val quoted = yarnQuotedLockKey.matchEntire(key)
        val (name, spec) = if (quoted != null) {
            quoted.groupValues[1] to quoted.groupValues[2]
        } else {
            val unquoted = yarnUnquotedLockKey.matchEntire(key) ?: error("Invalid yarn lock key")
            val pkg = unquoted.groupValues[1] + unquoted.groupValues[2]
            pkg to unquoted.groupValues[3]
        }
        require(name.length <= 214 && npmPackageName.matches(name) && spec.isNotEmpty() && spec.length <= 4096)
    }

    private fun checkPnpm(project: File): Outcome {
        val manifestFile = File(project, "package.json")
        val lockFile = File(project, "pnpm-lock.yaml")
        val manifest = readJsonObject(manifestFile, MANIFEST_BYTES)
        val lockText = readText(lockFile, LOCK_BYTES)
        val document = pnpmLockDocument(lockText)
        val lockVersion = readPnpmLockVersion(document)
        if (lockVersion !in pnpmLockVersions) {
            return Outcome(
                emptyList(),
                "pnpm: lockfileVersion is missing, duplicated, or unsupported; comparison was not performed.",
            )
        }
        val parsed = parsePnpmLock(document, lockVersion)
        val declared = pnpmDeclarations(manifest)
        val noteSuffix = buildString {
            append("Lock-only root packages are not listed. ")
            if (lockVersion == "5.4") {
                append("Lockfile 5.4 records resolved versions only; caret specifiers are not compared. ")
            }
            if (parsed.workspaceImporters.isNotEmpty()) {
                append("Other workspace importers (${parsed.workspaceImporters.size}) are not compared. ")
            }
            append("Matching declarations do not prove installed state, integrity, or security; workspace and transitive packages are not resolved. No pnpm command was executed.")
        }
        val rows = declared.map { (section, name, spec) ->
            val lockSpec = parsed.locked[section to name]
            val status = pnpmCompare(spec, lockSpec, lockVersion == "5.4")
            Row("pnpm", section, name, status)
        }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
        return summary("pnpm", rows, noteSuffix.trim())
    }

    private fun pnpmDeclarations(json: JSONObject): List<Triple<String, String, String>> {
        val result = mutableListOf<Triple<String, String, String>>()
        val seen = mutableSetOf<Pair<String, String>>()
        for (section in npmSections) {
            if (!json.has(section)) continue
            val values = json.getJSONObject(section)
            require(values.length() + result.size <= MAX_DECLARATIONS)
            for (name in values.keys()) {
                require(name.length <= 214 && npmPackageName.matches(name))
                val value = values.get(name)
                require(value is String && value.length <= 4096)
                val key = section to name
                require(seen.add(key))
                result += Triple(section, name, value)
            }
        }
        return result
    }

    private enum class PnpmSpecKind { EXACT, CARET, UNCHECKED }

    private fun pnpmSpecKind(spec: String): PnpmSpecKind {
        val trimmed = spec.trim()
        if (trimmed.startsWith("^")) {
            val plain = trimmed.substring(1)
            return if (stableSemver.matches(plain)) PnpmSpecKind.CARET else PnpmSpecKind.UNCHECKED
        }
        if (stableSemver.matches(trimmed)) return PnpmSpecKind.EXACT
        if (
            trimmed.startsWith("~") || trimmed.startsWith(">") || trimmed.startsWith("<") ||
            trimmed.startsWith("=") || trimmed == "*" || trimmed.contains("||") ||
            trimmed.contains("://") || trimmed.startsWith("workspace:") || trimmed.startsWith("file:") ||
            trimmed.startsWith("link:") || trimmed.startsWith("npm:")
        ) {
            return PnpmSpecKind.UNCHECKED
        }
        return PnpmSpecKind.UNCHECKED
    }

    private fun pnpmCompare(declared: String, lockSpecifier: String?, lockV5: Boolean): Status {
        if (lockSpecifier == null) return Status.MISSING_FROM_LOCK
        return when (pnpmSpecKind(declared)) {
            PnpmSpecKind.UNCHECKED -> Status.UNCHECKED
            PnpmSpecKind.EXACT -> if (declared == lockSpecifier) Status.MATCH else Status.DIFFERENT
            PnpmSpecKind.CARET -> when {
                lockV5 -> Status.UNCHECKED
                declared == lockSpecifier -> Status.MATCH
                else -> Status.DIFFERENT
            }
        }
    }

    private fun pnpmLockDocument(text: String): String {
        require(!text.contains(Regex("""^\s*\*&""", RegexOption.MULTILINE)))
        require(!text.contains(Regex("""^\s*\*[^\s#]""", RegexOption.MULTILINE)))
        require(!text.contains(Regex("""^\s*&[^\s#]""", RegexOption.MULTILINE)))
        require(!text.contains("<<:"))
        require(!text.trimStart().startsWith("---")) { "Multi-document pnpm lockfile" }
        require(!Regex("""\n---(?:\s|$)""").containsMatchIn(text)) { "Multi-document pnpm lockfile" }
        return text.trim()
    }

    private data class PnpmLockParse(
        val locked: Map<Pair<String, String>, String>,
        val workspaceImporters: Set<String>,
    )

    private fun readPnpmLockVersion(document: String): String {
        var versionSeen = false
        var version: String? = null
        for (raw in document.lineSequence()) {
            require(!raw.any { it == '\t' })
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
            if (raw.indexOfFirst { !it.isWhitespace() } != 0) continue
            if (!trimmed.startsWith("lockfileVersion:")) continue
            require(!versionSeen) { "Duplicate lockfileVersion" }
            versionSeen = true
            version = normalizePnpmLockVersion(yamlScalarValue(trimmed.substringAfter(':').trim()))
        }
        return version ?: "__missing__"
    }

    private fun parsePnpmLock(document: String, version: String): PnpmLockParse {
        val lines = document.lineSequence().map { raw ->
            require(!raw.any { it == '\t' })
            raw
        }.toList()
        var importersLine: Int? = null
        val topSections = mutableMapOf<String, Int>()
        for ((index, raw) in lines.withIndex()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
            val indent = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            if (indent != 0) continue
            val key = trimmed.substringBefore(':').trim()
            when (key) {
                "lockfileVersion" -> Unit
                "importers" -> {
                    require(importersLine == null) { "Duplicate importers section" }
                    importersLine = index
                }
                in npmSections -> {
                    require(!topSections.containsKey(key)) { "Duplicate pnpm lock section: $key" }
                    topSections[key] = index
                }
            }
        }
        val useImporters = importersLine != null || version == "9.0"
        if (version == "9.0" && importersLine == null) error("Missing importers for lockfile 9.0")
        val parsed = if (useImporters) {
            parsePnpmImporters(lines, importersLine ?: error("Missing importers section"), version)
        } else {
            parsePnpmTopLevelSections(lines, topSections, version)
        }
        return PnpmLockParse(parsed.first, parsed.second)
    }

    private fun normalizePnpmLockVersion(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith('\'') && trimmed.endsWith('\'')) return trimmed.substring(1, trimmed.length - 1)
        if (trimmed.startsWith('"') && trimmed.endsWith('"')) return trimmed.substring(1, trimmed.length - 1)
        return trimmed
    }

    private fun parsePnpmTopLevelSections(
        lines: List<String>,
        sectionStarts: Map<String, Int>,
        version: String,
    ): Pair<Map<Pair<String, String>, String>, Set<String>> {
        require(sectionStarts.isNotEmpty()) { "No root importer sections" }
        val locked = linkedMapOf<Pair<String, String>, String>()
        var count = 0
        for ((section, start) in sectionStarts) {
            var index = start + 1
            while (index < lines.size) {
                val raw = lines[index]
                val indent = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) continue; it }
                if (indent == 0) break
                if (raw.trim().isEmpty() || raw.trim().startsWith('#')) {
                    index++
                    continue
                }
                if (indent != 2) error("Unsupported pnpm lock indentation")
                val entry = parsePnpmLockEntry(lines, index, 2, version)
                index = entry.nextIndex
                val name = entry.name
                require(name.length <= 214 && npmPackageName.matches(name))
                val key = section to name
                require(locked.put(key, entry.specifier) == null)
                if (++count > MAX_LOCK_ENTRIES) error("Too many pnpm lock entries")
            }
        }
        return locked to emptySet()
    }

    private fun parsePnpmImporters(
        lines: List<String>,
        importersStart: Int,
        version: String,
    ): Pair<Map<Pair<String, String>, String>, Set<String>> {
        val workspace = mutableSetOf<String>()
        val locked = linkedMapOf<Pair<String, String>, String>()
        var rootSeen = false
        var count = 0
        var index = importersStart + 1
        while (index < lines.size) {
            val raw = lines[index]
            val indent = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) { index++; continue }; it }
            if (indent < 2) break
            if (indent != 2) error("Unsupported pnpm importer path")
            val path = yamlKeyName(raw.trim())
            index++
            val isRoot = path == "."
            if (!isRoot) {
                require(workspace.add(path)) { "Duplicate pnpm workspace importer" }
                index = skipIndentedBlock(lines, index, 4)
                continue
            }
            require(!rootSeen) { "Duplicate pnpm root importer" }
            rootSeen = true
            val importerSections = mutableSetOf<String>()
            while (index < lines.size) {
                val line = lines[index]
                val lineIndent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) { index++; continue }; it }
                if (lineIndent <= 2) break
                if (lineIndent != 4) error("Unsupported pnpm importer section indentation")
                val section = yamlKeyName(line.trim())
                require(section in npmSections)
                require(importerSections.add(section)) { "Duplicate pnpm lock section: $section" }
                index++
                while (index < lines.size) {
                    val entryRaw = lines[index]
                    val entryIndent = entryRaw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) { index++; continue }; it }
                    if (entryIndent <= 4) break
                    if (entryIndent != 6) error("Unsupported pnpm lock entry indentation")
                    val entry = parsePnpmLockEntry(lines, index, 6, version)
                    index = entry.nextIndex
                    val name = entry.name
                    require(name.length <= 214 && npmPackageName.matches(name))
                    val key = section to name
                    require(locked.put(key, entry.specifier) == null)
                    if (++count > MAX_LOCK_ENTRIES) error("Too many pnpm lock entries")
                }
            }
        }
        require(rootSeen) { "No root importer in pnpm lock" }
        return locked to workspace
    }

    private data class PnpmLockEntry(val name: String, val specifier: String, val nextIndex: Int)

    private fun parsePnpmLockEntry(lines: List<String>, start: Int, keyIndent: Int, version: String): PnpmLockEntry {
        val raw = lines[start]
        val keyLine = raw.trim()
        val name = yamlKeyName(keyLine)
        val rhs = keyLine.substringAfter(':', "").trim()
        if (rhs.isNotEmpty()) {
            if (version != "5.4") error("Unsupported scalar pnpm lock dependency entry")
            val spec = yamlScalarValue(rhs)
            require(spec.length <= 4096)
            return PnpmLockEntry(name, spec, start + 1)
        }
        var index = start + 1
        var specifier: String? = null
        var resolvedVersion: String? = null
        val childIndent = keyIndent + 2
        while (index < lines.size) {
            val line = lines[index]
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) { index++; continue }; it }
            if (indent < childIndent) break
            if (indent != childIndent) error("Unsupported pnpm dependency field indentation")
            val field = line.trim().substringBefore(':').trim()
            val value = yamlScalarValue(line.trim().substringAfter(':').trim())
            when (field) {
                "specifier" -> {
                    require(specifier == null)
                    specifier = value
                }
                "version" -> {
                    require(resolvedVersion == null)
                    resolvedVersion = value
                }
                else -> error("Unsupported pnpm dependency field")
            }
            require(value.length <= 4096)
            index++
        }
        val spec = if (version == "5.4") {
            resolvedVersion ?: error("Missing pnpm lock version")
        } else {
            specifier ?: error("Missing pnpm lock specifier")
        }
        return PnpmLockEntry(name, spec, index)
    }

    private fun skipIndentedBlock(lines: List<String>, start: Int, minIndent: Int): Int {
        var index = start
        while (index < lines.size) {
            val indent = lines[index].indexOfFirst { !it.isWhitespace() }
            if (indent < 0 || indent < minIndent) break
            index++
        }
        return index
    }

    private fun yamlKeyName(line: String): String {
        val body = line.substringBefore(':').trim()
        if (body.startsWith('"') && body.endsWith('"')) {
            return body.substring(1, body.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
        }
        require(!body.contains('{') && !body.contains('}'))
        return body
    }

    private fun yamlScalarValue(raw: String): String {
        if (raw.isEmpty()) error("Empty YAML scalar")
        if (raw.startsWith('\'') && raw.endsWith('\'')) {
            require(raw.length >= 2)
            return raw.substring(1, raw.length - 1).replace("''", "'")
        }
        if (raw.startsWith('"') && raw.endsWith('"')) {
            require(raw.length >= 2)
            return raw.substring(1, raw.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
        }
        require(!raw.contains('#'))
        return raw
    }

    private data class NuGetDecl(val name: String, val exactVersion: String?)

    private fun checkNuGet(project: File): Outcome {
        if (present(File(project, "Directory.Packages.props"))) {
            return Outcome(
                emptyList(),
                "NuGet: comparison unavailable (Directory.Packages.props central package management is not compared).",
            )
        }
        val csprojNames = rootCsprojNames(project)
        if (csprojNames.size != 1) {
            return Outcome(
                emptyList(),
                "NuGet: comparison unavailable (expected exactly one root *.csproj when packages.lock.json is present).",
            )
        }
        val manifestFile = File(project, csprojNames.single())
        val lockFile = File(project, "packages.lock.json")
        val declared = parseCsprojPackageReferences(readText(manifestFile, MANIFEST_BYTES).removePrefix("\uFEFF"))
        val lockText = readText(lockFile, LOCK_BYTES).removePrefix("\uFEFF")
        assertJsonUniqueObjectKeys(lockText)
        val lock = JSONObject(lockText)
        requireNuGetLockVersion(lock)
        val directRequested = parseNuGetLockDirect(lock)
        val rows = declared.map { decl ->
            val status = nuGetCompare(decl, directRequested[decl.name.lowercase()])
            Row("NuGet", "PackageReference", decl.name, status)
        }.sortedBy { it.name }
        return summary(
            "NuGet",
            rows,
            "Declared PackageReference entries are compared with Direct packages.lock.json entries only; " +
                "Transitive and Project lock entries, lock-only packages, resolved versions, restore state and central " +
                "package management are not compared. Version ranges, wildcards and floating manifest versions are " +
                "unchecked. No dotnet or NuGet command was executed.",
        )
    }

    private fun rootCsprojNames(project: File): List<String> {
        val names = mutableListOf<String>()
        val children = project.listFiles() ?: error("Unreadable project directory")
        for (child in children) {
            if (!child.name.endsWith(".csproj")) continue
            require(Files.isRegularFile(child.toPath(), LinkOption.NOFOLLOW_LINKS)) { "Linked or non-regular csproj" }
            names += child.name
        }
        return names.sorted()
    }

    private fun requireNuGetLockVersion(lock: JSONObject) {
        require(lock.has("version")) { "Missing packages.lock.json version" }
        val raw = lock.get("version")
        val version = when (raw) {
            is Int -> raw
            is Long -> raw.toInt()
            is Double -> {
                require(raw.isFinite() && raw == raw.toLong().toDouble())
                raw.toInt()
            }
            else -> error("Unsupported packages.lock.json version")
        }
        require(version == 1) { "Unsupported packages.lock.json version" }
    }

    private fun parseNuGetLockDirect(lock: JSONObject): Map<String, String> {
        require(lock.has("dependencies")) { "Missing dependencies in packages.lock.json" }
        val frameworks = lock.getJSONObject("dependencies")
        val requestedByName = linkedMapOf<String, String>()
        val seenNames = mutableMapOf<String, String>()
        var count = 0
        for (framework in frameworks.keys()) {
            require(framework.length <= 128)
            val packages = frameworks.getJSONObject(framework)
            require(packages.length() + count <= MAX_LOCK_ENTRIES)
            for (packageName in packages.keys()) {
                require(packageName.length <= 128 && nugetPackageId.matches(packageName))
                val key = packageName.lowercase()
                val priorSpelling = seenNames.put(key, packageName)
                if (priorSpelling != null && priorSpelling != packageName) error("Duplicate lock package name")
                val entry = packages.getJSONObject(packageName)
                require(entry.has("type")) { "Lock entry missing type" }
                val type = entry.getString("type")
                if (type != "Direct") {
                    require(type == "Transitive" || type == "Project") { "Unsupported lock entry type" }
                    continue
                }
                require(entry.has("requested")) { "Direct entry missing requested" }
                val requested = entry.getString("requested")
                require(requested.length <= 256)
                val existing = requestedByName.put(key, requested)
                if (existing != null && existing != requested) error("Conflicting Direct requested values")
                if (++count > MAX_LOCK_ENTRIES) error("Too many Direct lock entries")
            }
        }
        return requestedByName
    }

    private fun nuGetCompare(decl: NuGetDecl, requested: String?): Status {
        if (decl.exactVersion == null) return Status.UNCHECKED
        if (requested == null) return Status.MISSING_FROM_LOCK
        if (decl.exactVersion == requested) return Status.MATCH
        nugetLockRequestedOpen.matchEntire(requested)?.let { hit ->
            val inner = hit.groupValues[1].trim()
            return if (inner == decl.exactVersion) Status.MATCH else Status.DIFFERENT
        }
        nugetLockRequestedExact.matchEntire(requested)?.let { hit ->
            val inner = hit.groupValues[1].trim()
            return if (inner == decl.exactVersion) Status.MATCH else Status.DIFFERENT
        }
        return if (nugetExactVersion.matches(requested)) Status.DIFFERENT else Status.UNCHECKED
    }

    private fun parseCsprojPackageReferences(text: String): List<NuGetDecl> {
        val upper = text.uppercase()
        require("<!DOCTYPE" !in upper && "<!ENTITY" !in upper && "<![CDATA[" !in upper)
        val tokenPattern = Regex("""<!--.*?-->|<\?.*?\?>|<[^<>]+>""", RegexOption.DOT_MATCHES_ALL)
        val tagPattern = Regex("""^<\s*(/?)\s*([A-Za-z_][A-Za-z0-9_.:-]*)(.*?)(/?)\s*>$""", RegexOption.DOT_MATCHES_ALL)
        data class XmlToken(val name: String, val kind: String, val raw: String, val start: Int)
        val tokens = mutableListOf<XmlToken>()
        var consumed = 0
        for (match in tokenPattern.findAll(text)) {
            require('<' !in text.substring(consumed, match.range.first))
            val raw = match.value
            consumed = match.range.last + 1
            if (raw.startsWith("<!--") || raw.startsWith("<?")) continue
            val hit = tagPattern.matchEntire(raw) ?: error("Unsupported XML tag syntax")
            if (hit.groupValues[1].isNotEmpty() && hit.groupValues[4].isNotEmpty()) error("Malformed XML closing tag")
            val name = hit.groupValues[2]
            val kind = when {
                hit.groupValues[1].isNotEmpty() -> "close"
                hit.groupValues[4].isNotEmpty() -> "self"
                else -> "open"
            }
            tokens += XmlToken(name, kind, raw, match.range.first)
        }
        require('<' !in text.substring(consumed))
        val stack = ArrayDeque<String>()
        var currentRef: MutableMap<String, String>? = null
        var captureVersionStart: Int? = null
        val decls = mutableListOf<NuGetDecl>()
        val seenNames = mutableSetOf<String>()
        for ((name, kind, raw, start) in tokens) {
            require(name.substringAfterLast(':') != "PackageReference" || name == "PackageReference") {
                "Prefixed PackageReference is unsupported"
            }
            when (kind) {
                "open" -> {
                    if (name == "PackageReference") {
                        require(isNuGetPackageReferenceContext(stack)) { "PackageReference outside ItemGroup" }
                        require(currentRef == null)
                        currentRef = parsePackageReferenceTag(raw)
                    } else if (currentRef != null && name == "Version" && stack.last() == "PackageReference" &&
                        stack[0] == "Project"
                    ) {
                        require(captureVersionStart == null)
                        require("Version" !in currentRef) { "PackageReference declares Version twice" }
                        val close = raw.indexOf('>')
                        require(close > 0)
                        captureVersionStart = start + close + 1
                    } else if (currentRef != null && stack.lastOrNull() == "PackageReference") {
                        error("Unsupported PackageReference child")
                    }
                    stack.addLast(name)
                }
                "self" -> {
                    if (name == "PackageReference") {
                        require(isNuGetPackageReferenceContext(stack)) { "PackageReference outside ItemGroup" }
                        decls += finishPackageReference(parsePackageReferenceTag(raw), seenNames)
                        currentRef = null
                    } else if (currentRef != null && stack.lastOrNull() == "PackageReference") {
                        error("Unsupported PackageReference child")
                    }
                }
                "close" -> {
                    if (stack.isEmpty() || stack.removeLast() != name) error("Malformed XML nesting")
                    if (name == "Version" && captureVersionStart != null && currentRef != null) {
                        val value = text.substring(captureVersionStart!!, start).trim()
                        require('<' !in value && '&' !in value)
                        currentRef["Version"] = value
                        captureVersionStart = null
                    }
                    if (name == "PackageReference" && currentRef != null) {
                        decls += finishPackageReference(currentRef, seenNames)
                        currentRef = null
                        captureVersionStart = null
                    }
                }
            }
            require(decls.size <= MAX_DECLARATIONS) { "Too many PackageReference entries" }
        }
        require(stack.isEmpty() && currentRef == null && captureVersionStart == null)
        require(tokens.any { it.name == "Project" }) { "Missing Project root element" }
        return decls
    }

    private fun isNuGetPackageReferenceContext(stack: ArrayDeque<String>): Boolean =
        stack.isNotEmpty() && stack[0] == "Project" && stack.all { it == "Project" || it == "ItemGroup" }

    private fun parsePackageReferenceTag(raw: String): MutableMap<String, String> {
        val body = raw.substringAfter('<').substringBeforeLast('>').trim().removeSuffix("/").trim()
        val afterName = body.substringAfter(' ', missingDelimiterValue = "").trim()
        val attrs = mutableMapOf<String, String>()
        var consumed = 0
        for (match in csprojAttrPattern.findAll(afterName)) {
            require(afterName.substring(consumed, match.range.first).isBlank()) { "Unsupported PackageReference syntax" }
            val key = match.groupValues[1]
            require(key in csprojAllowedAttributes) { "Unsupported PackageReference attribute" }
            val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
            require(attrs.put(key, value) == null) { "Duplicate attribute" }
            consumed = match.range.last + 1
        }
        require(afterName.substring(consumed).isBlank()) { "Unsupported PackageReference syntax" }
        require(attrs.containsKey("Include")) { "PackageReference missing Include" }
        return attrs
    }

    private fun finishPackageReference(attrs: MutableMap<String, String>, seenNames: MutableSet<String>): NuGetDecl {
        val include = attrs.getValue("Include").trim()
        require(include.length <= 128 && nugetPackageId.matches(include))
        val key = include.lowercase()
        require(seenNames.add(key)) { "Duplicate PackageReference name" }
        val versionRaw = attrs["Version"]?.trim()
        val conditional = attrs.containsKey("Condition")
        val exact = versionRaw?.takeIf { !conditional && nuGetManifestVersionIsExact(it) }
        return NuGetDecl(include, exact)
    }

    private fun nuGetManifestVersionIsExact(version: String): Boolean {
        if (version.isEmpty()) return false
        if ('*' in version || ',' in version || '(' in version || ')' in version) return false
        if (version.startsWith('[') || version.startsWith('~') || version.startsWith('^')) return false
        if ('>' in version || '<' in version) return false
        return nugetExactVersion.matches(version)
    }

    private data class GradleDecl(val key: String, val exactVersion: String?)

    private fun checkGradle(project: File): Outcome {
        val lockFile = File(project, "gradle.lockfile")
        val groovyBuild = File(project, "build.gradle")
        val kotlinBuild = File(project, "build.gradle.kts")
        val hasGroovy = present(groovyBuild)
        val hasKotlin = present(kotlinBuild)
        if (hasGroovy == hasKotlin) {
            return Outcome(
                emptyList(),
                "Gradle: comparison unavailable (expected exactly one root build.gradle or build.gradle.kts when gradle.lockfile is present).",
            )
        }
        val settingsKotlin = File(project, "settings.gradle.kts")
        val settingsGroovy = File(project, "settings.gradle")
        if (present(settingsKotlin) && present(settingsGroovy)) {
            return Outcome(emptyList(), "Gradle: comparison unavailable (both settings.gradle and settings.gradle.kts are present).")
        }
        val settingsFile = when {
            present(settingsKotlin) -> settingsKotlin
            present(settingsGroovy) -> settingsGroovy
            else -> null
        }
        if (settingsFile != null && gradleSettingsHasUnboundedSubprojects(readText(settingsFile, MANIFEST_BYTES))) {
            return Outcome(emptyList(), "Gradle: comparison unavailable (settings include subprojects that are not compared).")
        }
        val buildText = readText(if (hasGroovy) groovyBuild else kotlinBuild, MANIFEST_BYTES)
        val locked = parseGradleLock(readText(lockFile, LOCK_BYTES))
        val declared = parseGradleBuild(buildText, kotlin = hasKotlin)
        val rows = declared.map { decl ->
            val status = when (val exact = decl.exactVersion) {
                null -> Status.UNCHECKED
                else -> {
                    val lockVersion = locked[decl.key]
                    when {
                        lockVersion == null -> Status.MISSING_FROM_LOCK
                        lockVersion == exact -> Status.MATCH
                        else -> Status.DIFFERENT
                    }
                }
            }
            Row("Gradle", "dependencies", decl.key, status)
        }.sortedBy { it.name }
        return summary(
            "Gradle",
            rows,
            "Only supported root dependency declaration forms with exact versions compare with gradle.lockfile; version catalogs, project dependencies, file dependencies, ranges and variables remain unchecked. Submodule settings, lock-only coordinates, transitive dependencies, and full resolution are not compared. No Gradle command was executed.",
        )
    }

    private fun gradleSettingsHasUnboundedSubprojects(text: String): Boolean {
        val includeCall = Regex("""\binclude(?:Flat|Build)?\s*\(""")
        val includeQuoted = Regex("""\binclude(?:Flat|Build)?\s+['"]""")
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore("//").trim()
            if (line.isEmpty()) continue
            if (includeCall.containsMatchIn(line) || includeQuoted.containsMatchIn(line)) return true
        }
        return false
    }

    private fun parseGradleLock(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var entryCount = 0
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val equals = line.indexOf('=')
            require(equals > 0 && line.indexOf('=', equals + 1) < 0) { "Malformed gradle.lockfile line" }
            val left = line.substring(0, equals)
            val configurations = line.substring(equals + 1)
            require(gradleLockConfigurations.matches(configurations)) { "Malformed gradle.lockfile configurations" }
            if (left == "empty") continue
            val parts = left.split(':')
            require(parts.size == 3) { "Malformed gradle.lockfile coordinate" }
            val group = parts[0]
            val artifact = parts[1]
            val version = parts[2]
            require(group.isNotEmpty() && artifact.isNotEmpty() && version.isNotEmpty()) { "Empty lock coordinate segment" }
            require(group.none { it.isWhitespace() } && artifact.none { it.isWhitespace() } && version.none { it.isWhitespace() }) {
                "Whitespace in lock coordinate"
            }
            val key = "$group:$artifact"
            require(result.put(key, version) == null) { "Duplicate lock key" }
            if (++entryCount > MAX_LOCK_ENTRIES) error("Too many lock entries")
        }
        return result
    }

    private fun parseGradleBuild(text: String, kotlin: Boolean): List<GradleDecl> {
        val merged = linkedMapOf<String, GradleDecl>()
        val exactVersions = mutableMapOf<String, String>()
        var declarationCount = 0
        var blockComment = false
        for (raw in text.lineSequence()) {
            val line = gradleDeclarationLine(raw, blockComment).also { blockComment = it.second }.first ?: continue
            if (line.isEmpty()) continue
            val catalog = if (kotlin) gradleKotlinCatalog.matchEntire(line) else gradleGroovyCatalog.matchEntire(line)
            if (catalog != null) {
                val key = catalog.groupValues[2]
                merged.putIfAbsent(key, GradleDecl(key, null))
                if (++declarationCount > MAX_DECLARATIONS) error("Too many declarations")
                continue
            }
            if ((if (kotlin) gradleKotlinProjectOrFile else gradleGroovyProjectOrFile).matches(line)) continue
            val coordinate = when {
                kotlin -> gradleKotlinDeclaration.matchEntire(line)?.groupValues?.get(2)
                else -> gradleGroovyDeclaration.matchEntire(line)?.groupValues?.get(3)
            }
            if (coordinate == null) {
                require(!gradleDeclarationStart.containsMatchIn(line)) { "Unsupported Gradle dependency syntax" }
                continue
            }
            require(coordinate.length <= 512)
            val parsed = parseGradleCoordinate(coordinate)
            require(parsed != null) { "Unsupported Gradle dependency coordinate" }
            val (key, exact) = parsed
            if (exact != null) {
                val previous = exactVersions[key]
                require(previous == null || previous == exact) { "Conflicting exact versions" }
                exactVersions[key] = exact
            }
            val existing = merged[key]
            merged[key] = when {
                existing == null -> GradleDecl(key, exact)
                existing.exactVersion != null && exact != null && existing.exactVersion != exact -> error("Conflicting exact versions")
                existing.exactVersion != null -> existing
                exact != null -> GradleDecl(key, exact)
                else -> existing
            }
            if (++declarationCount > MAX_DECLARATIONS) error("Too many declarations")
        }
        require(!blockComment) { "Unterminated block comment" }
        return merged.values.sortedBy { it.key }
    }

    private fun gradleDeclarationLine(raw: String, inBlockComment: Boolean): Pair<String?, Boolean> {
        var rest = raw
        var block = inBlockComment
        val visible = StringBuilder()
        while (rest.isNotEmpty()) {
            if (block) {
                val end = rest.indexOf("*/")
                if (end < 0) return visible.toString().trim().ifEmpty { null } to true
                rest = rest.substring(end + 2)
                block = false
            } else {
                val blockStart = rest.indexOf("/*")
                val lineComment = rest.indexOf("//")
                if (lineComment >= 0 && (blockStart < 0 || lineComment < blockStart)) {
                    visible.append(rest.substring(0, lineComment))
                    rest = ""
                } else if (blockStart >= 0) {
                    visible.append(rest.substring(0, blockStart))
                    rest = rest.substring(blockStart + 2)
                    block = true
                } else {
                    visible.append(rest)
                    rest = ""
                }
            }
        }
        return visible.toString().trim() to block
    }

    private fun parseGradleCoordinate(coordinate: String): Pair<String, String?>? {
        if (coordinate.startsWith("libs.") || coordinate.startsWith("file") || coordinate.startsWith("project(")) return null
        if (coordinate.contains('$')) return null
        val parts = coordinate.split(':')
        if (parts.size != 3) return null
        val group = parts[0]
        val artifact = parts[1]
        val version = parts[2]
        if (!gradleCoordinatePartValid(group) || !gradleCoordinatePartValid(artifact) || version.isEmpty()) return null
        if (version.any { it.isWhitespace() }) return null
        val key = "$group:$artifact"
        return key to version.takeIf { gradleVersionIsExact(it) }
    }

    private fun gradleCoordinatePartValid(part: String): Boolean =
        part.isNotEmpty() && part.none { it.isWhitespace() } && gradleCoordinateToken.matches(part)

    private fun gradleVersionIsExact(version: String): Boolean {
        if (version.isEmpty() || version.any { it.isWhitespace() }) return false
        if (version.startsWith("libs.")) return false
        if ('[' in version || ']' in version || '(' in version || ')' in version) return false
        if ('*' in version || '+' in version || ',' in version) return false
        if ('>' in version || '<' in version) return false
        return lockValue.matches(version)
    }

    private data class PubspecDecl(val section: String, val name: String, val exactVersion: String?)

    private fun checkPubspec(project: File): Outcome {
        val manifestFile = File(project, "pubspec.yaml")
        val lockFile = File(project, "pubspec.lock")
        if (!present(manifestFile)) {
            return Outcome(emptyList(), "Pubspec: no pubspec.yaml present.")
        }
        val declared = parsePubspecManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parsePubspecLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { decl ->
            val status = when (val exact = decl.exactVersion) {
                null -> Status.UNCHECKED
                else -> {
                    val lockVersion = locked[decl.name]
                    when {
                        lockVersion == null -> Status.MISSING_FROM_LOCK
                        lockVersion == exact -> Status.MATCH
                        else -> Status.DIFFERENT
                    }
                }
            }
            Row("Pubspec", decl.section, decl.name, status)
        }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
        return summary(
            "Pubspec",
            rows,
            "Declared dependencies and dev_dependencies with exact hosted version pins compare with direct hosted pubspec.lock entries only; " +
                "path, git, and sdk declarations, version ranges and constraints, dependency_overrides, transitive and lock-only packages " +
                "are not compared. No pub, dart or flutter command was executed.",
        )
    }

    private fun assertPubspecYamlBounded(text: String) {
        require("---" !in text)
        require('\t' !in text)
        require(!text.contains("\"\"\"") && !text.contains("'''"))
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#')
            require(!Regex("""(?:^|[\s\[{,])[&*][A-Za-z0-9_-]+""").containsMatchIn(line) && !line.contains("<<"))
            if ('[' in line || ']' in line || '{' in line || '}' in line) error("Flow YAML syntax")
            if (Regex(""":\s*[|>]\s*$""").containsMatchIn(line)) error("Multi-line string")
        }
    }

    private fun pubspecUnquoteScalar(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2 &&
            ((trimmed.startsWith('"') && trimmed.endsWith('"')) || (trimmed.startsWith('\'') && trimmed.endsWith('\'')))
        ) {
            return trimmed.substring(1, trimmed.length - 1)
        }
        return trimmed
    }

    private fun pubspecScalarIsUncheckedConstraint(raw: String): Boolean {
        val value = pubspecUnquoteScalar(raw)
        if (value.isEmpty()) return true
        if (value == "any") return true
        if (pubspecExactVersion.matches(value)) return false
        return true
    }

    private fun pubspecScalarExactVersion(raw: String): String? {
        if (pubspecScalarIsUncheckedConstraint(raw)) return null
        val value = pubspecUnquoteScalar(raw)
        return value.takeIf { pubspecExactVersion.matches(it) }
    }

    private fun parsePubspecManifest(text: String): List<PubspecDecl> {
        assertPubspecYamlBounded(text)
        val lines = text.lineSequence().toList()
        val result = mutableListOf<PubspecDecl>()
        val seenPerSection = mutableMapOf<String, MutableSet<String>>()
        val exactByName = mutableMapOf<String, String>()
        var section: String? = null
        var index = 0
        while (index < lines.size) {
            val raw = lines[index]
            val content = raw.substringBefore('#')
            if (content.trim().isEmpty()) {
                index++
                continue
            }
            val indent = content.takeWhile { it == ' ' }.length
            require(indent % 2 == 0) { "Malformed indentation" }
            val trimmed = content.trim()
            if (indent == 0) {
                section = when {
                    trimmed == "dependency_overrides:" || trimmed.startsWith("dependency_overrides:") ->
                        error("dependency_overrides present")
                    trimmed == "dependencies:" -> "dependencies"
                    trimmed == "dev_dependencies:" -> "dev_dependencies"
                    else -> null
                }
                index++
                continue
            }
            val current = section ?: run { index++; continue }
            require(indent == 2) { "Malformed dependency indentation" }
            val entry = Regex("""^([a-z][a-z0-9_]{0,63}):\s*(.*)$""").matchEntire(trimmed)
                ?: error("Unsupported dependency entry")
            val name = entry.groupValues[1]
            require(pubspecPackageName.matches(name))
            val rest = entry.groupValues[2].trim()
            val exact: String?
            if (rest.isNotEmpty()) {
                if (pubspecScalarIsUncheckedConstraint(rest)) {
                    exact = null
                } else {
                    exact = pubspecScalarExactVersion(rest) ?: error("Unsupported dependency version")
                }
            } else {
                val block = mutableListOf<String>()
                index++
                while (index < lines.size) {
                    val nextRaw = lines[index]
                    val nextContent = nextRaw.substringBefore('#')
                    if (nextContent.trim().isEmpty()) {
                        index++
                        continue
                    }
                    val nextIndent = nextContent.takeWhile { it == ' ' }.length
                    if (nextIndent <= 2) break
                    require(nextIndent >= 4) { "Malformed dependency block" }
                    block += nextContent
                    index++
                }
                exact = parsePubspecDependencyBlock(block)
                index--
            }
            val sectionNames = seenPerSection.getOrPut(current) { mutableSetOf() }
            require(sectionNames.add(name)) { "Duplicate package name" }
            if (exact != null) {
                val prior = exactByName[name]
                if (prior != null && prior != exact) error("Conflicting exact versions across sections")
                exactByName[name] = exact
            }
            result += PubspecDecl(current, name, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
            index++
        }
        return result
    }

    private fun parsePubspecDependencyBlock(block: List<String>): String? {
        var versionExact: String? = null
        var unchecked = false
        var nested = false
        for (line in block) {
            val indent = line.takeWhile { it == ' ' }.length
            if (nested) {
                if (indent >= 6) continue
                nested = false
            }
            require(indent == 4) { "Malformed dependency block" }
            val trimmed = line.trim()
            val kv = Regex("""^([a-z][a-z0-9_]*):\s*(.*)$""").matchEntire(trimmed)
                ?: error("Unsupported dependency block entry")
            val key = kv.groupValues[1]
            val value = kv.groupValues[2].trim()
            when (key) {
                "version" -> {
                    if (pubspecScalarIsUncheckedConstraint(value)) unchecked = true
                    else versionExact = pubspecScalarExactVersion(value) ?: error("Unsupported version")
                }
                "hosted" -> nested = value.isEmpty()
                "path", "git", "sdk" -> {
                    unchecked = true
                    nested = value.isEmpty()
                }
                else -> error("Unsupported dependency block key")
            }
        }
        if (unchecked) return null
        return versionExact
    }

    private fun parsePubspecLock(text: String): Map<String, String> {
        assertPubspecYamlBounded(text)
        val lines = text.lineSequence().toList()
        var inPackages = false
        var packagesSeen = false
        val directHosted = linkedMapOf<String, String>()
        val seenLockPackages = mutableSetOf<String>()
        var entryCount = 0
        var index = 0
        fun pubspecLockScalar(value: String): String {
            val trimmed = value.trim()
            require(trimmed.isNotEmpty())
            return pubspecUnquoteScalar(trimmed)
        }
        fun flushPackage(
            name: String?,
            dependency: String?,
            source: String?,
            version: String?,
        ) {
            if (name == null) return
            require(dependency != null && source != null && version != null) { "Incomplete lock package" }
            if ((dependency == "direct main" || dependency == "direct dev") && source == "hosted") {
                require(pubspecExactVersion.matches(version))
                require(directHosted.put(name, version) == null) { "Duplicate direct hosted lock entry" }
                if (++entryCount > MAX_LOCK_ENTRIES) error("Too many lock entries")
            } else if (++entryCount > MAX_LOCK_ENTRIES) {
                error("Too many lock entries")
            }
        }
        var currentName: String? = null
        var dependency: String? = null
        var source: String? = null
        var version: String? = null
        while (index < lines.size) {
            val raw = lines[index]
            val content = raw.substringBefore('#')
            if (content.trim().isEmpty()) {
                index++
                continue
            }
            val indent = content.takeWhile { it == ' ' }.length
            require(indent % 2 == 0) { "Malformed lock indentation" }
            val trimmed = content.trim()
            if (indent == 0) {
                flushPackage(currentName, dependency, source, version)
                currentName = null
                dependency = null
                source = null
                version = null
                inPackages = trimmed == "packages:" || trimmed.startsWith("packages:")
                if (inPackages) packagesSeen = true
                index++
                continue
            }
            if (!inPackages) {
                index++
                continue
            }
            if (indent == 2) {
                flushPackage(currentName, dependency, source, version)
                dependency = null
                source = null
                version = null
                val nameMatch = Regex("""^([a-z][a-z0-9_]{0,63}):\s*$""").matchEntire(trimmed)
                    ?: error("Malformed packages entry")
                currentName = nameMatch.groupValues[1]
                require(pubspecPackageName.matches(currentName))
                require(seenLockPackages.add(currentName)) { "Duplicate lock package" }
            } else if (indent == 4) {
                require(currentName != null)
                val field = Regex("""^([a-z][a-z0-9_]*):\s*(.*)$""").matchEntire(trimmed)
                    ?: error("Malformed lock field")
                when (field.groupValues[1]) {
                    "dependency" -> {
                        require(dependency == null)
                        dependency = pubspecLockScalar(field.groupValues[2])
                        require(
                            dependency == "direct main" || dependency == "direct dev" ||
                                dependency == "transitive" || dependency == "direct overridden",
                        )
                    }
                    "source" -> {
                        require(source == null)
                        source = pubspecLockScalar(field.groupValues[2])
                    }
                    "version" -> {
                        require(version == null)
                        version = pubspecLockScalar(field.groupValues[2])
                    }
                    "description" -> Unit
                    else -> error("Unsupported lock field")
                }
            } else if (indent >= 6) {
                require(currentName != null)
            } else {
                error("Malformed lock entry")
            }
            index++
        }
        flushPackage(currentName, dependency, source, version)
        require(packagesSeen) { "Missing packages section" }
        return directHosted
    }

    private data class CocoaPodDecl(val name: String, val exactVersion: String?)

    private fun checkCocoaPods(project: File): Outcome {
        val manifestFile = File(project, "Podfile")
        val lockFile = File(project, "Podfile.lock")
        if (!present(manifestFile)) return Outcome(emptyList(), "CocoaPods: no Podfile present.")
        val declared = parsePodfile(readText(manifestFile, MANIFEST_BYTES))
        val locked = parsePodfileLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { decl ->
            val lockVersion = locked[decl.name]
            val status = when {
                lockVersion == null -> Status.MISSING_FROM_LOCK
                decl.exactVersion == null -> Status.UNCHECKED
                lockVersion == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("CocoaPods", "pod", decl.name, status)
        }.sortedBy { it.name }
        return summary(
            "CocoaPods",
            rows,
            "Only supported Podfile pod declarations with exact versions compare with Podfile.lock PODS entries; " +
                "operators, ranges, path, git and podspec options are unchecked. " +
                "Pods declared inside target blocks compare when they use supported forms. " +
                "Nested lock dependencies, lock-only pods, subspec resolution, and full resolution are not compared. " +
                "No pod, ruby or CocoaPods command was executed.",
        )
    }

    private fun assertCocoapodName(name: String) {
        require(name.length in 1..100)
        val slash = name.indexOf('/')
        if (slash < 0) {
            require(cocoapodNamePart.matches(name))
        } else {
            require(name.count { it == '/' } == 1)
            val left = name.substring(0, slash)
            val right = name.substring(slash + 1)
            require(left.isNotEmpty() && right.isNotEmpty())
            require(cocoapodNamePart.matches(left) && cocoapodNamePart.matches(right))
        }
    }

    private fun cocoaPodVersionArgUnchecked(rest: String): Boolean {
        val trimmed = rest.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.contains("=>") || trimmed.contains(':')) return false
        val quoted = Regex("""^(['"])(.*)\1\s*$""").matchEntire(trimmed)
        val token = if (quoted != null) quoted.groupValues[2] else trimmed.split(Regex("""\s+""")).first()
        return token.startsWith("~>") ||
            token.startsWith(">=") ||
            token.startsWith("<=") ||
            (token.startsWith(">") && !token.startsWith(">=")) ||
            (token.startsWith("<") && !token.startsWith("<="))
    }

    private fun parsePodfilePodVersionArg(rest: String): String? {
        val trimmed = rest.trim()
        require(trimmed.isNotEmpty())
        if (trimmed.contains("=>") || trimmed.contains(':')) return null
        if (cocoaPodVersionArgUnchecked(trimmed)) return null
        val quoted = Regex("""^(['"])(.*)\1\s*$""").matchEntire(trimmed)
        if (quoted != null) {
            val inner = quoted.groupValues[2]
            return if (cocoapodExactVersion.matches(inner)) inner else error("Unsupported pod version")
        }
        val token = trimmed.split(Regex("""\s+""")).first()
        if (cocoapodExactVersion.matches(token)) return token
        if (trimmed.contains(' ')) return null
        error("Unsupported pod version")
    }

    private fun parsePodfile(text: String): List<CocoaPodDecl> {
        val podLine = Regex("""^pod\s+(['"])([^'"]+)\1(?:\s*,\s*(.+))?\s*$""")
        val result = mutableListOf<CocoaPodDecl>()
        val seen = mutableSetOf<String>()
        for (raw in text.lineSequence()) {
            if (raw.contains('\t')) error("Tabs in Podfile")
            val trimmed = raw.substringBefore('#').trim()
            if (trimmed.isEmpty()) continue
            if (podfileIgnoredLine.matches(trimmed)) continue
            if (!podfileLineStart.containsMatchIn(trimmed)) continue
            val hit = podLine.matchEntire(trimmed) ?: error("Unsupported pod declaration")
            val name = hit.groupValues[2]
            assertCocoapodName(name)
            require(seen.add(name)) { "Duplicate pod declaration" }
            val exact = hit.groupValues[3].takeIf { it.isNotEmpty() }?.let(::parsePodfilePodVersionArg)
            result += CocoaPodDecl(name, exact)
            require(result.size <= MAX_DECLARATIONS)
        }
        return result
    }

    private fun parsePodfileLock(text: String): Map<String, String> {
        if (text.contains('\t')) error("Tabs in Podfile.lock")
        val result = linkedMapOf<String, String>()
        var inPods = false
        var podsSeen = false
        var count = 0
        for (raw in text.lineSequence()) {
            val content = raw.substringBefore('#')
            if (content.trim().isEmpty()) continue
            val indent = content.takeWhile { it == ' ' }.length
            require(indent == content.length || content[indent] != ' ') { "Malformed lock indentation" }
            val trimmed = content.trim()
            if (indent == 0) {
                inPods = trimmed == "PODS:"
                if (inPods) podsSeen = true
                continue
            }
            if (!inPods) continue
            if (indent > 2) continue
            if (indent != 2) error("Malformed PODS entry")
            val hit = podLockEntry.matchEntire(content) ?: error("Malformed PODS entry")
            val name = hit.groupValues[1].trim()
            val version = hit.groupValues[2]
            assertCocoapodName(name)
            require(version.isNotEmpty() && cocoapodExactVersion.matches(version))
            require(result.put(name, version) == null) { "Duplicate PODS entry" }
            if (++count > MAX_LOCK_ENTRIES) error("Too many lock entries")
        }
        require(podsSeen) { "Missing PODS section" }
        return result
    }

    private data class MixDepDecl(val name: String, val exactVersion: String?)

    private fun checkMix(project: File): Outcome {
        val manifestFile = File(project, "mix.exs")
        val lockFile = File(project, "mix.lock")
        if (!present(manifestFile)) return Outcome(emptyList(), "Mix: no mix.exs present.")
        val declared = parseMixExs(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseMixLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { decl ->
            val lockVersion = locked[decl.name]
            val status = when {
                lockVersion == null -> Status.MISSING_FROM_LOCK
                decl.exactVersion == null -> Status.UNCHECKED
                lockVersion == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Mix", "dep", decl.name, status)
        }.sortedBy { it.name }
        return summary(
            "Mix",
            rows,
            "Only supported mix.exs deps tuples with exact hex versions compare with mix.lock :hex entries; " +
                "requirement operators, path, git, github and keyword options are unchecked. " +
                "Non-hex lock sources, lock-only packages, transitive dependencies, and full resolution are not compared. " +
                "No mix, elixir or network command was executed.",
        )
    }

    private fun parseMixExs(text: String): List<MixDepDecl> {
        val result = mutableListOf<MixDepDecl>()
        val seen = mutableSetOf<String>()
        var foundDeps = false
        var bodyDepth = 0
        for (raw in text.lineSequence()) {
            val trimmed = raw.substringBefore('#').trim()
            if (trimmed.isEmpty()) continue
            if (!foundDeps) {
                if (!mixDepsFn.containsMatchIn(trimmed)) continue
                foundDeps = true
                val inline = mixDepsInline.find(trimmed)
                if (inline != null) {
                    appendMixDepLines(listOf(inline.groupValues[1]), result, seen)
                    return result
                }
                require(trimmed.contains(" do")) { "Unsupported deps function form" }
                bodyDepth = 1
                appendMixDepLines(listOf(trimmed), result, seen)
                continue
            }
            bodyDepth += mixKeywordDelta(trimmed, "do")
            bodyDepth -= mixKeywordDelta(trimmed, "end")
            if (bodyDepth <= 0) break
            appendMixDepLines(listOf(trimmed), result, seen)
        }
        require(foundDeps) { "Missing deps function" }
        return result
    }

    private fun mixKeywordDelta(line: String, keyword: String): Int {
        var count = 0
        var index = 0
        while (true) {
            val hit = line.indexOf(keyword, index)
            if (hit < 0) break
            val before = hit == 0 || !line[hit - 1].isLetterOrDigit() && line[hit - 1] != '_'
            val after = hit + keyword.length >= line.length ||
                (!line[hit + keyword.length].isLetterOrDigit() && line[hit + keyword.length] != '_')
            if (before && after) count++
            index = hit + keyword.length
        }
        return count
    }

    private fun appendMixDepLines(lines: List<String>, result: MutableList<MixDepDecl>, seen: MutableSet<String>) {
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed == "[" || trimmed == "]" || trimmed == "],") continue
            if (!mixDepTupleStart.containsMatchIn(trimmed)) continue
            val decl = parseMixDepTuple(trimmed)
            require(mixDepName.matches(decl.name))
            require(seen.add(decl.name)) { "Duplicate mix dependency" }
            result += decl
            require(result.size <= MAX_DECLARATIONS)
        }
    }

    private fun parseMixDepTuple(trimmed: String): MixDepDecl {
        mixDepExactTuple.matchEntire(trimmed)?.let { hit ->
            val name = hit.groupValues[1]
            val version = hit.groupValues[2]
            require(mixExactVersion.matches(version))
            return MixDepDecl(name, version)
        }
        mixDepEqTuple.matchEntire(trimmed)?.let { hit ->
            val name = hit.groupValues[1]
            val version = hit.groupValues[2]
            require(mixExactVersion.matches(version))
            return MixDepDecl(name, version)
        }
        if (mixDepOptionTuple.matches(trimmed) || mixDepSourceTuple.matches(trimmed)) {
            val name = Regex("""^\s*\{:([a-z][a-z0-9_]{0,63})""").find(trimmed)?.groupValues?.get(1)
                ?: error("Unsupported mix dependency")
            return MixDepDecl(name, null)
        }
        mixDepTwoString.matchEntire(trimmed)?.let { hit ->
            return MixDepDecl(hit.groupValues[1], null)
        }
        error("Unsupported mix dependency")
    }

    private fun parseMixLock(text: String): Map<String, String> {
        val trimmed = text.trim()
        require(trimmed.startsWith("%{") && trimmed.endsWith("}")) { "Invalid mix.lock envelope" }
        val result = linkedMapOf<String, String>()
        val seenKeys = mutableSetOf<String>()
        var entryCount = 0
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty() || line == "%{" || line == "}" || line == "},") continue
            val hit = mixLockEntry.matchEntire(line) ?: error("Malformed mix.lock entry")
            val key = hit.groupValues[1]
            val value = hit.groupValues[2].trim()
            require(mixDepName.matches(key))
            require(seenKeys.add(key)) { "Duplicate mix.lock key" }
            if (value.startsWith("{:hex,")) {
                val hex = mixLockHexValue.find(value) ?: error("Malformed mix.lock hex entry")
                require(hex.groupValues[1] == key) { "mix.lock hex atom does not match key" }
                val version = hex.groupValues[2]
                require(mixExactVersion.matches(version))
                require(result.put(key, version) == null) { "Duplicate mix.lock hex entry" }
                if (++entryCount > MAX_LOCK_ENTRIES) error("Too many lock entries")
            } else {
                require(value.startsWith("{:")) { "Unsupported mix.lock entry" }
            }
        }
        return result
    }

    private data class SwiftPmDecl(
        val identity: String,
        val exactVersion: String?,
        val pathOnly: Boolean = false,
        val location: String? = null,
    )

    private val swiftExactVersion = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")
    private val swiftNamePrefix = """(?:name:\s*"[^"]+"\s*,\s*)?"""
    private val swiftUrlExact = Regex(
        """^\.package\(\s*${swiftNamePrefix}url:\s*"([^"]+)"\s*,\s*(?:exact:\s*"([^"]+)"|\.exact\(\s*"([^"]+)"\s*\))\s*\)$""",
    )
    private val swiftUrlUnchecked = Regex(
        """^\.package\(\s*${swiftNamePrefix}url:\s*"([^"]+)"\s*,\s*(?:from:\s*"[^"]+"|\.upToNextMajor\(\s*from:\s*"[^"]+"\s*\)|\.upToNextMinor\(\s*from:\s*"[^"]+"\s*\)|branch:\s*"[^"]+"|revision:\s*"[^"]+"|\.branch\(\s*"[^"]+"\s*\)|\.revision\(\s*"[^"]+"\s*\)|"[^"]+"\s*(?:\.\.<|\.\.\.)\s*"[^"]+")\s*\)$""",
    )
    private val swiftPathPackage = Regex("""^\.package\(\s*${swiftNamePrefix}path:\s*"([^"]+)"\s*\)$""")
    private val swiftRegistryExact = Regex(
        """^\.package\(\s*id:\s*"([^"]+)"\s*,\s*(?:exact:\s*"([^"]+)"|\.exact\(\s*"([^"]+)"\s*\))\s*\)$""",
    )
    private val swiftRegistryUnchecked = Regex(
        """^\.package\(\s*id:\s*"([^"]+)"\s*,\s*(?:from:\s*"[^"]+"|\.upToNextMajor\(\s*from:\s*"[^"]+"\s*\)|\.upToNextMinor\(\s*from:\s*"[^"]+"\s*\)|"[^"]+"\s*(?:\.\.<|\.\.\.)\s*"[^"]+")\s*\)$""",
    )
    private const val MAX_SWIFT_PACKAGE_CHARS = 4096
    private const val MAX_SWIFT_PACKAGE_LINES = 32

    private fun checkSwiftPm(project: File): Outcome {
        val manifestFile = File(project, "Package.swift")
        val lockFile = File(project, "Package.resolved")
        if (!present(manifestFile)) return Outcome(emptyList(), "SwiftPM: no Package.swift present.")
        val declared = parsePackageSwift(readText(manifestFile, MANIFEST_BYTES))
        val locked = parsePackageResolved(readText(lockFile, LOCK_BYTES).removePrefix("\uFEFF"))
        val rows = declared.map { decl ->
            val pin = locked[decl.identity]
            val status = when {
                decl.pathOnly -> Status.UNCHECKED
                pin == null -> Status.MISSING_FROM_LOCK
                decl.location != null && pin.location != null && decl.location != pin.location -> Status.UNCHECKED
                decl.exactVersion == null || pin.version == null -> Status.UNCHECKED
                pin.version == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("SwiftPM", "package", decl.identity, status)
        }.sortedBy { it.name }
        return summary(
            "SwiftPM",
            rows,
            "Only exact Package.swift URL or registry pins compare with Package.resolved versions; " +
                "from, range, branch, revision, and path requirements stay unchecked. " +
                "Revision-only pins, lock-only packages, and full resolution are not compared. " +
                "No swift or SwiftPM command was executed.",
        )
    }

    private fun parsePackageSwift(text: String): List<SwiftPmDecl> {
        require("\"\"\"" !in text && "#\"" !in text) { "Unsupported SwiftPM string" }
        val cleaned = stripSwiftComments(text)
        require("#if" !in cleaned && "#elseif" !in cleaned && "#else" !in cleaned && "#endif" !in cleaned) {
            "Conditional SwiftPM dependencies are not compared"
        }
        val result = mutableListOf<SwiftPmDecl>()
        val seen = mutableSetOf<String>()
        var index = 0
        while (true) {
            val start = findSwiftPackageCall(cleaned, index) ?: break
            var open = start + ".package".length
            while (open < cleaned.length && cleaned[open].isWhitespace()) open++
            require(open < cleaned.length && cleaned[open] == '(') { "Unsupported SwiftPM package declaration" }
            val end = matchingSwiftParen(cleaned, open)
            val slice = cleaned.substring(start, end + 1)
            require(slice.length <= MAX_SWIFT_PACKAGE_CHARS) { "SwiftPM package declaration is too long" }
            require(slice.count { it == '\n' } < MAX_SWIFT_PACKAGE_LINES) { "SwiftPM package declaration spans too many lines" }
            val decl = parseSwiftPackageDecl(
                slice.replace(Regex("""\s+"""), " ").trim().replace(Regex("""^\.package\s+\("""), ".package("),
            )
            require(seen.add(decl.identity)) { "Duplicate SwiftPM package" }
            result += decl
            require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
            index = end + 1
        }
        return result
    }

    private fun parseSwiftPackageDecl(decl: String): SwiftPmDecl {
        swiftUrlExact.matchEntire(decl)?.let { hit ->
            val version = hit.groupValues[2].ifEmpty { hit.groupValues[3] }
            require(swiftExactVersion.matches(version)) { "Unsupported SwiftPM exact version" }
            val url = hit.groupValues[1]
            return SwiftPmDecl(swiftUrlIdentity(url), version, location = swiftLocationKey(url))
        }
        swiftUrlUnchecked.matchEntire(decl)?.let { hit ->
            val url = hit.groupValues[1]
            return SwiftPmDecl(swiftUrlIdentity(url), null, location = swiftLocationKey(url))
        }
        swiftPathPackage.matchEntire(decl)?.let { hit ->
            return SwiftPmDecl(swiftPathLabel(hit.groupValues[1]), null, pathOnly = true)
        }
        swiftRegistryExact.matchEntire(decl)?.let { hit ->
            val version = hit.groupValues[2].ifEmpty { hit.groupValues[3] }
            require(swiftExactVersion.matches(version)) { "Unsupported SwiftPM exact version" }
            return SwiftPmDecl(swiftRegistryIdentity(hit.groupValues[1]), version)
        }
        swiftRegistryUnchecked.matchEntire(decl)?.let { hit ->
            return SwiftPmDecl(swiftRegistryIdentity(hit.groupValues[1]), null)
        }
        error("Unsupported SwiftPM package declaration")
    }

    private fun stripSwiftComments(text: String): String {
        val out = StringBuilder(text.length)
        var index = 0
        var inString = false
        var escape = false
        var inLine = false
        var blockDepth = 0
        while (index < text.length) {
            val char = text[index]
            when {
                inLine -> {
                    if (char == '\n') {
                        inLine = false
                        out.append(char)
                    }
                    index++
                }
                blockDepth > 0 -> {
                    if (char == '/' && index + 1 < text.length && text[index + 1] == '*') {
                        blockDepth++
                        index += 2
                    } else if (char == '*' && index + 1 < text.length && text[index + 1] == '/') {
                        blockDepth--
                        index += 2
                    } else {
                        if (char == '\n') out.append(char)
                        index++
                    }
                }
                inString -> {
                    out.append(char)
                    if (escape) escape = false
                    else if (char == '\\') escape = true
                    else if (char == '"') inString = false
                    index++
                }
                char == '"' -> {
                    inString = true
                    out.append(char)
                    index++
                }
                char == '/' && index + 1 < text.length && text[index + 1] == '/' -> {
                    inLine = true
                    index += 2
                }
                char == '/' && index + 1 < text.length && text[index + 1] == '*' -> {
                    blockDepth = 1
                    index += 2
                }
                else -> {
                    out.append(char)
                    index++
                }
            }
        }
        require(!inString && blockDepth == 0) { "Unterminated SwiftPM string or comment" }
        return out.toString()
    }

    private fun findSwiftPackageCall(text: String, from: Int): Int? {
        var index = from
        var inString = false
        var escape = false
        while (index < text.length) {
            val char = text[index]
            if (inString) {
                if (escape) escape = false
                else if (char == '\\') escape = true
                else if (char == '"') inString = false
                index++
                continue
            }
            if (char == '"') {
                inString = true
                index++
                continue
            }
            if (text.startsWith(".package", index)) {
                var next = index + ".package".length
                while (next < text.length && text[next].isWhitespace()) next++
                if (next < text.length && text[next] == '(') return index
            }
            index++
        }
        require(!inString) { "Unterminated SwiftPM string" }
        return null
    }

    private fun matchingSwiftParen(text: String, open: Int): Int {
        var depth = 0
        var index = open
        var inString = false
        var escape = false
        while (index < text.length) {
            val char = text[index]
            if (inString) {
                if (escape) escape = false
                else if (char == '\\') escape = true
                else if (char == '"') inString = false
                index++
                continue
            }
            when (char) {
                '"' -> inString = true
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
            index++
        }
        error("Unterminated SwiftPM package declaration")
    }

    private fun swiftUrlIdentity(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        require(trimmed.isNotEmpty() && ".." !in trimmed && trimmed.none { it.isWhitespace() })
        return swiftBasename(trimmed)
    }

    private fun swiftPathLabel(path: String): String {
        val label = path.trim()
        require(label.isNotEmpty() && label.length <= 240 && label.none { it.isISOControl() })
        return label
    }

    private fun swiftLocationKey(url: String): String {
        val trimmed = url.trim().trimEnd('/').removeSuffix(".git").lowercase()
        require(trimmed.isNotEmpty() && trimmed.length <= 500)
        return trimmed
    }

    private fun swiftRegistryIdentity(id: String): String {
        val identity = id.trim().lowercase()
        require(identity.isNotEmpty() && identity.length <= 100 && identity.none { it.isWhitespace() || it == '/' })
        return identity
    }

    private fun swiftBasename(value: String): String {
        val name = value.substringAfterLast('/').removeSuffix(".git").lowercase()
        require(name.isNotEmpty() && name != "." && name != ".." && name.length <= 100 && name.none { it.isWhitespace() })
        return name
    }

    private data class SwiftPmPin(val version: String?, val location: String?)

    private fun parsePackageResolved(text: String): Map<String, SwiftPmPin> {
        assertJsonUniqueObjectKeys(text)
        val root = JSONObject(text)
        val version = root.getInt("version")
        require(version == 1 || version == 2 || version == 3) { "Unsupported Package.resolved version" }
        val pins = if (version == 1) root.getJSONObject("object").getJSONArray("pins") else root.getJSONArray("pins")
        require(pins.length() <= MAX_LOCK_ENTRIES)
        val result = linkedMapOf<String, SwiftPmPin>()
        for (i in 0 until pins.length()) {
            val pin = pins.getJSONObject(i)
            val identity = swiftLockIdentity(pin, version)
            val location = swiftLockLocation(pin, version)
            val state = pin.getJSONObject("state")
            val resolved = if (state.has("version") && !state.isNull("version")) {
                state.getString("version").also { require(swiftExactVersion.matches(it)) }
            } else {
                null
            }
            require(result.put(identity, SwiftPmPin(resolved, location)) == null) { "Duplicate Package.resolved identity" }
        }
        return result
    }

    private fun swiftLockIdentity(pin: JSONObject, version: Int): String {
        if (version == 1) return swiftUrlIdentity(pin.getString("repositoryURL"))
        val kind = if (pin.has("kind") && !pin.isNull("kind")) pin.getString("kind") else ""
        if (kind == "registry") return swiftRegistryIdentity(pin.getString("identity"))
        if (pin.has("location") && !pin.isNull("location")) {
            val location = pin.getString("location")
            val derived = if (location.contains("://") || location.startsWith("git@")) {
                swiftUrlIdentity(location)
            } else if (pin.has("identity") && !pin.isNull("identity")) {
                swiftRegistryIdentity(pin.getString("identity"))
            } else {
                swiftBasename(location.trim().trimEnd('/'))
            }
            if (pin.has("identity") && !pin.isNull("identity") && (location.contains("://") || location.startsWith("git@"))) {
                require(swiftRegistryIdentity(pin.getString("identity")) == derived) {
                    "Package.resolved identity does not match location"
                }
            }
            return derived
        }
        return swiftRegistryIdentity(pin.getString("identity"))
    }

    private fun swiftLockLocation(pin: JSONObject, version: Int): String? {
        val raw = when {
            version == 1 -> pin.getString("repositoryURL")
            pin.has("location") && !pin.isNull("location") -> pin.getString("location")
            else -> return null
        }
        if (!raw.contains("://") && !raw.startsWith("git@")) return null
        return swiftLocationKey(raw)
    }

    private data class DenoDecl(val alias: String, val specifier: String, val exactVersion: String?)

    private val denoExactVersion = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")
    private val denoPackageName = Regex("""(?:@[A-Za-z0-9._-]+/)?[A-Za-z0-9._-]+""")

    private fun checkDeno(project: File): Outcome {
        val json = File(project, "deno.json")
        val jsonc = File(project, "deno.jsonc")
        require(!(present(json) && present(jsonc))) { "Both deno.json and deno.jsonc are present" }
        val manifestFile = when {
            present(json) -> json
            present(jsonc) -> jsonc
            else -> return Outcome(emptyList(), "Deno: no deno.json or deno.jsonc present.")
        }
        val declared = parseDenoManifest(readText(manifestFile, MANIFEST_BYTES).removePrefix("\uFEFF"), jsonc = manifestFile.name.endsWith("jsonc"))
        val locked = parseDenoLock(readText(File(project, "deno.lock"), LOCK_BYTES).removePrefix("\uFEFF"))
        val rows = declared.map { decl ->
            val resolved = locked[decl.specifier]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                resolved == null -> Status.MISSING_FROM_LOCK
                resolved.isEmpty() -> Status.UNCHECKED
                resolved == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Deno", "import", decl.alias, status)
        }.sortedBy { it.name }
        return summary(
            "Deno",
            rows,
            "Only exact jsr: and npm: imports compare with deno.lock specifier resolutions; " +
                "ranges, tags, and non-registry imports stay unchecked. " +
                "scopes, package.json dependencies, integrity hashes, lock-only specifiers, and full resolution are not compared. " +
                "No deno command was executed.",
        )
    }

    private fun parseDenoManifest(text: String, jsonc: Boolean): List<DenoDecl> {
        val prepared = if (jsonc) removeBunTrailingCommas(stripBunJsonc(text)) else text
        assertJsonUniqueObjectKeys(prepared)
        val root = JSONObject(prepared)
        if (root.has("workspace")) error("Deno workspace manifests are not compared")
        if (root.has("importMap")) error("External Deno import maps are not compared")
        if (root.has("lock") && !root.isNull("lock")) {
            val lock = root.get("lock")
            if (lock is JSONObject && lock.has("path") && !lock.isNull("path")) {
                val path = lock.getString("path")
                require(path == "deno.lock" || path == "./deno.lock") { "Custom Deno lock path" }
            } else if (lock !is JSONObject && lock != false && lock != true) {
                error("Unsupported Deno lock setting")
            }
        }
        if (!root.has("imports") || root.isNull("imports")) return emptyList()
        val imports = root.getJSONObject("imports")
        require(imports.length() <= MAX_DECLARATIONS)
        val result = mutableListOf<DenoDecl>()
        for (alias in imports.keys()) {
            require(alias.isNotEmpty() && alias.length <= 214)
            val value = imports.get(alias)
            require(value is String && value.length <= 4096) { "Unsupported Deno import" }
            result += parseDenoImport(alias, value)
        }
        return result
    }

    private fun parseDenoImport(alias: String, specifier: String): DenoDecl {
        val parsed = parseDenoSpecifier(specifier) ?: return DenoDecl(alias, specifier, null)
        val exact = parsed.second?.takeIf { denoExactVersion.matches(it) }
        return DenoDecl(alias, specifier, exact)
    }

    private fun parseDenoSpecifier(specifier: String): Pair<String, String?>? {
        val body = when {
            specifier.startsWith("jsr:") -> specifier.removePrefix("jsr:")
            specifier.startsWith("npm:") -> specifier.removePrefix("npm:")
            else -> return null
        }
        if (body.isEmpty() || body.contains('/') && body.startsWith("/")) return null
        val scoped = body.startsWith("@")
        val slash = if (scoped) body.indexOf('/') else -1
        if (scoped && slash < 0) return null
        val versionAt = body.indexOf('@', startIndex = if (scoped) slash + 1 else 0)
        val name = if (versionAt < 0) body else body.substring(0, versionAt)
        if (!denoPackageName.matches(name)) return null
        if (versionAt < 0) return name to null
        val version = body.substring(versionAt + 1)
        if (version.isEmpty() || version.contains('/')) return null
        return name to version
    }

    private fun parseDenoLock(text: String): Map<String, String> {
        assertJsonUniqueObjectKeys(text)
        val root = JSONObject(text)
        val version = when (val raw = root.get("version")) {
            is String -> raw
            is Int -> raw.toString()
            is Long -> raw.toString()
            else -> error("Unsupported deno.lock version")
        }
        require(version == "3" || version == "4" || version == "5") { "Unsupported deno.lock version" }
        val specifiers = if (version == "3") {
            root.getJSONObject("packages").getJSONObject("specifiers")
        } else {
            root.getJSONObject("specifiers")
        }
        require(specifiers.length() <= MAX_LOCK_ENTRIES)
        val result = linkedMapOf<String, String>()
        for (key in specifiers.keys()) {
            require(key.length <= 4096)
            val resolved = specifiers.get(key)
            require(resolved is String && resolved.length <= 4096)
            val versionText = denoResolvedVersion(key, resolved).orEmpty()
            require(result.put(key, versionText) == null)
        }
        return result
    }

    private fun denoResolvedVersion(specifier: String, resolved: String): String? {
        if (denoExactVersion.matches(resolved)) return resolved
        val declared = parseDenoSpecifier(specifier) ?: return null
        val locked = parseDenoSpecifier(resolved) ?: return null
        if (declared.first != locked.first) return null
        val version = locked.second ?: return null
        return version.takeIf { denoExactVersion.matches(it) }
    }

    private data class ConanDecl(val section: String, val name: String, val exactVersion: String?, val userChannel: String?)

    private val conanName = Regex("""[A-Za-z0-9_][A-Za-z0-9_+.-]{0,99}""")
    private val conanExactVersion = Regex("""[A-Za-z0-9_][A-Za-z0-9_.+-]{0,63}""")
    private val conanSections = setOf("requires", "tool_requires", "test_requires", "build_requires")
    private val conanIgnoredSections = setOf("generators", "options", "layout", "imports")

    private fun checkConan(project: File): Outcome {
        val txt = File(project, "conanfile.txt")
        val py = File(project, "conanfile.py")
        require(!(present(txt) && present(py))) { "Both conanfile.txt and conanfile.py are present" }
        if (!present(txt)) {
            return Outcome(
                emptyList(),
                if (present(py)) "Conan: conanfile.py is not compared." else "Conan: no conanfile.txt present.",
            )
        }
        val declared = parseConanfileTxt(readText(txt, MANIFEST_BYTES))
        val locked = parseConanLock(readText(File(project, "conan.lock"), LOCK_BYTES).removePrefix("\uFEFF"))
        val rows = declared.map { decl ->
            val versions = locked[decl.name].orEmpty()
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                versions.isEmpty() -> Status.MISSING_FROM_LOCK
                versions.size != 1 -> Status.UNCHECKED
                versions.single().first != decl.exactVersion -> Status.DIFFERENT
                decl.userChannel != versions.single().second -> Status.DIFFERENT
                else -> Status.MATCH
            }
            Row("Conan", decl.section, decl.name, status)
        }.sortedWith(compareBy({ it.section }, { it.name }))
        return summary(
            "Conan",
            rows,
            "Only exact conanfile.txt references compare with conan.lock recipe versions; " +
                "ranges and unversioned references stay unchecked. " +
                "Recipe revisions, package ids, conanfile.py, lock-only packages, and full resolution are not compared. " +
                "No conan command was executed.",
        )
    }

    private fun parseConanfileTxt(text: String): List<ConanDecl> {
        val result = mutableListOf<ConanDecl>()
        val seen = mutableSetOf<String>()
        var section = ""
        for (raw in text.lineSequence()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                section = trimmed.substring(1, trimmed.length - 1).trim()
                require(section in conanSections || section in conanIgnoredSections) { "Unsupported conanfile.txt section" }
                continue
            }
            if (section in conanIgnoredSections || section.isEmpty()) {
                if (section.isEmpty()) error("conanfile.txt content before a section")
                continue
            }
            require(section in conanSections)
            val decl = parseConanReference(section, trimmed)
            require(seen.add(decl.name)) { "Duplicate Conan requirement" }
            result += decl
            require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
        }
        return result
    }

    private fun parseConanReference(section: String, raw: String): ConanDecl {
        val slash = raw.indexOf('/')
        require(slash > 0) { "Unsupported Conan reference" }
        val name = raw.substring(0, slash)
        require(conanName.matches(name)) { "Unsupported Conan reference" }
        var rest = raw.substring(slash + 1)
        val revision = rest.indexOf('#')
        if (revision >= 0) rest = rest.substring(0, revision)
        val at = rest.indexOf('@')
        val userChannel = if (at >= 0) rest.substring(at + 1).also { rest = rest.substring(0, at) } else null
        if (userChannel != null) require(userChannel.isNotEmpty() && userChannel.length <= 100 && userChannel.none { it.isWhitespace() })
        val version = rest.trim()
        val exact = version.takeIf {
            conanExactVersion.matches(it) && it.any { char -> char.isDigit() } && it.none { char -> char in "[]<>*, " }
        }
        return ConanDecl(section, name, exact, userChannel)
    }

    private fun parseConanLock(text: String): Map<String, List<Pair<String, String?>>> {
        assertJsonUniqueObjectKeys(text)
        val root = JSONObject(text)
        val version = root.optString("version")
        val refs = mutableListOf<String>()
        when (version) {
            "0.5" -> {
                for (key in listOf("requires", "build_requires")) {
                    if (!root.has(key) || root.isNull(key)) continue
                    val array = root.getJSONArray(key)
                    require(array.length() <= MAX_LOCK_ENTRIES)
                    for (i in 0 until array.length()) {
                        val item = array.get(i)
                        refs += when (item) {
                            is String -> item
                            is JSONArray -> item.getString(0)
                            else -> error("Unsupported conan.lock requirement")
                        }
                    }
                }
            }
            "0.4" -> {
                val nodes = root.getJSONObject("graph_lock").getJSONObject("nodes")
                require(nodes.length() <= MAX_LOCK_ENTRIES)
                for (id in nodes.keys()) {
                    val node = nodes.getJSONObject(id)
                    if (node.has("path") && !node.isNull("path")) continue
                    if (!node.has("ref") || node.isNull("ref")) continue
                    refs += node.getString("ref")
                }
            }
            else -> error("Unsupported conan.lock version")
        }
        val result = linkedMapOf<String, MutableList<Pair<String, String?>>>()
        for (ref in refs) {
            val parsed = parseConanLockRef(ref)
            val versions = result.getOrPut(parsed.first) { mutableListOf() }
            if (versions.none { it.first == parsed.second && it.second == parsed.third }) {
                versions += parsed.second to parsed.third
            }
        }
        return result
    }

    private fun parseConanLockRef(ref: String): Triple<String, String, String?> {
        val cleaned = ref.substringBefore('%').substringBefore(':')
        val slash = cleaned.indexOf('/')
        require(slash > 0) { "Unsupported conan.lock reference" }
        val name = cleaned.substring(0, slash)
        require(conanName.matches(name))
        var rest = cleaned.substring(slash + 1).substringBefore('#')
        val at = rest.indexOf('@')
        val userChannel = if (at >= 0) rest.substring(at + 1).also { rest = rest.substring(0, at) } else null
        require(conanExactVersion.matches(rest)) { "Unsupported conan.lock version" }
        return Triple(name, rest, userChannel)
    }

    private data class CarthageDecl(val kind: String, val identity: String, val exactVersion: String?)

    private val carthageGithubRepo = Regex("""[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+""")
    private val carthageExactVersion = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")
    private val carthagePlatformLine = Regex("""(?i)^\s*platform\s+.+$""")
    private val carthageQuotedLocation = Regex("""^\s*(github|git|binary)\s+"([^"]{1,512})"\s*(.*)$""")
    private val carthageUnquotedLocation = Regex("""^\s*(github|git|binary)\s+(\S+)(?:\s+(.*))?$""")

    private fun checkCarthage(project: File): Outcome {
        val manifestFile = File(project, "Cartfile")
        val lockFile = File(project, "Cartfile.resolved")
        if (!present(manifestFile)) return Outcome(emptyList(), "Carthage: no Cartfile present.")
        val declared = parseCartfile(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseCartfileResolved(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { decl ->
            val lockVersion = locked[decl.identity]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                !carthageExactVersion.matches(lockVersion) -> Status.UNCHECKED
                lockVersion == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Carthage", decl.kind, decl.identity, status)
        }.sortedWith(compareBy({ it.section }, { it.name }))
        return summary(
            "Carthage",
            rows,
            "Only exact quoted github, git, and binary Cartfile declarations compare with Cartfile.resolved versions; " +
                "ranges, branches, commit pins, and unquoted locations stay unchecked. " +
                "Resolved commit hashes and other non-version lock tokens stay unchecked. " +
                "Lock-only dependencies and full resolution are not compared. No carthage command was executed.",
        )
    }

    private fun parseCartfile(text: String): List<CarthageDecl> {
        val result = mutableListOf<CarthageDecl>()
        val seen = mutableSetOf<String>()
        for (raw in text.lineSequence()) {
            val line = stripCartfileLineComment(raw).trim()
            if (line.isEmpty()) continue
            if (carthagePlatformLine.matches(line)) continue
            val quoted = carthageQuotedLocation.matchEntire(line)
            val unquoted = if (quoted == null) carthageUnquotedLocation.matchEntire(line) else null
            val kind: String
            val location: String
            val rest: String
            when {
                quoted != null -> {
                    kind = quoted.groupValues[1].lowercase()
                    location = quoted.groupValues[2]
                    rest = quoted.groupValues[3].trim()
                }
                unquoted != null -> {
                    kind = unquoted.groupValues[1].lowercase()
                    location = unquoted.groupValues[2]
                    rest = unquoted.groupValues[3].orEmpty().trim()
                }
                else -> error("Unsupported Cartfile line")
            }
            val identity = if (quoted != null) {
                carthageIdentity(kind, location)
            } else {
                runCatching { carthageIdentity(kind, location) }.getOrElse {
                    val fallback = location.lowercase()
                    require(fallback.length in 1..512 && fallback.none { it.isWhitespace() })
                    fallback
                }
            }
            if (quoted == null) require(!rest.contains('"')) { "Unsupported Cartfile line" }
            val exact = when {
                quoted == null -> null
                rest.isEmpty() -> null
                rest.startsWith("==") -> {
                    val version = rest.removePrefix("==").trim()
                    require(version.isNotEmpty() && !version.contains(' ') && carthageExactVersion.matches(version))
                    version
                }
                rest.startsWith("\"") -> null
                else -> {
                    require(!rest.contains('"')) { "Unsupported Cartfile line" }
                    null
                }
            }
            require(seen.add(identity)) { "Duplicate Cartfile dependency" }
            result += CarthageDecl(kind, identity, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
        }
        return result
    }

    private fun parseCartfileResolved(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for (raw in text.lineSequence()) {
            val line = stripCartfileLineComment(raw).trim()
            if (line.isEmpty()) continue
            val match = Regex("""^\s*(github|git|binary)\s+"([^"]{1,512})"\s+"([^"]{1,256})"\s*$""")
                .matchEntire(line) ?: error("Unsupported Cartfile.resolved line")
            val kind = match.groupValues[1].lowercase()
            val location = match.groupValues[2]
            val version = match.groupValues[3]
            val identity = carthageIdentity(kind, location)
            require(result.put(identity, version) == null) { "Duplicate Cartfile.resolved dependency" }
            require(result.size <= MAX_LOCK_ENTRIES)
        }
        return result
    }

    private fun stripCartfileLineComment(raw: String): String {
        val builder = StringBuilder()
        var inQuotes = false
        for (char in raw) {
            when {
                char == '"' -> {
                    inQuotes = !inQuotes
                    builder.append(char)
                }
                char == '#' && !inQuotes -> break
                else -> builder.append(char)
            }
        }
        if (inQuotes) error("Unterminated Cartfile quote")
        return builder.toString()
    }

    private fun carthageIdentity(kind: String, location: String): String = when (kind) {
        "github" -> {
            require(carthageGithubRepo.matches(location)) { "Unsupported github Cartfile location" }
            location.lowercase()
        }
        "git", "binary" -> normalizeCarthageUrl(location)
        else -> error("Unsupported Cartfile kind")
    }

    private fun normalizeCarthageUrl(url: String): String {
        require(url.length in 8..512 && url.none { it.isWhitespace() })
        require(url.startsWith("https://") || url.startsWith("http://")) { "Unsupported Cartfile URL" }
        var normalized = url.lowercase().trimEnd('/')
        if (normalized.endsWith(".git")) normalized = normalized.removeSuffix(".git")
        return normalized
    }

    private data class PaketDecl(val section: String, val name: String, val exactVersion: String?)

    private val paketPackageName = Regex("""[A-Za-z0-9_.-]+""")
    private val paketExactVersion = Regex("""[0-9]+\.[0-9]+(?:\.[0-9]+)*(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")
    private val paketIgnoredDirective = Regex(
        """^(?:source|framework|storage|redirects|strategy|lowest_matching|highest_matching|generate_load_scripts|references|content|copy_local|import_targets|frameworkRestriction|license_download)\b.*""",
        RegexOption.IGNORE_CASE,
    )
    private val paketNugetDeclaration = Regex("""(?i)^nuget\s+([A-Za-z0-9_.-]+)(?:\s+(.*))?$""")
    private val paketUncheckedSource = Regex("""(?i)^(github|git|gist|http|clitool)\s+(\S+)(?:\s+.*)?$""")
    private val paketLockGroupHeader = Regex("""^[A-Z][A-Z0-9_]*\s*$""")
    private val paketLockRemote = Regex("""^ {2}remote:\s+\S+\s*$""")
    private val paketLockSpecs = Regex("""^ {2}specs:\s*$""")
    private val paketLockNugetEntry = Regex("""^ {4}([A-Za-z0-9_.-]+)\s+\(([^)]+)\)(?:\s+-.*)?\s*$""")
    private val paketLockNested = Regex("""^ {6,}[A-Za-z0-9_.-]+\s+\([^)]+\)\s*$""")

    private fun checkPaket(project: File): Outcome {
        val depsFile = File(project, "paket.dependencies")
        val lockFile = File(project, "paket.lock")
        if (!present(depsFile)) return Outcome(emptyList(), "Paket: no paket.dependencies present.")
        val declared = parsePaketDependencies(readText(depsFile, MANIFEST_BYTES))
        val locked = parsePaketLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { decl ->
            val lockVersion = locked[decl.name.lowercase()]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                !paketExactVersion.matches(lockVersion) -> Status.UNCHECKED
                lockVersion == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Paket", decl.section, decl.name, status)
        }.sortedWith(compareBy({ it.section }, { it.name.lowercase() }))
        return summary(
            "Paket",
            rows,
            "Only exact nuget declarations in paket.dependencies compare with paket.lock NUGET versions; " +
                "ranges, non-nuget sources, group sections, and lock-only packages are not compared. " +
                "Non-exact lock versions stay unchecked. No paket command was executed; the check does not prove restored packages.",
        )
    }

    private fun parsePaketDependencies(text: String): List<PaketDecl> {
        if (text.lineSequence().any { stripPaketLineComment(it).trim().matches(Regex("""(?i)^group\b.*""")) }) {
            error("Paket group sections are not supported")
        }
        val result = mutableListOf<PaketDecl>()
        val seen = mutableSetOf<String>()
        for (raw in text.lineSequence()) {
            val line = stripPaketLineComment(raw).trim()
            if (line.isEmpty() || paketIgnoredDirective.matches(line)) continue
            val nuget = paketNugetDeclaration.matchEntire(line)
            if (nuget != null) {
                val name = nuget.groupValues[1]
                require(paketPackageName.matches(name)) { "Unsupported paket.dependencies nuget line" }
                val rest = nuget.groupValues[2].trim()
                val exact = when {
                    rest.isEmpty() -> null
                    rest.startsWith("==") -> {
                        val version = rest.removePrefix("==").trim()
                        require(version.isNotEmpty() && !version.contains(' ') && paketExactVersion.matches(version)) {
                            "Unsupported paket.dependencies nuget line"
                        }
                        version
                    }
                    !rest.contains(' ') && paketExactVersion.matches(rest) -> rest
                    else -> {
                        require(rest.length <= 256) { "Unsupported paket.dependencies nuget line" }
                        null
                    }
                }
                val identity = name.lowercase()
                require(seen.add(identity)) { "Duplicate paket.dependencies dependency" }
                result += PaketDecl("nuget", name, exact)
                require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
                continue
            }
            val other = paketUncheckedSource.matchEntire(line)
            if (other != null) {
                val section = other.groupValues[1].lowercase()
                val label = other.groupValues[2]
                require(label.length in 1..512 && label.none { it.isWhitespace() }) { "Unsupported paket.dependencies source line" }
                val identity = "$section:$label".lowercase()
                require(seen.add(identity)) { "Duplicate paket.dependencies dependency" }
                result += PaketDecl(section, label, null)
                require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
                continue
            }
            error("Unsupported paket.dependencies line")
        }
        return result
    }

    private fun parsePaketLock(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var inNuget = false
        var inSpecs = false
        for (raw in text.lineSequence()) {
            if (raw.isBlank()) continue
            require(!raw.trimStart().startsWith("GROUP", ignoreCase = true)) { "Paket group sections are not supported" }
            if (!raw.first().isWhitespace()) {
                val header = raw.trim()
                require(paketLockGroupHeader.matches(header)) { "Unsupported paket.lock header" }
                inNuget = header == "NUGET"
                inSpecs = false
                continue
            }
            if (!inNuget) continue
            if (inSpecs) {
                require(raw.first() == ' ') { "Unsupported paket.lock specs line" }
                continue
            }
            when {
                paketLockRemote.matches(raw) || paketLockSpecs.matches(raw) -> inSpecs = paketLockSpecs.matches(raw)
                paketLockNested.matches(raw) -> Unit
                else -> {
                    val match = paketLockNugetEntry.matchEntire(raw) ?: error("Unsupported paket.lock NUGET line")
                    val name = match.groupValues[1]
                    val version = match.groupValues[2].trim()
                    require(paketPackageName.matches(name) && version.isNotEmpty() && version.length <= 256) {
                        "Unsupported paket.lock NUGET entry"
                    }
                    val identity = name.lowercase()
                    require(result.put(identity, version) == null) { "Duplicate paket.lock NUGET entry" }
                    require(result.size <= MAX_LOCK_ENTRIES)
                }
            }
        }
        return result
    }

    private fun stripPaketLineComment(raw: String): String {
        var index = 0
        while (index < raw.length - 1) {
            if (raw[index] == '/' && raw[index + 1] == '/' && (index == 0 || raw[index - 1] != ':')) {
                return raw.substring(0, index)
            }
            index++
        }
        return raw
    }

    private data class HelmDecl(val name: String, val chart: String, val exactVersion: String?)

    private val helmName = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,127}""")
    private val helmExactVersion = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")
    private val helmScalar = Regex("""^(?:name|version|repository|alias|condition|enabled):\s*(.+)$""")
    private val helmListField = Regex("""^(?:tags|import-values):(?:\s+.*)?$""")
    private val helmTopLevel = Regex("""^[A-Za-z][A-Za-z0-9_-]*:(?:\s+.*)?$""")

    private fun checkHelm(project: File): Outcome {
        val chartFile = File(project, "Chart.yaml")
        val lockFile = File(project, "Chart.lock")
        if (!present(chartFile)) return Outcome(emptyList(), "Helm: no Chart.yaml present.")
        val declared = parseHelmDependencies(readText(chartFile, MANIFEST_BYTES), lock = false)
        val lockedEntries = parseHelmDependencies(readText(lockFile, LOCK_BYTES), lock = true)
        val locked = mutableMapOf<String, String?>()
        for (entry in lockedEntries) {
            require(locked.put(entry.chart.lowercase(), entry.exactVersion) == null) { "Duplicate Helm lock dependency" }
        }
        val rows = declared.map { decl ->
            val lockVersion = locked[decl.chart.lowercase()]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                !locked.containsKey(decl.chart.lowercase()) -> Status.MISSING_FROM_LOCK
                lockVersion == null -> Status.UNCHECKED
                lockVersion == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Helm", "dependencies", decl.name, status)
        }.sortedBy { it.name.lowercase() }
        return summary(
            "Helm",
            rows,
            "Only exact Chart.yaml dependency versions compare with Chart.lock versions; " +
                "ranges and non-exact lock versions stay unchecked. Alias identity is used when present. " +
                "No helm command was executed; the check does not prove downloaded charts.",
        )
    }

    private fun parseHelmDependencies(text: String, lock: Boolean): List<HelmDecl> {
        val result = mutableListOf<HelmDecl>()
        val seen = mutableSetOf<String>()
        var inDependencies = false
        var currentName: String? = null
        var currentAlias: String? = null
        var currentVersion: String? = null
        var skippingList = false
        fun flush() {
            val chart = currentName ?: return
            require(helmName.matches(chart)) { "Unsupported Helm dependency name" }
            val display = currentAlias ?: chart
            require(helmName.matches(display)) { "Unsupported Helm dependency alias" }
            val identity = display.lowercase()
            require(seen.add(identity)) { "Duplicate Helm dependency" }
            val version = currentVersion
            val exact = version?.takeIf { helmExactVersion.matches(it) }
            if (lock) require(version != null) { "Helm lock dependency is missing a version" }
            result += HelmDecl(display, chart, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
            currentName = null
            currentAlias = null
            currentVersion = null
        }
        for (raw in text.lineSequence()) {
            val line = stripHelmComment(raw)
            if (line.isBlank()) continue
            if (!line.first().isWhitespace() && !line.startsWith("-")) {
                flush()
                skippingList = false
                inDependencies = line.trim() == "dependencies:"
                if (!inDependencies) require(helmTopLevel.matches(line.trim())) { "Unsupported Helm manifest line" }
                continue
            }
            if (!inDependencies) continue
            val trimmed = line.trim()
            if (skippingList && trimmed.startsWith("- ") && !trimmed.startsWith("- name:")) continue
            skippingList = false
            if (trimmed.startsWith("- ")) {
                flush()
                val rest = trimmed.removePrefix("- ").trim()
                require(rest.startsWith("name:")) { "Unsupported Helm dependency item" }
                currentName = unquoteHelm(rest.removePrefix("name:").trim())
                continue
            }
            if (helmListField.matches(trimmed)) {
                skippingList = true
                continue
            }
            val field = helmScalar.matchEntire(trimmed) ?: error("Unsupported Helm dependency field")
            val key = trimmed.substringBefore(':')
            val value = unquoteHelm(field.groupValues[1].trim())
            require(value.isNotEmpty() && value.length <= 512) { "Unsupported Helm dependency value" }
            when (key) {
                "name" -> {
                    require(currentName == null) { "Duplicate Helm dependency name" }
                    currentName = value
                }
                "alias" -> {
                    require(currentAlias == null) { "Duplicate Helm dependency alias" }
                    currentAlias = value
                }
                "version" -> {
                    require(currentVersion == null) { "Duplicate Helm dependency version" }
                    currentVersion = value
                }
            }
        }
        flush()
        return result
    }

    private fun unquoteHelm(value: String): String {
        if (value.length >= 2 && ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith('\'') && value.endsWith('\'')))) {
            return value.substring(1, value.length - 1)
        }
        require(!value.startsWith('"') && !value.startsWith('\'')) { "Unterminated Helm quote" }
        return value
    }

    private fun stripHelmComment(raw: String): String {
        var quoted: Char? = null
        for (index in raw.indices) {
            val char = raw[index]
            if (quoted != null) {
                if (char == quoted) quoted = null
            } else if (char == '"' || char == '\'') quoted = char
            else if (char == '#') return raw.substring(0, index)
        }
        return raw
    }

    private data class CrystalDecl(val name: String, val exactVersion: String?)

    private val crystalName = Regex("""[a-z][a-z0-9_-]{0,63}""")
    private val crystalExactVersion = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")
    private val crystalField = Regex("""^(github|git|version|branch|commit|tag|path):\s*(.+)$""")
    private val crystalTopLevel = Regex("""^[A-Za-z][A-Za-z0-9_-]*:(?:\s+.*)?$""")
    private val crystalSections = setOf("dependencies:", "development_dependencies:")

    private fun checkCrystal(project: File): Outcome {
        val manifestFile = File(project, "shard.yml")
        val lockFile = File(project, "shard.lock")
        if (!present(manifestFile)) return Outcome(emptyList(), "Crystal: no shard.yml present.")
        val declared = parseCrystalManifest(readText(manifestFile, MANIFEST_BYTES))
        val lockedEntries = parseCrystalLock(readText(lockFile, LOCK_BYTES))
        val locked = mutableMapOf<String, String?>()
        for (entry in lockedEntries) {
            require(locked.put(entry.name, entry.exactVersion) == null) { "Duplicate Crystal lock shard" }
        }
        val rows = declared.map { decl ->
            val lockVersion = locked[decl.name]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                !locked.containsKey(decl.name) -> Status.MISSING_FROM_LOCK
                lockVersion == null -> Status.UNCHECKED
                lockVersion == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Crystal", "shards", decl.name, status)
        }.sortedBy { it.name }
        return summary(
            "Crystal",
            rows,
            "Only exact shard.yml dependency versions compare with shard.lock versions; " +
                "branches, commits, paths, and non-exact versions stay unchecked. " +
                "No shards command was executed; the check does not prove installed shards.",
        )
    }

    private fun parseCrystalManifest(text: String): List<CrystalDecl> {
        val result = mutableListOf<CrystalDecl>()
        val seen = mutableSetOf<String>()
        var section: String? = null
        var currentName: String? = null
        var currentVersion: String? = null
        fun flush() {
            val name = currentName ?: return
            require(crystalName.matches(name)) { "Unsupported Crystal shard name" }
            require(seen.add(name)) { "Duplicate Crystal dependency" }
            result += CrystalDecl(name, currentVersion?.takeIf { crystalExactVersion.matches(it) })
            require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
            currentName = null
            currentVersion = null
        }
        for (raw in text.lineSequence()) {
            val line = stripHelmComment(raw)
            if (line.isBlank()) continue
            if (!line.first().isWhitespace()) {
                flush()
                section = if (line.trim() in crystalSections) line.trim() else null
                if (section == null) require(crystalTopLevel.matches(line.trim())) { "Unsupported shard.yml line" }
                continue
            }
            if (section == null) continue
            val trimmed = line.trim()
            if (!line.startsWith("    ") && trimmed.endsWith(":") && !trimmed.contains(' ')) {
                flush()
                currentName = trimmed.removeSuffix(":")
                continue
            }
            val field = crystalField.matchEntire(trimmed) ?: error("Unsupported shard.yml dependency field")
            val value = unquoteHelm(field.groupValues[2].trim())
            require(value.isNotEmpty() && value.length <= 512) { "Unsupported shard.yml dependency value" }
            if (field.groupValues[1] == "version") {
                require(currentName != null) { "Crystal dependency version is outside a shard" }
                require(currentVersion == null) { "Duplicate Crystal dependency version" }
                currentVersion = value
            }
        }
        flush()
        return result
    }

    private fun parseCrystalLock(text: String): List<CrystalDecl> {
        val result = mutableListOf<CrystalDecl>()
        val seen = mutableSetOf<String>()
        var inShards = false
        var currentName: String? = null
        var currentVersion: String? = null
        fun flush() {
            val name = currentName ?: return
            require(crystalName.matches(name)) { "Unsupported shard.lock name" }
            require(seen.add(name)) { "Duplicate shard.lock shard" }
            result += CrystalDecl(name, currentVersion?.takeIf { crystalExactVersion.matches(it) })
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many lock entries" }
            currentName = null
            currentVersion = null
        }
        for (raw in text.lineSequence()) {
            val line = stripHelmComment(raw)
            if (line.isBlank()) continue
            if (!line.first().isWhitespace()) {
                flush()
                inShards = line.trim() == "shards:"
                if (!inShards) require(crystalTopLevel.matches(line.trim())) { "Unsupported shard.lock line" }
                continue
            }
            if (!inShards) continue
            val trimmed = line.trim()
            if (!line.startsWith("    ") && trimmed.endsWith(":") && !trimmed.contains(' ')) {
                flush()
                currentName = trimmed.removeSuffix(":")
                continue
            }
            val field = crystalField.matchEntire(trimmed) ?: error("Unsupported shard.lock field")
            val value = unquoteHelm(field.groupValues[2].trim())
            require(value.isNotEmpty() && value.length <= 512) { "Unsupported shard.lock value" }
            if (field.groupValues[1] == "version") {
                require(currentName != null) { "shard.lock version is outside a shard" }
                require(currentVersion == null) { "Duplicate shard.lock version" }
                currentVersion = value
            }
        }
        flush()
        return result
    }

    private data class CabalDecl(val name: String, val exactVersion: String?)

    private val cabalName = Regex("""[A-Za-z][A-Za-z0-9-]{0,127}""")
    private val cabalVersion = Regex("""[0-9]+(?:\.[0-9]+)*""")
    private val cabalExact = Regex("""^(?:any\.)?([A-Za-z][A-Za-z0-9-]{0,127})\s*==\s*([0-9]+(?:\.[0-9]+)*)$""")
    private val cabalFlag = Regex("""^(?:any\.)?[A-Za-z][A-Za-z0-9-]{0,127}(?:\s+[+-][A-Za-z][A-Za-z0-9-]*)+$""")
    private val cabalField = Regex("""^[A-Za-z][A-Za-z0-9-]*:(?:\s*.*)?$""")

    private fun checkCabal(project: File): Outcome {
        val manifestFile = File(project, "cabal.project")
        val freezeFile = File(project, "cabal.project.freeze")
        if (!present(manifestFile)) return Outcome(emptyList(), "Cabal: no cabal.project present.")
        val declared = parseCabalConstraints(readText(manifestFile, MANIFEST_BYTES), freeze = false)
        val frozen = mutableMapOf<String, String>()
        for (entry in parseCabalConstraints(readText(freezeFile, LOCK_BYTES), freeze = true)) {
            val version = entry.exactVersion ?: continue
            require(frozen.put(entry.name.lowercase(), version) == null) { "Duplicate Cabal freeze pin" }
        }
        val rows = declared.map { decl ->
            val lockVersion = frozen[decl.name.lowercase()]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                lockVersion == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Cabal", "constraints", decl.name, status)
        }.sortedBy { it.name.lowercase() }
        return summary(
            "Cabal",
            rows,
            "Only exact cabal.project == constraints compare with cabal.project.freeze pins; " +
                "ranges, flag constraints, and .cabal build-depends stay unchecked. " +
                "No cabal command was executed; the check does not prove a resolved build plan.",
        )
    }

    private fun parseCabalConstraints(text: String, freeze: Boolean): List<CabalDecl> {
        val result = mutableListOf<CabalDecl>()
        val seen = mutableSetOf<String>()
        val constraints = StringBuilder()
        var inConstraints = false
        var sawConstraints = false
        for (raw in text.lineSequence()) {
            val line = stripCabalComment(raw).trimEnd()
            if (line.isBlank()) continue
            if (!line.first().isWhitespace() && cabalField.matches(line.trim())) {
                val field = line.trim().substringBefore(':')
                inConstraints = field.equals("constraints", ignoreCase = true)
                if (inConstraints) {
                    require(!sawConstraints) { "Duplicate Cabal constraints field" }
                    sawConstraints = true
                    if (constraints.isNotEmpty()) constraints.append(',')
                    constraints.append(line.trim().substringAfter(':'))
                }
                continue
            }
            if (inConstraints) {
                require(line.first().isWhitespace() || line.trim().startsWith("any.") || cabalName.containsMatchIn(line.trim())) {
                    "Unsupported Cabal constraints continuation"
                }
                if (constraints.isNotEmpty()) constraints.append(' ')
                constraints.append(line.trim())
                continue
            }
            if (!line.first().isWhitespace()) require(cabalField.matches(line.trim())) { "Unsupported Cabal project line" }
        }
        for (raw in constraints.toString().split(',')) {
            val constraint = raw.trim()
            if (constraint.isEmpty()) continue
            if (cabalFlag.matches(constraint)) continue
            val exact = cabalExact.matchEntire(constraint)
            if (exact == null) {
                require(!freeze) { "Unsupported Cabal freeze constraint" }
                val name = constraint.removePrefix("any.").substringBefore(' ').substringBefore('>')
                    .substringBefore('<').substringBefore('=').trim()
                require(cabalName.matches(name)) { "Unsupported Cabal constraint" }
                val identity = name.lowercase()
                require(seen.add(identity)) { "Duplicate Cabal constraint" }
                result += CabalDecl(name, null)
            } else {
                val name = exact.groupValues[1]
                val version = exact.groupValues[2]
                require(cabalName.matches(name) && cabalVersion.matches(version)) { "Unsupported Cabal pin" }
                val identity = name.lowercase()
                require(seen.add(identity)) { "Duplicate Cabal constraint" }
                result += CabalDecl(name, version)
            }
            require(result.size <= if (freeze) MAX_LOCK_ENTRIES else MAX_DECLARATIONS) { "Too many Cabal constraints" }
        }
        return result
    }

    private fun stripCabalComment(raw: String): String {
        val index = raw.indexOf("--")
        return if (index < 0) raw else raw.substring(0, index)
    }

    private data class StackDecl(val name: String, val version: String?)

    private val stackPackage = Regex("""^([A-Za-z][A-Za-z0-9]*(?:-[A-Za-z0-9]+)*)-([0-9]+(?:\.[0-9]+)+)$""")
    private val stackTopLevel = Regex("""^[A-Za-z][A-Za-z0-9_-]*:(?:\s+.*)?$""")
    private val stackUncheckedSource = Regex("""^(?:git|github|archive|gitlab|bitbucket):\s+\S+""")

    private fun checkStack(project: File): Outcome {
        val manifestFile = File(project, "stack.yaml")
        val lockFile = File(project, "stack.yaml.lock")
        if (!present(manifestFile)) return Outcome(emptyList(), "Stack: no stack.yaml present.")
        val declared = parseStackExtraDeps(readText(manifestFile, MANIFEST_BYTES))
        val locked = mutableMapOf<String, String>()
        for (entry in parseStackLock(readText(lockFile, LOCK_BYTES))) {
            val version = entry.version ?: continue
            require(locked.put(entry.name.lowercase(), version) == null) { "Duplicate Stack lock package" }
        }
        val rows = declared.map { decl ->
            val lockVersion = locked[decl.name.lowercase()]
            val status = when {
                decl.version == null -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                lockVersion == decl.version -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Stack", "extra-deps", decl.name, status)
        }.sortedBy { it.name.lowercase() }
        return summary(
            "Stack",
            rows,
            "Only stack.yaml extra-deps Hackage name-version pins compare with stack.yaml.lock completed Hackage versions; " +
                "Git, archive, and snapshot packages stay unchecked. " +
                "No stack command was executed; the check does not prove a resolved build plan.",
        )
    }

    private fun parseStackExtraDeps(text: String): List<StackDecl> {
        val result = mutableListOf<StackDecl>()
        val seen = mutableSetOf<String>()
        var inExtra = false
        var pendingUnchecked: String? = null
        fun add(decl: StackDecl) {
            require(seen.add(decl.name.lowercase())) { "Duplicate Stack extra-dep" }
            result += decl
            require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
        }
        for (raw in text.lineSequence()) {
            val line = stripStackComment(raw)
            if (line.isBlank()) continue
            if (!line.first().isWhitespace() && !line.startsWith("-")) {
                pendingUnchecked = null
                inExtra = line.trim() == "extra-deps:"
                if (!inExtra) require(stackTopLevel.matches(line.trim())) { "Unsupported stack.yaml line" }
                continue
            }
            if (!inExtra) continue
            val trimmed = line.trim()
            if (trimmed.startsWith("- ")) {
                pendingUnchecked = null
                val item = trimmed.removePrefix("- ").trim().removePrefix("hackage:").trim()
                if (stackUncheckedSource.matches(trimmed.removePrefix("- ").trim())) {
                    val label = trimmed.removePrefix("- ").substringBefore(':').trim()
                    pendingUnchecked = label
                    add(StackDecl(label + result.size, null))
                    continue
                }
                val pin = item.substringBefore('@').trim()
                val match = stackPackage.matchEntire(pin) ?: error("Unsupported stack.yaml extra-dep")
                add(StackDecl(match.groupValues[1], match.groupValues[2]))
                continue
            }
            require(pendingUnchecked != null) { "Unsupported stack.yaml extra-dep field" }
        }
        return result
    }

    private fun parseStackLock(text: String): List<StackDecl> {
        val result = mutableListOf<StackDecl>()
        var inPackages = false
        var inCompleted = false
        for (raw in text.lineSequence()) {
            val line = stripStackComment(raw)
            if (line.isBlank()) continue
            if (!line.first().isWhitespace() && !line.startsWith("-")) {
                inPackages = line.trim() == "packages:"
                inCompleted = false
                if (!inPackages) require(stackTopLevel.matches(line.trim())) { "Unsupported stack.yaml.lock line" }
                continue
            }
            if (!inPackages) continue
            val trimmed = line.trim()
            if (trimmed == "- completed:" || trimmed.startsWith("- completed:")) {
                inCompleted = true
                continue
            }
            if (trimmed.startsWith("- ") || trimmed == "original:" || trimmed.startsWith("original:")) {
                inCompleted = false
                continue
            }
            if (!inCompleted) continue
            if (trimmed.startsWith("hackage:")) {
                val pin = trimmed.removePrefix("hackage:").trim().substringBefore('@').trim()
                val match = stackPackage.matchEntire(pin) ?: error("Unsupported stack.yaml.lock Hackage pin")
                result += StackDecl(match.groupValues[1], match.groupValues[2])
                require(result.size <= MAX_LOCK_ENTRIES) { "Too many lock entries" }
            }
        }
        return result
    }

    private fun stripStackComment(raw: String): String {
        var quoted: Char? = null
        for (index in raw.indices) {
            val char = raw[index]
            if (quoted != null) {
                if (char == quoted) quoted = null
            } else if (char == '"' || char == '\'') quoted = char
            else if (char == '#') return raw.substring(0, index)
        }
        return raw
    }

    private data class JuliaDecl(val name: String, val uuid: String?, val exactVersion: String?)
    private data class JuliaLock(val uuid: String, val version: String?)

    private val juliaName = Regex("""[A-Za-z][A-Za-z0-9_]{0,63}""")
    private val juliaExactCompat = Regex("""^=([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?)$""")
    private val juliaVersion = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")
    private val juliaAssign = Regex("""^([A-Za-z][A-Za-z0-9_]{0,63})\s*=\s*"([^"]*)"$""")
    private val juliaUuid = Regex("""[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""")
    private val juliaSection = Regex("""^\[([A-Za-z][A-Za-z0-9_-]*)\]$""")
    private val juliaAuthorTable = Regex("""^\[\[authors\]\]$""")
    private val juliaManifestDep = Regex("""^\[\[deps\.([A-Za-z][A-Za-z0-9_]{0,63})\]\]$""")
    private val juliaRegistry = Regex("""^\[registries\.[A-Za-z][A-Za-z0-9_.-]{0,63}\]$""")
    private val juliaManifestField = Regex("""^(uuid|version|git-tree-sha1|repo-url|repo-rev)\s*=\s*"([^"]*)"$""")
    private val juliaManifestPath = Regex("""^path\s*=\s*(?:"([^"]*)"|(\S+))$""")
    private val juliaClosedArray = Regex("""^(deps|registries)\s*=\s*\[.*\]$""")
    private val juliaOpenArray = Regex("""^(deps|registries)\s*=\s*\[$""")
    private val juliaArrayItem = Regex("""^"[^"]*",?$""")
    private val juliaTopAssign = Regex("""^(julia_version|manifest_format|project_hash)\s*=\s*"[^"]*"$""")
    private val juliaRegistryField = Regex("""^(uuid|url)\s*=\s*"[^"]*"$""")
    private val versionedManifest = Regex("""Manifest-v[0-9]+\.[0-9]+\.toml""")

    private fun checkJulia(project: File): Outcome {
        val manifestFile = File(project, "Project.toml")
        val lockFile = File(project, "Manifest.toml")
        if (!present(manifestFile)) return Outcome(emptyList(), "Julia: no Project.toml present.")
        require(project.listFiles()?.none { versionedManifest.matches(it.name) } == true) {
            "Version-specific Julia manifests are not compared"
        }
        val declared = parseJuliaProject(readText(manifestFile, MANIFEST_BYTES))
        val locked = mutableMapOf<String, JuliaLock>()
        for (entry in parseJuliaManifest(readText(lockFile, LOCK_BYTES))) {
            require(locked.put(entry.name, JuliaLock(entry.uuid ?: error("Manifest package is missing a UUID"), entry.exactVersion)) == null) {
                "Duplicate Julia manifest package"
            }
        }
        val rows = declared.map { decl ->
            val lock = locked[decl.name]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                lock == null -> Status.MISSING_FROM_LOCK
                lock.uuid != decl.uuid -> Status.DIFFERENT
                lock.version == null -> Status.UNCHECKED
                lock.version == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Julia", "deps", decl.name, status)
        }.sortedBy { it.name }
        return summary(
            "Julia",
            rows,
            "Only Project.toml [deps] entries with an exact [compat] pin of the form =1.2.3 compare with Manifest.toml versions and UUIDs; " +
                "caret, tilde, and other compat ranges stay unchecked. " +
                "No julia or Pkg command was executed; the check does not prove an instantiated environment.",
        )
    }

    private fun parseJuliaProject(text: String): List<JuliaDecl> {
        val deps = linkedMapOf<String, String>()
        val compat = mutableMapOf<String, String>()
        var section = ""
        var openArray = false
        var authorTable = false
        for (raw in text.lineSequence()) {
            val line = stripStackComment(raw).trim()
            if (line.isEmpty()) continue
            if (openArray) {
                if (line == "]" || line == "],") openArray = false
                continue
            }
            val header = juliaSection.matchEntire(line)
            if (header != null) {
                authorTable = false
                section = header.groupValues[1]
                continue
            }
            if (juliaAuthorTable.matches(line)) {
                authorTable = true
                section = ""
                continue
            }
            if (authorTable) continue
            if (section == "deps") {
                val match = juliaAssign.matchEntire(line) ?: error("Unsupported Project.toml dependency")
                require(juliaUuid.matches(match.groupValues[2])) { "Invalid Project.toml dependency UUID" }
                require(deps.put(match.groupValues[1], match.groupValues[2].lowercase()) == null) { "Duplicate Project.toml dependency" }
                require(deps.size <= MAX_DECLARATIONS) { "Too many declarations" }
            } else if (section == "compat") {
                val match = juliaAssign.matchEntire(line) ?: error("Unsupported Project.toml compat entry")
                require(compat.put(match.groupValues[1], match.groupValues[2]) == null) { "Duplicate Project.toml compat entry" }
            } else if (section.isEmpty()) {
                if (line == "authors = [" || line == "keywords = [") {
                    openArray = true
                    continue
                }
                require(juliaAssign.matches(line) || line.startsWith("authors ") || line.startsWith("keywords ")) {
                    "Unsupported Project.toml line"
                }
            }
        }
        require(!openArray) { "Unterminated Project.toml array" }
        return deps.map { (name, uuid) ->
            val spec = compat[name]
            JuliaDecl(name, uuid, spec?.let { juliaExactCompat.matchEntire(it)?.groupValues?.get(1) })
        }
    }

    private fun parseJuliaManifest(text: String): List<JuliaDecl> {
        val result = mutableListOf<JuliaDecl>()
        val seen = mutableSetOf<String>()
        var current: String? = null
        var uuid: String? = null
        var version: String? = null
        var inRegistry = false
        var openArray = false
        fun flush() {
            val name = current ?: return
            require(seen.add(name)) { "Duplicate Julia manifest package" }
            val id = uuid ?: error("Manifest package is missing a UUID")
            result += JuliaDecl(name, id, version?.takeIf { juliaVersion.matches(it) })
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many lock entries" }
            current = null
            uuid = null
            version = null
        }
        for (raw in text.lineSequence()) {
            val line = stripStackComment(raw).trim()
            if (line.isEmpty()) continue
            if (openArray) {
                if (line == "]" || line == "],") openArray = false
                else require(juliaArrayItem.matches(line)) { "Unsupported Manifest.toml array item" }
                continue
            }
            val dep = juliaManifestDep.matchEntire(line)
            if (dep != null) {
                flush()
                inRegistry = false
                current = dep.groupValues[1]
                continue
            }
            if (juliaRegistry.matches(line)) {
                flush()
                inRegistry = true
                continue
            }
            if (inRegistry) {
                require(juliaRegistryField.matches(line)) { "Unsupported Manifest.toml registry field" }
                continue
            }
            if (current == null) {
                require(juliaTopAssign.matches(line)) { "Unsupported Manifest.toml line" }
                continue
            }
            if (juliaClosedArray.matches(line) || line == "pinned = true" || line == "pinned = false" || juliaManifestPath.matches(line)) continue
            if (juliaOpenArray.matches(line)) {
                openArray = true
                continue
            }
            if (line.matches(Regex("""^registries\s*=\s*"[^"]*"$"""))) continue
            val field = juliaManifestField.matchEntire(line) ?: error("Unsupported Manifest.toml field")
            if (field.groupValues[1] == "uuid") {
                require(uuid == null) { "Duplicate Manifest.toml UUID" }
                require(juliaUuid.matches(field.groupValues[2])) { "Invalid Manifest.toml UUID" }
                uuid = field.groupValues[2].lowercase()
            } else if (field.groupValues[1] == "version") {
                require(version == null) { "Duplicate Manifest.toml version" }
                version = field.groupValues[2]
            }
        }
        require(!openArray) { "Unterminated Manifest.toml array" }
        flush()
        return result
    }

    private data class GleamDecl(val section: String, val name: String, val exactVersion: String?)

    private val gleamName = Regex("""[a-z][a-z0-9_]{0,63}""")
    private val gleamVersion = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")
    private val gleamExact = Regex("""^(?:==\s*)?([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?)$""")
    private val gleamDepString = Regex("""^([a-z][a-z0-9_]{0,63})\s*=\s*"([^"]*)"$""")
    private val gleamDepTableStart = Regex("""^([a-z][a-z0-9_]{0,63})\s*=\s*\{""")
    private val gleamSection = Regex("""^\[([A-Za-z0-9_.-]+)\]$""")
    private val gleamPackageName = Regex("""name\s*=\s*"([a-z][a-z0-9_]{0,63})"""")
    private val gleamPackageVersion = Regex("""version\s*=\s*"([^"]+)"""")

    private fun checkGleam(project: File): Outcome {
        val manifestFile = File(project, "gleam.toml")
        val lockFile = File(project, "manifest.toml")
        if (!present(manifestFile)) return Outcome(emptyList(), "Gleam: no gleam.toml present.")
        val declared = parseGleamManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = mutableMapOf<String, String>()
        for ((name, version) in parseGleamLock(readText(lockFile, LOCK_BYTES))) {
            require(locked.put(name, version) == null) { "Duplicate Gleam manifest package" }
        }
        val rows = declared.map { decl ->
            val lockVersion = locked[decl.name]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                lockVersion == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Gleam", decl.section, decl.name, status)
        }.sortedWith(compareBy({ it.section }, { it.name }))
        return summary(
            "Gleam",
            rows,
            "Only gleam.toml dependency strings that are a bare version or an == pin compare with manifest.toml package versions; " +
                "Hex ranges, path dependencies, and git dependencies stay unchecked. " +
                "No gleam command was executed; the check does not prove resolved or downloaded packages.",
        )
    }

    private fun parseGleamManifest(text: String): List<GleamDecl> {
        val result = mutableListOf<GleamDecl>()
        val seen = mutableSetOf<String>()
        var section = ""
        var tableName: String? = null
        var tableSection = ""
        for (raw in text.lineSequence()) {
            val line = stripStackComment(raw).trim()
            if (line.isEmpty()) continue
            if (tableName != null) {
                if (line.contains('}')) {
                    val name = tableName
                    require(seen.add(name)) { "Duplicate gleam.toml dependency" }
                    result += GleamDecl(tableSection, name, null)
                    require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
                    tableName = null
                }
                continue
            }
            val header = gleamSection.matchEntire(line)
            if (header != null) {
                section = header.groupValues[1]
                continue
            }
            if (section != "dependencies" && section != "dev_dependencies") continue
            val stringDep = gleamDepString.matchEntire(line)
            if (stringDep != null) {
                val name = stringDep.groupValues[1]
                require(seen.add(name)) { "Duplicate gleam.toml dependency" }
                result += GleamDecl(section, name, gleamExact.matchEntire(stringDep.groupValues[2].trim())?.groupValues?.get(1))
                require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
                continue
            }
            val table = gleamDepTableStart.find(line)?.takeIf { it.range.first == 0 } ?: error("Unsupported gleam.toml dependency")
            if (line.contains('}')) {
                require(seen.add(table.groupValues[1])) { "Duplicate gleam.toml dependency" }
                result += GleamDecl(section, table.groupValues[1], null)
                require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
            } else {
                tableName = table.groupValues[1]
                tableSection = section
            }
        }
        require(tableName == null) { "Unterminated gleam.toml dependency table" }
        return result
    }

    private fun parseGleamLock(text: String): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()
        var inPackages = false
        for (raw in text.lineSequence()) {
            val line = stripStackComment(raw).trim()
            if (line.isEmpty()) continue
            if (line == "packages = [") {
                inPackages = true
                continue
            }
            if (inPackages) {
                if (line == "]") {
                    inPackages = false
                    continue
                }
                require(line.startsWith("{") && line.contains("}")) { "Unsupported manifest.toml package entry" }
                val name = gleamPackageName.find(line)?.groupValues?.get(1) ?: error("manifest.toml package is missing a name")
                val version = gleamPackageVersion.find(line)?.groupValues?.get(1) ?: error("manifest.toml package is missing a version")
                require(gleamVersion.matches(version)) { "Unsupported manifest.toml package version" }
                require(seen.add(name)) { "Duplicate Gleam manifest package" }
                result += name to version
                require(result.size <= MAX_LOCK_ENTRIES) { "Too many lock entries" }
                continue
            }
            if (line.startsWith("[") || line.contains('=')) continue
        }
        require(!inPackages) { "Unterminated manifest.toml packages array" }
        return result
    }

    private data class NimbleDecl(val name: String, val exactVersion: String?)

    private val nimbleName = Regex("""[A-Za-z][A-Za-z0-9_]{0,63}""")
    private val nimbleVersion = Regex("""[0-9]+(?:\.[0-9]+){0,3}""")
    private val nimbleExact = Regex("""^([A-Za-z][A-Za-z0-9_]{0,63})\s*==\s*([0-9]+(?:\.[0-9]+){0,3})$""")
    private val nimbleNamed = Regex("""^([A-Za-z][A-Za-z0-9_]{0,63})(?:\s+\S.*)?$""")
    private val nimbleRequires = Regex("""^requires\s+(.+)$""")
    private val nimbleQuoted = Regex(""""([^"]+)"""")

    private fun checkNimble(project: File): Outcome {
        val manifests = project.listFiles()?.filter { it.name.endsWith(".nimble") }.orEmpty()
        require(manifests.size <= 1) { "Multiple root .nimble files" }
        val manifestFile = manifests.singleOrNull() ?: return Outcome(emptyList(), "Nimble: no root .nimble file present.")
        require(present(manifestFile)) { "Nimble manifest is not a regular file" }
        val declared = parseNimbleManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = mutableMapOf<String, String>()
        for ((name, version) in parseNimbleLock(readText(File(project, "nimble.lock"), LOCK_BYTES))) {
            require(locked.put(name.lowercase(), version) == null) { "Duplicate nimble.lock package name" }
        }
        val rows = declared.map { decl ->
            val lockVersion = locked[decl.name.lowercase()]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                lockVersion == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Nimble", "requires", decl.name, status)
        }.sortedBy { it.name }
        return summary(
            "Nimble",
            rows,
            "Only .nimble requires entries with an exact == pin compare with nimble.lock package versions; " +
                "ranges, bare names, URLs, and #head requirements stay unchecked. " +
                "No nimble command was executed; the check does not prove installed packages.",
        )
    }

    private fun parseNimbleManifest(text: String): List<NimbleDecl> {
        val result = mutableListOf<NimbleDecl>()
        val seen = mutableSetOf<String>()
        for (raw in text.lineSequence()) {
            val line = stripStackComment(raw).trim()
            if (line.isEmpty()) continue
            require(!line.startsWith("when ") && !line.startsWith("feature ")) { "Conditional Nimble requirements are not compared" }
            val requires = nimbleRequires.matchEntire(line) ?: continue
            val body = requires.groupValues[1]
            val specs = nimbleQuoted.findAll(body).map { it.groupValues[1] }.toList()
            require(specs.isNotEmpty()) { "Unsupported Nimble requires line" }
            val leftover = nimbleQuoted.replace(body, "").replace(",", "").trim()
            require(leftover.isEmpty()) { "Unsupported Nimble requires line" }
            for (spec in specs) {
                val exact = nimbleExact.matchEntire(spec.trim())
                val name = exact?.groupValues?.get(1) ?: nimbleNamed.matchEntire(spec.trim())?.groupValues?.get(1)
                if (name == null) continue
                require(seen.add(name.lowercase())) { "Duplicate Nimble requirement" }
                result += NimbleDecl(name, exact?.groupValues?.get(2))
                require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
            }
        }
        return result
    }

    private fun parseNimbleLock(text: String): Map<String, String> {
        assertJsonUniqueObjectKeys(text)
        val root = JSONObject(text)
        require(root.optInt("version", -1) == 2) { "Unsupported nimble.lock version" }
        val packages = root.getJSONObject("packages")
        val result = mutableMapOf<String, String>()
        val names = packages.keys()
        while (names.hasNext()) {
            val name = names.next()
            require(nimbleName.matches(name)) { "Unsupported nimble.lock package name" }
            val version = packages.getJSONObject(name).getString("version")
            require(nimbleVersion.matches(version)) { "Unsupported nimble.lock package version" }
            result[name] = version
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many lock entries" }
        }
        return result
    }

    private data class DubDecl(val name: String, val packageName: String, val exactVersion: String?)
    private data class DubLockEntry(val version: String?, val nonRegistry: Boolean)

    private val dubName = Regex("""[a-z0-9][a-z0-9_-]{0,63}(?::[a-z0-9][a-z0-9_-]{0,63})?""")
    private val dubPackage = Regex("""[a-z0-9][a-z0-9_-]{0,63}""")
    private val dubVersion = Regex("""(?:~[A-Za-z0-9._/-]{1,127}|[0-9A-Za-z][0-9A-Za-z.+_-]{0,127})""")
    private val dubExact = Regex("""^(?:==\s*)?([0-9][0-9A-Za-z.+_-]{0,127})$""")

    /** Compares root dub.json dependencies with dub.selections.json. dub.sdl stays unsupported. */
    private fun checkDub(project: File): Outcome {
        val manifestFile = File(project, "dub.json")
        val sdlFile = File(project, "dub.sdl")
        if (present(sdlFile)) {
            require(!present(manifestFile)) { "Both dub.json and dub.sdl are present" }
            return Outcome(emptyList(), "DUB: dub.sdl is not compared; no rows were produced.")
        }
        if (!present(manifestFile)) return Outcome(emptyList(), "DUB: no dub.json present.")
        val manifestText = readText(manifestFile, MANIFEST_BYTES)
        val lockText = readText(File(project, "dub.selections.json"), LOCK_BYTES)
        assertJsonUniqueObjectKeys(manifestText)
        assertJsonUniqueObjectKeys(lockText)
        val declared = parseDubManifest(JSONObject(manifestText))
        val locked = parseDubSelections(JSONObject(lockText))
        val rows = declared.map { dep ->
            val entry = locked[dep.packageName]
            val status = when {
                dep.exactVersion == null -> Status.UNCHECKED
                entry == null -> Status.MISSING_FROM_LOCK
                entry.nonRegistry || entry.version == null -> Status.UNCHECKED
                entry.version == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("DUB", "dependencies", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "DUB",
            rows,
            "Only root dub.json dependencies with a bare version or an == pin compare with string versions in " +
                "dub.selections.json. A subpackage dependency compares with its parent package selection. Ranges, " +
                "branch pins, path and repository dependencies, and configuration dependencies stay unchecked. " +
                "dub.sdl, lock-only packages, and full resolution are not compared. No dub command was executed.",
        )
    }

    private fun parseDubManifest(root: JSONObject): List<DubDecl> {
        if (!root.has("dependencies")) return emptyList()
        val deps = root.getJSONObject("dependencies")
        require(deps.length() <= MAX_DECLARATIONS) { "Too many DUB dependencies" }
        val result = mutableListOf<DubDecl>()
        val names = deps.keys()
        while (names.hasNext()) {
            val name = names.next()
            require(dubName.matches(name)) { "Unsupported DUB dependency name" }
            val packageName = name.substringBefore(':')
            val exact = when (val value = deps.get(name)) {
                is String -> dubExactVersion(value)
                is JSONObject -> {
                    require(!value.has("path") || !value.has("repository")) { "Unsupported DUB dependency" }
                    if (value.has("path") || value.has("repository")) null
                    else if (value.has("version")) dubExactVersion(value.getString("version"))
                    else null
                }
                else -> error("Unsupported DUB dependency value")
            }
            result += DubDecl(name, packageName, exact)
        }
        return result
    }

    private fun dubExactVersion(spec: String): String? {
        val trimmed = spec.trim()
        if (trimmed.startsWith("~") && !trimmed.startsWith("~>")) return null
        return dubExact.matchEntire(trimmed)?.groupValues?.get(1)?.takeIf { dubVersion.matches(it) }
    }

    private fun parseDubSelections(root: JSONObject): Map<String, DubLockEntry> {
        require(root.getInt("fileVersion") == 1) { "Unsupported dub.selections.json fileVersion" }
        val versions = root.getJSONObject("versions")
        require(versions.length() <= MAX_LOCK_ENTRIES) { "Too many DUB selections" }
        val result = linkedMapOf<String, DubLockEntry>()
        val names = versions.keys()
        while (names.hasNext()) {
            val name = names.next()
            require(dubPackage.matches(name)) { "Unsupported DUB selection name" }
            val entry = when (val value = versions.get(name)) {
                is String -> {
                    require(dubVersion.matches(value)) { "Unsupported DUB selection version" }
                    DubLockEntry(value, false)
                }
                is JSONObject -> {
                    val path = value.has("path")
                    val repository = value.has("repository")
                    require(!(path && repository)) { "Unsupported DUB selection" }
                    if (path || repository) DubLockEntry(null, true)
                    else {
                        val version = value.getString("version")
                        require(dubVersion.matches(version)) { "Unsupported DUB selection version" }
                        DubLockEntry(version, false)
                    }
                }
                else -> error("Unsupported DUB selection value")
            }
            result[name] = entry
        }
        return result
    }

    private data class RebarDecl(val name: String, val exactVersion: String?)

    private val rebarName = Regex("""[a-z][a-z0-9_]{0,63}""")
    private val rebarExact = Regex("""[0-9]+(?:\.[0-9]+){0,3}(?:-[0-9A-Za-z.-]+)?""")
    private val rebarLockEntry = Regex("""\{<<"([a-z][a-z0-9_]{0,63})">>,\{""")
    private val rebarLockPkg = Regex("""^\{pkg,<<"([a-z][a-z0-9_]{0,63})">>,<<"([^"]+)">>\},[0-9]+\}""")

    private fun checkRebar(project: File): Outcome {
        val manifestFile = File(project, "rebar.config")
        val lockFile = File(project, "rebar.lock")
        if (!present(manifestFile)) return Outcome(emptyList(), "Rebar: no rebar.config present.")
        val declared = parseRebarConfig(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseRebarLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { decl ->
            val lock = locked[decl.name]
            val status = when {
                decl.exactVersion == null -> Status.UNCHECKED
                lock == null -> Status.MISSING_FROM_LOCK
                lock.first == null -> Status.UNCHECKED
                lock.first == decl.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Rebar", "deps", decl.name, status)
        }.sortedBy { it.name }
        return summary(
            "Rebar",
            rows,
            "Only rebar.config deps with an exact version string compare with rebar.lock Hex package versions; " +
                "bare names, requirement operators, and source dependencies stay unchecked. " +
                "No rebar3 command was executed; the check does not prove fetched dependencies.",
        )
    }

    private fun parseRebarConfig(text: String): List<RebarDecl> {
        val stripped = text.lineSequence().joinToString("\n") { stripErlangComment(it) }
        val depsHeads = Regex("""\{deps\s*,""").findAll(stripped).toList()
        require(depsHeads.size == 1) { "Rebar deps must appear once" }
        val start = depsHeads.single().range.last + 1
        var open = start
        while (open < stripped.length && stripped[open].isWhitespace()) open++
        require(open < stripped.length && stripped[open] == '[') { "Unsupported rebar.config deps" }
        var depth = 0
        var quoted = false
        var escaped = false
        var end = -1
        for (index in open until stripped.length) {
            val char = stripped[index]
            when {
                escaped -> escaped = false
                quoted && char == '\\' -> escaped = true
                char == '"' -> quoted = !quoted
                quoted -> Unit
                char == '[' -> depth++
                char == ']' -> {
                    depth--
                    if (depth == 0) {
                        end = index
                        break
                    }
                }
            }
        }
        require(!quoted && end > open) { "Unterminated rebar.config deps" }
        val body = stripped.substring(open + 1, end)
        val result = mutableListOf<RebarDecl>()
        val seen = mutableSetOf<String>()
        for (item in splitRebarItems(body)) {
            val decl = parseRebarDep(item) ?: error("Unsupported rebar.config dependency")
            require(seen.add(decl.name)) { "Duplicate rebar.config dependency" }
            result += decl
            require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
        }
        return result
    }

    private fun splitRebarItems(body: String): List<String> {
        val items = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var quoted = false
        var escaped = false
        for (char in body) {
            when {
                escaped -> {
                    escaped = false
                    current.append(char)
                }
                quoted && char == '\\' -> {
                    escaped = true
                    current.append(char)
                }
                char == '"' -> {
                    quoted = !quoted
                    current.append(char)
                }
                quoted -> current.append(char)
                char == '{' || char == '[' -> {
                    depth++
                    current.append(char)
                }
                char == '}' || char == ']' -> {
                    depth--
                    current.append(char)
                }
                char == ',' && depth == 0 -> {
                    val item = current.toString().trim()
                    if (item.isNotEmpty()) items += item
                    current.clear()
                }
                else -> current.append(char)
            }
        }
        require(!quoted && depth == 0) { "Unterminated rebar.config dependency" }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) items += tail
        return items
    }

    private fun parseRebarDep(item: String): RebarDecl? {
        val compact = item.replace(Regex("""\s+"""), "")
        if (rebarName.matches(compact)) return RebarDecl(compact, null)
        val tuple = Regex("""^\{([a-z][a-z0-9_]{0,63}),(.+)\}$""").matchEntire(compact) ?: return null
        val name = tuple.groupValues[1]
        val rest = tuple.groupValues[2]
        val exact = Regex("""^"([^"]+)"(?:,\{pkg,[a-z][a-z0-9_]{0,63}\})?$""").matchEntire(rest)
        if (exact != null) {
            val version = exact.groupValues[1]
            return RebarDecl(name, version.takeIf { rebarExact.matches(it) })
        }
        if (rest.startsWith("{pkg,") || rest.startsWith("{git,") || rest.startsWith("{hg,") || rest.startsWith("{git_subdir,")) {
            return RebarDecl(name, null)
        }
        return null
    }

    private fun parseRebarLock(text: String): Map<String, Pair<String?, String>> {
        val result = mutableMapOf<String, Pair<String?, String>>()
        val compact = text.lineSequence().joinToString("") { stripErlangComment(it) }.replace(Regex("""\s+"""), "")
        require(compact.startsWith("{\"") || compact.startsWith("[")) { "Unsupported rebar.lock" }
        require(']' in compact) { "Unsupported rebar.lock" }
        for (match in rebarLockEntry.findAll(compact)) {
            val app = match.groupValues[1]
            val sourceAt = match.range.last
            val source = compact.substring(sourceAt)
            val locked = when {
                source.startsWith("{pkg,") -> {
                    val pkg = rebarLockPkg.find(source) ?: error("Unsupported rebar.lock package entry")
                    require(pkg.range.first == 0) { "Unsupported rebar.lock package entry" }
                    val version = pkg.groupValues[2]
                    require(rebarExact.matches(version)) { "Unsupported rebar.lock package version" }
                    version to pkg.groupValues[1]
                }
                source.startsWith("{git,") || source.startsWith("{git_subdir,") || source.startsWith("{hg,") ->
                    null to app
                else -> error("Unsupported rebar.lock dependency entry")
            }
            require(result.put(app, locked) == null) { "Duplicate rebar.lock package" }
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many lock entries" }
        }
        return result
    }

    private fun stripErlangComment(raw: String): String {
        var quoted = false
        var escaped = false
        for (index in raw.indices) {
            val char = raw[index]
            when {
                escaped -> escaped = false
                quoted && char == '\\' -> escaped = true
                char == '"' -> quoted = !quoted
                char == '%' && !quoted -> return raw.substring(0, index)
            }
        }
        return raw
    }

    private data class RenvDecl(val section: String, val name: String, val exactVersion: String?)

    private val renvDescriptionFields = setOf("Depends", "Imports", "Suggests", "LinkingTo")
    private val renvPkgName = Regex("""[A-Za-z][A-Za-z0-9.]{0,255}""")
    private val renvExactPin = Regex("""^([A-Za-z][A-Za-z0-9.]*)\s*\(==\s*([^)]+)\)\s*$""")
    private val renvBareName = Regex("""^([A-Za-z][A-Za-z0-9.]*)\s*$""")
    private val renvConstrainedName = Regex("""^([A-Za-z][A-Za-z0-9.]*)\s*\(.*\)\s*$""")
    private val renvVersion = Regex("""[0-9]+(?:[.-][0-9A-Za-z]+)*""")

    /** Compares root DESCRIPTION dependency fields with renv.lock package versions. */
    private fun checkRenv(project: File): Outcome {
        val manifestFile = File(project, "DESCRIPTION")
        val lockFile = File(project, "renv.lock")
        if (!present(manifestFile)) return Outcome(emptyList(), "renv: no DESCRIPTION present.")
        val declared = parseDescriptionManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseRenvLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val lockVersion = locked[dep.name]
            val status = when {
                dep.exactVersion == null -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                lockVersion == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("renv", dep.section, dep.name, status)
        }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
        return summary(
            "renv",
            rows,
            "Only DESCRIPTION dependencies written as pkg (== version) compare with renv.lock Package versions; " +
                "bare names, ranges, and other constraints stay unchecked. Bioconductor, GitHub, and other non-CRAN " +
                "sources still compare by Version when the declaration is an exact pin. Lock-only packages and full " +
                "resolution are not compared. No R, renv, or package manager command was executed.",
        )
    }

    private fun parseDescriptionManifest(text: String): List<RenvDecl> {
        val fieldBodies = linkedMapOf<String, StringBuilder>()
        val seenFields = mutableSetOf<String>()
        var currentField: String? = null
        for (raw in text.lineSequence()) {
            if (raw.isNotEmpty() && raw[0] != ' ' && raw[0] != '\t') {
                val colon = raw.indexOf(':')
                if (colon <= 0) {
                    currentField = null
                    continue
                }
                val key = raw.substring(0, colon).trim()
                if (key !in renvDescriptionFields) {
                    currentField = null
                    continue
                }
                require(seenFields.add(key)) { "Duplicate DESCRIPTION dependency field" }
                currentField = key
                val value = raw.substring(colon + 1).trim()
                val builder = fieldBodies.getOrPut(key) { StringBuilder() }
                if (builder.isNotEmpty()) builder.append(' ')
                builder.append(value)
            } else if (raw.isNotBlank() && currentField != null) {
                val builder = fieldBodies.getOrPut(currentField) { StringBuilder() }
                builder.append(' ').append(raw.trim())
            }
        }
        val seen = mutableSetOf<String>()
        val result = mutableListOf<RenvDecl>()
        for (field in listOf("Depends", "Imports", "Suggests", "LinkingTo")) {
            val body = fieldBodies[field]?.toString().orEmpty()
            if (body.isEmpty()) continue
            for (decl in parseDescriptionDepField(field, body)) {
                if (field == "Depends" && decl.name == "R") continue
                require(seen.add(decl.name)) { "Duplicate DESCRIPTION package name" }
                result += decl
                require(result.size <= MAX_DECLARATIONS) { "Too many declarations" }
            }
        }
        return result
    }

    private fun parseDescriptionDepField(section: String, body: String): List<RenvDecl> {
        val result = mutableListOf<RenvDecl>()
        for (token in splitDescriptionDepTokens(body)) {
            val trimmed = token.trim()
            if (trimmed.isEmpty()) continue
            val exact = renvExactPin.matchEntire(trimmed)
            val decl = when {
                exact != null -> {
                    val name = exact.groupValues[1]
                    val version = exact.groupValues[2].trim()
                    require(renvPkgName.matches(name) && renvVersion.matches(version)) {
                        "Unsupported DESCRIPTION exact pin"
                    }
                    RenvDecl(section, name, version)
                }
                renvBareName.matchEntire(trimmed) != null -> {
                    val name = renvBareName.matchEntire(trimmed)!!.groupValues[1]
                    require(renvPkgName.matches(name)) { "Unsupported DESCRIPTION package name" }
                    RenvDecl(section, name, null)
                }
                renvConstrainedName.matchEntire(trimmed) != null -> {
                    val name = renvConstrainedName.matchEntire(trimmed)!!.groupValues[1]
                    require(renvPkgName.matches(name)) { "Unsupported DESCRIPTION package name" }
                    RenvDecl(section, name, null)
                }
                else -> error("Unsupported DESCRIPTION dependency token")
            }
            result += decl
        }
        return result
    }

    private fun splitDescriptionDepTokens(body: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        for (char in body) {
            when (char) {
                '(' -> {
                    depth++
                    current.append(char)
                }
                ')' -> {
                    depth--
                    require(depth >= 0) { "Unbalanced parentheses in DESCRIPTION dependencies" }
                    current.append(char)
                }
                ',' -> if (depth == 0) {
                    parts += current.toString()
                    current.clear()
                } else {
                    current.append(char)
                }
                else -> current.append(char)
            }
        }
        require(depth == 0) { "Unbalanced parentheses in DESCRIPTION dependencies" }
        if (current.isNotEmpty()) parts += current.toString()
        return parts
    }

    private fun parseRenvLock(text: String): Map<String, String> {
        assertJsonUniqueObjectKeys(text)
        val root = JSONObject(text)
        val packages = root.getJSONObject("Packages")
        require(packages.length() <= MAX_LOCK_ENTRIES) { "Too many renv.lock packages" }
        val result = linkedMapOf<String, String>()
        val names = packages.keys()
        while (names.hasNext()) {
            val key = names.next()
            require(renvPkgName.matches(key)) { "Unsupported renv.lock package key" }
            val entry = packages.get(key)
            require(entry is JSONObject) { "Unsupported renv.lock package entry" }
            val packageName = entry.getString("Package")
            require(packageName == key) { "renv.lock Package field must match object key" }
            val version = entry.getString("Version")
            require(renvVersion.matches(version)) { "Unsupported renv.lock package version" }
            require(result.put(key, version) == null) { "Duplicate renv.lock package key" }
        }
        return result
    }

    private val packratFormat = Regex("""1\.[0-9]+""")
    private val packratField = Regex("""^([A-Za-z][A-Za-z0-9]*):(?: (.*))?$""")

    /** Compares root DESCRIPTION dependency fields with packrat/packrat.lock package versions. */
    private fun checkPackrat(project: File): Outcome {
        val manifestFile = File(project, "DESCRIPTION")
        val lockDir = File(project, "packrat")
        val lockFile = File(lockDir, "packrat.lock")
        require(Files.isDirectory(lockDir.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            lockDir.canonicalFile == lockDir.absoluteFile) { "Packrat directory must be a real directory" }
        if (!present(manifestFile)) return Outcome(emptyList(), "Packrat: no DESCRIPTION present.")
        val declared = parseDescriptionManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parsePackratLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val lockVersion = locked[dep.name]
            val status = when {
                dep.exactVersion == null -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                lockVersion == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Packrat", dep.section, dep.name, status)
        }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
        return summary(
            "Packrat",
            rows,
            "Only DESCRIPTION dependencies written as pkg (== version) compare with packrat.lock Package versions; " +
                "bare names, ranges, and other constraints stay unchecked. CRAN, GitHub, and other lock sources still " +
                "compare by Version when the declaration is an exact pin. Lock-only packages and full resolution are " +
                "not compared. No R, Packrat, or package manager command was executed.",
        )
    }

    private fun parsePackratLock(text: String): Map<String, String> {
        val records = mutableListOf<MutableMap<String, String>>()
        var current = linkedMapOf<String, String>()
        var lastKey: String? = null
        fun finish() {
            if (current.isNotEmpty()) records += current
            current = linkedMapOf()
            lastKey = null
        }
        for (raw in text.lineSequence()) {
            if (raw.isEmpty()) {
                finish()
                continue
            }
            if (raw[0] == ' ' || raw[0] == '\t') {
                val key = lastKey ?: error("Packrat continuation without a field")
                current[key] = current.getValue(key) + " " + raw.trim()
                continue
            }
            val match = packratField.matchEntire(raw) ?: error("Unsupported packrat.lock line")
            val key = match.groupValues[1]
            val value = match.groupValues[2]
            require(current.put(key, value) == null) { "Duplicate packrat.lock field" }
            lastKey = key
        }
        finish()
        require(records.isNotEmpty()) { "Empty packrat.lock" }
        val header = records.first()
        require("Package" !in header) { "packrat.lock header must not be a package record" }
        require(packratFormat.matches(header["PackratFormat"].orEmpty())) { "Unsupported PackratFormat" }
        val result = linkedMapOf<String, String>()
        for (record in records.drop(1)) {
            val name = record["Package"] ?: error("packrat.lock record is missing Package")
            val version = record["Version"] ?: error("packrat.lock record is missing Version")
            require(renvPkgName.matches(name)) { "Unsupported packrat.lock package name" }
            require(renvVersion.matches(version)) { "Unsupported packrat.lock package version" }
            require(result.put(name, version) == null) { "Duplicate packrat.lock package" }
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many packrat.lock packages" }
        }
        return result
    }

    private val opamName = Regex("""[A-Za-z][A-Za-z0-9+_-]{0,127}""")
    private val opamVersion = Regex("""[A-Za-z0-9][A-Za-z0-9.+~_-]{0,127}""")
    private val opamExactConstraint = Regex("""^\{\s*=\s*"([^"]+)"(?:\s*&\s*[A-Za-z][A-Za-z0-9_-]*)*\s*\}$""")

    private fun rootOpamLocks(project: File): List<File> =
        project.listFiles()?.filter { it.name.endsWith(".opam.locked") && present(it) }.orEmpty()

    /** Compares exact root opam dependency pins with the matching *.opam.locked versions. */
    private fun checkOpam(project: File): Outcome {
        val locks = rootOpamLocks(project)
        require(locks.size == 1) { "Expected exactly one root *.opam.locked" }
        val lockFile = locks.single()
        val manifests = project.listFiles()?.filter { it.name.endsWith(".opam") && !it.name.endsWith(".opam.locked") && present(it) }.orEmpty()
        require(manifests.size == 1) { "Expected exactly one root *.opam" }
        val manifestFile = manifests.single()
        require(lockFile.name == manifestFile.name + ".locked") { "opam lockfile must match the root opam file" }
        val declared = parseOpamDepends(readText(manifestFile, MANIFEST_BYTES), locked = false)
        val locked = parseOpamDepends(readText(lockFile, LOCK_BYTES), locked = true).associate { it.name to requireNotNull(it.exactVersion) }
        val rows = declared.map { dep ->
            val lockVersion = locked[dep.name]
            val status = when {
                dep.exactVersion == null -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                lockVersion == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("opam", "depends", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "opam",
            rows,
            "Only depends entries written as \"name\" {= \"version\"} compare with the matching *.opam.locked version; " +
                "bare names, ranges, and filtered constraints without an exact version stay unchecked. " +
                "depopts, lock-only packages, and full resolution are not compared. " +
                "No opam or package manager command was executed.",
        )
    }

    private data class OpamDecl(val name: String, val exactVersion: String?)

    private fun parseOpamDepends(text: String, locked: Boolean): List<OpamDecl> {
        val lines = text.lineSequence().map { stripOpamComment(it) }.toList()
        val starts = lines.withIndex().filter { it.value.trim().startsWith("depends:") }
        require(starts.size == 1) { "Expected one depends field" }
        var index = starts.single().index
        var rest = lines[index].trim().removePrefix("depends:").trim()
        require(rest.startsWith("[")) { "Unsupported depends field" }
        val body = StringBuilder(rest.removePrefix("["))
        while (!body.contains(']')) {
            index++
            require(index < lines.size) { "Unterminated depends list" }
            body.append('\n').append(lines[index])
        }
        val close = body.indexOf("]")
        require(body.substring(close + 1).isBlank()) { "Unsupported depends list" }
        val entries = body.substring(0, close)
        val result = mutableListOf<OpamDecl>()
        val seen = mutableSetOf<String>()
        var cursor = 0
        fun skipSpace() {
            while (cursor < entries.length && entries[cursor].isWhitespace()) cursor++
        }
        skipSpace()
        while (cursor < entries.length) {
            require(entries[cursor] == '"') { "Unsupported depends entry" }
            val nameEnd = entries.indexOf('"', cursor + 1)
            require(nameEnd > cursor) { "Unterminated opam package name" }
            val name = entries.substring(cursor + 1, nameEnd)
            require(opamName.matches(name)) { "Unsupported opam package name" }
            require(seen.add(name)) { "Duplicate opam dependency" }
            cursor = nameEnd + 1
            skipSpace()
            var exact: String? = null
            if (cursor < entries.length && entries[cursor] == '{') {
                val constraintEnd = entries.indexOf('}', cursor + 1)
                require(constraintEnd > cursor) { "Unterminated opam constraint" }
                val constraint = entries.substring(cursor, constraintEnd + 1)
                require('{' !in constraint.substring(1)) { "Unsupported opam constraint" }
                exact = opamExactConstraint.matchEntire(constraint)?.groupValues?.get(1)
                if (exact != null) require(opamVersion.matches(exact)) { "Unsupported opam version" }
                cursor = constraintEnd + 1
            }
            if (locked) require(exact != null) { "Locked opam dependency must use an exact version" }
            result += OpamDecl(name, exact)
            require(result.size <= if (locked) MAX_LOCK_ENTRIES else MAX_DECLARATIONS) { "Too many opam dependencies" }
            skipSpace()
        }
        return result
    }

    private fun stripOpamComment(line: String): String {
        var quoted = false
        for (index in line.indices) {
            val char = line[index]
            if (char == '"') quoted = !quoted
            if (char == '#' && !quoted) return line.substring(0, index)
        }
        require(!quoted) { "Unterminated opam string" }
        return line
    }

    private val cpanModule = Regex("""[A-Za-z_][A-Za-z0-9_]*(?:::[A-Za-z0-9_]+)*""")
    private val cpanVersion = Regex("""[vV]?[0-9]+(?:[._][0-9]+)*""")
    private val cpanRange = Regex("""(?:>=|<=|!=|>|<)\s*([vV]?[0-9]+(?:[._][0-9]+)*)""")
    private val cpanBlock = Regex("""^(on|feature)\s+(?:'([^']+)'|"([^"]+)"|([A-Za-z_][A-Za-z0-9_]*))\s*=>\s*sub\s*\{$""")
    private val cpanDeclaration = Regex(
        """^(requires|test_requires|author_requires|recommends|suggests|conflicts)\s+(['"])([^'"]+)\2(?:\s*(?:,|=>)\s*(['"])([^'"]+)\4)?\s*;$""",
    )

    private data class CpanDecl(val section: String, val name: String, val exactVersion: String?)

    private fun checkCartonLock(project: File): Outcome {
        val manifestFile = File(project, "cpanfile")
        require(present(manifestFile)) { "cpanfile is required" }
        val declared = parseCpanfile(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseCartonLock(readText(File(project, "carton.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val lockVersion = locked.versions[dep.name]
            val status = when {
                dep.exactVersion == null -> Status.UNCHECKED
                dep.name in locked.conflicts -> error("Conflicting carton module versions")
                dep.name in locked.unversioned -> Status.UNCHECKED
                lockVersion == null -> Status.MISSING_FROM_LOCK
                lockVersion == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("carton", dep.section, dep.name, status)
        }.sortedWith(compareBy({ it.section }, { it.name }))
        return summary(
            "carton",
            rows,
            "Only requires, test_requires, and author_requires entries pinned as '== version' compare with the carton.lock provides version. " +
                "A provides entry with no version stays unchecked. Bare names, bare minimum versions, and range operators stay unchecked. " +
                "The perl requirement is ignored. Lock-only modules and full resolution are not compared. No carton command was executed.",
        )
    }

    private data class CartonLock(
        val versions: Map<String, String>,
        val conflicts: Set<String>,
        val unversioned: Set<String>,
    )

    private fun parseCartonLock(text: String): CartonLock {
        val root = JSONObject(text)
        require(root.optString("version") == "0.9") { "Unsupported carton.lock version" }
        val modules = root.getJSONObject("modules")
        require(modules.length() > 0) { "Empty carton.lock" }
        val versions = linkedMapOf<String, String>()
        val conflicts = mutableSetOf<String>()
        val unversioned = mutableSetOf<String>()
        val names = modules.keys()
        var count = 0
        while (names.hasNext()) {
            val dist = names.next()
            val module = modules.getJSONObject(dist)
            require(module.getString("name") == dist) { "carton.lock module name mismatch" }
            val provides = module.getJSONObject("provides")
            val packages = provides.keys()
            while (packages.hasNext()) {
                val name = packages.next()
                require(cpanModule.matches(name)) { "Unsupported carton.lock module name" }
                val info = provides.getJSONObject(name)
                if (!info.has("version") || info.isNull("version")) {
                    unversioned += name
                } else {
                    val version = info.get("version")
                    require(version is String && cpanVersion.matches(version)) { "Unsupported carton.lock module version" }
                    val previous = versions.putIfAbsent(name, version)
                    if (previous != null && previous != version) conflicts += name
                }
                if (++count > MAX_LOCK_ENTRIES) error("Too many carton.lock modules")
            }
        }
        unversioned.removeAll(versions.keys)
        return CartonLock(versions, conflicts, unversioned)
    }

    /** Compares exact cpanfile pins with module versions provided by cpanfile.snapshot. */
    private fun checkCpanfile(project: File): Outcome {
        val manifestFile = File(project, "cpanfile")
        val lockFile = File(project, "cpanfile.snapshot")
        require(!present(File(project, "carton.lock"))) { "cpanfile.snapshot and carton.lock are both present" }
        if (!present(manifestFile)) return Outcome(emptyList(), "cpanfile: no cpanfile present.")
        val declared = parseCpanfile(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseCpanSnapshot(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val lockVersion = locked.versions[dep.name]
            val status = when {
                dep.exactVersion == null -> Status.UNCHECKED
                dep.name in locked.conflicts -> error("Conflicting snapshot module versions")
                lockVersion == null -> Status.MISSING_FROM_LOCK
                lockVersion == "undef" -> error("Snapshot module version is undefined")
                lockVersion == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("cpanfile", dep.section, dep.name, status)
        }.sortedWith(compareBy({ it.section }, { it.name }))
        return summary(
            "cpanfile",
            rows,
                "Only requires, test_requires, and author_requires entries pinned as '== version' compare with the " +
                "cpanfile.snapshot provides version; bare names, bare minimum versions, and range operators stay unchecked. " +
                "The perl requirement is ignored. recommends, suggests, conflicts, lock-only modules, and full resolution are not compared. " +
                "No carton, cpanm, or package manager command was executed.",
        )
    }

    private fun parseCpanfile(text: String): List<CpanDecl> {
        val result = mutableListOf<CpanDecl>()
        val seen = mutableSetOf<String>()
        var depth = 0
        for (raw in text.lineSequence()) {
            val line = stripCpanComment(raw).trim()
            if (line.isEmpty() || line == "use strict;" || line == "use warnings;") continue
            if (cpanBlock.matches(line)) {
                require(depth == 0) { "Nested cpanfile block" }
                depth = 1
                continue
            }
            if (line == "};") {
                require(depth == 1) { "Unmatched cpanfile block end" }
                depth = 0
                continue
            }
            val match = cpanDeclaration.matchEntire(line) ?: error("Unsupported cpanfile line")
            val kind = match.groupValues[1]
            if (kind !in setOf("requires", "test_requires", "author_requires")) continue
            val name = match.groupValues[3]
            require(cpanModule.matches(name)) { "Unsupported cpanfile module name" }
            if (name == "perl") continue
            require(seen.add(name)) { "Duplicate cpanfile module" }
            val requirement = match.groupValues[5]
            val exact = when {
                requirement.isEmpty() -> null
                requirement.startsWith("==") -> {
                    val version = requirement.removePrefix("==").trim()
                    require(cpanVersion.matches(version)) { "Unsupported cpanfile exact version" }
                    version
                }
                else -> {
                    require(cpanVersion.matches(requirement) || cpanRange.matches(requirement)) { "Unsupported cpanfile version" }
                    null
                }
            }
            result += CpanDecl(kind, name, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many cpanfile dependencies" }
        }
        require(depth == 0) { "Unterminated cpanfile block" }
        return result
    }

    private data class CpanSnapshot(val versions: Map<String, String>, val conflicts: Set<String>)

    private fun parseCpanSnapshot(text: String): CpanSnapshot {
        val lines = text.lineSequence().toList()
        require(lines.isNotEmpty() && lines[0] == "# carton snapshot format: version 1.0") { "Unsupported cpanfile.snapshot header" }
        require(lines.getOrNull(1) == "DISTRIBUTIONS") { "Missing cpanfile.snapshot distributions" }
        val result = linkedMapOf<String, String>()
        val conflicts = mutableSetOf<String>()
        var section: String? = null
        var sawDistribution = false
        for (line in lines.drop(2)) {
            if (line.isEmpty()) continue
            when {
                line.startsWith("  ") && !line.startsWith("    ") -> {
                    require(line.trim() == line.removePrefix("  ") && line.none { it == ':' }) { "Unsupported snapshot distribution" }
                    sawDistribution = true
                    section = null
                }
                line.startsWith("    ") && !line.startsWith("      ") && line.trim().endsWith(":") -> {
                    require(sawDistribution) { "Snapshot section before a distribution" }
                    section = line.trim()
                }
                line.startsWith("      ") && section == "provides:" -> {
                    val split = line.trim().lastIndexOf(' ')
                    require(split > 0) { "Malformed snapshot provides entry" }
                    val name = line.trim().substring(0, split)
                    val version = line.trim().substring(split + 1)
                    require(cpanModule.matches(name)) { "Unsupported snapshot module name" }
                    require(version == "undef" || cpanVersion.matches(version)) { "Unsupported snapshot module version" }
                    val previous = result.putIfAbsent(name, version)
                    if (previous != null && previous != version) conflicts += name
                    require(result.size <= MAX_LOCK_ENTRIES) { "Too many cpanfile.snapshot modules" }
                }
                line.startsWith("      ") -> require(sawDistribution && section != null) { "Snapshot entry outside a section" }
                line.startsWith("    ") -> require(sawDistribution) { "Snapshot field before a distribution" }
                else -> error("Unsupported cpanfile.snapshot line")
            }
        }
        require(sawDistribution) { "Empty cpanfile.snapshot" }
        return CpanSnapshot(result, conflicts)
    }

    private fun stripCpanComment(line: String): String {
        var quote: Char? = null
        for (index in line.indices) {
            val char = line[index]
            if (quote == null && (char == '\'' || char == '"')) quote = char
            else if (char == quote) quote = null
            if (char == '#' && quote == null) return line.substring(0, index)
        }
        require(quote == null) { "Unterminated cpanfile string" }
        return line
    }

    private val brewName = Regex("""[A-Za-z0-9][A-Za-z0-9@+._/-]{0,127}""")
    private val brewVersion = Regex("""[A-Za-z0-9][A-Za-z0-9._+-]{0,127}""")
    private val brewEntry = Regex("""^(brew|cask)\s+(['"])([^'"]+)\2(?:\s*,\s*version:\s*(['"])([^'"]+)\4)?$""")
    private val brewTap = Regex("""^tap\s+(['"])([^'"]+)\1(?:\s*,\s*trusted:\s*(?:true|false))?$""")

    private data class BrewDecl(val section: String, val name: String, val exactVersion: String?)

    /** Compares root Brewfile brew, cask, and tap entries with Brewfile.lock.json. */
    private fun checkBrewfile(project: File): Outcome {
        val manifestFile = File(project, "Brewfile")
        val lockFile = File(project, "Brewfile.lock.json")
        if (!present(manifestFile)) return Outcome(emptyList(), "Homebrew: no Brewfile present.")
        val declared = parseBrewfile(readText(manifestFile, MANIFEST_BYTES))
        val lockText = readText(lockFile, LOCK_BYTES)
        assertJsonUniqueObjectKeys(lockText)
        val locked = parseBrewLock(JSONObject(lockText))
        val rows = declared.map { dep ->
            val section = locked[dep.section].orEmpty()
            val lockVersion = section[dep.name]
            val status = when {
                dep.name !in section -> Status.MISSING_FROM_LOCK
                dep.exactVersion == null -> Status.UNCHECKED
                lockVersion == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("Homebrew", dep.section, dep.name, status)
        }.sortedWith(compareBy({ it.section }, { it.name }))
        return summary(
            "Homebrew",
            rows,
            "Brewfile brew and cask names compare with Brewfile.lock.json entries. " +
                "A version: pin compares with the locked version; an unpinned name stays unchecked when the lock contains it. " +
                "Tap names compare after Homebrew homebrew- prefix normalization, and a present tap stays unchecked because the lock records a revision. " +
                "mas, vscode, whalebrew, lock-only entries, bottle checksums, and full resolution are not compared. " +
                "No brew or package manager command was executed.",
        )
    }

    private fun parseBrewfile(text: String): List<BrewDecl> {
        val result = mutableListOf<BrewDecl>()
        val seen = mutableSetOf<String>()
        for (raw in text.lineSequence()) {
            val line = stripCpanComment(raw).trim()
            if (line.isEmpty()) continue
            val tap = brewTap.matchEntire(line)
            if (tap != null) {
                val name = normalizeBrewTap(tap.groupValues[2])
                require(seen.add("tap:$name")) { "Duplicate Brewfile tap" }
                result += BrewDecl("tap", name, null)
                require(result.size <= MAX_DECLARATIONS) { "Too many Brewfile entries" }
                continue
            }
            val entry = brewEntry.matchEntire(line) ?: error("Unsupported Brewfile line")
            val section = entry.groupValues[1]
            val name = entry.groupValues[3]
            require(brewName.matches(name)) { "Unsupported Brewfile name" }
            require(seen.add("$section:$name")) { "Duplicate Brewfile entry" }
            val version = entry.groupValues[5].ifEmpty { null }
            if (version != null) require(brewVersion.matches(version)) { "Unsupported Brewfile version" }
            result += BrewDecl(section, name, version)
            require(result.size <= MAX_DECLARATIONS) { "Too many Brewfile entries" }
        }
        return result
    }

    private fun parseBrewLock(root: JSONObject): Map<String, Map<String, String?>> {
        val entries = root.getJSONObject("entries")
        val result = mutableMapOf<String, Map<String, String?>>()
        for (section in listOf("brew", "cask", "tap")) {
            if (!entries.has(section)) {
                result[section] = emptyMap()
                continue
            }
            val group = entries.getJSONObject(section)
            require(group.length() <= MAX_LOCK_ENTRIES) { "Too many Brewfile.lock.json entries" }
            val values = linkedMapOf<String, String?>()
            val names = group.keys()
            while (names.hasNext()) {
                val rawName = names.next()
                val name = if (section == "tap") normalizeBrewTap(rawName) else rawName
                require(brewName.matches(name)) { "Unsupported Brewfile.lock.json name" }
                val entry = group.get(rawName)
                require(entry is JSONObject) { "Unsupported Brewfile.lock.json entry" }
                val version = if (section == "tap") {
                    require(entry.has("revision") && entry.get("revision") is String) { "Missing Brewfile.lock.json tap revision" }
                    null
                } else {
                    val locked = entry.getString("version")
                    require(brewVersion.matches(locked)) { "Unsupported Brewfile.lock.json version" }
                    locked
                }
                require(values.put(name, version) == null) { "Duplicate Brewfile.lock.json name" }
            }
            result[section] = values
        }
        return result
    }

    private fun normalizeBrewTap(name: String): String {
        val parts = name.split('/')
        require(parts.size == 2 && parts.all { it.isNotEmpty() }) { "Unsupported Brewfile tap" }
        val repo = parts[1].removePrefix("homebrew-")
        require(repo.isNotEmpty()) { "Unsupported Brewfile tap" }
        val normalized = parts[0] + "/" + repo
        require(brewName.matches(normalized)) { "Unsupported Brewfile tap" }
        return normalized
    }

    /** Compares root environment.yml conda and pip declarations with conda-lock.yml. */
    private fun checkCondaLock(project: File): Outcome {
        val manifestFile = condaEnvironmentFile(project)
        val lockFile = File(project, "conda-lock.yml")
        if (manifestFile == null) return Outcome(emptyList(), "conda-lock: no environment.yml present.")
        val declared = parseCondaEnvironment(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseCondaLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val section = locked[dep.section].orEmpty()
            val entry = section[dep.name]
            if (dep.exactVersion != null && entry?.conflict == true) error("Conflicting conda-lock versions")
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.exactVersion == null -> Status.UNCHECKED
                entry.version == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("conda-lock", dep.section, dep.name, status)
        }.sortedWith(compareBy({ it.section }, { it.name }))
        return summary(
            "conda-lock",
            rows,
            "environment.yml conda and pip names compare with conda-lock.yml package versions. " +
                "An == pin compares with the locked version; a bare name, a conda = pin, and a range stay unchecked when the lock contains the package. " +
                "Pip names compare after PEP 503 normalization. " +
                "Channels, platforms, hashes, lock-only packages, and full resolution are not compared. " +
                "No conda, conda-lock, or package manager command was executed.",
        )
    }

    private fun condaEnvironmentFile(project: File): File? {
        val yml = File(project, "environment.yml")
        val yaml = File(project, "environment.yaml")
        val hasYml = present(yml)
        val hasYaml = present(yaml)
        require(!(hasYml && hasYaml)) { "Both environment.yml and environment.yaml are present" }
        return when {
            hasYml -> yml
            hasYaml -> yaml
            else -> null
        }
    }

    private fun parseCondaEnvironment(text: String): List<CondaDecl> {
        val result = mutableListOf<CondaDecl>()
        val seen = mutableSetOf<String>()
        var section: String? = null
        var pipIndent: Int? = null
        var sawDependencies = false
        for (raw in text.lineSequence()) {
            require(!raw.contains('\t')) { "Unsupported environment.yml indentation" }
            val line = stripYamlComment(raw)
            if (line.isBlank()) continue
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) line.length else it }
            val trimmed = line.trim()
            if (indent == 0) {
                pipIndent = null
                val key = trimmed.substringBefore(':').trim()
                require(trimmed.contains(':')) { "Unsupported environment.yml line" }
                require(key in condaEnvironmentKeys) { "Unsupported environment.yml key" }
                section = if (key == "dependencies") "dependencies" else key
                if (key == "dependencies") {
                    require(!sawDependencies) { "Duplicate environment.yml dependencies" }
                    sawDependencies = true
                    require(trimmed == "dependencies:") { "Unsupported environment.yml dependencies" }
                }
                continue
            }
            require(section != null) { "Unsupported environment.yml line" }
            if (section != "dependencies") continue
            if (pipIndent != null && indent > pipIndent!!) {
                require(trimmed.startsWith("- ")) { "Unsupported environment.yml pip entry" }
                addCondaDecl(result, seen, "pip", trimmed.removePrefix("- ").trim())
                continue
            }
            pipIndent = null
            require(trimmed.startsWith("- ")) { "Unsupported environment.yml dependency" }
            val item = trimmed.removePrefix("- ").trim()
            if (item == "pip:") {
                pipIndent = indent
                continue
            }
            addCondaDecl(result, seen, "conda", item)
        }
        require(sawDependencies) { "environment.yml has no dependencies" }
        require(pipIndent == null || result.any { it.section == "pip" }) { "environment.yml pip section is empty" }
        return result
    }

    private fun addCondaDecl(result: MutableList<CondaDecl>, seen: MutableSet<String>, section: String, raw: String) {
        val spec = unquoteYaml(raw)
        val parsed = parseCondaSpec(spec, section)
        require(seen.add("$section:${parsed.name}")) { "Duplicate environment.yml dependency" }
        result += parsed
        require(result.size <= MAX_DECLARATIONS) { "Too many environment.yml dependencies" }
    }

    private fun parseCondaSpec(raw: String, section: String): CondaDecl {
        val separator = raw.indexOf("::")
        val body = if (separator < 0) raw.trim() else {
            require(condaChannel.matches(raw.substring(0, separator))) { "Unsupported environment.yml channel" }
            raw.substring(separator + 2).trim()
        }
        require(body.isNotEmpty()) { "Unsupported environment.yml dependency" }
        val nameEnd = body.indexOfFirst { it == '=' || it == '<' || it == '>' || it == '!' || it == '~' || it.isWhitespace() }
        val rawName = if (nameEnd < 0) body else body.substring(0, nameEnd)
        require(condaName.matches(rawName)) { "Unsupported environment.yml package name" }
        val name = normalizeCondaName(rawName, section)
        if (nameEnd < 0) return CondaDecl(section, name, null)
        val rest = body.substring(nameEnd).trim()
        if (rest.startsWith("==")) {
            val version = rest.removePrefix("==").trim()
            require(condaVersion.matches(version)) { "Unsupported environment.yml exact version" }
            return CondaDecl(section, name, version)
        }
        require(rest.isNotEmpty()) { "Unsupported environment.yml dependency" }
        return CondaDecl(section, name, null)
    }

    private fun parseCondaLock(text: String): Map<String, Map<String, CondaLockEntry>> {
        val versions = mutableMapOf("conda" to linkedMapOf<String, String>(), "pip" to linkedMapOf<String, String>())
        val conflicts = mutableMapOf("conda" to mutableSetOf<String>(), "pip" to mutableSetOf<String>())
        val seenPlatform = mutableSetOf<String>()
        var inPackage = false
        var sawPackage = false
        var sawVersion = false
        var current: MutableMap<String, String>? = null
        var entries = 0
        fun finish() {
            val item = current ?: return
            val name = item["name"] ?: error("conda-lock package is missing a name")
            val version = item["version"] ?: error("conda-lock package is missing a version")
            val manager = item["manager"] ?: error("conda-lock package is missing a manager")
            val platform = item["platform"] ?: error("conda-lock package is missing a platform")
            require(manager == "conda" || manager == "pip") { "Unsupported conda-lock manager" }
            require(condaName.matches(name)) { "Unsupported conda-lock package name" }
            require(condaVersion.matches(version)) { "Unsupported conda-lock version" }
            require(condaPlatform.matches(platform)) { "Unsupported conda-lock platform" }
            val normalized = normalizeCondaName(name, manager)
            require(seenPlatform.add("$manager:$normalized:$platform")) { "Duplicate conda-lock package" }
            val previous = versions.getValue(manager).put(normalized, version)
            if (previous != null && previous != version) conflicts.getValue(manager) += normalized
            entries++
            require(entries <= MAX_LOCK_ENTRIES) { "Too many conda-lock packages" }
            current = null
        }
        for (raw in text.lineSequence()) {
            require(!raw.contains('\t')) { "Unsupported conda-lock indentation" }
            val line = stripYamlComment(raw)
            if (line.isBlank()) continue
            if (!line.startsWith(" ") && !line.startsWith("-")) {
                finish()
                inPackage = false
                val key = line.substringBefore(':').trim()
                require(line.contains(':')) { "Unsupported conda-lock line" }
                when (key) {
                    "metadata" -> require(line.trim() == "metadata:") { "Unsupported conda-lock metadata" }
                    "package" -> {
                        require(!sawPackage) { "Duplicate conda-lock package section" }
                        require(line.trim() == "package:") { "Unsupported conda-lock package section" }
                        sawPackage = true
                        inPackage = true
                    }
                    "version" -> {
                        require(!sawVersion) { "Duplicate conda-lock version" }
                        require(yamlScalarValue(line.substringAfter(':').trim()) == "1") { "Unsupported conda-lock version" }
                        sawVersion = true
                    }
                    else -> error("Unsupported conda-lock key")
                }
                continue
            }
            if (!inPackage) continue
            if (line.startsWith("- ")) {
                finish()
                current = linkedMapOf()
                readCondaLockField(current!!, line.removePrefix("- ").trim())
                continue
            }
            require(line.startsWith("  ") && !line.startsWith("   ") || line.startsWith("    ")) { "Unsupported conda-lock indentation" }
            if (line.startsWith("  ") && !line.startsWith("   ")) {
                val item = current ?: error("conda-lock field outside a package")
                readCondaLockField(item, line.trim())
            }
        }
        finish()
        require(sawPackage && sawVersion) { "conda-lock.yml is missing package or version" }
        return versions.mapValues { (manager, values) ->
            values.mapValues { (name, version) -> CondaLockEntry(version, name in conflicts.getValue(manager)) }
        }
    }

    private fun readCondaLockField(item: MutableMap<String, String>, field: String) {
        if (field.isEmpty() || !field.contains(':')) return
        val key = field.substringBefore(':').trim()
        if (key !in condaLockFields) return
        require(item.put(key, yamlScalarValue(field.substringAfter(':').trim())) == null) { "Duplicate conda-lock field" }
    }

    private fun normalizeCondaName(name: String, section: String): String {
        val lowered = name.lowercase()
        return if (section == "pip") lowered.replace(pepNormalize, "-") else lowered
    }

    private fun unquoteYaml(raw: String): String {
        val value = raw.trim()
        if ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith('\'') && value.endsWith('\''))) {
            return yamlScalarValue(value)
        }
        require(!value.contains('#') && value.isNotEmpty()) { "Unsupported environment.yml dependency" }
        return value
    }

    private fun stripYamlComment(line: String): String {
        var quote: Char? = null
        for (index in line.indices) {
            val char = line[index]
            if (quote == null && (char == '\'' || char == '"')) quote = char
            else if (char == quote) quote = null
            if (char == '#' && quote == null) return line.substring(0, index)
        }
        require(quote == null) { "Unterminated environment string" }
        return line
    }

    private val condaEnvironmentKeys = setOf("name", "channels", "dependencies", "platform", "variables", "prefix")
    private val condaLockFields = setOf("name", "version", "manager", "platform")
    private val condaChannel = Regex("""[A-Za-z0-9][A-Za-z0-9._/-]{0,127}""")
    private val condaName = Regex("""[A-Za-z0-9_][A-Za-z0-9._-]{0,127}""")
    private val condaVersion = Regex("""[A-Za-z0-9][A-Za-z0-9._+!-]{0,127}""")
    private val condaPlatform = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,63}""")
    private data class CondaDecl(val section: String, val name: String, val exactVersion: String?)
    private data class CondaLockEntry(val version: String, val conflict: Boolean)

    /** Compares root flake.nix input declarations with flake.lock root inputs. */
    private fun checkFlakeLock(project: File): Outcome {
        val manifestFile = File(project, "flake.nix")
        val lockFile = File(project, "flake.lock")
        if (!present(manifestFile)) return Outcome(emptyList(), "flake.lock: no flake.nix present.")
        val declared = parseFlakeInputs(readText(manifestFile, MANIFEST_BYTES))
        val lockText = readText(lockFile, LOCK_BYTES)
        assertJsonUniqueObjectKeys(lockText)
        val locked = parseFlakeLock(JSONObject(lockText))
        val rows = declared.map { input ->
            val node = locked[input.name]
            val status = when {
                node == null -> Status.MISSING_FROM_LOCK
                input.exactRev == null -> Status.UNCHECKED
                node == input.exactRev -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("flake.lock", "inputs", input.name, status)
        }.sortedBy { it.name }
        return summary(
            "flake.lock",
            rows,
            "flake.nix input names compare with flake.lock root inputs. " +
                "A URL that pins a 40-character revision compares with the locked revision; an input without that pin stays unchecked when the lock contains it. " +
                "Follows overrides, transitive nodes, nar hashes, and full resolution are not compared. " +
                "No nix or package manager command was executed.",
        )
    }

    private fun parseFlakeInputs(text: String): List<FlakeInput> {
        val result = mutableListOf<FlakeInput>()
        val seen = mutableSetOf<String>()
        var inAttrset = false
        var blockName: String? = null
        var blockUrl: String? = null
        var sawOutputs = false
        fun finishBlock() {
            val name = blockName ?: return
            val url = blockUrl ?: error("flake.nix input is missing a url")
            addFlakeInput(result, seen, name, url)
            blockName = null
            blockUrl = null
        }
        for (raw in text.lineSequence()) {
            val line = stripNixComment(raw).trim()
            if (line.isEmpty()) continue
            if (line.startsWith("outputs")) {
                finishBlock()
                require(!inAttrset) { "flake.nix inputs block is incomplete" }
                sawOutputs = true
                break
            }
            if (blockName != null) {
                if (line == "};" || line == "}") {
                    finishBlock()
                    continue
                }
                val url = flakeBlockUrl.matchEntire(line)
                if (url != null) {
                    require(blockUrl == null) { "Duplicate flake.nix input url" }
                    blockUrl = url.groupValues[1]
                    continue
                }
                require(flakeBlockFlag.matches(line)) { "Unsupported flake.nix input block" }
                continue
            }
            if (line == "inputs = {" || line == "inputs={") {
                require(!inAttrset) { "Duplicate flake.nix inputs block" }
                inAttrset = true
                continue
            }
            if (inAttrset && (line == "};" || line == "}")) {
                inAttrset = false
                continue
            }
            val dottedUrl = flakeDottedUrl.matchEntire(line)
            if (dottedUrl != null) {
                require(!inAttrset) { "Unsupported flake.nix input declaration" }
                addFlakeInput(result, seen, dottedUrl.groupValues[1], dottedUrl.groupValues[2])
                continue
            }
            val dottedBlock = flakeDottedBlock.matchEntire(line)
            if (dottedBlock != null) {
                require(!inAttrset) { "Unsupported flake.nix input declaration" }
                blockName = dottedBlock.groupValues[1]
                continue
            }
            val follows = flakeFollows.matchEntire(line)
            if (follows != null) {
                require(!inAttrset) { "Unsupported flake.nix follows declaration" }
                continue
            }
            if (inAttrset) {
                val attrUrl = flakeAttrUrl.matchEntire(line)
                if (attrUrl != null) {
                    addFlakeInput(result, seen, attrUrl.groupValues[1], attrUrl.groupValues[2])
                    continue
                }
                val attrBlock = flakeAttrBlock.matchEntire(line)
                if (attrBlock != null) {
                    blockName = attrBlock.groupValues[1]
                    continue
                }
                require(flakeAttrFollows.matches(line)) { "Unsupported flake.nix input declaration" }
                continue
            }
            require(!line.startsWith("inputs")) { "Unsupported flake.nix input declaration" }
        }
        finishBlock()
        require(!inAttrset) { "flake.nix inputs block is incomplete" }
        require(result.isNotEmpty() || !Regex("""inputs\s*(\.|=\s*\{)""").containsMatchIn(text)) {
            "flake.nix has no supported input declarations"
        }
        return result
    }

    private fun addFlakeInput(result: MutableList<FlakeInput>, seen: MutableSet<String>, name: String, url: String) {
        require(flakeName.matches(name)) { "Unsupported flake.nix input name" }
        require(url.isNotEmpty() && url.length <= 512 && url.none { it.isISOControl() }) { "Unsupported flake.nix input url" }
        require(seen.add(name)) { "Duplicate flake.nix input" }
        result += FlakeInput(name, flakePinnedRev(url))
        require(result.size <= MAX_DECLARATIONS) { "Too many flake.nix inputs" }
    }

    private fun flakePinnedRev(url: String): String? {
        val query = Regex("""(?:[?&]rev=)([0-9a-f]{40})(?:&|$)""").find(url)
        if (query != null) return query.groupValues[1]
        val github = Regex("""^github:[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/([0-9a-f]{40})$""").matchEntire(url)
        return github?.groupValues?.get(1)
    }

    private fun parseFlakeLock(root: JSONObject): Map<String, String?> {
        val version = root.getInt("version")
        require(version in 5..7) { "Unsupported flake.lock version" }
        val rootName = root.optString("root", "root")
        require(flakeName.matches(rootName)) { "Unsupported flake.lock root" }
        val nodes = root.getJSONObject("nodes")
        require(nodes.length() <= MAX_LOCK_ENTRIES) { "Too many flake.lock nodes" }
        val rootNode = nodes.getJSONObject(rootName)
        val inputs = rootNode.optJSONObject("inputs") ?: JSONObject()
        val result = linkedMapOf<String, String?>()
        val names = inputs.keys()
        while (names.hasNext()) {
            val name = names.next()
            require(flakeName.matches(name)) { "Unsupported flake.lock input name" }
            val target = inputs.get(name)
            val nodeName = when (target) {
                is String -> target
                is JSONArray -> {
                    require(target.length() > 0) { "Unsupported flake.lock follows" }
                    target.getString(target.length() - 1)
                }
                else -> error("Unsupported flake.lock input")
            }
            require(flakeName.matches(nodeName) || nodeName.isEmpty()) { "Unsupported flake.lock node" }
            val rev = if (nodeName.isEmpty() || !nodes.has(nodeName)) null else {
                val locked = nodes.getJSONObject(nodeName).optJSONObject("locked")
                locked?.optString("rev")?.takeIf { it.isNotEmpty() }
            }
            require(result.put(name, rev) == null) { "Duplicate flake.lock input" }
        }
        return result
    }

    private fun stripNixComment(line: String): String {
        var quote = false
        for (index in line.indices) {
            val char = line[index]
            if (char == '"' && (index == 0 || line[index - 1] != '\\')) quote = !quote
            if (!quote && char == '#') return line.substring(0, index)
            if (!quote && index + 1 < line.length && char == '/' && line[index + 1] == '*') {
                error("Unsupported flake.nix block comment")
            }
        }
        require(!quote) { "Unterminated flake.nix string" }
        return line
    }

    private val flakeName = Regex("""[A-Za-z_][A-Za-z0-9_-]{0,127}""")
    private val flakeDottedUrl = Regex("""^inputs\.([A-Za-z_][A-Za-z0-9_-]*)\.url\s*=\s*"([^"]+)"\s*;$""")
    private val flakeDottedBlock = Regex("""^inputs\.([A-Za-z_][A-Za-z0-9_-]*)\s*=\s*\{$""")
    private val flakeFollows = Regex("""^inputs\.[A-Za-z_][A-Za-z0-9_-]*\.inputs\.[A-Za-z_][A-Za-z0-9_-]*\.follows\s*=\s*"[^"]*"\s*;$""")
    private val flakeAttrUrl = Regex("""^([A-Za-z_][A-Za-z0-9_-]*)\.url\s*=\s*"([^"]+)"\s*;$""")
    private val flakeAttrBlock = Regex("""^([A-Za-z_][A-Za-z0-9_-]*)\s*=\s*\{$""")
    private val flakeAttrFollows = Regex("""^[A-Za-z_][A-Za-z0-9_-]*\.inputs\.[A-Za-z_][A-Za-z0-9_-]*\.follows\s*=\s*"[^"]*"\s*;$""")
    private val flakeBlockUrl = Regex("""^url\s*=\s*"([^"]+)"\s*;$""")
    private val flakeBlockFlag = Regex("""^flake\s*=\s*(?:true|false)\s*;$""")
    private data class FlakeInput(val name: String, val exactRev: String?)

    /** Compares root pixi.toml conda and PyPI declarations with pixi.lock package versions. */
    private fun checkPixiLock(project: File): Outcome {
        val manifestFile = File(project, "pixi.toml")
        val lockFile = File(project, "pixi.lock")
        if (!present(manifestFile)) return Outcome(emptyList(), "pixi: no pixi.toml present.")
        val declared = parsePixiManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parsePixiLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val section = locked[dep.section].orEmpty()
            val entry = section[dep.name]
            if (dep.exactVersion != null && entry?.conflict == true) error("Conflicting pixi.lock versions")
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.exactVersion == null -> Status.UNCHECKED
                entry.version == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("pixi", dep.section, dep.name, status)
        }.sortedWith(compareBy({ it.section }, { it.name }))
        return summary(
            "pixi",
            rows,
            "pixi.toml conda and PyPI names compare with pixi.lock package versions. " +
                "An == pin compares with the locked version; a bare version, range, or wildcard stays unchecked when the lock contains the package. " +
                "PyPI names compare after PEP 503 normalization. " +
                "Feature and target dependency tables are included. " +
                "Channels, platforms, hashes, lock-only packages, and full resolution are not compared. " +
                "No pixi or package manager command was executed.",
        )
    }

    private fun parsePixiManifest(text: String): List<PixiDecl> {
        val result = mutableListOf<PixiDecl>()
        val seen = mutableSetOf<String>()
        var section: String? = null
        var multiline = false
        for (raw in text.lineSequence()) {
            if (multiline) {
                if (raw.contains("\"\"\"")) multiline = false
                continue
            }
            val stripped = raw.trim()
            val triples = stripped.split("\"\"\"").size - 1
            if (triples % 2 == 1) {
                multiline = true
                if (!stripped.startsWith("\"\"\"")) {
                    // A dependency line cannot open a multiline string.
                    if (section != null) error("Unsupported pixi.toml dependency")
                }
                continue
            }
            if (triples > 0) {
                if (section != null) error("Unsupported pixi.toml dependency")
                continue
            }
            val line = stripTomlComment(raw).trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]") && !line.startsWith("[[")) {
                val table = line.substring(1, line.length - 1).trim().replace(Regex("\"[^\"]*\""), "").trim('.')
                val leaf = table.substringAfterLast('.')
                section = when (leaf) {
                    "dependencies", "build-dependencies", "host-dependencies", "run-dependencies" -> "conda"
                    "pypi-dependencies" -> "pypi"
                    else -> null
                }
                continue
            }
            if (section == null) continue
            val assignment = pixiAssignment.matchEntire(line) ?: error("Unsupported pixi.toml dependency")
            val rawName = assignment.groupValues[1].ifEmpty { assignment.groupValues[2] }
            require(pixiName.matches(rawName)) { "Unsupported pixi.toml package name" }
            val name = normalizePixiName(rawName, section)
            val exact = pixiExactVersion(assignment.groupValues[3], section)
            val key = "$section:$name"
            if (!seen.add(key)) {
                val previous = result.single { it.section == section && it.name == name }
                require(previous.exactVersion == exact) { "Conflicting pixi.toml dependency" }
                continue
            }
            result += PixiDecl(section, name, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many pixi.toml dependencies" }
        }
        return result
    }

    private fun pixiExactVersion(raw: String, section: String): String? {
        val value = raw.trim()
        val spec = when {
            value.startsWith('"') && value.endsWith('"') && value.length >= 2 -> value.substring(1, value.length - 1)
            value.startsWith("{") && value.endsWith("}") -> {
                val version = pixiInlineVersion.find(value) ?: return null
                version.groupValues[1]
            }
            else -> error("Unsupported pixi.toml dependency value")
        }
        val trimmed = spec.trim()
        if (!trimmed.startsWith("==")) return null
        val version = trimmed.removePrefix("==").trim()
        require(pixiVersion.matches(version)) { "Unsupported pixi.toml exact version" }
        return version
    }

    private fun parsePixiLock(text: String): Map<String, Map<String, PixiLockEntry>> {
        val versions = mutableMapOf("conda" to linkedMapOf<String, String>(), "pypi" to linkedMapOf<String, String>())
        val conflicts = mutableMapOf("conda" to mutableSetOf<String>(), "pypi" to mutableSetOf<String>())
        var sawVersion = false
        var inPackages = false
        var kind: String? = null
        var name: String? = null
        var version: String? = null
        var url: String? = null
        var entries = 0
        fun finish() {
            val currentKind = kind ?: return
            val resolved = when {
                name != null && version != null -> name!! to version!!
                currentKind == "conda" && url != null -> pixiCondaFromUrl(url!!)
                else -> error("pixi.lock package is missing a name or version")
            }
            require(pixiName.matches(resolved.first)) { "Unsupported pixi.lock package name" }
            require(pixiVersion.matches(resolved.second)) { "Unsupported pixi.lock version" }
            val normalized = normalizePixiName(resolved.first, currentKind)
            val previous = versions.getValue(currentKind).put(normalized, resolved.second)
            if (previous != null && previous != resolved.second) conflicts.getValue(currentKind) += normalized
            entries++
            require(entries <= MAX_LOCK_ENTRIES) { "Too many pixi.lock packages" }
            kind = null
            name = null
            version = null
            url = null
        }
        for (raw in text.lineSequence()) {
            require(!raw.contains('\t')) { "Unsupported pixi.lock indentation" }
            val line = raw.trimEnd()
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            if (!line.startsWith(" ") && !line.startsWith("-")) {
                finish()
                inPackages = false
                val key = line.substringBefore(':').trim()
                require(line.contains(':')) { "Unsupported pixi.lock line" }
                when (key) {
                    "version" -> {
                        require(!sawVersion) { "Duplicate pixi.lock version" }
                        val locked = yamlScalarValue(line.substringAfter(':').trim())
                        require(locked == "5" || locked == "6" || locked == "7") { "Unsupported pixi.lock version" }
                        sawVersion = true
                    }
                    "environments" -> require(line.trim() == "environments:") { "Unsupported pixi.lock environments" }
                    "platforms" -> require(line.trim() == "platforms:") { "Unsupported pixi.lock platforms" }
                    "packages" -> {
                        require(line.trim() == "packages:" || line.trim() == "packages: []") { "Unsupported pixi.lock packages" }
                        inPackages = line.trim() == "packages:"
                    }
                    else -> error("Unsupported pixi.lock key")
                }
                continue
            }
            if (!inPackages) continue
            val trimmed = line.trim()
            when {
                trimmed.startsWith("- kind:") -> {
                    finish()
                    kind = yamlScalarValue(trimmed.substringAfter(':').trim())
                    require(kind == "conda" || kind == "pypi") { "Unsupported pixi.lock package kind" }
                }
                trimmed.startsWith("- conda:") -> {
                    finish()
                    kind = "conda"
                    url = trimmed.substringAfter(':').trim()
                }
                trimmed.startsWith("- pypi:") -> {
                    finish()
                    kind = "pypi"
                    url = trimmed.substringAfter(':').trim()
                }
                trimmed.startsWith("name:") -> {
                    require(kind != null && name == null) { "Duplicate pixi.lock package name" }
                    name = yamlScalarValue(trimmed.substringAfter(':').trim())
                }
                trimmed.startsWith("version:") -> {
                    require(kind != null && version == null) { "Duplicate pixi.lock package version" }
                    version = yamlScalarValue(trimmed.substringAfter(':').trim())
                }
            }
        }
        finish()
        require(sawVersion) { "pixi.lock is missing a version" }
        return versions.mapValues { (section, values) ->
            values.mapValues { (pkg, locked) -> PixiLockEntry(locked, pkg in conflicts.getValue(section)) }
        }
    }

    private fun pixiCondaFromUrl(url: String): Pair<String, String> {
        val file = url.substringAfterLast('/')
        val base = when {
            file.endsWith(".conda") -> file.removeSuffix(".conda")
            file.endsWith(".tar.bz2") -> file.removeSuffix(".tar.bz2")
            else -> error("Unsupported pixi.lock conda URL")
        }
        val parts = base.split('-')
        require(parts.size >= 3) { "Unsupported pixi.lock conda URL" }
        val version = parts[parts.size - 2]
        val name = parts.dropLast(2).joinToString("-")
        return name to version
    }

    private fun normalizePixiName(name: String, section: String): String {
        val lowered = name.lowercase()
        return if (section == "pypi") lowered.replace(pepNormalize, "-") else lowered
    }

    private fun stripTomlComment(line: String): String {
        var quote: Char? = null
        for (index in line.indices) {
            val char = line[index]
            if (quote == null && (char == '"' || char == '\'')) quote = char
            else if (char == quote) quote = null
            if (char == '#' && quote == null) return line.substring(0, index)
        }
        require(quote == null) { "Unterminated pixi.toml string" }
        return line
    }

    private val pixiName = Regex("""[A-Za-z0-9_][A-Za-z0-9._-]{0,127}""")
    private val pixiVersion = Regex("""[A-Za-z0-9][A-Za-z0-9._+!-]{0,127}""")
    private val pixiAssignment = Regex("""^(?:([A-Za-z0-9_][A-Za-z0-9._-]*)|"([^"]+)")\s*=\s*(.+)$""")
    private val pixiInlineVersion = Regex("""(?:^|[,{]\s*)version\s*=\s*"([^"]+)"""")
    private data class PixiDecl(val section: String, val name: String, val exactVersion: String?)
    private data class PixiLockEntry(val version: String, val conflict: Boolean)

    /** Compares root requirements.in declarations with pip-compile requirements.txt pins. */
    private fun checkPipTools(project: File): Outcome {
        val manifestFile = File(project, "requirements.in")
        val lockFile = File(project, "requirements.txt")
        if (!present(lockFile)) return Outcome(emptyList(), "pip-tools: no requirements.txt present.")
        val declared = parseRequirementsIn(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseRequirementsTxt(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val entry = locked[dep.name]
            if (dep.exactVersion != null && entry?.conflict == true) error("Conflicting requirements.txt versions")
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.exactVersion == null -> Status.UNCHECKED
                entry.version == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("pip-tools", "requirements", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "pip-tools",
            rows,
            "requirements.in names compare with requirements.txt pins after PEP 503 normalization. " +
                "An == pin compares with the locked version; a bare name, range, wildcard, or marker stays unchecked when the lock contains the package. " +
                "Editable lines are ignored. Hashes, lock-only packages, and full resolution are not compared. " +
                "No pip, pip-compile, or package manager command was executed.",
        )
    }

    private fun parseRequirementsIn(text: String): List<PipToolsDecl> {
        val result = mutableListOf<PipToolsDecl>()
        val seen = mutableSetOf<String>()
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line.startsWith("-e ") || line.startsWith("--editable ") || line == "-e" || line == "--editable") continue
            require(!line.startsWith("-")) { "Unsupported requirements.in option" }
            val match = pipToolsRequirement.matchEntire(line) ?: error("Unsupported requirements.in line")
            val name = normalizePipToolsName(match.groupValues[1])
            require(seen.add(name)) { "Duplicate requirements.in package" }
            val rest = match.groupValues[2].trim()
            val marker = rest.substringAfter(';', missingDelimiterValue = "")
            val specifier = rest.substringBefore(';').trim()
            val exact = if (marker.isNotEmpty() || specifier.isEmpty()) {
                null
            } else {
                val pin = pipToolsExact.matchEntire(specifier)
                if (pin == null) {
                    require(pipToolsSpecifier.matches(specifier)) { "Unsupported requirements.in specifier" }
                    null
                } else {
                    val version = pin.groupValues[1]
                    require(pipToolsVersion.matches(version) && !version.contains('*')) { "Unsupported requirements.in exact version" }
                    version
                }
            }
            result += PipToolsDecl(name, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many requirements.in packages" }
        }
        return result
    }

    private fun parseRequirementsTxt(text: String): Map<String, PipToolsLockEntry> {
        val versions = linkedMapOf<String, String>()
        val conflicts = mutableSetOf<String>()
        var entries = 0
        var continued = false
        for (raw in text.lineSequence()) {
            val trimmed = raw.substringBefore('#').trim()
            if (trimmed.isEmpty()) continue
            if (continued && !trimmed.startsWith("--hash=")) continued = false
            if (continued) {
                if (trimmed.startsWith("--hash=")) {
                    continued = trimmed.endsWith("\\")
                    continue
                }
                error("Unsupported requirements.txt continuation")
            }
            if (trimmed.startsWith("-e ") || trimmed.startsWith("--editable ")) continue
            require(!trimmed.startsWith("-")) { "Unsupported requirements.txt option" }
            val line = trimmed.removeSuffix("\\").trim()
            continued = trimmed.endsWith("\\")
            val match = pipToolsLocked.matchEntire(line) ?: error("Unsupported requirements.txt line")
            val name = normalizePipToolsName(match.groupValues[1])
            val version = match.groupValues[2]
            require(pipToolsVersion.matches(version)) { "Unsupported requirements.txt version" }
            val previous = versions.put(name, version)
            if (previous != null && previous != version) conflicts += name
            entries++
            require(entries <= MAX_LOCK_ENTRIES) { "Too many requirements.txt packages" }
        }
        return versions.mapValues { (name, version) -> PipToolsLockEntry(version, name in conflicts) }
    }

    private fun normalizePipToolsName(name: String): String = name.lowercase().replace(pepNormalize, "-")

    private val pipToolsRequirement = Regex("""^([A-Za-z0-9][A-Za-z0-9._-]{0,213})(?:\[[A-Za-z0-9_,.\- ]+\])?\s*(.*)$""")
    private val pipToolsExact = Regex("""^==\s*([^\s;]+)$""")
    private val pipToolsSpecifier = Regex("""^(?:===|==|!=|<=|>=|<|>|~=)\s*[^\s;]+(?:\s*,\s*(?:===|==|!=|<=|>=|<|>|~=)\s*[^\s;]+)*$""")
    private val pipToolsLocked = Regex("""^([A-Za-z0-9][A-Za-z0-9._-]{0,213})(?:\[[A-Za-z0-9_,.\- ]+\])?==([^\s;\\]+)$""")
    private val pipToolsVersion = Regex("""[A-Za-z0-9][A-Za-z0-9._+!-]{0,127}""")
    private data class PipToolsDecl(val name: String, val exactVersion: String?)
    private data class PipToolsLockEntry(val version: String, val conflict: Boolean)

    private fun checkRequirementsLock(project: File): Outcome {
        val lockText = readText(File(project, "requirements.lock"), LOCK_BYTES)
        if (lockText.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } == "# generated by rye") {
            return checkRyeRequirementsLock(project, lockText)
        }
        val manifestFile = File(project, "requirements.txt")
        require(present(manifestFile)) { "requirements.txt is required" }
        val declared = parseRequirementsIn(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseRequirementsTxt(lockText)
        val rows = declared.map { dep ->
            val entry = locked[dep.name]
            if (dep.exactVersion != null && entry?.conflict == true) error("Conflicting requirements.lock versions")
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.exactVersion == null -> Status.UNCHECKED
                entry.version == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("requirements.lock", "requirements", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "requirements.lock",
            rows,
            "requirements.txt names compare with requirements.lock pins after PEP 503 normalization when requirements.in is absent. " +
                "An == pin compares with the locked version; a bare name, range, wildcard, or marker stays unchecked when the lock contains the package. " +
                "Hashes, lock-only packages, and full resolution are not compared. No pip or uv command was executed.",
        )
    }

    private fun checkRyeRequirementsLock(project: File, lockText: String): Outcome {
        require(!present(File(project, "requirements.txt"))) { "requirements.txt and a rye requirements.lock are both present" }
        val manifestFile = File(project, "pyproject.toml")
        require(present(manifestFile)) { "pyproject.toml is required" }
        val declared = parsePylockProjectDependencies(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseRequirementsTxt(lockText)
        val rows = declared.map { dep ->
            val key = normalizePipToolsName(dep.name)
            val entry = locked[key]
            if (dep.exactVersion != null && entry?.conflict == true) error("Conflicting requirements.lock versions")
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.exactVersion == null -> Status.UNCHECKED
                entry.version == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("rye", "project.dependencies", dep.name, status)
        }.sortedBy { it.name.lowercase() }
        return summary(
            "rye",
            rows,
            "pyproject.toml project dependencies compare with a rye requirements.lock after PEP 503 normalization. " +
                "An == pin compares with the locked version; a range, extra, marker, or bare name stays unchecked when the lock contains the package. " +
                "Dev dependencies, hashes, lock-only packages, and full resolution are not compared. No rye command was executed.",
        )
    }

    private fun checkXmakeLock(project: File): Outcome {
        val manifestFile = File(project, "xmake.lua")
        if (!present(manifestFile)) return Outcome(emptyList(), "xmake: no xmake.lua present.")
        val manifestText = readText(manifestFile, MANIFEST_BYTES)
        val declared = parseXmakeRequires(manifestText)
        if (declared.isEmpty() && manifestText.contains("includes(")) {
            return Outcome(
                emptyList(),
                "xmake: root xmake.lua uses includes(); nested xmake.lua files are not scanned for add_requires, so no rows were produced.",
            )
        }
        val locked = parseXmakeRequiresLock(readText(File(project, "xmake-requires.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val platformVersions = locked[dep.name]
            val status = when {
                platformVersions.isNullOrEmpty() -> Status.MISSING_FROM_LOCK
                dep.exactVersion == null -> Status.UNCHECKED
                else -> {
                    val versions = platformVersions.values.toSet()
                    when {
                        versions.size != 1 -> Status.UNCHECKED
                        versions.single() == dep.exactVersion -> Status.MATCH
                        else -> Status.DIFFERENT
                    }
                }
            }
            Row("xmake", "requires", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "xmake",
            rows,
            "Root xmake.lua add_requires declarations compare with xmake-requires.lock package versions. " +
                "An exact single-token version compares when every platform section that contains the package agrees on that version. " +
                "A bare name, range, options table, or nested includes without root add_requires stays unchecked or produces no rows. " +
                "Lock-only packages, nested xmake.lua files, hashes, and full resolution are not compared. No xmake command was executed.",
        )
    }

    private data class XmakeDecl(val name: String, val exactVersion: String?)

    private fun parseXmakeRequires(text: String): List<XmakeDecl> {
        val lines = text.lineSequence().toList()
        val result = mutableListOf<XmakeDecl>()
        val seen = mutableSetOf<String>()
        var index = 0
        while (index < lines.size) {
            var raw = lines[index]
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                index++
                continue
            }
            if (!trimmed.substringBefore("--").trim().startsWith("add_requires(")) {
                index++
                continue
            }
            val builder = StringBuilder()
            var parenDepth = 0
            var started = false
            while (index < lines.size) {
                val fragment = lines[index].substringBefore("--")
                for (char in fragment) {
                    if (char == '(') {
                        parenDepth++
                        started = true
                    } else if (char == ')') {
                        require(parenDepth > 0)
                        parenDepth--
                    }
                }
                builder.append(fragment)
                if (started && parenDepth == 0) break
                builder.append('\n')
                index++
            }
            require(started && parenDepth == 0) { "Unterminated add_requires call" }
            val call = builder.toString().trim()
            require(call.startsWith("add_requires(") && call.endsWith(")")) { "Unsupported add_requires call" }
            val body = call.substring("add_requires(".length, call.length - 1).trim()
            val pkg = readXmakeQuotedString(body) ?: error("Unsupported add_requires package")
            val afterPkg = body.substring(pkg.range.last + 1).trim()
            require(!afterPkg.startsWith("\"") && !afterPkg.startsWith("'")) { "Multiple add_requires packages" }
            if (afterPkg.isNotEmpty()) {
                require(afterPkg.startsWith(",")) { "Unsupported add_requires call" }
                val tableBody = afterPkg.substring(1).trim()
                require(tableBody.isEmpty() || tableBody.startsWith("{")) { "Unsupported add_requires call" }
                if (tableBody.isNotEmpty()) require(readXmakeBalancedBraces(tableBody, 0)?.second == tableBody.length) { "Unsupported add_requires table" }
            }
            val content = pkg.value.trim()
            require(content.isNotEmpty()) { "Empty add_requires package" }
            val nameMatch = xmakePackageName.matchAt(content, 0) ?: error("Unsupported xmake package name")
            val name = nameMatch.value
            val remainder = content.substring(name.length).trim()
            val exactVersion = xmakeExactDeclaredVersion(remainder)
            require(seen.add(name)) { "Duplicate xmake package declaration" }
            result += XmakeDecl(name, exactVersion)
            require(result.size <= MAX_DECLARATIONS) { "Too many xmake declarations" }
            index++
        }
        return result
    }

    private fun xmakeExactDeclaredVersion(remainder: String): String? {
        if (remainder.isEmpty()) return null
        if (remainder.any { it in "=><~^*" }) return null
        val token = remainder.substringBefore(' ').trim()
        require(token.isNotEmpty() && token == remainder) { "Unsupported xmake version constraint" }
        require(xmakeVersionToken.matches(token)) { "Unsupported xmake version" }
        // xmake wildcards such as "3.x" are not exact pins.
        if (token.split('.', '-', '+').any { it.equals("x", ignoreCase = true) }) return null
        return token
    }

    private data class XmakeQuoted(val value: String, val range: IntRange)

    private fun readXmakeQuotedString(body: String): XmakeQuoted? {
        if (body.isEmpty()) return null
        val quote = body[0]
        if (quote != '"' && quote != '\'') return null
        var index = 1
        while (index < body.length) {
            val char = body[index]
            if (char == '\\') error("Unsupported escape in add_requires string")
            if (char == quote) return XmakeQuoted(body.substring(1, index), 0..index)
            index++
        }
        error("Unterminated add_requires string")
    }

    private fun readXmakeBalancedBraces(text: String, start: Int): Pair<Int, Int>? {
        if (start >= text.length || text[start] != '{') return null
        var depth = 0
        var index = start
        while (index < text.length) {
            when (text[index]) {
                '{', '}' -> {
                    if (text[index] == '{') depth++
                    else depth--
                    if (depth == 0) return start to (index + 1)
                }
            }
            index++
        }
        return null
    }

    private fun parseXmakeRequiresLock(text: String): Map<String, Map<String, String>> {
        val parser = XmakeRequiresLockParser(text)
        return parser.parse()
    }

    private class XmakeRequiresLockParser(private val text: String) {
        private var index = 0
        private var lockEntries = 0

        fun parse(): Map<String, Map<String, String>> {
            skipWsAndComments()
            require(index < text.length && text[index] == '{') { "Unsupported xmake-requires.lock" }
            index++
            skipWsAndComments()
            var metaOk = false
            val result = linkedMapOf<String, MutableMap<String, String>>()
            while (true) {
                skipWsAndComments()
                if (index < text.length && text[index] == '}') {
                    index++
                    break
                }
                val key = readTableKey() ?: error("Unsupported xmake-requires.lock key")
                skipWsAndComments()
                require(index < text.length && text[index] == '=') { "Unsupported xmake-requires.lock entry" }
                index++
                skipWsAndComments()
                require(index < text.length && text[index] == '{') { "Unsupported xmake-requires.lock value" }
                if (key == "__meta__") {
                    metaOk = parseMetaTable()
                } else {
                    parsePlatformTable(key, result)
                }
                skipWsAndComments()
                if (index < text.length && text[index] == ',') index++
            }
            skipWsAndComments()
            require(index == text.length && metaOk) { "Unsupported xmake-requires.lock meta" }
            return result.mapValues { it.value.toMap() }
        }

        private fun parseMetaTable(): Boolean {
            index++
            var version: String? = null
            while (true) {
                skipWsAndComments()
                if (index < text.length && text[index] == '}') {
                    index++
                    return version == "1.0"
                }
                val field = readBareKey() ?: return false
                skipWsAndComments()
                require(index < text.length && text[index] == '=')
                index++
                skipWsAndComments()
                val value = readQuotedString() ?: return false
                if (field == "version") {
                    require(version == null)
                    version = value
                }
                skipWsAndComments()
                if (index < text.length && text[index] == ',') index++
            }
        }

        private fun parsePlatformTable(platform: String, result: MutableMap<String, MutableMap<String, String>>) {
            index++
            while (true) {
                skipWsAndComments()
                if (index < text.length && text[index] == '}') {
                    index++
                    return
                }
                val key = readTableKey() ?: error("Unsupported xmake-requires.lock package key")
                val packageName = xmakeLockPackageName(key)
                skipWsAndComments()
                require(index < text.length && text[index] == '=')
                index++
                skipWsAndComments()
                require(index < text.length && text[index] == '{')
                val version = parsePackageTable()
                lockEntries++
                require(lockEntries <= MAX_LOCK_ENTRIES) { "Too many xmake lock entries" }
                val versions = result.getOrPut(packageName) { linkedMapOf() }
                val previous = versions.put(platform, version)
                if (previous != null && previous != version) error("Conflicting xmake lock versions")
                skipWsAndComments()
                if (index < text.length && text[index] == ',') index++
            }
        }

        private fun parsePackageTable(): String {
            index++
            var version: String? = null
            while (true) {
                skipWsAndComments()
                if (index < text.length && text[index] == '}') {
                    index++
                    return version ?: error("xmake lock package missing version")
                }
                val field = readBareKey() ?: error("Unsupported xmake lock field")
                skipWsAndComments()
                require(index < text.length && text[index] == '=')
                index++
                skipWsAndComments()
                if (index < text.length && text[index] == '{') {
                    skipNestedTable()
                } else {
                    val value = readQuotedString() ?: error("Unsupported xmake lock field value")
                    if (field == "version") {
                        require(version == null)
                        require(xmakeVersionToken.matches(value))
                        version = value
                    }
                }
                skipWsAndComments()
                if (index < text.length && text[index] == ',') index++
            }
        }

        private fun skipNestedTable() {
            require(text[index] == '{')
            var depth = 0
            var quote: Char? = null
            while (index < text.length) {
                val char = text[index]
                if (quote != null) {
                    require(char != '\\') { "Unsupported escape in xmake lock string" }
                    if (char == quote) quote = null
                } else when (char) {
                    '"', '\'' -> quote = char
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            index++
                            return
                        }
                    }
                }
                index++
            }
            error("Unterminated xmake lock table")
        }

        private fun readTableKey(): String? {
            skipWsAndComments()
            if (index >= text.length) return null
            return when (text[index]) {
                '"' -> readBracketedStringKey()
                '[' -> {
                    index++
                    skipWsAndComments()
                    val key = readQuotedString() ?: return null
                    skipWsAndComments()
                    require(index < text.length && text[index] == ']') { "Unsupported xmake lock key" }
                    index++
                    key
                }
                else -> readBareKey()
            }
        }

        private fun readBracketedStringKey(): String? {
            val value = readQuotedString() ?: return null
            return value
        }

        private fun readBareKey(): String? {
            skipWsAndComments()
            val start = index
            while (index < text.length && (text[index].isLetterOrDigit() || text[index] == '_' || text[index] == '-')) index++
            if (start == index) return null
            return text.substring(start, index)
        }

        private fun readQuotedString(): String? {
            skipWsAndComments()
            if (index >= text.length) return null
            val quote = text[index]
            if (quote != '"' && quote != '\'') return null
            index++
            val start = index
            while (index < text.length) {
                if (text[index] == '\\') error("Unsupported escape in xmake lock string")
                if (text[index] == quote) {
                    val value = text.substring(start, index)
                    index++
                    return value
                }
                index++
            }
            error("Unterminated xmake lock string")
        }

        private fun skipWsAndComments() {
            while (index < text.length) {
                val char = text[index]
                if (char.isWhitespace()) {
                    index++
                    continue
                }
                if (char == '-' && index + 1 < text.length && text[index + 1] == '-') {
                    index += 2
                    while (index < text.length && text[index] != '\n' && text[index] != '\r') index++
                    continue
                }
                break
            }
        }
    }

    private fun xmakeLockPackageName(key: String): String {
        val body = key.substringBefore('#').trim()
        val match = xmakePackageName.matchAt(body, 0) ?: error("Unsupported xmake lock package key")
        return match.value
    }

    private val xmakePackageName = Regex("""[A-Za-z0-9][A-Za-z0-9+_.-]{0,127}""")
    private val xmakeVersionToken = Regex("""[A-Za-z0-9][A-Za-z0-9.+_:-]{0,127}""")

    private val luarocksName = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,127}""")
    private val luarocksVersion = Regex("""[A-Za-z0-9][A-Za-z0-9._+-]{0,127}""")
    private val luarocksExact = Regex("""^([A-Za-z0-9][A-Za-z0-9._-]{0,127})\s+==\s*([A-Za-z0-9][A-Za-z0-9._+-]{0,127})$""")
    private val luarocksConstraint = Regex("""^([A-Za-z0-9][A-Za-z0-9._-]{0,127})(?:\s+(?:==|~=|>=|<=|>|<)\s*[A-Za-z0-9][A-Za-z0-9._+-]{0,127}(?:\s*,\s*(?:==|~=|>=|<=|>|<)\s*[A-Za-z0-9][A-Za-z0-9._+-]{0,127})*)?$""")
    private val luarocksLockKey = Regex("""^(?:([A-Za-z0-9][A-Za-z0-9._-]{0,127})|\["([A-Za-z0-9][A-Za-z0-9._-]{0,127})"\])\s*=\s*"([^"]+)"\s*,?$""")
    private data class LuarocksDecl(val section: String, val name: String, val exactVersion: String?)

    /** Compares one root rockspec with luarocks.lock. The Lua runtime constraint is not a locked rock. */
    private fun checkLuarocksLock(project: File): Outcome {
        val rocks = project.listFiles()?.filter { it.name.endsWith(".rockspec") && present(it) }.orEmpty()
        require(rocks.size == 1) { "Expected exactly one root rockspec" }
        val declared = parseRockspec(readText(rocks.single(), MANIFEST_BYTES))
        val locked = parseLuarocksLock(readText(File(project, "luarocks.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val entry = if (dep.name == "lua") null else locked[dep.section]?.get(dep.name)
            val status = when {
                dep.name == "lua" -> Status.UNCHECKED
                entry == null -> Status.MISSING_FROM_LOCK
                dep.exactVersion == null -> Status.UNCHECKED
                luarocksVersionMatches(dep.exactVersion, entry) -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("luarocks", dep.section, dep.name, status)
        }.sortedWith(compareBy<Row> { it.section }.thenBy { it.name })
        return summary(
            "luarocks",
            rows,
            "One root rockspec compares dependencies and test_dependencies with luarocks.lock. " +
                "An == pin matches the locked version, or the same version plus a numeric rock revision. " +
                "A bare name or range stays unchecked when the lock contains that rock. The lua runtime constraint stays unchecked. " +
                "Lock-only rocks and full resolution are not compared. No LuaRocks command was executed.",
        )
    }

    private fun luarocksVersionMatches(declared: String, locked: String): Boolean {
        if (declared == locked) return true
        if ('-' in declared) return false
        return locked.startsWith("$declared-") && locked.substring(declared.length + 1).all { it.isDigit() } &&
            locked.length > declared.length + 1
    }

    private fun parseRockspec(text: String): List<LuarocksDecl> {
        val result = mutableListOf<LuarocksDecl>()
        val seen = mutableSetOf<String>()
        var section: String? = null
        var buffer = StringBuilder()
        fun flush() {
            val current = section ?: return
            val body = buffer.toString()
            buffer = StringBuilder()
            val entries = splitRockspecEntries(body)
            for (raw in entries) {
                val item = raw.trim().removeSuffix(",").trim()
                if (item.isEmpty()) continue
                require(item.length >= 2 && item.first() == '"' && item.last() == '"') { "Unsupported rockspec dependency" }
                val spec = item.substring(1, item.length - 1).trim()
                val hit = luarocksConstraint.matchEntire(spec) ?: error("Unsupported rockspec dependency")
                val name = hit.groupValues[1]
                require(luarocksName.matches(name)) { "Unsupported rockspec dependency name" }
                require(seen.add("$current:$name")) { "Duplicate rockspec dependency" }
                val exact = luarocksExact.matchEntire(spec)?.groupValues?.get(2)
                if (exact != null) require(luarocksVersion.matches(exact)) { "Unsupported rockspec version" }
                result += LuarocksDecl(current, name, exact)
                require(result.size <= MAX_DECLARATIONS) { "Too many rockspec dependencies" }
            }
            section = null
        }
        var depth = 0
        for (raw in text.lineSequence()) {
            val line = stripLuaComment(raw).trim()
            if (section == null) {
                val start = Regex("""^(dependencies|test_dependencies)\s*=\s*\{(.*)$""").matchEntire(line) ?: continue
                require(depth == 0) { "Nested rockspec dependency table" }
                section = start.groupValues[1]
                buffer.append(start.groupValues[2]).append('\n')
                depth = braceDelta(start.groupValues[2]) + 1
                if (depth == 0) {
                    buffer.setLength(buffer.length - start.groupValues[2].length - 1)
                    buffer.append(start.groupValues[2].substringBeforeLast('}')).append('\n')
                    flush()
                } else require(depth > 0) { "Unbalanced rockspec dependency table" }
                continue
            }
            buffer.append(line).append('\n')
            depth += braceDelta(line)
            require(depth >= 0) { "Unbalanced rockspec dependency table" }
            if (depth == 0) {
                val closed = buffer.toString()
                buffer = StringBuilder(closed.substringBeforeLast('}'))
                flush()
            }
        }
        require(section == null) { "Unterminated rockspec dependency table" }
        return result
    }

    private fun splitRockspecEntries(body: String): List<String> {
        val entries = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        for (ch in body) {
            when {
                ch == '"' -> { quoted = !quoted; current.append(ch) }
                ch == ',' && !quoted -> { entries += current.toString(); current.clear() }
                else -> current.append(ch)
            }
        }
        require(!quoted) { "Unterminated rockspec dependency string" }
        if (current.toString().isNotBlank()) entries += current.toString()
        return entries
    }

    private fun parseLuarocksLock(text: String): Map<String, Map<String, String>> {
        val sections = linkedMapOf<String, MutableMap<String, String>>()
        var section: String? = null
        var sawReturn = false
        var depth = 0
        for (raw in text.lineSequence()) {
            val line = stripLuaComment(raw).trim()
            if (line.isEmpty()) continue
            if (!sawReturn) {
                require(line == "return {") { "luarocks.lock must start with return" }
                sawReturn = true
                depth = 1
                continue
            }
            if (section == null) {
                if (line == "}" || line == "},") {
                    depth += braceDelta(line)
                    continue
                }
                val start = Regex("""^(dependencies|test_dependencies)\s*=\s*\{$""").matchEntire(line)
                    ?: error("Unsupported luarocks.lock section")
                section = start.groupValues[1]
                require(section !in sections) { "Duplicate luarocks.lock section" }
                sections[section] = linkedMapOf()
                depth++
                continue
            }
            if (line == "}" || line == "},") {
                section = null
                depth--
                continue
            }
            val hit = luarocksLockKey.matchEntire(line) ?: error("Unsupported luarocks.lock entry")
            val name = hit.groupValues[1].ifEmpty { hit.groupValues[2] }
            val version = hit.groupValues[3]
            require(luarocksVersion.matches(version)) { "Unsupported luarocks.lock version" }
            val bucket = sections.getValue(section)
            require(name !in bucket) { "Duplicate luarocks.lock entry" }
            bucket[name] = version
            require(bucket.size <= MAX_LOCK_ENTRIES) { "Too many luarocks.lock entries" }
        }
        require(sawReturn && section == null && depth == 0) { "Unterminated luarocks.lock" }
        return sections
    }

    private fun stripLuaComment(line: String): String {
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '"') quoted = !quoted
            else if (!quoted && ch == '-' && i + 1 < line.length && line[i + 1] == '-') return line.substring(0, i)
            i++
        }
        return line
    }

    private fun braceDelta(line: String): Int {
        var quoted = false
        var delta = 0
        for (ch in line) {
            when {
                ch == '"' -> quoted = !quoted
                !quoted && ch == '{' -> delta++
                !quoted && ch == '}' -> delta--
            }
        }
        return delta
    }

    private val depsLibSymbol = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,127}/[A-Za-z0-9][A-Za-z0-9._-]{0,127}""")
    private val depsGitShaFull = Regex("""[0-9a-fA-F]{40}""")
    private val depsMvnPathEntry = Regex(
        """^[A-Za-z0-9][A-Za-z0-9._-]*(?:/[A-Za-z0-9][A-Za-z0-9._+-]{0,127}){2,}/[^/]+\.(?:jar|pom)$""",
    )
    private data class DepsDecl(val name: String, val kind: DepsDeclKind)
    private sealed class DepsDeclKind {
        data class Mvn(val version: String) : DepsDeclKind()
        data class GitFull(val sha: String) : DepsDeclKind()
        data object Unchecked : DepsDeclKind()
    }
    private data class DepsLockIndex(val mvnPaths: Set<String>, val gitRevs: Map<String, Set<String>>)

    /** Compares root deps.edn top-level :deps with deps-lock.json. Aliases are not compared. */
    private fun checkDepsLock(project: File): Outcome {
        val manifestFile = File(project, "deps.edn")
        require(present(manifestFile)) { "deps.edn is required" }
        val declared = parseDepsEdnTopLevelDeps(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseDepsLock(readJsonObject(File(project, "deps-lock.json"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val status = when (dep.kind) {
                is DepsDeclKind.Unchecked -> Status.UNCHECKED
                is DepsDeclKind.Mvn -> {
                    val prefix = depsMvnLibPrefix(dep.name)
                    val versionPrefix = "$prefix${dep.kind.version}/"
                    val libPaths = locked.mvnPaths.filter { it.startsWith(prefix) }
                    when {
                        libPaths.isEmpty() -> Status.MISSING_FROM_LOCK
                        locked.mvnPaths.any {
                            it.startsWith(versionPrefix) && (it.endsWith(".jar") || it.endsWith(".pom"))
                        } -> Status.MATCH
                        else -> Status.DIFFERENT
                    }
                }
                is DepsDeclKind.GitFull -> {
                    val revs = locked.gitRevs[dep.name]
                    when {
                        revs == null -> Status.MISSING_FROM_LOCK
                        dep.kind.sha.lowercase() in revs -> Status.MATCH
                        else -> Status.DIFFERENT
                    }
                }
            }
            Row("deps", "deps", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "deps",
            rows,
            "deps.edn top-level :deps compares with deps-lock.json. " +
                ":mvn/version compares when a matching Maven path exists. " +
                "A full :git/sha compares with git-deps. Short shas, tags, urls, and :local/root stay unchecked. " +
                "Aliases, :extra-deps, and :replace-deps are not compared. Lock-only entries and full resolution are not compared. " +
                "No Clojure, clj, or Nix command was executed.",
        )
    }

    private fun depsMvnLibPrefix(lib: String): String {
        val slash = lib.indexOf('/')
        val group = lib.substring(0, slash)
        val artifact = lib.substring(slash + 1)
        return group.replace('.', '/') + "/" + artifact + "/"
    }

    private fun parseDepsEdnTopLevelDeps(text: String): List<DepsDecl> {
        val root = parseDepsEdn(text)
        require(root is EdnForm.MapForm) { "deps.edn root must be a map" }
        val depsMap = root.entries[":deps"] ?: return emptyList()
        require(depsMap is EdnForm.MapForm) { ":deps must be a map" }
        val result = mutableListOf<DepsDecl>()
        val seen = mutableSetOf<String>()
        for ((lib, value) in depsMap.entries) {
            require(depsLibSymbol.matches(lib)) { "Unsupported deps.edn lib name" }
            require(seen.add(lib)) { "Duplicate deps.edn lib" }
            require(value is EdnForm.MapForm) { "deps.edn coordinate must be a map" }
            require(value.entries.size <= 32) { "Unsupported deps.edn coordinate" }
            result += DepsDecl(lib, classifyDepsCoordinate(value))
            require(result.size <= MAX_DECLARATIONS) { "Too many deps.edn declarations" }
        }
        return result
    }

    private fun classifyDepsCoordinate(map: EdnForm.MapForm): DepsDeclKind {
        if (map.entries.containsKey(":local/root")) return DepsDeclKind.Unchecked
        val mvn = ednMapString(map, ":mvn/version")
        if (mvn != null) {
            require(mvn.length in 1..128 && mvn.none { it.isWhitespace() || it == '/' || it.isISOControl() } && ".." !in mvn) {
                "Unsupported deps.edn mvn version"
            }
            if (mvn == "RELEASE" || mvn == "LATEST" || mvn.startsWith("[") || mvn.startsWith("(")) {
                return DepsDeclKind.Unchecked
            }
            return DepsDeclKind.Mvn(mvn)
        }
        val sha = ednMapString(map, ":git/sha")
        if (sha != null) {
            return if (depsGitShaFull.matches(sha)) DepsDeclKind.GitFull(sha.lowercase()) else DepsDeclKind.Unchecked
        }
        if (ednMapString(map, ":git/tag") != null || ednMapString(map, ":git/url") != null) {
            return DepsDeclKind.Unchecked
        }
        if (map.entries.isEmpty()) return DepsDeclKind.Unchecked
        return DepsDeclKind.Unchecked
    }

    private fun ednMapString(map: EdnForm.MapForm, key: String): String? {
        val value = map.entries[key] ?: return null
        require(value is EdnForm.Str) { "Unsupported deps.edn map value" }
        return value.value
    }

    private fun parseDepsLock(lock: JSONObject): DepsLockIndex {
        require(lock.has("lock-version") && lock.get("lock-version") is Int) { "Unsupported deps-lock.json" }
        val version = lock.getInt("lock-version")
        require(version == 4 || version == 5) { "Unsupported deps-lock version" }
        val mvnPaths = linkedSetOf<String>()
        val mvn = lock.getJSONArray("mvn-deps")
        require(mvn.length() <= MAX_LOCK_ENTRIES) { "Too many deps-lock mvn entries" }
        for (index in 0 until mvn.length()) {
            val entry = mvn.getJSONObject(index)
            require(entry.has("mvn-path") && entry.get("mvn-path") is String) { "Unsupported deps-lock mvn entry" }
            val path = entry.getString("mvn-path")
            require(path.length in 8..512 && depsMvnPathEntry.matches(path)) { "Unsupported deps-lock mvn-path" }
            require(mvnPaths.add(path)) { "Duplicate deps-lock mvn-path" }
        }
        val gitRevs = linkedMapOf<String, MutableSet<String>>()
        val git = lock.getJSONArray("git-deps")
        require(git.length() <= MAX_LOCK_ENTRIES) { "Too many deps-lock git entries" }
        for (index in 0 until git.length()) {
            val entry = git.getJSONObject(index)
            require(entry.has("lib") && entry.get("lib") is String) { "Unsupported deps-lock git entry" }
            require(entry.has("rev") && entry.get("rev") is String) { "Unsupported deps-lock git entry" }
            val lib = entry.getString("lib")
            val rev = entry.getString("rev")
            require(depsLibSymbol.matches(lib)) { "Unsupported deps-lock git lib" }
            require(depsGitShaFull.matches(rev)) { "Unsupported deps-lock git rev" }
            gitRevs.getOrPut(lib) { linkedSetOf() } += rev.lowercase()
        }
        return DepsLockIndex(mvnPaths, gitRevs.mapValues { it.value.toSet() })
    }

    private sealed class EdnForm {
        data class Symbol(val name: String) : EdnForm()
        data class Keyword(val name: String) : EdnForm()
        data class Str(val value: String) : EdnForm()
        data class Number(val literal: String) : EdnForm()
        data class Vector(val items: List<EdnForm>) : EdnForm()
        data class MapForm(val entries: LinkedHashMap<String, EdnForm>) : EdnForm()
    }

    private class DepsEdnReader(private val text: String) {
        private var index = 0

        fun readRoot(): EdnForm {
            val form = readForm()
            skipWhitespaceAndCommas()
            require(index >= text.length) { "Trailing deps.edn content" }
            return form
        }

        private fun readForm(): EdnForm {
            skipWhitespaceAndCommas()
            require(index < text.length) { "Unexpected end of deps.edn" }
            return when (val ch = text[index]) {
                '{' -> readMap()
                '[' -> readVector()
                '"' -> EdnForm.Str(readString())
                ':' -> EdnForm.Keyword(readKeyword())
                '#' -> error("Unsupported deps.edn reader macro")
                else -> when {
                    ch == '-' || ch.isDigit() -> EdnForm.Number(readNumber())
                    ch.isLetter() || ch == '*' || ch == '!' || ch == '_' || ch == '?' || ch == '<' || ch == '>' || ch == '=' ->
                        EdnForm.Symbol(readSymbol())
                    else -> error("Unsupported deps.edn token")
                }
            }
        }

        private fun readMap(): EdnForm.MapForm {
            require(text[index] == '{') { "Expected map" }
            index++
            val entries = linkedMapOf<String, EdnForm>()
            skipWhitespaceAndCommas()
            if (peek() == '}') {
                index++
                return EdnForm.MapForm(entries)
            }
            while (index < text.length) {
                val key = readForm()
                val keyName = when (key) {
                    is EdnForm.Keyword -> ":" + key.name
                    is EdnForm.Symbol -> key.name
                    else -> error("Unsupported deps.edn map key")
                }
                skipWhitespaceAndCommas()
                val value = readForm()
                require(keyName !in entries) { "Duplicate deps.edn map key" }
                entries[keyName] = value
                skipWhitespaceAndCommas()
                if (peek() == '}') {
                    index++
                    return EdnForm.MapForm(entries)
                }
            }
            error("Unterminated deps.edn map")
        }

        private fun readVector(): EdnForm.Vector {
            require(text[index] == '[') { "Expected vector" }
            index++
            val items = mutableListOf<EdnForm>()
            skipWhitespaceAndCommas()
            if (peek() == ']') {
                index++
                return EdnForm.Vector(items)
            }
            while (index < text.length) {
                items += readForm()
                skipWhitespaceAndCommas()
                if (peek() == ']') {
                    index++
                    return EdnForm.Vector(items)
                }
            }
            error("Unterminated deps.edn vector")
        }

        private fun readString(): String {
            require(text[index] == '"') { "Expected string" }
            index++
            val out = StringBuilder()
            while (index < text.length) {
                when (val ch = text[index++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        require(index < text.length) { "Unterminated deps.edn string escape" }
                        out.append(
                            when (val esc = text[index++]) {
                                '"', '\\' -> esc
                                'n' -> '\n'
                                'r' -> '\r'
                                't' -> '\t'
                                else -> error("Unsupported deps.edn string escape")
                            },
                        )
                    }
                    else -> out.append(ch)
                }
            }
            error("Unterminated deps.edn string")
        }

        private fun readKeyword(): String {
            require(text[index] == ':') { "Expected keyword" }
            index++
            val start = index
            while (index < text.length && isKeywordChar(text[index])) index++
            require(index > start) { "Unsupported deps.edn keyword" }
            return text.substring(start, index)
        }

        private fun readSymbol(): String {
            val start = index
            while (index < text.length && isSymbolChar(text[index])) index++
            require(index > start) { "Unsupported deps.edn symbol" }
            return text.substring(start, index)
        }

        private fun readNumber(): String {
            val start = index
            if (text[index] == '-') index++
            while (index < text.length && (text[index].isDigit() || text[index] == '.')) index++
            require(index > start) { "Unsupported deps.edn number" }
            val literal = text.substring(start, index)
            require(literal.count { it == '.' } <= 1) { "Unsupported deps.edn number" }
            return literal
        }

        private fun skipWhitespaceAndCommas() {
            while (index < text.length) {
                val ch = text[index]
                if (ch.isWhitespace() || ch == ',') {
                    index++
                    continue
                }
                if (ch == ';') {
                    while (index < text.length && text[index] != '\n') index++
                    continue
                }
                break
            }
        }

        private fun peek(): Char? = if (index < text.length) text[index] else null

        private fun isKeywordChar(ch: Char): Boolean =
            ch.isLetterOrDigit() || ch == '.' || ch == '*' || ch == '+' || ch == '!' || ch == '-' ||
                ch == '_' || ch == '?' || ch == '<' || ch == '>' || ch == '=' || ch == '/' || ch == '&'

        private fun isSymbolChar(ch: Char): Boolean = isKeywordChar(ch) || ch == '#'
    }

    private fun parseDepsEdn(text: String): EdnForm = DepsEdnReader(text).readRoot()

    /** Compares root spack.yaml specs with spack.lock root versions. */
    private fun checkSpackLock(project: File): Outcome {
        val manifestFile = File(project, "spack.yaml")
        val lockFile = File(project, "spack.lock")
        if (!present(manifestFile)) return Outcome(emptyList(), "spack: no spack.yaml present.")
        val declared = parseSpackSpecs(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseSpackLock(lockFile)
        val rows = declared.map { dep ->
            val entry = locked[dep.name]
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.hashPrefix != null && !entry.hash.startsWith(dep.hashPrefix) -> Status.DIFFERENT
                dep.exactVersion == null -> Status.UNCHECKED
                entry.version == dep.exactVersion -> Status.MATCH
                entry.version.startsWith(dep.exactVersion + ".") || entry.version.startsWith(dep.exactVersion + "-") -> Status.UNCHECKED
                else -> Status.DIFFERENT
            }
            Row("spack", "specs", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "spack",
            rows,
            "spack.yaml spec names compare with spack.lock root versions. " +
                "A spec written as name@version compares with the locked root version. " +
                "A locked version that only extends that token stays unchecked. " +
                "A bare spec, variant, compiler, or dependency spec stays unchecked when the lock contains the root. " +
                "A /hash suffix compares with the locked root hash prefix. " +
                "Lockfile versions 3 and 6 are read. " +
                "Lock-only roots, transitive specs, compilers, and full concretization are not compared. " +
                "No spack or package manager command was executed.",
        )
    }

    private fun parseSpackSpecs(text: String): List<SpackDecl> {
        val result = mutableListOf<SpackDecl>()
        val seen = mutableSetOf<String>()
        var inSpack = false
        var inSpecs = false
        var specsIndent = -1
        var sawSpecs = false
        for (raw in text.lineSequence()) {
            require(!raw.contains('\t')) { "Unsupported spack.yaml indentation" }
            val line = raw.substringBefore('#').trimEnd()
            if (line.isBlank() || line.trim() == "---") continue
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            val trimmed = line.trim()
            if (indent == 0) {
                inSpack = trimmed == "spack:"
                inSpecs = false
                continue
            }
            if (!inSpack) continue
            if (trimmed == "specs:") {
                require(!sawSpecs) { "Duplicate spack.yaml specs" }
                sawSpecs = true
                inSpecs = true
                specsIndent = indent
                continue
            }
            if (!inSpecs) continue
            if (indent < specsIndent || (indent == specsIndent && !trimmed.startsWith("- "))) {
                inSpecs = false
                continue
            }
            require(trimmed.startsWith("- ")) { "Unsupported spack.yaml spec" }
            val spec = trimmed.removePrefix("- ").trim().removeSurrounding("\"")
            val decl = parseSpackSpec(spec)
            require(seen.add(decl.name)) { "Duplicate spack.yaml spec" }
            result += decl
            require(result.size <= MAX_DECLARATIONS) { "Too many spack.yaml specs" }
        }
        require(sawSpecs) { "spack.yaml is missing specs" }
        return result
    }

    private fun parseSpackSpec(spec: String): SpackDecl {
        val match = spackSpecName.matchEntire(spec) ?: error("Unsupported spack.yaml spec")
        val name = match.groupValues[1].lowercase()
        val rest = match.groupValues[2]
        if (rest.isEmpty()) return SpackDecl(name, null, null)
        val exact = spackExactSpec.matchEntire(rest)
        if (exact == null) return SpackDecl(name, null, null)
        val version = exact.groupValues[1]
        val hash = exact.groupValues[2].ifEmpty { null }
        require(spackVersion.matches(version)) { "Unsupported spack.yaml version" }
        if (hash != null) require(spackHashPrefix.matches(hash)) { "Unsupported spack.yaml hash" }
        return SpackDecl(name, version, hash)
    }

    private fun parseSpackLock(lockFile: File): Map<String, SpackLockEntry> {
        val text = readText(lockFile, LOCK_BYTES)
        assertJsonUniqueObjectKeys(text)
        val lock = JSONObject(text)
        val meta = lock.optJSONObject("_meta") ?: error("spack.lock is missing _meta")
        require(meta.optString("file-type") == "spack-lockfile") { "Unsupported spack.lock file type" }
        val version = meta.optInt("lockfile-version", -1)
        require(version == 3 || version == 6) { "Unsupported spack.lock version" }
        val roots = lock.optJSONArray("roots") ?: error("spack.lock is missing roots")
        val specs = lock.optJSONObject("concrete_specs") ?: error("spack.lock is missing concrete_specs")
        require(roots.length() <= MAX_LOCK_ENTRIES && specs.length() <= MAX_LOCK_ENTRIES) { "Too many spack.lock specs" }
        val result = linkedMapOf<String, SpackLockEntry>()
        for (index in 0 until roots.length()) {
            val root = roots.getJSONObject(index)
            val hash = root.getString("hash")
            require(spackHash.matches(hash)) { "Unsupported spack.lock hash" }
            val node = specs.optJSONObject(hash) ?: error("spack.lock root is missing a concrete spec")
            val name = node.getString("name").lowercase()
            val lockedVersion = node.getString("version")
            require(spackName.matches(name)) { "Unsupported spack.lock package name" }
            require(spackVersion.matches(lockedVersion)) { "Unsupported spack.lock version" }
            require(result.put(name, SpackLockEntry(lockedVersion, hash)) == null) { "Duplicate spack.lock root" }
        }
        return result
    }

    private val spackName = Regex("""[a-z0-9][a-z0-9_-]{0,127}""")
    private val spackSpecName = Regex("""^([A-Za-z0-9][A-Za-z0-9_-]{0,127})(.*)$""")
    private val spackExactSpec = Regex("""^@([^/@\s]+)(?:/([A-Za-z0-9]+))?$""")
    private val spackVersion = Regex("""[A-Za-z0-9][A-Za-z0-9._+-]{0,127}""")
    private val spackHashPrefix = Regex("""[A-Za-z0-9]{1,64}""")
    private val spackHash = Regex("""[a-z0-9]{8,64}""")
    private data class SpackDecl(val name: String, val exactVersion: String?, val hashPrefix: String?)
    private data class SpackLockEntry(val version: String, val hash: String)

    /** Compares root channels.scm declarations with a Guix channel lock. */
    private fun checkGuixChannels(project: File): Outcome {
        val manifestFile = File(project, "channels.scm")
        val dashed = File(project, "channels-lock.scm")
        val dotted = File(project, "channels.locked.scm")
        if (present(dashed) && present(dotted)) error("Both Guix channel lock names are present")
        val lockFile = if (present(dashed)) dashed else dotted
        if (!present(manifestFile)) return Outcome(emptyList(), "guix: no channels.scm present.")
        val declared = parseGuixChannels(readText(manifestFile, MANIFEST_BYTES), locked = false)
        val locked = parseGuixChannels(readText(lockFile, LOCK_BYTES), locked = true).associateBy { it.name }
        val rows = declared.map { channel ->
            val entry = locked[channel.name]
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                channel.url != entry.url -> Status.UNCHECKED
                channel.commit == null -> Status.UNCHECKED
                channel.commit == entry.commit -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("guix", "channels", channel.name, status)
        }.sortedBy { it.name }
        return summary(
            "guix",
            rows,
            "channels.scm names compare with the Guix channel lock. " +
                "A channel that pins a commit compares with the locked commit when the URL matches. " +
                "A channel without a commit stays unchecked when the lock contains it. " +
                "A URL difference stays unchecked. " +
                "Branches, introductions, lock-only channels, and package manifests are not compared. " +
                "No guix or package manager command was executed.",
        )
    }

    private fun parseGuixChannels(text: String, locked: Boolean): List<GuixChannel> {
        val reader = GuixReader(stripGuixComments(text))
        reader.expect("(list")
        val result = mutableListOf<GuixChannel>()
        val seen = mutableSetOf<String>()
        while (!reader.consume(")")) {
            reader.expect("(channel")
            var name: String? = null
            var url: String? = null
            var commit: String? = null
            while (!reader.consume(")")) {
                when (reader.readField()) {
                    "name" -> {
                        require(name == null) { "Duplicate Guix channel name field" }
                        name = reader.readSymbol()
                    }
                    "url" -> {
                        require(url == null) { "Duplicate Guix channel url field" }
                        url = reader.readString()
                    }
                    "branch" -> reader.readString()
                    "commit" -> {
                        require(commit == null) { "Duplicate Guix channel commit field" }
                        commit = reader.readString().lowercase()
                        require(guixCommit.matches(commit)) { "Unsupported Guix channel commit" }
                    }
                    "introduction" -> reader.skipForm()
                    else -> error("Unsupported Guix channel field")
                }
            }
            require(name != null && guixName.matches(name)) { "Unsupported Guix channel name" }
            require(url != null && url.isNotBlank() && url.length <= 512) { "Unsupported Guix channel url" }
            if (locked) require(commit != null) { "Guix channel lock is missing a commit" }
            require(seen.add(name)) { "Duplicate Guix channel" }
            result += GuixChannel(name, url, commit)
            require(result.size <= MAX_DECLARATIONS) { "Too many Guix channels" }
        }
        reader.expectEnd()
        return result
    }

    private fun stripGuixComments(text: String): String {
        val out = StringBuilder()
        var quote = false
        var i = 0
        while (i < text.length) {
            val char = text[i]
            if (char == '"' && (i == 0 || text[i - 1] != '\\')) quote = !quote
            if (char == ';' && !quote) {
                while (i < text.length && text[i] != '\n') i++
                continue
            }
            out.append(char)
            i++
        }
        require(!quote) { "Unterminated Guix string" }
        return out.toString()
    }

    private class GuixReader(private val text: String) {
        private var index = 0
        fun expect(token: String) {
            skip()
            require(text.startsWith(token, index)) { "Unsupported Guix channel syntax" }
            index += token.length
            if (token.last().isLetter()) {
                require(index == text.length || !text[index].isLetterOrDigit()) { "Unsupported Guix channel syntax" }
            }
        }
        fun consume(token: String): Boolean {
            skip()
            if (!text.startsWith(token, index)) return false
            index += token.length
            return true
        }
        fun readField(): String {
            expect("(")
            skip()
            val start = index
            while (index < text.length && text[index].isLetter()) index++
            require(index > start) { "Unsupported Guix channel field" }
            return text.substring(start, index)
        }
        fun readSymbol(): String {
            skip()
            require(index < text.length && text[index] == '\'') { "Unsupported Guix channel name" }
            index++
            val start = index
            while (index < text.length && (text[index].isLetterOrDigit() || text[index] == '-' || text[index] == '_')) index++
            require(index > start) { "Unsupported Guix channel name" }
            expect(")")
            return text.substring(start, index - 1)
        }
        fun readString(): String {
            skip()
            require(index < text.length && text[index] == '"') { "Unsupported Guix channel string" }
            index++
            val start = index
            while (index < text.length && text[index] != '"') {
                require(text[index] != '\\' && text[index] != '\n') { "Unsupported Guix channel string" }
                index++
            }
            require(index < text.length) { "Unterminated Guix string" }
            val value = text.substring(start, index)
            index++
            expect(")")
            return value
        }
        fun skipForm() {
            skip()
            require(index < text.length && text[index] == '(') { "Unsupported Guix introduction" }
            var depth = 0
            var quote = false
            while (index < text.length) {
                val char = text[index]
                if (char == '"') quote = !quote
                if (!quote && char == '(') depth++
                if (!quote && char == ')') {
                    depth--
                    index++
                    if (depth == 0) {
                        expect(")")
                        return
                    }
                    continue
                }
                index++
            }
            error("Unterminated Guix introduction")
        }
        fun expectEnd() {
            skip()
            require(index == text.length) { "Trailing Guix channel content" }
        }
        private fun skip() {
            while (index < text.length && text[index].isWhitespace()) index++
        }
    }

    private val guixName = Regex("""[A-Za-z0-9][A-Za-z0-9_-]{0,127}""")
    private val guixCommit = Regex("""[0-9a-f]{40}""")
    private data class GuixChannel(val name: String, val url: String, val commit: String?)

    /** Compares root required_providers declarations with .terraform.lock.hcl. */
    private fun checkTerraformLock(project: File): Outcome {
        val children = project.listFiles() ?: error("Unreadable project directory")
        require(children.none { it.name.endsWith(".tf.json") && present(it) }) { "Terraform JSON configuration is unsupported" }
        val manifests = children.filter { it.name.endsWith(".tf") && present(it) }.sortedBy { it.name }
        require(manifests.isNotEmpty()) { "No root Terraform configuration" }
        require(manifests.size <= 64) { "Too many root Terraform files" }
        val declared = mutableListOf<TerraformDecl>()
        val seen = mutableSetOf<String>()
        var manifestBytes = 0
        for (file in manifests) {
            val text = readText(file, MANIFEST_BYTES)
            manifestBytes += text.length
            require(manifestBytes <= MANIFEST_BYTES) { "Terraform manifests are oversized" }
            for (decl in parseTerraformRequiredProviders(text)) {
                require(seen.add(decl.name)) { "Duplicate Terraform provider" }
                declared += decl
                require(declared.size <= MAX_DECLARATIONS) { "Too many Terraform providers" }
            }
        }
        val locked = parseTerraformLock(readText(File(project, ".terraform.lock.hcl"), LOCK_BYTES))
        val rows = declared.map { decl ->
            val found = locked.filter { address -> terraformAddressMatches(address.key, decl.source) }
            val status = when {
                found.isEmpty() -> Status.MISSING_FROM_LOCK
                found.size > 1 -> Status.UNCHECKED
                decl.exactVersion == null -> Status.UNCHECKED
                decl.exactVersion == found.values.single() -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("terraform", "required_providers", decl.name, status)
        }.sortedBy { it.name }
        return summary(
            "terraform",
            rows,
            "Root required_providers names compare with .terraform.lock.hcl. " +
                "An exact version pin compares with the locked provider version. " +
                "A range or other constraint stays unchecked when the lock contains the provider. " +
                "Provider blocks, modules, hashes, and lock-only providers are not compared. " +
                "No terraform or package manager command was executed.",
        )
    }

    private fun parseTerraformRequiredProviders(text: String): List<TerraformDecl> {
        val clean = stripHclComments(text)
        val result = mutableListOf<TerraformDecl>()
        var index = 0
        while (true) {
            val start = indexOfHclToken(clean, "required_providers", index) ?: break
            index = start + "required_providers".length
            index = skipHclSpace(clean, index)
            require(index < clean.length && clean[index] == '{') { "Unsupported required_providers block" }
            val body = readHclBlock(clean, index)
            index = body.second
            result += parseTerraformProviderMap(body.first)
        }
        return result
    }

    private fun parseTerraformProviderMap(body: String): List<TerraformDecl> {
        val result = mutableListOf<TerraformDecl>()
        var index = skipHclSpace(body, 0)
        while (index < body.length) {
            val nameStart = index
            while (index < body.length && (body[index].isLetterOrDigit() || body[index] == '_' || body[index] == '-')) index++
            require(index > nameStart) { "Unsupported Terraform provider name" }
            val name = body.substring(nameStart, index)
            require(terraformLocalName.matches(name)) { "Unsupported Terraform provider name" }
            index = skipHclSpace(body, index)
            require(index < body.length && body[index] == '=') { "Unsupported Terraform provider declaration" }
            index = skipHclSpace(body, index + 1)
            require(index < body.length && body[index] == '{') { "Unsupported Terraform provider declaration" }
            val block = readHclBlock(body, index)
            index = skipHclSpace(body, block.second)
            var source: String? = null
            var version: String? = null
            var field = skipHclSpace(block.first, 0)
            while (field < block.first.length) {
                val keyStart = field
                while (field < block.first.length && block.first[field].isLetter()) field++
                require(field > keyStart) { "Unsupported Terraform provider field" }
                val key = block.first.substring(keyStart, field)
                field = skipHclSpace(block.first, field)
                require(field < block.first.length && block.first[field] == '=') { "Unsupported Terraform provider field" }
                field = skipHclSpace(block.first, field + 1)
                val value = readHclString(block.first, field)
                field = skipHclSpace(block.first, value.second)
                when (key) {
                    "source" -> {
                        require(source == null) { "Duplicate Terraform provider source" }
                        source = value.first
                    }
                    "version" -> {
                        require(version == null) { "Duplicate Terraform provider version" }
                        version = value.first
                    }
                    else -> error("Unsupported Terraform provider field")
                }
            }
            val resolved = source ?: "hashicorp/$name"
            require(terraformSource.matches(resolved)) { "Unsupported Terraform provider source" }
            result += TerraformDecl(name, resolved, version?.let { terraformExactVersion(it) })
        }
        return result
    }

    private fun parseTerraformLock(text: String): Map<String, String> {
        val clean = stripHclComments(text)
        val result = linkedMapOf<String, String>()
        var index = 0
        while (true) {
            val start = indexOfHclToken(clean, "provider", index) ?: break
            index = skipHclSpace(clean, start + "provider".length)
            val address = readHclString(clean, index)
            require(terraformLockAddress.matches(address.first)) { "Unsupported Terraform lock address" }
            index = skipHclSpace(clean, address.second)
            require(index < clean.length && clean[index] == '{') { "Unsupported Terraform lock block" }
            val body = readHclBlock(clean, index)
            index = body.second
            var version: String? = null
            var field = skipHclSpace(body.first, 0)
            while (field < body.first.length) {
                field = skipHclSpace(body.first, field)
                if (field >= body.first.length) break
                val keyStart = field
                while (field < body.first.length && body.first[field].isLetter()) field++
                require(field > keyStart) { "Unsupported Terraform lock field" }
                val key = body.first.substring(keyStart, field)
                field = skipHclSpace(body.first, field)
                require(field < body.first.length && body.first[field] == '=') { "Unsupported Terraform lock field" }
                field = skipHclSpace(body.first, field + 1)
                when (key) {
                    "version", "constraints" -> {
                        val value = readHclString(body.first, field)
                        field = skipHclSpace(body.first, value.second)
                        if (key == "version") {
                            require(version == null) { "Duplicate Terraform lock version" }
                            require(terraformVersion.matches(value.first)) { "Unsupported Terraform lock version" }
                            version = value.first
                        }
                    }
                    "hashes" -> field = skipHclSpace(body.first, skipHclList(body.first, field))
                    else -> error("Unsupported Terraform lock field")
                }
            }
            require(version != null) { "Terraform lock provider is missing a version" }
            require(result.put(address.first, version) == null) { "Duplicate Terraform lock provider" }
            require(result.size <= MAX_DECLARATIONS) { "Too many Terraform lock providers" }
        }
        require(result.isNotEmpty()) { "Terraform lock has no providers" }
        return result
    }

    private fun terraformExactVersion(constraint: String): String? {
        val trimmed = constraint.trim()
        val version = if (trimmed.startsWith("=") && !trimmed.startsWith("==")) trimmed.substring(1).trim() else trimmed
        return version.takeIf { terraformVersion.matches(it) }
    }

    private fun terraformAddressMatches(address: String, source: String): Boolean {
        if (source.count { it == '/' } == 2) return address == source
        return address.endsWith("/$source")
    }

    private fun stripHclComments(text: String): String {
        val out = StringBuilder()
        var i = 0
        var quote = false
        while (i < text.length) {
            val char = text[i]
            if (char == '"' && (i == 0 || text[i - 1] != '\\')) {
                quote = !quote
                out.append(char)
                i++
                continue
            }
            if (!quote && char == '#') {
                while (i < text.length && text[i] != '\n') i++
                continue
            }
            if (!quote && char == '/' && i + 1 < text.length && text[i + 1] == '/') {
                while (i < text.length && text[i] != '\n') i++
                continue
            }
            if (!quote && char == '/' && i + 1 < text.length && text[i + 1] == '*') {
                i += 2
                var closed = false
                while (i + 1 < text.length) {
                    if (text[i] == '*' && text[i + 1] == '/') {
                        i += 2
                        closed = true
                        break
                    }
                    i++
                }
                require(closed) { "Unterminated Terraform comment" }
                out.append(' ')
                continue
            }
            out.append(char)
            i++
        }
        require(!quote) { "Unterminated Terraform string" }
        return out.toString()
    }

    private fun indexOfHclToken(text: String, token: String, from: Int): Int? {
        var index = from
        var quote = false
        while (index < text.length) {
            val char = text[index]
            if (char == '"' && (index == 0 || text[index - 1] != '\\')) quote = !quote
            if (!quote && text.startsWith(token, index)) {
                val before = index == 0 || !text[index - 1].isLetterOrDigit() && text[index - 1] != '_'
                val after = index + token.length == text.length || !text[index + token.length].isLetterOrDigit() && text[index + token.length] != '_'
                if (before && after) return index
            }
            index++
        }
        return null
    }

    private fun readHclBlock(text: String, open: Int): Pair<String, Int> {
        require(open < text.length && text[open] == '{') { "Unsupported Terraform block" }
        var depth = 0
        var quote = false
        var index = open
        while (index < text.length) {
            val char = text[index]
            if (char == '"' && (index == 0 || text[index - 1] != '\\')) quote = !quote
            if (!quote && char == '{') depth++
            if (!quote && char == '}') {
                depth--
                if (depth == 0) return text.substring(open + 1, index) to index + 1
            }
            index++
        }
        error("Unterminated Terraform block")
    }

    private fun readHclString(text: String, start: Int): Pair<String, Int> {
        require(start < text.length && text[start] == '"') { "Unsupported Terraform string" }
        var index = start + 1
        val out = StringBuilder()
        while (index < text.length && text[index] != '"') {
            require(text[index] != '\\' && text[index] != '\n') { "Unsupported Terraform string" }
            out.append(text[index])
            index++
        }
        require(index < text.length) { "Unterminated Terraform string" }
        return out.toString() to index + 1
    }

    private fun skipHclList(text: String, start: Int): Int {
        var index = skipHclSpace(text, start)
        require(index < text.length && text[index] == '[') { "Unsupported Terraform hash list" }
        index++
        while (true) {
            index = skipHclSpace(text, index)
            if (index < text.length && text[index] == ']') return index + 1
            val value = readHclString(text, index)
            index = skipHclSpace(text, value.second)
            if (index < text.length && text[index] == ',') index++
        }
    }

    private fun skipHclSpace(text: String, start: Int): Int {
        var index = start
        while (index < text.length && text[index].isWhitespace()) index++
        return index
    }

    private val terraformLocalName = Regex("""[A-Za-z0-9][A-Za-z0-9_-]{0,127}""")
    private val terraformSource = Regex("""[A-Za-z0-9.-]+(/[A-Za-z0-9._-]+){1,2}""")
    private val terraformLockAddress = Regex("""[A-Za-z0-9.-]+(/[A-Za-z0-9._-]+){2}""")
    private val terraformVersion = Regex("""[0-9]+(?:\.[0-9]+){1,3}(?:-[0-9A-Za-z.-]+)?""")
    private data class TerraformDecl(val name: String, val source: String, val exactVersion: String?)

    /** Compares root pyproject.toml project dependencies with pylock.toml. */
    private fun checkPylock(project: File): Outcome {
        val manifestFile = File(project, "pyproject.toml")
        if (!present(manifestFile)) return Outcome(emptyList(), "pylock: no pyproject.toml present.")
        val declared = parsePylockProjectDependencies(readText(manifestFile, MANIFEST_BYTES))
        val locked = parsePylockPackages(readText(File(project, "pylock.toml"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val key = pepNormalize.replace(dep.name, "-").lowercase()
            val entry = locked[key]
            val exact = dep.exactVersion
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                entry.conflict -> Status.UNCHECKED
                exact == null -> Status.UNCHECKED
                entry.version == null -> Status.UNCHECKED
                entry.version == exact -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("pylock", "project.dependencies", dep.name, status)
        }.sortedBy { it.name.lowercase() }
        return summary(
            "pylock",
            rows,
            "pyproject.toml project dependencies compare with pylock.toml package versions. " +
                "An == pin compares with the locked version after PEP 503 normalization. " +
                "A range, marker, or extra stays unchecked when the lock contains the package. " +
                "Optional dependencies, lock-only packages, hashes, and full resolution are not compared. " +
                "No pip, uv, or package manager command was executed.",
        )
    }

    private fun parsePylockProjectDependencies(text: String): List<PylockDecl> {
        val lines = text.lineSequence().toList()
        var table: String? = null
        var index = 0
        val result = mutableListOf<PylockDecl>()
        val seen = mutableSetOf<String>()
        while (index < lines.size) {
            val raw = lines[index++]
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val header = Regex("""^\[([^\[\]]+)\]\s*(?:#.*)?$""").matchEntire(line)
            if (header != null) {
                table = header.groupValues[1].trim()
                continue
            }
            if (line.startsWith("[[")) {
                table = null
                continue
            }
            if (table != "project" || !Regex("""^dependencies\s*=""").containsMatchIn(line)) continue
            val equal = raw.indexOf('=')
            require(equal > 0 && raw.substring(0, equal).trim() == "dependencies") { "Unsupported pylock dependency array" }
            val rhs = StringBuilder(raw.substring(equal + 1))
            var arrayLines = 1
            while (!pylockArrayClosed(rhs.toString()) && index < lines.size) {
                require(arrayLines < MAX_PYPROJECT_ARRAY_LINES) { "pylock dependency array is too long" }
                val next = lines[index++]
                require(rhs.length + 1 + next.length <= MAX_PYPROJECT_ARRAY_CHARS) { "pylock dependency array is oversized" }
                rhs.append('\n').append(next)
                arrayLines++
            }
            require(pylockArrayClosed(rhs.toString())) { "Unterminated pylock dependency array" }
            for (requirement in parseTomlStringArray(rhs.toString())) {
                val match = Regex("""^([A-Za-z0-9](?:[A-Za-z0-9._-]{0,211}[A-Za-z0-9])?)(.*)$""").matchEntire(requirement)
                    ?: error("Unsupported pylock dependency")
                val name = match.groupValues[1]
                require(pepName.matches(name)) { "Unsupported pylock dependency name" }
                val key = pepNormalize.replace(name, "-").lowercase()
                require(seen.add(key)) { "Duplicate pylock dependency" }
                val rest = match.groupValues[2].trim()
                val exact = if (rest.startsWith("==") && !rest.contains(';') && !rest.startsWith("===")) {
                    rest.substring(2).trim().takeIf { pylockVersion.matches(it) }
                } else null
                result += PylockDecl(name, exact)
                require(result.size <= MAX_DECLARATIONS) { "Too many pylock dependencies" }
            }
        }
        return result
    }

    private fun pylockArrayClosed(value: String): Boolean {
        var quote: Char? = null
        var depth = 0
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (quote != null) {
                if (char == quote) quote = null
            } else when (char) {
                '"', '\'' -> quote = char
                '#' -> while (index + 1 < value.length && value[index + 1] != '\n') index++
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return true
                }
            }
            index++
        }
        return false
    }

    private fun parsePylockPackages(text: String): Map<String, PylockLock> {
        var lockVersion: String? = null
        var table = ""
        var name: String? = null
        var version: String? = null
        var inPackage = false
        val result = linkedMapOf<String, PylockLock>()
        fun finish() {
            if (!inPackage) return
            require(name != null && pepName.matches(name!!)) { "pylock package is missing a name" }
            val key = pepNormalize.replace(name!!, "-").lowercase()
            val previous = result[key]
            val next = when {
                previous == null -> PylockLock(version, false)
                previous.conflict || previous.version != version -> PylockLock(previous.version, true)
                else -> previous
            }
            result[key] = next
            require(result.size <= MAX_DECLARATIONS) { "Too many pylock packages" }
            name = null
            version = null
            inPackage = false
        }
        for (raw in text.lineSequence()) {
            val line = stripTomlComment(raw).trim()
            if (line.isEmpty()) continue
            if (line == "[[packages]]") {
                finish()
                inPackage = true
                table = "packages"
                continue
            }
            if (line.startsWith("[")) {
                finish()
                table = line.trim('[', ']').trim()
                continue
            }
            val assignment = Regex("""^([A-Za-z0-9_-]+)\s*=\s*(.+)$""").matchEntire(line) ?: continue
            val key = assignment.groupValues[1]
            val value = assignment.groupValues[2].trim()
            if (table.isEmpty() && key == "lock-version") {
                lockVersion = pylockQuoted(value)
            }
            if (table == "packages" && inPackage && key == "name") {
                require(name == null) { "Duplicate pylock package name" }
                name = pylockQuoted(value)
            }
            if (table == "packages" && inPackage && key == "version") {
                require(version == null) { "Duplicate pylock package version" }
                version = pylockQuoted(value)
                require(version == null || pylockVersion.matches(version!!)) { "Unsupported pylock package version" }
            }
        }
        finish()
        require(lockVersion == "1.0") { "Unsupported pylock version" }
        require(result.isNotEmpty()) { "pylock has no packages" }
        return result
    }

    private fun pylockQuoted(value: String): String {
        val match = Regex("""^(?:\"([^\"\\\\]*)\"|'([^'\\\\]*)')$""").matchEntire(value)
            ?: error("Unsupported pylock string")
        return match.groupValues[1].ifEmpty { match.groupValues[2] }
    }

    private val pylockVersion = Regex("""[A-Za-z0-9][A-Za-z0-9._+-]{0,127}""")
    private data class PylockDecl(val name: String, val exactVersion: String?)
    private data class PylockLock(val version: String?, val conflict: Boolean)

    /** Compares root mise.toml tool requests with mise.lock versions. */
    private fun checkMiseLock(project: File): Outcome {
        val plain = File(project, "mise.toml")
        val dotted = File(project, ".mise.toml")
        val hasPlain = present(plain)
        val hasDotted = present(dotted)
        require(!(hasPlain && hasDotted)) { "Both mise.toml and .mise.toml are present" }
        if (!hasPlain && !hasDotted) return Outcome(emptyList(), "mise: no mise.toml present.")
        require(!present(File(project, "mise.local.toml")) && !present(File(project, ".mise.local.toml"))) {
            "mise local override is present"
        }
        val manifestFile = if (hasPlain) plain else dotted
        val declared = parseMiseManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseMiseLock(readText(File(project, "mise.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val entry = locked[dep.name]
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                entry.conflict -> Status.UNCHECKED
                dep.exactVersion == null -> Status.UNCHECKED
                entry.version == dep.exactVersion -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("mise", "tools", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "mise",
            rows,
            "mise.toml tool requests compare with mise.lock versions as written. " +
                "A dotted exact version compares with the locked version. " +
                "A prefix, latest, or other request stays unchecked when the lock contains the tool. " +
                "Quoted backend names and inline version tables are read. " +
                "Local overrides, platforms, checksums, specifiers, lock-only tools, and full resolution are not compared. " +
                "No mise or package manager command was executed.",
        )
    }

    private fun parseMiseManifest(text: String): List<MiseDecl> {
        val result = mutableListOf<MiseDecl>()
        val seen = mutableSetOf<String>()
        var inTools = false
        var multiline = false
        for (raw in text.lineSequence()) {
            if (multiline) {
                if (raw.contains("\"\"\"") || raw.contains("'''")) multiline = false
                continue
            }
            if (raw.contains("\"\"\"") || raw.contains("'''")) {
                val triples = raw.split("\"\"\"").size - 1 + raw.split("'''").size - 1
                if (triples % 2 == 1) {
                    require(!inTools) { "Unsupported mise.toml multiline string" }
                    multiline = true
                    continue
                }
            }
            val line = stripMiseComment(raw).trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[") && line.endsWith("]") && !line.startsWith("[[")) {
                inTools = line == "[tools]"
                continue
            }
            if (!inTools) continue
            val assignment = miseAssignment.matchEntire(line) ?: error("Unsupported mise.toml tool")
            val name = assignment.groupValues[1].ifEmpty { assignment.groupValues[2] }
            require(miseName.matches(name)) { "Unsupported mise.toml tool name" }
            require(seen.add(name)) { "Duplicate mise.toml tool" }
            result += MiseDecl(name, miseExactRequest(assignment.groupValues[3].trim()))
            require(result.size <= MAX_DECLARATIONS) { "Too many mise.toml tools" }
        }
        require(!multiline) { "Unterminated mise.toml string" }
        return result
    }

    private fun miseExactRequest(value: String): String? {
        val request = when {
            value.startsWith('"') || value.startsWith('\'') -> miseQuoted(value)
            value.startsWith("{") && value.endsWith("}") -> {
                val version = miseInlineVersion.find(value) ?: return null
                version.groupValues[1].ifEmpty { version.groupValues[2] }
            }
            value.startsWith("[") && value.endsWith("]") -> return null
            else -> error("Unsupported mise.toml tool value")
        }
        return request.takeIf { miseExactVersion.matches(it) }
    }

    private fun parseMiseLock(text: String): Map<String, MiseLock> {
        val result = linkedMapOf<String, MiseLock>()
        var lockVersion: Int? = null
        var sawLockVersion = false
        var current: String? = null
        var version: String? = null
        var entries = 0
        var arrayLines = 0
        var inArray = false
        fun finish() {
            require(!inArray) { "Unterminated mise.lock array" }
            val name = current ?: return
            require(version != null && miseLockVersion.matches(version!!)) { "mise.lock tool is missing a version" }
            val previous = result[name]
            result[name] = when {
                previous == null -> MiseLock(version, false)
                previous.conflict || previous.version != version -> MiseLock(previous.version, true)
                else -> previous
            }
            current = null
            version = null
        }
        for (raw in text.lineSequence()) {
            val line = stripMiseComment(raw).trim()
            if (line.isEmpty()) continue
            if (inArray) {
                arrayLines++
                require(arrayLines <= 64 && line.length <= 512) { "mise.lock array is too long" }
                if (line == "]" || line.endsWith("]")) inArray = false
                else require(miseLockArrayItem.matches(line)) { "Unsupported mise.lock array item" }
                continue
            }
            if (line.startsWith("[[") || (line.startsWith("[") && line.endsWith("]"))) {
                finish()
                val tool = miseLockTool.matchEntire(line)
                if (tool != null) {
                    val name = tool.groupValues[1].ifEmpty { tool.groupValues[2] }
                    require(miseName.matches(name)) { "Unsupported mise.lock tool name" }
                    current = name
                    entries++
                    require(entries <= MAX_LOCK_ENTRIES) { "Too many mise.lock tools" }
                }
                continue
            }
            if (current == null) {
                val versionLine = miseLockfileVersion.matchEntire(line)
                if (versionLine != null) {
                    require(!sawLockVersion) { "Duplicate mise.lock version" }
                    sawLockVersion = true
                    lockVersion = versionLine.groupValues[1].toInt()
                    require(lockVersion in 0..8) { "Unsupported mise.lock version" }
                }
                continue
            }
            val openArray = miseLockOpenArray.matchEntire(line)
            if (openArray != null) {
                inArray = true
                arrayLines = 0
                continue
            }
            val field = miseLockField.matchEntire(line) ?: error("Unsupported mise.lock tool field")
            if (field.groupValues[1] == "version") {
                require(version == null) { "Duplicate mise.lock tool version" }
                version = field.groupValues[2].ifEmpty { field.groupValues[3] }
            }
        }
        finish()
        return result
    }

    private fun stripMiseComment(line: String): String {
        var quote: Char? = null
        for (index in line.indices) {
            val char = line[index]
            if (quote == null && (char == '"' || char == '\'')) quote = char
            else if (char == quote) quote = null
            if (char == '#' && quote == null) return line.substring(0, index)
        }
        require(quote == null) { "Unterminated mise string" }
        return line
    }

    private fun miseQuoted(value: String): String {
        val match = Regex("""^(?:\"([^\"\\\\]*)\"|'([^'\\\\]*)')$""").matchEntire(value)
            ?: error("Unsupported mise string")
        return match.groupValues[1].ifEmpty { match.groupValues[2] }
    }

    private val miseName = Regex("""[A-Za-z0-9][A-Za-z0-9._:/+-]{0,191}""")
    private val miseExactVersion = Regex("""v?[0-9]+(?:\.[0-9]+){1,4}(?:[-+][0-9A-Za-z.-]+)?""")
    private val miseLockVersion = Regex("""[A-Za-z0-9][A-Za-z0-9._+-]{0,127}""")
    private val miseAssignment = Regex("""^(?:([A-Za-z0-9][A-Za-z0-9._:/+-]*)|"([^"]+)")\s*=\s*(.+)$""")
    private val miseInlineVersion = Regex("""(?:^|[,{]\s*)version\s*=\s*(?:\"([^\"\\\\]*)\"|'([^'\\\\]*)')""")
    private val miseLockTool = Regex("""^\[\[tools\.(?:([A-Za-z0-9][A-Za-z0-9._:/+-]*)|"([^"]+)")\]\]$""")
    private val miseLockfileVersion = Regex("""^lockfile_version\s*=\s*([0-9]+)$""")
    private val miseLockField = Regex("""^([A-Za-z0-9_-]+)\s*=\s*(?:\"([^\"\\\\]*)\"|'([^'\\\\]*)'|\{.*}|\[.*]|true|false|[0-9]+)$""")
    private val miseLockOpenArray = Regex("""^[A-Za-z0-9_-]+\s*=\s*\[$""")
    private val miseLockArrayItem = Regex("""^(?:\"[^\"\\\\]*\"|'[^'\\\\]*'),?$""")
    private data class MiseDecl(val name: String, val exactVersion: String?)
    private data class MiseLock(val version: String?, val conflict: Boolean)

    /** Compares root helmfile release chart pins with helmfile.lock versions. */
    private fun checkHelmfileLock(project: File): Outcome {
        val yaml = File(project, "helmfile.yaml")
        val yml = File(project, "helmfile.yml")
        val hasYaml = present(yaml)
        val hasYml = present(yml)
        require(!(hasYaml && hasYml)) { "Both helmfile.yaml and helmfile.yml are present" }
        if (!hasYaml && !hasYml) return Outcome(emptyList(), "helmfile: no helmfile.yaml present.")
        val declared = parseHelmfileManifest(readText(if (hasYaml) yaml else yml, MANIFEST_BYTES))
        val locked = parseHelmfileLock(readText(File(project, "helmfile.lock"), LOCK_BYTES))
        val rows = declared.map { release ->
            val entry = release.lockKey?.let { locked[it] }
            val status = when {
                release.lockKey == null -> Status.UNCHECKED
                entry == null -> Status.MISSING_FROM_LOCK
                entry.conflict -> Status.UNCHECKED
                release.exactVersion == null -> Status.UNCHECKED
                entry.version == helmfileVersionKey(release.exactVersion) -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("helmfile", "releases", release.name, status)
        }.sortedBy { it.name }
        return summary(
            "helmfile",
            rows,
            "helmfile release chart pins compare with helmfile.lock versions. " +
                "An exact version compares after ignoring one leading v. " +
                "A range, missing version, local chart, or OCI chart stays unchecked. " +
                "The lock chart name and repository URL must match the release. " +
                "Included helmfiles, templates in compared fields, digests, lock-only charts, and full resolution are not compared. " +
                "No helmfile or helm command was executed.",
        )
    }

    private fun parseHelmfileManifest(text: String): List<HelmfileRelease> {
        val repositories = linkedMapOf<String, String>()
        val releases = mutableListOf<HelmfileRelease>()
        val releaseNames = mutableSetOf<String>()
        var section = ""
        var repoName: String? = null
        var repoUrl: String? = null
        var releaseName: String? = null
        var releaseChart: String? = null
        var releaseVersion: String? = null
        var releaseIndent = -1
        var skipIndent = -1
        fun flushRepo() {
            val name = repoName ?: return
            require(repoUrl != null) { "helmfile repository is missing a URL" }
            require(helmfileName.matches(name)) { "Unsupported helmfile repository name" }
            require(repositories.put(name, helmfileRepoUrl(repoUrl!!)) == null) { "Duplicate helmfile repository" }
            repoName = null
            repoUrl = null
        }
        fun flushRelease() {
            val name = releaseName ?: return
            require(releaseChart != null) { "helmfile release is missing a chart" }
            require(helmfileName.matches(name)) { "Unsupported helmfile release name" }
            require(releaseNames.add(name)) { "Duplicate helmfile release" }
            releases += helmfileRelease(name, releaseChart!!, releaseVersion, repositories)
            require(releases.size <= MAX_DECLARATIONS) { "Too many helmfile releases" }
            releaseName = null
            releaseChart = null
            releaseVersion = null
            releaseIndent = -1
            skipIndent = -1
        }
        for (raw in text.lineSequence()) {
            require(raw.trim() != "---") { "Unsupported helmfile document separator" }
            val line = stripHelmfileComment(raw)
            if (line.isBlank()) continue
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            val trimmed = line.trim()
            if (skipIndent >= 0) {
                if (indent > skipIndent) continue
                skipIndent = -1
            }
            if (indent == 0 && !trimmed.startsWith("-")) {
                flushRepo()
                flushRelease()
                val key = trimmed.substringBefore(':').trim()
                require(key !in setOf("bases", "helmfiles", "lockFilePath")) { "Unsupported helmfile include or lock path" }
                section = when (trimmed) {
                    "repositories:" -> "repositories"
                    "releases:" -> "releases"
                    else -> ""
                }
                continue
            }
            if (section == "repositories") {
                if (trimmed.startsWith("- ")) {
                    flushRepo()
                    val rest = trimmed.removePrefix("- ").trim()
                    require(rest.startsWith("name:")) { "Unsupported helmfile repository item" }
                    repoName = helmfileScalar(rest.removePrefix("name:").trim())
                    continue
                }
                val field = helmfileField.matchEntire(trimmed) ?: error("Unsupported helmfile repository field")
                when (field.groupValues[1]) {
                    "name" -> {
                        require(repoName == null) { "Duplicate helmfile repository name" }
                        repoName = helmfileScalar(field.groupValues[2])
                    }
                    "url" -> {
                        require(repoUrl == null) { "Duplicate helmfile repository URL" }
                        repoUrl = helmfileScalar(field.groupValues[2])
                    }
                }
                if (field.groupValues[2].isEmpty()) skipIndent = indent
                continue
            }
            if (section != "releases") continue
            if (trimmed.startsWith("- ")) {
                flushRelease()
                val rest = trimmed.removePrefix("- ").trim()
                require(rest.startsWith("name:")) { "Unsupported helmfile release item" }
                releaseName = helmfileScalar(rest.removePrefix("name:").trim())
                releaseIndent = indent
                continue
            }
            require(releaseName != null && indent > releaseIndent) { "Unsupported helmfile release field" }
            val field = helmfileField.matchEntire(trimmed) ?: error("Unsupported helmfile release field")
            when (field.groupValues[1]) {
                "chart" -> {
                    require(releaseChart == null) { "Duplicate helmfile release chart" }
                    releaseChart = helmfileScalar(field.groupValues[2])
                }
                "version" -> {
                    require(releaseVersion == null) { "Duplicate helmfile release version" }
                    releaseVersion = helmfileScalar(field.groupValues[2])
                }
                "name" -> error("Duplicate helmfile release name")
            }
            if (field.groupValues[2].isEmpty()) skipIndent = indent
        }
        flushRepo()
        flushRelease()
        return releases
    }

    private fun helmfileRelease(
        name: String,
        chart: String,
        version: String?,
        repositories: Map<String, String>,
    ): HelmfileRelease {
        require(!chart.contains("{{") && (version == null || !version.contains("{{"))) { "Unsupported helmfile template" }
        val exact = version?.let { helmfileExactVersion(it) }
        if (chart.startsWith(".") || chart.startsWith("/") || chart.startsWith("oci://") || !chart.contains('/')) {
            return HelmfileRelease(name, null, exact)
        }
        val repo = chart.substringBefore('/')
        val chartName = chart.substringAfter('/')
        require(helmfileName.matches(repo) && helmfileName.matches(chartName)) { "Unsupported helmfile chart" }
        val url = repositories[repo] ?: error("helmfile chart repository is not declared")
        return HelmfileRelease(name, "$chartName\n$url", exact)
    }

    private fun parseHelmfileLock(text: String): Map<String, HelmfileLock> {
        val result = linkedMapOf<String, HelmfileLock>()
        var name: String? = null
        var repository: String? = null
        var version: String? = null
        var inDependencies = false
        var entries = 0
        fun flush() {
            val chart = name ?: return
            require(repository != null && version != null) { "helmfile.lock dependency is incomplete" }
            require(helmfileName.matches(chart)) { "Unsupported helmfile.lock chart name" }
            val key = "$chart\n${helmfileRepoUrl(repository!!)}"
            val exact = helmfileExactVersion(version!!) ?: error("Unsupported helmfile.lock version")
            val normalized = helmfileVersionKey(exact)!!
            val previous = result[key]
            result[key] = when {
                previous == null -> HelmfileLock(normalized, false)
                previous.conflict || previous.version != normalized -> HelmfileLock(previous.version, true)
                else -> previous
            }
            name = null
            repository = null
            version = null
        }
        for (raw in text.lineSequence()) {
            val line = stripHelmfileComment(raw)
            if (line.isBlank()) continue
            val trimmed = line.trim()
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            if (indent == 0 && !trimmed.startsWith("-")) {
                flush()
                inDependencies = trimmed == "dependencies:"
                continue
            }
            if (!inDependencies) continue
            if (trimmed.startsWith("- ")) {
                flush()
                val rest = trimmed.removePrefix("- ").trim()
                require(rest.startsWith("name:")) { "Unsupported helmfile.lock dependency" }
                name = helmfileScalar(rest.removePrefix("name:").trim())
                entries++
                require(entries <= MAX_LOCK_ENTRIES) { "Too many helmfile.lock dependencies" }
                continue
            }
            val field = helmfileField.matchEntire(trimmed) ?: error("Unsupported helmfile.lock field")
            when (field.groupValues[1]) {
                "name" -> {
                    require(name == null) { "Duplicate helmfile.lock name" }
                    name = helmfileScalar(field.groupValues[2])
                }
                "repository" -> {
                    require(repository == null) { "Duplicate helmfile.lock repository" }
                    repository = helmfileScalar(field.groupValues[2])
                }
                "version" -> {
                    require(version == null) { "Duplicate helmfile.lock version" }
                    version = helmfileScalar(field.groupValues[2])
                }
            }
        }
        flush()
        return result
    }

    private fun helmfileExactVersion(value: String): String? {
        val trimmed = value.trim()
        return trimmed.takeIf { helmfileExact.matches(it) }
    }

    private fun helmfileVersionKey(value: String?): String? =
        value?.removePrefix("v")

    private fun helmfileRepoUrl(value: String): String {
        require(!value.contains("{{")) { "Unsupported helmfile template" }
        val trimmed = value.trim().trimEnd('/')
        require(trimmed.isNotEmpty() && trimmed.length <= 512) { "Unsupported helmfile repository URL" }
        return trimmed
    }

    private fun helmfileScalar(value: String): String {
        val trimmed = value.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= 512) { "Unsupported helmfile value" }
        if (trimmed.length >= 2 && ((trimmed.startsWith('"') && trimmed.endsWith('"')) || (trimmed.startsWith('\'') && trimmed.endsWith('\'')))) {
            return trimmed.substring(1, trimmed.length - 1)
        }
        require(!trimmed.startsWith('"') && !trimmed.startsWith('\'')) { "Unterminated helmfile quote" }
        return trimmed
    }

    private fun stripHelmfileComment(raw: String): String {
        var quoted: Char? = null
        for (index in raw.indices) {
            val char = raw[index]
            if (quoted != null) {
                if (char == quoted) quoted = null
            } else if (char == '"' || char == '\'') quoted = char
            else if (char == '#') return raw.substring(0, index)
        }
        require(quoted == null) { "Unterminated helmfile quote" }
        return raw
    }

    private val helmfileName = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,127}""")
    private val helmfileExact = Regex("""v?[0-9]+\.[0-9]+(?:\.[0-9]+)?(?:[-+][0-9A-Za-z.-]+)?""")
    private val helmfileField = Regex("""^([A-Za-z][A-Za-z0-9]*):\s*(.*)$""")
    private data class HelmfileRelease(val name: String, val lockKey: String?, val exactVersion: String?)
    private data class HelmfileLock(val version: String, val conflict: Boolean)

    private fun checkJsonnetLock(project: File): Outcome {
        val manifestFile = File(project, "jsonnetfile.json")
        if (!present(manifestFile)) return Outcome(emptyList(), "jsonnet: no jsonnetfile.json present.")
        val declared = parseJsonnetDependencies(readText(manifestFile, MANIFEST_BYTES), lock = false)
        val locked = parseJsonnetDependencies(readText(File(project, "jsonnetfile.lock.json"), LOCK_BYTES), lock = true)
            .associateBy { it.identity }
        val rows = declared.map { dep ->
            val entry = locked[dep.identity]
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.commit == null -> Status.UNCHECKED
                entry.commit == dep.commit -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("jsonnet", "dependencies", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "jsonnet",
            rows,
            "jsonnetfile.json git and local dependencies compare with jsonnetfile.lock.json sources. " +
                "A 40-character commit compares with the locked commit. " +
                "A branch, tag, or local directory stays unchecked when the lock contains that source. " +
                "Sums, lock-only dependencies, and full resolution are not compared. " +
                "No jb or jsonnet-bundler command was executed.",
        )
    }

    private fun parseJsonnetDependencies(text: String, lock: Boolean): List<JsonnetDep> {
        assertJsonUniqueObjectKeys(text)
        val root = JSONObject(text)
        if (root.has("version") && !root.isNull("version")) {
            val version = root.get("version")
            require(version is Int || version is Long) { "Unsupported jsonnetfile version" }
            require(version.toInt() == 1) { "Unsupported jsonnetfile version" }
        }
        require(root.has("dependencies") && root.get("dependencies") is JSONArray) { "Missing jsonnet dependencies" }
        val array = root.getJSONArray("dependencies")
        require(array.length() <= if (lock) MAX_LOCK_ENTRIES else MAX_DECLARATIONS) { "Too many jsonnet dependencies" }
        val result = mutableListOf<JsonnetDep>()
        val identities = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        for (index in 0 until array.length()) {
            val item = array.get(index)
            require(item is JSONObject) { "Unsupported jsonnet dependency" }
            val dep = jsonnetDep(item, lock)
            require(identities.add(dep.identity)) { "Duplicate jsonnet source" }
            require(names.add(dep.name)) { "Duplicate jsonnet dependency name" }
            result += dep
        }
        return result
    }

    private fun jsonnetDep(item: JSONObject, lock: Boolean): JsonnetDep {
        require(item.has("source") && item.get("source") is JSONObject) { "Missing jsonnet source" }
        require(item.has("version") && item.get("version") is String) { "Missing jsonnet version" }
        val version = item.getString("version")
        require(version.length <= 256) { "Unsupported jsonnet version" }
        val source = item.getJSONObject("source")
        val kinds = source.keys().asSequence().toList()
        require(kinds.size == 1) { "Unsupported jsonnet source" }
        val identity: String
        val fallback: String
        when (kinds.single()) {
            "git" -> {
                val git = source.get("git")
                require(git is JSONObject) { "Unsupported jsonnet git source" }
                require(git.has("remote") && git.get("remote") is String) { "Missing jsonnet remote" }
                val remote = jsonnetRemote(git.getString("remote"))
                val subdir = if (!git.has("subdir") || git.isNull("subdir")) "" else {
                    require(git.get("subdir") is String) { "Unsupported jsonnet subdir" }
                    jsonnetSubdir(git.getString("subdir"))
                }
                identity = "git\n$remote\n$subdir"
                fallback = if (subdir.isEmpty()) remote else "$remote#$subdir"
            }
            "local" -> {
                require(!lock || version.isEmpty()) { "Unsupported jsonnet local lock version" }
                val local = source.get("local")
                require(local is JSONObject) { "Unsupported jsonnet local source" }
                require(local.has("directory") && local.get("directory") is String) { "Missing jsonnet directory" }
                val directory = jsonnetDirectory(local.getString("directory"))
                identity = "local\n$directory"
                fallback = directory
            }
            else -> error("Unsupported jsonnet source")
        }
        val name = if (!item.has("name") || item.isNull("name")) fallback else {
            require(item.get("name") is String) { "Unsupported jsonnet name" }
            val value = item.getString("name").trim()
            require(value.isNotEmpty() && value.length <= 256) { "Unsupported jsonnet name" }
            value
        }
        val commit = if (lock) {
            if (identity.startsWith("local\n")) null else {
                require(jsonnetCommit.matches(version)) { "Unsupported jsonnet lock commit" }
                version.lowercase()
            }
        } else {
            version.takeIf { jsonnetCommit.matches(it) }?.lowercase()
        }
        return JsonnetDep(name, identity, commit)
    }

    private fun jsonnetRemote(value: String): String {
        val trimmed = value.trim().trimEnd('/').removeSuffix(".git").trimEnd('/')
        require(trimmed.isNotEmpty() && trimmed.length <= 512) { "Unsupported jsonnet remote" }
        return trimmed
    }

    private fun jsonnetSubdir(value: String): String {
        val trimmed = value.trim().trim('/')
        require(trimmed.length <= 512) { "Unsupported jsonnet subdir" }
        require(trimmed.isEmpty() || trimmed.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
            "Unsupported jsonnet subdir"
        }
        return trimmed
    }

    private fun jsonnetDirectory(value: String): String {
        val trimmed = value.trim().trimEnd('/')
        require(trimmed.isNotEmpty() && trimmed.length <= 512 && !trimmed.startsWith("/")) { "Unsupported jsonnet directory" }
        require(trimmed.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Unsupported jsonnet directory" }
        return trimmed
    }

    private val jsonnetCommit = Regex("""[0-9a-fA-F]{40}""")
    private data class JsonnetDep(val name: String, val identity: String, val commit: String?)

    private fun checkVendirLock(project: File): Outcome {
        val yml = File(project, "vendir.yml")
        val yaml = File(project, "vendir.yaml")
        val lockYml = File(project, "vendir.lock.yml")
        val lockYaml = File(project, "vendir.lock.yaml")
        require(!(present(yml) && present(yaml))) { "Both vendir.yml and vendir.yaml are present" }
        require(!(present(lockYml) && present(lockYaml))) { "Both vendir lock names are present" }
        if (!present(yml) && !present(yaml)) return Outcome(emptyList(), "vendir: no vendir.yml present.")
        val declared = parseVendirManifest(readText(if (present(yml)) yml else yaml, MANIFEST_BYTES))
        val locked = parseVendirLock(readText(if (present(lockYml)) lockYml else lockYaml, LOCK_BYTES))
        val rows = declared.map { item ->
            val entry = locked[item.key]
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                item.gitCommit != null && entry.gitSha == null -> Status.UNCHECKED
                item.gitCommit != null -> if (entry.gitSha == item.gitCommit) Status.MATCH else Status.DIFFERENT
                item.helmVersion != null && entry.helmVersion == null -> Status.UNCHECKED
                item.helmVersion != null -> if (entry.helmVersion == item.helmVersion) Status.MATCH else Status.DIFFERENT
                else -> Status.UNCHECKED
            }
            Row("vendir", "contents", item.key, status)
        }.sortedBy { it.name }
        return summary(
            "vendir",
            rows,
            "vendir.yml content paths compare with vendir.lock.yml. " +
                "A 40-character git ref compares with the locked sha. " +
                "An exact helm chart version compares with the locked chart version. " +
                "A branch, tag, image, or other source stays unchecked when the lock contains that path. " +
                "Include paths, lock-only contents, and full resolution are not compared. " +
                "No vendir command was executed.",
        )
    }

    private fun parseVendirManifest(text: String): List<VendirDecl> {
        val result = mutableListOf<VendirDecl>()
        val keys = mutableSetOf<String>()
        var inDirectories = false
        var directory: String? = null
        var content: String? = null
        var kind: String? = null
        var gitRef: String? = null
        var helmVersion: String? = null
        var block = ""
        var skipIndent = -1
        fun flushContent() {
            val dir = directory ?: return
            val path = content ?: return
            require(kind != null) { "vendir content is missing a source" }
            val key = "$dir/$path"
            require(keys.add(key)) { "Duplicate vendir content path" }
            val commit = if (kind == "git") gitRef?.takeIf { vendirSha.matches(it) }?.lowercase() else null
            val chart = if (kind == "helmChart") helmVersion?.let { vendirExactVersion(it) } else null
            result += VendirDecl(key, commit, chart)
            require(result.size <= MAX_DECLARATIONS) { "Too many vendir contents" }
            content = null
            kind = null
            gitRef = null
            helmVersion = null
            block = ""
        }
        fun flushDirectory() {
            flushContent()
            directory = null
        }
        for (raw in text.lineSequence()) {
            require(raw.trim() != "---") { "Unsupported vendir document separator" }
            val line = stripVendirComment(raw)
            if (line.isBlank()) continue
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            val trimmed = line.trim()
            if (skipIndent >= 0) {
                if (indent > skipIndent || (indent == skipIndent && trimmed.startsWith("-"))) continue
                skipIndent = -1
            }
            if (indent == 0 && !trimmed.startsWith("-")) {
                flushDirectory()
                inDirectories = trimmed == "directories:"
                block = ""
                continue
            }
            if (!inDirectories) continue
            if (trimmed.startsWith("- ")) {
                val rest = trimmed.removePrefix("- ").trim()
                require(rest.startsWith("path:")) { "Unsupported vendir list item" }
                val path = vendirPath(vendirScalar(rest.removePrefix("path:").trim()))
                if (indent == 0) {
                    flushDirectory()
                    directory = path
                } else {
                    require(directory != null) { "vendir content is outside a directory" }
                    flushContent()
                    content = path
                }
                block = ""
                continue
            }
            val field = vendirField.matchEntire(trimmed) ?: error("Unsupported vendir field")
            val key = field.groupValues[1]
            val value = field.groupValues[2]
            if (content != null && key in vendirSources) {
                require(kind == null) { "Duplicate vendir content source" }
                require(value.isEmpty()) { "Unsupported vendir source" }
                kind = key
                block = key
                continue
            }
            if (block == "git" && content != null && key == "ref") {
                require(gitRef == null) { "Duplicate vendir git ref" }
                gitRef = vendirScalar(value)
                continue
            }
            if (block == "helmChart" && content != null && key == "version") {
                require(helmVersion == null) { "Duplicate vendir helm version" }
                helmVersion = vendirScalar(value)
                continue
            }
            if (key == "contents" && value.isEmpty()) continue
            if (value.isEmpty()) skipIndent = indent
        }
        flushDirectory()
        return result
    }

    private fun parseVendirLock(text: String): Map<String, VendirLock> {
        val result = linkedMapOf<String, VendirLock>()
        var inDirectories = false
        var directory: String? = null
        var content: String? = null
        var kind: String? = null
        var gitSha: String? = null
        var helmVersion: String? = null
        var block = ""
        var skipIndent = -1
        var entries = 0
        var contentIndent = -1
        val pending = mutableListOf<Pair<String, VendirLock>>()
        fun flushContent() {
            val path = content ?: return
            require(path.isNotEmpty()) { "vendir.lock content path is missing" }
            require(kind != null) { "vendir.lock content is missing a source" }
            require(pending.none { it.first == path }) { "Duplicate vendir.lock content path" }
            val sha = if (kind == "git") {
                require(gitSha != null && vendirSha.matches(gitSha!!)) { "Unsupported vendir.lock git sha" }
                gitSha!!.lowercase()
            } else null
            val chart = if (kind == "helmChart") {
                require(helmVersion != null) { "vendir.lock helm chart is missing a version" }
                vendirExactVersion(helmVersion!!) ?: error("Unsupported vendir.lock helm version")
            } else null
            pending += path to VendirLock(sha, chart)
            entries++
            require(entries <= MAX_LOCK_ENTRIES) { "Too many vendir.lock contents" }
            content = null
            kind = null
            gitSha = null
            helmVersion = null
            block = ""
        }
        fun flushDirectory() {
            flushContent()
            if (pending.isEmpty() && directory.isNullOrEmpty()) {
                directory = null
                return
            }
            val dir = directory
            require(!dir.isNullOrEmpty()) { "vendir.lock directory path is missing" }
            for ((path, entry) in pending) {
                val key = "$dir/$path"
                require(key !in result) { "Duplicate vendir.lock content path" }
                result[key] = entry
            }
            pending.clear()
            directory = null
        }
        for (raw in text.lineSequence()) {
            require(raw.trim() != "---") { "Unsupported vendir document separator" }
            val line = stripVendirComment(raw)
            if (line.isBlank()) continue
            val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
            val trimmed = line.trim()
            if (skipIndent >= 0) {
                if (indent > skipIndent || (indent == skipIndent && trimmed.startsWith("-"))) continue
                skipIndent = -1
            }
            if (indent == 0 && !trimmed.startsWith("-")) {
                flushDirectory()
                inDirectories = trimmed == "directories:"
                block = ""
                continue
            }
            if (!inDirectories) continue
            if (trimmed.startsWith("- ")) {
                flushContent()
                val rest = trimmed.removePrefix("- ").trim()
                if (rest == "contents:") {
                    flushDirectory()
                    directory = ""
                    content = null
                } else if (rest.startsWith("path:")) {
                    flushDirectory()
                    directory = vendirPath(vendirScalar(rest.removePrefix("path:").trim()))
                    content = null
                } else if (rest.startsWith("git:") || rest.startsWith("helmChart:") || rest.startsWith("image:") ||
                    rest.startsWith("http:") || rest.startsWith("hg:") || rest.startsWith("imgpkgBundle:") ||
                    rest.startsWith("directory:") || rest.startsWith("manual:") || rest.startsWith("githubRelease:")
                ) {
                    require(directory != null) { "vendir.lock content is outside a directory" }
                    val source = rest.substringBefore(':')
                    require(rest.substringAfter(':').trim().isEmpty()) { "Unsupported vendir.lock source" }
                    content = ""
                    contentIndent = indent
                    kind = source
                    block = source
                } else {
                    error("Unsupported vendir.lock list item")
                }
                continue
            }
            val field = vendirField.matchEntire(trimmed) ?: error("Unsupported vendir.lock field")
            val key = field.groupValues[1]
            val value = field.groupValues[2]
            if (key == "path" && content != null && indent > contentIndent) {
                require(content!!.isEmpty()) { "Duplicate vendir.lock content path" }
                content = vendirPath(vendirScalar(value))
                continue
            }
            if (key == "path") {
                flushContent()
                require(directory == null || directory!!.isEmpty()) { "Duplicate vendir.lock directory path" }
                directory = vendirPath(vendirScalar(value))
                continue
            }
            if (block == "git" && key == "sha") {
                require(gitSha == null) { "Duplicate vendir.lock git sha" }
                gitSha = vendirScalar(value)
                continue
            }
            if (block == "helmChart" && key == "version") {
                require(helmVersion == null) { "Duplicate vendir.lock helm version" }
                helmVersion = vendirScalar(value)
                continue
            }
            if (key == "contents" && value.isEmpty()) continue
            if (value.isEmpty()) skipIndent = indent
        }
        flushDirectory()
        return result
    }

    private fun vendirExactVersion(value: String): String? {
        val trimmed = value.trim().removePrefix("v")
        return trimmed.takeIf { vendirVersion.matches(it) }
    }

    private fun vendirPath(value: String): String {
        val trimmed = value.trim().trimEnd('/')
        require(vendirPathPattern.matches(trimmed)) { "Unsupported vendir path" }
        require(trimmed.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Unsupported vendir path" }
        return trimmed
    }

    private fun vendirScalar(value: String): String {
        val trimmed = value.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= 512) { "Unsupported vendir value" }
        require(!trimmed.contains("{{")) { "Unsupported vendir template" }
        if (trimmed.length >= 2 && ((trimmed.startsWith('"') && trimmed.endsWith('"')) || (trimmed.startsWith('\'') && trimmed.endsWith('\'')))) {
            return trimmed.substring(1, trimmed.length - 1)
        }
        require(!trimmed.startsWith('"') && !trimmed.startsWith('\'')) { "Unterminated vendir quote" }
        return trimmed
    }

    private fun stripVendirComment(raw: String): String {
        var quoted: Char? = null
        for (index in raw.indices) {
            val char = raw[index]
            if (quoted != null) {
                if (char == quoted) quoted = null
            } else if (char == '"' || char == '\'') quoted = char
            else if (char == '#') return raw.substring(0, index)
        }
        require(quoted == null) { "Unterminated vendir quote" }
        return raw
    }

    private val vendirSources = setOf("git", "helmChart", "image", "http", "hg", "imgpkgBundle", "directory", "manual", "githubRelease")
    private val vendirSha = Regex("""[0-9a-fA-F]{40}""")
    private val vendirVersion = Regex("""[0-9]+\.[0-9]+(?:\.[0-9]+)?(?:[-+][0-9A-Za-z.-]+)?""")
    private val vendirField = Regex("""^([A-Za-z][A-Za-z0-9]*):\s*(.*)$""")
    private val vendirPathPattern = Regex("""[A-Za-z0-9._@+-][A-Za-z0-9._@+/-]{0,255}""")
    private data class VendirDecl(val key: String, val gitCommit: String?, val helmVersion: String?)
    private data class VendirLock(val gitSha: String?, val helmVersion: String?)

    private fun checkScarbLock(project: File): Outcome {
        val manifestFile = File(project, "Scarb.toml")
        if (!present(manifestFile)) return Outcome(emptyList(), "scarb: no Scarb.toml present.")
        val declared = parseScarbManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseScarbLock(readText(File(project, "Scarb.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val version = locked[dep.name]
            val status = when {
                version == null && dep.name in scarbCorePackages -> Status.UNCHECKED
                version == null -> Status.MISSING_FROM_LOCK
                dep.kind == ScarbKind.UNCHECKED -> Status.UNCHECKED
                dep.kind == ScarbKind.EXACT -> if (version.substringBefore('+') == dep.version) Status.MATCH else Status.DIFFERENT
                else -> if (cargoCaretMatches(dep.version!!, version)) Status.MATCH else Status.DIFFERENT
            }
            Row("scarb", dep.section, dep.name, status)
        }.sortedWith(compareBy({ it.section }, { it.name }))
        return summary(
            "scarb",
            rows,
            "Scarb.toml dependency strings compare with Scarb.lock versions. " +
                "A plain stable version uses Cargo caret rules, and an = pin compares exactly. " +
                "A range, git, or path dependency stays unchecked when the lock contains that package. " +
                "starknet, assert_macros, and cairo_test stay unchecked when the lock omits them. " +
                "Workspaces, lock-only packages, and full resolution are not compared. " +
                "No scarb command was executed.",
        )
    }

    private fun parseScarbManifest(text: String): List<ScarbDecl> {
        require(!text.contains("\"\"\"") && !text.contains("'''")) { "Unsupported Scarb string" }
        val sections = setOf("dependencies", "dev-dependencies", "build-dependencies")
        val result = mutableListOf<ScarbDecl>()
        val seen = mutableSetOf<String>()
        var table: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line.startsWith("[[")) {
                table = null
                continue
            }
            if (line.startsWith("[")) {
                val name = line.removePrefix("[").removeSuffix("]").trim()
                require(name != "workspace" && !name.startsWith("workspace.")) { "Scarb workspace manifests are not compared" }
                require(!name.contains("dependencies") || name in sections) { "Unsupported Scarb dependency table" }
                table = name
                continue
            }
            val section = table ?: continue
            if (section !in sections) continue
            val parts = line.split("=", limit = 2)
            require(parts.size == 2) { "Unsupported Scarb dependency" }
            val name = parts[0].trim().removeSurrounding("\"")
            require(scarbName.matches(name) && seen.add(name)) { "Unsupported or duplicate Scarb dependency" }
            result += scarbDecl(section, name, parts[1].trim())
            require(result.size <= MAX_DECLARATIONS) { "Too many Scarb dependencies" }
        }
        return result
    }

    private fun scarbDecl(section: String, name: String, raw: String): ScarbDecl {
        if (raw.startsWith("\"") && raw.endsWith("\"") && raw.length >= 2) {
            return scarbRequirement(section, name, raw.substring(1, raw.length - 1))
        }
        require(raw.startsWith("{") && raw.endsWith("}")) { "Unsupported Scarb dependency" }
        val body = raw.substring(1, raw.length - 1)
        require(!body.contains('{') && !body.contains('}')) { "Unsupported Scarb dependency table" }
        val fields = body.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val values = linkedMapOf<String, String>()
        for (field in fields) {
            val parts = field.split("=", limit = 2)
            require(parts.size == 2) { "Unsupported Scarb dependency field" }
            val key = parts[0].trim()
            val value = parts[1].trim()
            require(value.startsWith("\"") && value.endsWith("\"") && value.length >= 2) { "Unsupported Scarb dependency value" }
            require(values.put(key, value.substring(1, value.length - 1)) == null) { "Duplicate Scarb dependency field" }
        }
        if ("git" in values || "path" in values || "registry" in values) {
            return ScarbDecl(section, name, ScarbKind.UNCHECKED, null)
        }
        val version = values["version"] ?: error("Scarb dependency is missing a version")
        require(values.keys == setOf("version")) { "Unsupported Scarb dependency table" }
        return scarbRequirement(section, name, version)
    }

    private fun scarbRequirement(section: String, name: String, raw: String): ScarbDecl {
        val value = raw.trim()
        if (value.startsWith("=")) {
            val version = value.substring(1).trim()
            return if (stableSemver.matches(version)) ScarbDecl(section, name, ScarbKind.EXACT, version)
            else ScarbDecl(section, name, ScarbKind.UNCHECKED, null)
        }
        val plain = value.removePrefix("^")
        return if (stableSemver.matches(plain)) ScarbDecl(section, name, ScarbKind.CARET, plain)
        else ScarbDecl(section, name, ScarbKind.UNCHECKED, null)
    }

    private fun parseScarbLock(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var inPackage = false
        var name: String? = null
        var version: String? = null
        var array = false
        var lockVersion = false
        fun flush() {
            if (!inPackage) return
            val pkg = name
            val ver = version
            require(pkg != null && ver != null && scarbName.matches(pkg) && cargoVersion.matches(ver)) { "Unsupported Scarb.lock package" }
            require(result.put(pkg, ver) == null) { "Duplicate Scarb.lock package" }
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many Scarb.lock packages" }
        }
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (array) {
                if (line == "]") array = false
                else require(line.matches(Regex(""""[A-Za-z][A-Za-z0-9_-]{0,63}",?"""))) { "Unsupported Scarb.lock dependency" }
                continue
            }
            when {
                line == "[[package]]" -> { flush(); inPackage = true; name = null; version = null }
                line.startsWith("[") -> { flush(); inPackage = false; name = null; version = null }
                !inPackage && line == "version = 1" -> { require(!lockVersion); lockVersion = true }
                !inPackage -> error("Unsupported Scarb.lock line")
                line.startsWith("dependencies") -> {
                    require(line == "dependencies = [") { "Unsupported Scarb.lock dependencies" }
                    array = true
                }
                else -> {
                    val n = Regex("""^name\s*=\s*"([^"]+)"\s*$""").matchEntire(line)
                    val v = Regex("""^version\s*=\s*"([^"]+)"\s*$""").matchEntire(line)
                    val s = Regex("""^source\s*=\s*"[^"]+"\s*$""").matchEntire(line)
                    val c = Regex("""^checksum\s*=\s*"[^"]+"\s*$""").matchEntire(line)
                    when {
                        n != null -> { require(name == null); name = n.groupValues[1] }
                        v != null -> { require(version == null); version = v.groupValues[1] }
                        s != null || c != null -> {}
                        else -> error("Unsupported Scarb.lock field")
                    }
                }
            }
        }
        require(!array) { "Unterminated Scarb.lock dependencies" }
        flush()
        require(lockVersion) { "Unsupported Scarb.lock version" }
        require(result.isNotEmpty()) { "Scarb.lock has no packages" }
        return result
    }

    private val scarbName = Regex("""[A-Za-z][A-Za-z0-9_-]{0,63}""")
    private val scarbCorePackages = setOf("starknet", "assert_macros", "cairo_test")
    private enum class ScarbKind { EXACT, CARET, UNCHECKED }
    private data class ScarbDecl(val section: String, val name: String, val kind: ScarbKind, val version: String?)

    private fun checkBerkshelfLock(project: File): Outcome {
        val manifestFile = File(project, "Berksfile")
        if (!present(manifestFile)) return Outcome(emptyList(), "berkshelf: no Berksfile present.")
        val declared = parseBerksfile(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseBerksfileLock(readText(File(project, "Berksfile.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val version = locked[dep.name]
            val status = when {
                version == null -> Status.MISSING_FROM_LOCK
                dep.exact == null -> Status.UNCHECKED
                version == dep.exact -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("berkshelf", "cookbooks", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "berkshelf",
            rows,
            "Berksfile cookbook declarations compare with Berksfile.lock GRAPH versions. " +
                "An exact version, with or without a leading =, compares with the locked version. " +
                "A range, unversioned cookbook, git ref, or path stays unchecked when the lock contains that cookbook. " +
                "Groups, lock-only cookbooks, and full resolution are not compared. " +
                "No berks command was executed.",
        )
    }

    private fun parseBerksfile(text: String): List<BerksDecl> {
        val result = mutableListOf<BerksDecl>()
        val seen = mutableSetOf<String>()
        val pending = StringBuilder()
        fun flush() {
            val line = pending.toString().trim()
            pending.clear()
            if (line.isEmpty()) return
            if (line.startsWith("source ") || line.startsWith("source(")) {
                require(berksSource.matches(line)) { "Unsupported Berksfile source" }
                return
            }
            require(line.startsWith("cookbook")) { "Unsupported Berksfile line" }
            val decl = parseBerksCookbook(line)
            require(seen.add(decl.name)) { "Duplicate Berksfile cookbook" }
            result += decl
            require(result.size <= MAX_DECLARATIONS) { "Too many Berksfile cookbooks" }
        }
        for (raw in text.lineSequence()) {
            val line = stripBerksComment(raw).trim()
            if (line.isEmpty() && pending.isEmpty()) continue
            if (pending.isNotEmpty()) pending.append(' ')
            pending.append(line)
            if (!pending.endsWith(",")) flush()
        }
        require(pending.isEmpty()) { "Unterminated Berksfile cookbook" }
        return result
    }

    private fun parseBerksCookbook(line: String): BerksDecl {
        val match = berksCookbook.matchEntire(line) ?: error("Unsupported Berksfile cookbook")
        val name = match.groupValues[2]
        require(berksName.matches(name)) { "Unsupported Berksfile cookbook name" }
        val rest = match.groupValues[3].trim().removePrefix(",").trim()
        if (rest.isEmpty()) return BerksDecl(name, null)
        val constraint = berksQuoted.find(rest)
        var exact: String? = null
        var remainder = rest
        if (constraint != null && constraint.range.first == 0) {
            exact = berksExact(constraint.groupValues[2])
            remainder = rest.substring(constraint.range.last + 1).trim().removePrefix(",").trim()
        }
        if (remainder.isNotEmpty()) {
            val options = remainder.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            require(options.isNotEmpty()) { "Unsupported Berksfile cookbook options" }
            for (option in options) {
                val parts = option.split(':', limit = 2)
                require(parts.size == 2) { "Unsupported Berksfile cookbook option" }
                val key = parts[0].trim()
                val value = parts[1].trim()
                require(key in berksOptionKeys) { "Unsupported Berksfile cookbook option" }
                require(berksQuoted.matches(value) || berksBare.matches(value)) { "Unsupported Berksfile cookbook option value" }
            }
            return BerksDecl(name, null)
        }
        return BerksDecl(name, exact)
    }

    private fun berksExact(raw: String): String? {
        val value = raw.trim().removePrefix("=").trim()
        return if (berksVersion.matches(value) && !raw.trim().startsWith("~") && !raw.contains('>') && !raw.contains('<')) value else null
    }

    private fun parseBerksfileLock(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var section = ""
        var sawGraph = false
        for (raw in text.lineSequence()) {
            if (raw.isBlank()) continue
            if (!raw.startsWith(" ") && !raw.startsWith("\t")) {
                section = raw.trim()
                require(section in setOf("DEPENDENCIES", "GRAPH")) { "Unsupported Berksfile.lock section" }
                if (section == "GRAPH") sawGraph = true
                continue
            }
            if (section != "GRAPH") continue
            if (raw.startsWith("    ") || raw.startsWith("\t\t")) continue
            val match = berksGraph.matchEntire(raw.trim()) ?: error("Unsupported Berksfile.lock graph entry")
            val name = match.groupValues[1]
            val version = match.groupValues[2]
            require(berksName.matches(name) && berksVersion.matches(version)) { "Unsupported Berksfile.lock cookbook" }
            require(result.put(name, version) == null) { "Duplicate Berksfile.lock cookbook" }
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many Berksfile.lock cookbooks" }
        }
        require(sawGraph && result.isNotEmpty()) { "Berksfile.lock has no GRAPH cookbooks" }
        return result
    }

    private fun stripBerksComment(raw: String): String {
        var quoted: Char? = null
        for (index in raw.indices) {
            val char = raw[index]
            if (quoted != null) {
                if (char == quoted) quoted = null
            } else if (char == '\'' || char == '"') quoted = char
            else if (char == '#') return raw.substring(0, index)
        }
        require(quoted == null) { "Unterminated Berksfile quote" }
        return raw
    }

    private val berksName = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,63}""")
    private val berksVersion = Regex("""[0-9]+(?:\.[0-9A-Za-z]+)*""")
    private val berksCookbook = Regex("""^cookbook\s*(?:\(\s*)?(['"])([^'"]+)\1\s*(.*?)(?:\s*\))?$""")
    private val berksQuoted = Regex("""(['"])(.*?)\1""")
    private val berksBare = Regex("""[A-Za-z0-9._/-]{1,256}""")
    private val berksSource = Regex("""^source\s*(?:\(\s*)?(['"])[^'"]+\1\s*\)?$""")
    private val berksGraph = Regex("""^([A-Za-z0-9][A-Za-z0-9._-]{0,63}) \(([0-9]+(?:\.[0-9A-Za-z]+)*)\)$""")
    private val berksOptionKeys = setOf("git", "ref", "path", "branch", "tag", "github")
    private data class BerksDecl(val name: String, val exact: String?)

    private fun checkIdfLock(project: File): Outcome {
        val rootManifest = File(project, "idf_component.yml")
        val mainDir = File(project, "main")
        val mainManifest = File(mainDir, "idf_component.yml")
        val hasRoot = present(rootManifest)
        val hasMain = present(mainManifest)
        require(!(hasRoot && hasMain)) { "Both ESP-IDF component manifests are present" }
        if (!hasRoot && !hasMain) return Outcome(emptyList(), "idf: no idf_component.yml present.")
        if (hasMain) {
            require(Files.isDirectory(mainDir.toPath(), LinkOption.NOFOLLOW_LINKS) &&
                mainDir.canonicalFile == mainDir.absoluteFile) { "ESP-IDF main directory must be a real directory" }
        }
        val manifestFile = if (hasRoot) rootManifest else mainManifest
        val declared = parseIdfManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseIdfLock(readText(File(project, "dependencies.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val version = locked[dep.name]
            val status = when {
                version == null -> Status.MISSING_FROM_LOCK
                dep.kind == IdfKind.UNCHECKED -> Status.UNCHECKED
                dep.kind == IdfKind.EXACT -> if (idfComparable(version) == dep.version) Status.MATCH else Status.DIFFERENT
                else -> if (cargoCaretMatches(dep.version!!, idfComparable(version))) Status.MATCH else Status.DIFFERENT
            }
            Row("idf", "dependencies", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "idf",
            rows,
            "idf_component.yml dependency versions compare with dependencies.lock. " +
                "A caret version compares with Cargo caret rules, and an exact version compares directly. " +
                "A trailing ~ rebuild suffix on the locked version is ignored. " +
                "A range, git, or path dependency stays unchecked when the lock contains that component. " +
                "Component manifests outside the project root and main/, lock-only components, and full resolution are not compared. " +
                "No idf.py command was executed.",
        )
    }

    private fun parseIdfManifest(text: String): List<IdfDecl> {
        val result = mutableListOf<IdfDecl>()
        val seen = mutableSetOf<String>()
        var inDependencies = false
        var current: String? = null
        var version: String? = null
        var sourced = false
        fun flush() {
            val name = current ?: return
            require(idfName.matches(name) && seen.add(name)) { "Unsupported or duplicate ESP-IDF dependency" }
            val declared = version
            val kind = when {
                sourced || declared == null -> IdfKind.UNCHECKED
                declared.startsWith("^") && stableSemver.matches(declared.substring(1)) -> IdfKind.CARET
                stableSemver.matches(declared) -> IdfKind.EXACT
                else -> IdfKind.UNCHECKED
            }
            val comparable = if (kind == IdfKind.CARET) declared!!.substring(1) else declared
            result += IdfDecl(name, kind, comparable)
            require(result.size <= MAX_DECLARATIONS) { "Too many ESP-IDF dependencies" }
            current = null
            version = null
            sourced = false
        }
        for (raw in text.lineSequence()) {
            val line = stripIdfComment(raw)
            if (line.isBlank()) continue
            val indent = line.indexOfFirst { it != ' ' }.let { if (it < 0) line.length else it }
            val trimmed = line.trim()
            if (indent == 0) {
                flush()
                inDependencies = trimmed == "dependencies:"
                if (!inDependencies) require(trimmed.endsWith(":")) { "Unsupported ESP-IDF manifest line" }
                continue
            }
            if (!inDependencies) continue
            if (indent == 2) {
                flush()
                val parts = trimmed.split(":", limit = 2)
                require(parts.size == 2) { "Unsupported ESP-IDF dependency" }
                current = parts[0].trim().removeSurrounding("\"")
                val value = parts[1].trim()
                if (value.isNotEmpty()) version = idfScalar(value)
                continue
            }
            require(current != null && indent >= 4) { "Unsupported ESP-IDF dependency indent" }
            if (indent > 4) continue
            val parts = trimmed.split(":", limit = 2)
            require(parts.size == 2) { "Unsupported ESP-IDF dependency field" }
            when (parts[0].trim()) {
                "version" -> {
                    require(version == null) { "Duplicate ESP-IDF dependency version" }
                    version = idfScalar(parts[1].trim())
                }
                "git", "path", "override_path" -> sourced = true
                else -> {}
            }
        }
        flush()
        return result
    }

    private fun parseIdfLock(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var section = ""
        var current: String? = null
        var version: String? = null
        var lockVersion = false
        fun flush() {
            val name = current ?: return
            val ver = version
            require(idfName.matches(name) && ver != null && idfLockVersion.matches(ver)) { "Unsupported dependencies.lock component" }
            require(result.put(name, ver) == null) { "Duplicate dependencies.lock component" }
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many dependencies.lock components" }
            current = null
            version = null
        }
        for (raw in text.lineSequence()) {
            val line = stripIdfComment(raw)
            if (line.isBlank()) continue
            val indent = line.indexOfFirst { it != ' ' }.let { if (it < 0) line.length else it }
            val trimmed = line.trim()
            if (indent == 0) {
                if (trimmed.startsWith("- ")) {
                    require(section in setOf("direct_dependencies", "targets")) { "Unsupported dependencies.lock list" }
                    continue
                }
                flush()
                val parts = trimmed.split(":", limit = 2)
                require(parts.size == 2) { "Unsupported dependencies.lock line" }
                section = parts[0].trim()
                require(section in setOf("dependencies", "direct_dependencies", "manifest_hash", "targets", "target", "version")) {
                    "Unsupported dependencies.lock section"
                }
                if (section == "version") {
                    require(!lockVersion && parts[1].trim() in setOf("1.0.0", "2.0.0", "3.0.0")) { "Unsupported dependencies.lock version" }
                    lockVersion = true
                }
                continue
            }
            if (section != "dependencies") continue
            if (indent == 2) {
                flush()
                require(trimmed.endsWith(":")) { "Unsupported dependencies.lock component" }
                current = trimmed.removeSuffix(":").trim().removeSurrounding("\"")
                continue
            }
            require(current != null) { "Unsupported dependencies.lock indent" }
            if (indent > 4) continue
            require(indent == 4) { "Unsupported dependencies.lock indent" }
            if (trimmed.startsWith("version:")) {
                require(version == null) { "Duplicate dependencies.lock version" }
                version = idfScalar(trimmed.substringAfter(":").trim())
            }
        }
        flush()
        require(lockVersion && result.isNotEmpty()) { "dependencies.lock has no components" }
        return result
    }

    private fun idfComparable(version: String): String = version.replace(Regex("""~[0-9]+$"""), "")

    private fun idfScalar(raw: String): String {
        val value = raw.trim()
        require(value.isNotEmpty() && value.length <= 128) { "Unsupported ESP-IDF version" }
        if ((value.startsWith("\"") && value.endsWith("\"")) || (value.startsWith("'") && value.endsWith("'"))) {
            return value.substring(1, value.length - 1)
        }
        require(!value.startsWith("\"") && !value.startsWith("'")) { "Unterminated ESP-IDF quote" }
        return value
    }

    private fun stripIdfComment(raw: String): String {
        var quoted: Char? = null
        for (index in raw.indices) {
            val char = raw[index]
            if (quoted != null) {
                if (char == quoted) quoted = null
            } else if (char == '"' || char == '\'') quoted = char
            else if (char == '#') return raw.substring(0, index)
        }
        require(quoted == null) { "Unterminated ESP-IDF quote" }
        return raw
    }

    private val idfName = Regex("""[A-Za-z0-9][A-Za-z0-9._/-]{0,127}""")
    private val idfLockVersion = Regex("""[0-9]+(?:\.[0-9A-Za-z]+)*(?:~[0-9]+)?""")
    private enum class IdfKind { EXACT, CARET, UNCHECKED }
    private data class IdfDecl(val name: String, val kind: IdfKind, val version: String?)

    private fun checkAlireLock(project: File): Outcome {
        val manifestFile = File(project, "alire.toml")
        if (!present(manifestFile)) return Outcome(emptyList(), "alire: no alire.toml present.")
        val declared = parseAlireManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseAlireLock(readText(File(project, "alire.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val version = locked[dep.name]
            val status = when {
                version == null -> Status.MISSING_FROM_LOCK
                dep.exact == null || version.isEmpty() -> Status.UNCHECKED
                version == dep.exact -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("alire", "depends-on", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "alire",
            rows,
            "alire.toml depends-on crates compare with alire.lock release versions. " +
                "An exact version compares with the locked release. " +
                "A caret, tilde, or other constraint stays unchecked when the lock contains that crate. " +
                "Conditional dependencies, lock-only crates, and full resolution are not compared. " +
                "No alr command was executed.",
        )
    }

    private fun parseAlireManifest(text: String): List<AlireDecl> {
        val result = mutableListOf<AlireDecl>()
        val seen = mutableSetOf<String>()
        var inDepends = false
        var multiline: String? = null
        for (raw in text.lineSequence()) {
            if (multiline != null) {
                if (raw.contains(multiline)) multiline = null
                continue
            }
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val triple = when {
                line.contains("\"\"\"") -> "\"\"\""
                line.contains("'''") -> "'''"
                else -> null
            }
            if (triple != null) {
                val start = line.indexOf(triple)
                require(!inDepends) { "Unsupported Alire string" }
                if (line.indexOf(triple, start + 3) < 0) multiline = triple
                continue
            }
            if (line.startsWith("[")) {
                require(!line.startsWith("[depends-on.")) { "Conditional Alire dependencies are not compared" }
                inDepends = line == "[[depends-on]]"
                continue
            }
            if (!inDepends) continue
            val parts = line.split("=", limit = 2)
            require(parts.size == 2) { "Unsupported Alire dependency" }
            val name = parts[0].trim().removeSurrounding("\"")
            val value = parts[1].trim()
            require(alireName.matches(name) && seen.add(name)) { "Unsupported or duplicate Alire dependency" }
            require(value.startsWith("\"") && value.endsWith("\"") && value.length >= 2) { "Unsupported Alire dependency version" }
            val version = value.substring(1, value.length - 1).trim()
            val exact = if (alireExact.matches(version)) version else null
            result += AlireDecl(name, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many Alire dependencies" }
        }
        return result
    }

    private fun parseAlireLock(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var inState = false
        var inRelease = false
        var crate: String? = null
        var version: String? = null
        fun flush() {
            val name = crate ?: return
            require(alireName.matches(name)) { "Unsupported alire.lock crate" }
            require(result.put(name, version.orEmpty()) == null) { "Duplicate alire.lock crate" }
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many alire.lock crates" }
            crate = null
            version = null
        }
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            when {
                line == "[[solution.state]]" -> { flush(); inState = true; inRelease = false }
                line == "[solution.state.release]" -> { require(inState); inRelease = true }
                line.startsWith("[") -> {
                    if (inState && !line.startsWith("[solution.state.release")) flush()
                    inState = line.startsWith("[solution.state")
                    inRelease = line == "[solution.state.release]"
                }
                inState && !inRelease && line.startsWith("crate") -> {
                    val match = Regex("""^crate\s*=\s*"([^"]+)"\s*$""").matchEntire(line) ?: error("Unsupported alire.lock crate")
                    require(crate == null)
                    crate = match.groupValues[1]
                }
                inState && inRelease && line.startsWith("version") -> {
                    val match = Regex("""^version\s*=\s*"([^"]+)"\s*$""").matchEntire(line) ?: error("Unsupported alire.lock version")
                    require(version == null)
                    version = match.groupValues[1]
                }
            }
        }
        flush()
        require(result.isNotEmpty() || text.contains("solved = true")) { "alire.lock has no solution" }
        return result
    }

    private val alireName = Regex("""[A-Za-z][A-Za-z0-9_-]{0,63}""")
    private val alireExact = Regex("""[0-9]+(?:\.[0-9A-Za-z]+)*""")
    private data class AlireDecl(val name: String, val exact: String?)

    private fun checkSoldeerLock(project: File): Outcome {
        val manifestFile = File(project, "foundry.toml")
        if (!present(manifestFile)) return Outcome(emptyList(), "soldeer: no foundry.toml present.")
        val declared = parseFoundryDependencies(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseSoldeerLock(readText(File(project, "soldeer.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val version = locked[dep.name]
            val status = when {
                version == null -> Status.MISSING_FROM_LOCK
                dep.exact == null -> Status.UNCHECKED
                version == dep.exact -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("soldeer", "dependencies", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "soldeer",
            rows,
            "foundry.toml dependencies compare with soldeer.lock versions. " +
                "An exact version compares with the locked version. " +
                "A range or other constraint stays unchecked when the lock contains that dependency. " +
                "Git revisions, checksums, lock-only dependencies, and full resolution are not compared. " +
                "No forge or soldeer command was executed.",
        )
    }

    private fun parseFoundryDependencies(text: String): List<SoldeerDecl> {
        val result = mutableListOf<SoldeerDecl>()
        val seen = mutableSetOf<String>()
        var inDependencies = false
        var multiline: String? = null
        for (raw in text.lineSequence()) {
            if (multiline != null) {
                if (raw.contains(multiline)) multiline = null
                continue
            }
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val triple = when {
                line.contains("\"\"\"") -> "\"\"\""
                line.contains("'''") -> "'''"
                else -> null
            }
            if (triple != null) {
                val start = line.indexOf(triple)
                require(!inDependencies) { "Unsupported foundry string" }
                if (line.indexOf(triple, start + 3) < 0) multiline = triple
                continue
            }
            if (line.startsWith("[")) {
                inDependencies = line == "[dependencies]"
                continue
            }
            if (!inDependencies) continue
            val parts = line.split("=", limit = 2)
            require(parts.size == 2) { "Unsupported foundry dependency" }
            val name = unquoteToml(parts[0].trim())
            require(soldeerName.matches(name) && seen.add(name)) { "Unsupported or duplicate foundry dependency" }
            val exact = soldeerManifestVersion(parts[1].trim())
            result += SoldeerDecl(name, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many foundry dependencies" }
        }
        return result
    }

    private fun soldeerManifestVersion(value: String): String? {
        if (value.startsWith("\"") && value.endsWith("\"") && value.length >= 2) {
            val version = value.substring(1, value.length - 1).trim()
            return if (soldeerExact.matches(version)) version else null
        }
        require(value.startsWith("{") && value.endsWith("}")) { "Unsupported foundry dependency" }
        val body = value.substring(1, value.length - 1)
        val version = Regex("""(?:^|,)\s*version\s*=\s*"([^"]+)"""").find(body)?.groupValues?.get(1)?.trim()
        return if (version != null && soldeerExact.matches(version)) version else null
    }

    private fun parseSoldeerLock(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var inDependency = false
        var sawVersionHeader = false
        var name: String? = null
        var version: String? = null
        fun flush() {
            if (!inDependency) return
            val dep = name ?: error("soldeer.lock dependency is missing a name")
            val locked = version ?: error("soldeer.lock dependency is missing a version")
            require(soldeerName.matches(dep)) { "Unsupported soldeer.lock name" }
            require(result.put(dep, locked) == null) { "Duplicate soldeer.lock dependency" }
            require(result.size <= MAX_LOCK_ENTRIES) { "Too many soldeer.lock dependencies" }
            name = null
            version = null
            inDependency = false
        }
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            when {
                line == "[[dependencies]]" -> { flush(); inDependency = true }
                line.startsWith("[") -> { flush(); error("Unsupported soldeer.lock table") }
                !inDependency && line.startsWith("version") -> {
                    require(!sawVersionHeader)
                    val match = Regex("""^version\s*=\s*([0-9]+)\s*$""").matchEntire(line) ?: error("Unsupported soldeer.lock version")
                    require(match.groupValues[1] == "1" || match.groupValues[1] == "2") { "Unsupported soldeer.lock version" }
                    sawVersionHeader = true
                }
                inDependency -> {
                    val parts = line.split("=", limit = 2)
                    require(parts.size == 2) { "Unsupported soldeer.lock field" }
                    val key = parts[0].trim()
                    val value = unquoteToml(parts[1].trim())
                    require(parts[1].trim().startsWith("\"") && parts[1].trim().endsWith("\"")) { "Unsupported soldeer.lock value" }
                    when (key) {
                        "name" -> { require(name == null); name = value }
                        "version" -> { require(version == null); version = value }
                        "url", "checksum", "integrity", "git", "rev" -> require(value.isNotEmpty())
                        else -> error("Unsupported soldeer.lock field")
                    }
                }
                else -> error("Unsupported soldeer.lock line")
            }
        }
        flush()
        return result
    }

    private fun unquoteToml(value: String): String =
        if (value.startsWith("\"") && value.endsWith("\"") && value.length >= 2) value.substring(1, value.length - 1) else value

    private val soldeerName = Regex("""[A-Za-z0-9@][A-Za-z0-9@._/-]{0,127}""")
    private val soldeerExact = Regex("""[0-9]+(?:\.[0-9A-Za-z]+)*""")
    private data class SoldeerDecl(val name: String, val exact: String?)

    private fun checkEsyLock(project: File): Outcome {
        val esyManifest = File(project, "esy.json")
        val packageManifest = File(project, "package.json")
        val manifestFile = when {
            present(esyManifest) -> esyManifest
            present(packageManifest) -> packageManifest
            else -> return Outcome(emptyList(), "esy: no esy.json or package.json present.")
        }
        val declared = parseEsyManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseEsyLock(readText(File(project, "esy.lock.json"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val version = locked[dep.name]
            val status = when {
                version == null -> Status.MISSING_FROM_LOCK
                dep.exact == null -> Status.UNCHECKED
                version == dep.exact -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("esy", dep.section, dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "esy",
            rows,
            "esy.json or package.json dependencies compare with esy.lock.json root versions. " +
                "An exact version compares with the locked version after removing one leading opam: prefix. " +
                "A range, wildcard, or other constraint stays unchecked when the lock contains that dependency. " +
                "esy.json is read when it exists; otherwise package.json is read. " +
                "Lock-only packages and full resolution are not compared. " +
                "No esy command was executed.",
        )
    }

    private fun parseEsyManifest(text: String): List<EsyDecl> {
        assertJsonUniqueObjectKeys(text)
        val manifest = JSONObject(text)
        val result = mutableListOf<EsyDecl>()
        val seen = mutableSetOf<Pair<String, String>>()
        for (section in listOf("dependencies", "devDependencies")) {
            if (!manifest.has(section)) continue
            val declared = manifest.getJSONObject(section)
            for (name in declared.keys()) {
                val requirement = declared.getString(name).trim()
                require(esyName.matches(name) && requirement.isNotEmpty() && seen.add(section to name)) {
                    "Unsupported or duplicate esy dependency"
                }
                val exact = if (esyExact.matches(requirement)) requirement else null
                result += EsyDecl(section, name, exact)
                require(result.size <= MAX_DECLARATIONS) { "Too many esy dependencies" }
            }
        }
        return result
    }

    private fun parseEsyLock(text: String): Map<String, String> {
        assertJsonUniqueObjectKeys(text)
        val lock = JSONObject(text)
        val root = lock.getString("root")
        val node = lock.getJSONObject("node").getJSONObject(root)
        val dependencies = node.getJSONArray("dependencies")
        require(dependencies.length() <= MAX_LOCK_ENTRIES) { "Too many esy.lock.json dependencies" }
        val result = linkedMapOf<String, String>()
        for (index in 0 until dependencies.length()) {
            val entry = dependencies.getString(index)
            val split = entry.lastIndexOf('@')
            require(split > 0 && split < entry.length - 1) { "Unsupported esy.lock.json dependency" }
            val name = entry.substring(0, split)
            var version = entry.substring(split + 1)
            if (version.startsWith("opam:")) version = version.removePrefix("opam:")
            require(esyName.matches(name) && version.isNotEmpty()) { "Unsupported esy.lock.json dependency" }
            require(result.put(name, version) == null) { "Duplicate esy.lock.json dependency" }
        }
        return result
    }

    private val esyName = Regex("""@?[A-Za-z0-9][A-Za-z0-9@._/-]{0,127}""")
    private val esyExact = Regex("""[vV]?[0-9]+(?:\.[0-9A-Za-z]+)*""")
    private data class EsyDecl(val section: String, val name: String, val exact: String?)

    private fun checkLakeLock(project: File): Outcome {
        val toml = File(project, "lakefile.toml")
        val lean = File(project, "lakefile.lean")
        require(!(present(toml) && present(lean))) { "Both Lake manifests are present" }
        require(present(toml)) { "lakefile.toml is required" }
        val declared = parseLakeManifest(readText(toml, MANIFEST_BYTES))
        val locked = parseLakeLock(readText(File(project, "lake-manifest.json"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val entry = locked[dep.name]
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.path || entry.type == "path" -> Status.UNCHECKED
                dep.git != null && !lakeUrlMatches(dep.git, entry.url) -> Status.UNCHECKED
                dep.commit != null -> if (entry.rev.equals(dep.commit, ignoreCase = true)) Status.MATCH else Status.DIFFERENT
                dep.rev != null && entry.inputRev == dep.rev -> Status.MATCH
                dep.rev != null && entry.inputRev != null && lakeCommit.matches(entry.inputRev) -> Status.UNCHECKED
                dep.rev != null && entry.inputRev != null -> Status.DIFFERENT
                else -> Status.UNCHECKED
            }
            Row("lake", "require", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "lake",
            rows,
            "lakefile.toml require entries compare with lake-manifest.json. " +
                "A 40-character revision compares with the locked rev. " +
                "A tag or branch compares with the locked inputRev only when that inputRev is the same request. " +
                "A tag or branch stays unchecked when the lock stored a resolved commit instead of the request. " +
                "A require without a revision, a path require, or a git URL that differs from the lock stays unchecked when the lock contains that package. " +
                "lakefile.lean, inherited packages, and full resolution are not compared. " +
                "No lake command was executed.",
        )
    }

    private fun parseLakeManifest(text: String): List<LakeDecl> {
        val result = mutableListOf<LakeDecl>()
        val seen = mutableSetOf<String>()
        var current: MutableMap<String, String>? = null
        fun flush() {
            val fields = current ?: return
            val name = fields["name"] ?: error("Lake require is missing a name")
            require(lakeName.matches(name) && seen.add(name)) { "Unsupported or duplicate Lake require" }
            require(!(fields.containsKey("path") && fields.containsKey("git"))) { "Unsupported Lake require" }
            val rev = fields["rev"] ?: fields["version"]
            val commit = rev?.takeIf { lakeCommit.matches(it) }
            result += LakeDecl(name, fields["git"], rev, commit, fields.containsKey("path"))
            require(result.size <= MAX_DECLARATIONS) { "Too many Lake requires" }
            current = null
        }
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line == "[[require]]") {
                flush()
                current = mutableMapOf()
                continue
            }
            if (line.startsWith("[")) {
                flush()
                continue
            }
            val fields = current ?: continue
            val parts = line.split("=", limit = 2)
            require(parts.size == 2) { "Unsupported Lake require field" }
            val key = parts[0].trim()
            val value = unquoteToml(parts[1].trim())
            require(key in setOf("name", "scope", "git", "rev", "path", "version", "subDir")) { "Unsupported Lake require field" }
            require(fields.put(key, value) == null) { "Duplicate Lake require field" }
        }
        flush()
        return result
    }

    private fun parseLakeLock(text: String): Map<String, LakeLock> {
        assertJsonUniqueObjectKeys(text)
        val lock = JSONObject(text)
        val packages = lock.getJSONArray("packages")
        require(packages.length() <= MAX_LOCK_ENTRIES) { "Too many lake-manifest packages" }
        val result = linkedMapOf<String, LakeLock>()
        val seenLakeNames = mutableSetOf<String>()
        for (index in 0 until packages.length()) {
            val item = packages.getJSONObject(index)
            val name = item.getString("name")
            require(lakeName.matches(name)) { "Unsupported lake-manifest name" }
            val type = item.optString("type")
            require(type == "git" || type == "path") { "Unsupported lake-manifest type" }
            val inherited = item.optBoolean("inherited", false)
            val rev = if (item.has("rev") && !item.isNull("rev")) item.getString("rev") else ""
            val url = if (!item.has("url") || item.isNull("url")) "" else item.getString("url")
            val inputRev = if (!item.has("inputRev") || item.isNull("inputRev")) null else item.getString("inputRev")
            if (type == "git") require(lakeCommit.matches(rev)) { "Unsupported lake-manifest rev" }
            require(!result.containsKey(name) && seenLakeNames.add(name)) { "Duplicate lake-manifest package" }
            if (inherited) continue
            result[name] = LakeLock(type, rev, url, inputRev)
        }
        return result
    }

    private fun lakeUrlMatches(declared: String, locked: String): Boolean {
        fun normalize(url: String) = url.trim().removeSuffix("/").removeSuffix(".git")
        return normalize(declared) == normalize(locked)
    }

    private val lakeName = Regex("""[A-Za-z][A-Za-z0-9_-]{0,63}""")
    private val lakeCommit = Regex("""[0-9a-fA-F]{40}""")
    private data class LakeDecl(val name: String, val git: String?, val rev: String?, val commit: String?, val path: Boolean)
    private data class LakeLock(val type: String, val rev: String, val url: String, val inputRev: String?)

    private fun checkSpagoLock(project: File): Outcome {
        require(!present(File(project, "spago.dhall"))) { "spago.dhall is present" }
        val manifestFile = File(project, "spago.yaml")
        require(present(manifestFile)) { "spago.yaml is required" }
        val declared = parseSpagoManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseSpagoLock(readText(File(project, "spago.lock"), LOCK_BYTES))
        val rows = mutableListOf<Row>()
        if (declared.registry != null) {
            val status = when {
                locked.registry == null -> Status.MISSING_FROM_LOCK
                locked.registry == declared.registry -> Status.MATCH
                else -> Status.DIFFERENT
            }
            rows += Row("spago", "package-set", "registry", status)
        }
        for (dep in declared.dependencies) {
            val status = if (dep.name in locked.packages) Status.UNCHECKED else Status.MISSING_FROM_LOCK
            rows += Row("spago", dep.section, dep.name, status)
        }
        for (extra in declared.extras) {
            val lockedExtra = locked.extras[extra.name]
            val lockedPackage = locked.packages[extra.name]
            val status = when {
                lockedExtra == null || lockedPackage == null -> Status.MISSING_FROM_LOCK
                extra.version != null && lockedExtra.version != null ->
                    if (extra.version == lockedExtra.version) Status.MATCH else Status.DIFFERENT
                extra.commit != null && lockedExtra.ref != null && spagoCommit.matches(lockedExtra.ref) ->
                    if (lockedExtra.ref.equals(extra.commit, true) && lockedPackage.rev?.equals(extra.commit, true) == true) Status.MATCH else Status.DIFFERENT
                extra.git != null && lockedExtra.git != null && !lakeUrlMatches(extra.git, lockedExtra.git) -> Status.UNCHECKED
                else -> Status.UNCHECKED
            }
            rows += Row("spago", "extra", extra.name, status)
        }
        return summary(
            "spago",
            rows.sortedWith(compareBy({ it.section }, { it.name })),
            "spago.yaml dependencies compare with spago.lock. " +
                "A declared dependency stays unchecked when the lock contains that package, because Spago version text is a range. " +
                "A registry package-set version compares with the locked registry. " +
                "An extra package exact version compares with the locked extra version. " +
                "A 40-character extra ref compares with the locked extra ref and package rev. " +
                "A branch or tag extra ref stays unchecked when the lock contains that package. " +
                "YAML lockfiles, spago.dhall, multi-package workspaces, and full resolution are not compared. " +
                "No spago command was executed.",
        )
    }

    private fun parseSpagoManifest(text: String): SpagoManifest {
        val dependencies = mutableListOf<SpagoDep>()
        val extras = mutableListOf<SpagoExtra>()
        val seenDeps = mutableSetOf<String>()
        val seenExtras = mutableSetOf<String>()
        var registry: String? = null
        var section = ""
        var subsection = ""
        var extraName: String? = null
        var extraGit: String? = null
        var extraRef: String? = null
        var extraVersion: String? = null
        fun flushExtra() {
            val name = extraName ?: return
            require(spagoName.matches(name) && seenExtras.add(name)) { "Unsupported or duplicate Spago extra package" }
            val commit = extraRef?.takeIf { spagoCommit.matches(it) }
            extras += SpagoExtra(name, extraVersion, extraGit, extraRef, commit)
            extraName = null
            extraGit = null
            extraRef = null
            extraVersion = null
        }
        fun addDep(sectionName: String, raw: String) {
            val item = raw.trim()
            val name: String
            if (":" in item) {
                val parts = item.split(":", limit = 2)
                name = unquoteToml(parts[0].trim())
                require(unquoteToml(parts[1].trim()).isNotEmpty()) { "Unsupported Spago dependency" }
            } else {
                name = unquoteToml(item)
            }
            require(spagoName.matches(name) && seenDeps.add("$sectionName:$name")) { "Unsupported or duplicate Spago dependency" }
            dependencies += SpagoDep(sectionName, name)
            require(dependencies.size <= MAX_DECLARATIONS) { "Too many Spago dependencies" }
        }
        for (raw in text.lineSequence()) {
            require('\t' !in raw) { "Spago manifest contains a tab" }
            val indent = raw.indexOfFirst { it != ' ' }.let { if (it < 0) raw.length else it }
            val line = raw.substring(indent).substringBefore(" #").trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (indent == 0) {
                flushExtra()
                require(line == "package:" || line == "workspace:") { "Unsupported Spago manifest section" }
                section = line.removeSuffix(":")
                subsection = ""
                continue
            }
            if (section == "package" && indent == 2) {
                flushExtra()
                subsection = when {
                    line == "dependencies:" || line == "dependencies: []" -> "dependencies"
                    line == "test:" -> "test"
                    line.startsWith("name:") || line.startsWith("description:") || line == "publish:" || line == "build:" -> "skip"
                    else -> error("Unsupported Spago package field")
                }
                continue
            }
            if (section == "package" && subsection == "dependencies" && indent == 4 && line.startsWith("- ")) {
                addDep("dependencies", line.removePrefix("- "))
                continue
            }
            if (section == "package" && (subsection == "test" || subsection == "test-dependencies") && indent == 4) {
                subsection = when {
                    line == "dependencies:" || line == "dependencies: []" -> "test-dependencies"
                    line.startsWith("main:") || line == "censorTestWarnings:" -> "test"
                    else -> error("Unsupported Spago test field")
                }
                continue
            }
            if (section == "package" && subsection == "test-dependencies" && indent == 6 && line.startsWith("- ")) {
                addDep("test", line.removePrefix("- "))
                continue
            }
            if (section == "package" && subsection == "test" && indent >= 6) continue
            if (section == "package" && (subsection == "skip" || subsection == "test") && indent >= 4) continue
            if (section == "workspace" && indent == 2) {
                flushExtra()
                subsection = when {
                    line == "packageSet:" -> "packageSet"
                    line == "extraPackages:" || line == "extraPackages: {}" -> "extraPackages"
                    line == "buildOpts:" -> "skip"
                    else -> error("Unsupported Spago workspace field")
                }
                continue
            }
            if (section == "workspace" && subsection == "packageSet" && indent == 4) {
                require(line.startsWith("registry:")) { "Unsupported Spago package set" }
                val value = unquoteToml(line.substringAfter(":").trim())
                require(spagoRegistry.matches(value) && registry == null) { "Unsupported Spago registry" }
                registry = value
                continue
            }
            if (section == "workspace" && subsection == "extraPackages" && indent == 4) {
                flushExtra()
                val parts = line.split(":", limit = 2)
                require(parts.size == 2) { "Unsupported Spago extra package" }
                extraName = unquoteToml(parts[0].trim())
                val value = parts[1].trim()
                if (value.isNotEmpty()) extraVersion = unquoteToml(value)
                continue
            }
            if (section == "workspace" && subsection == "extraPackages" && indent >= 6 && extraName != null) {
                if (line == "dependencies:" || line.startsWith("- ")) continue
                val parts = line.split(":", limit = 2)
                require(parts.size == 2) { "Unsupported Spago extra package field" }
                val key = parts[0].trim()
                val value = unquoteToml(parts[1].trim())
                when (key) {
                    "git" -> extraGit = value
                    "ref" -> extraRef = value
                    "subdir" -> Unit
                    "dependencies" -> Unit
                    else -> error("Unsupported Spago extra package field")
                }
                continue
            }
            if (section == "workspace" && subsection == "skip" && indent >= 4) continue
            error("Unsupported Spago manifest line")
        }
        flushExtra()
        require(dependencies.isNotEmpty() || extras.isNotEmpty() || registry != null) { "Spago manifest has no comparable entries" }
        return SpagoManifest(registry, dependencies, extras)
    }

    private fun parseSpagoLock(text: String): SpagoLock {
        require(text.trimStart().startsWith("{")) { "Unsupported Spago lock format" }
        assertJsonUniqueObjectKeys(text)
        val lock = JSONObject(text)
        val workspace = lock.getJSONObject("workspace")
        val workspacePackages = workspace.getJSONObject("packages")
        require(workspacePackages.length() == 1) { "Spago workspace has multiple packages" }
        val only = workspacePackages.keys().next()
        val path = workspacePackages.getJSONObject(only).getString("path")
        require(path == "./" || path == ".") { "Unsupported Spago workspace path" }
        val registry = workspace.optJSONObject("package_set")?.optJSONObject("address")?.optString("registry")?.takeIf { it.isNotEmpty() }
        val extras = linkedMapOf<String, SpagoExtraLock>()
        val extraObject = workspace.optJSONObject("extra_packages") ?: JSONObject()
        extraObject.keys().forEach { name ->
            require(spagoName.matches(name)) { "Unsupported Spago extra package" }
            val value = extraObject.get(name)
            extras[name] = when (value) {
                is String -> SpagoExtraLock(value, null, null)
                is JSONObject -> SpagoExtraLock(null, value.optString("git").takeIf { it.isNotEmpty() }, value.optString("ref").takeIf { it.isNotEmpty() })
                else -> error("Unsupported Spago extra package lock")
            }
        }
        val packages = linkedMapOf<String, SpagoPackageLock>()
        val packageObject = lock.getJSONObject("packages")
        require(packageObject.length() <= MAX_LOCK_ENTRIES) { "Too many Spago lock packages" }
        packageObject.keys().forEach { name ->
            require(spagoName.matches(name)) { "Unsupported Spago lock package" }
            val item = packageObject.getJSONObject(name)
            val type = item.getString("type")
            require(type == "registry" || type == "git" || type == "path") { "Unsupported Spago lock type" }
            val version = item.optString("version").takeIf { it.isNotEmpty() }
            val rev = item.optString("rev").takeIf { it.isNotEmpty() }
            if (type == "registry") require(version != null) { "Spago registry package is missing a version" }
            if (type == "git") require(rev != null && spagoCommit.matches(rev)) { "Spago git package is missing a commit" }
            packages[name] = SpagoPackageLock(type, version, rev)
        }
        return SpagoLock(registry, extras, packages)
    }

    private fun checkBufLock(project: File): Outcome {
        val yaml = File(project, "buf.yaml")
        require(present(yaml)) { "buf.yaml is required" }
        val lockFile = File(project, "buf.lock")
        require(present(lockFile)) { "buf.lock is required" }
        val declared = parseBufManifest(readText(yaml, MANIFEST_BYTES))
        val locked = parseBufLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val entry = locked[dep.name]
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.commit == null -> Status.UNCHECKED
                dep.commit.equals(entry, ignoreCase = true) -> Status.MATCH
                else -> Status.DIFFERENT
            }
            Row("buf", "deps", dep.name, status)
        }
        return Outcome(
            rows,
            "buf: compared ${declared.size} root buf.yaml deps with buf.lock. " +
                "A 32-character commit compares with the locked commit. An unpinned module or a label stays unchecked when the lock contains that module. " +
                "Versions other than v2, duplicate names, symlinks, and malformed entries fail closed. " +
                "Lock-only modules, digests, and full resolution are not compared. No buf command was executed and no file was changed.",
        )
    }

    private fun parseBufManifest(text: String): List<BufDep> {
        require(!text.contains('\t') && !text.contains('\u0000'))
        val deps = mutableListOf<BufDep>()
        var version: String? = null
        var inDeps = false
        var sawDeps = false
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore(" #").trimEnd()
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            require(line == line.trimEnd())
            val trimmed = line.trim()
            val column0 = !line.startsWith(" ")
            when {
                column0 && trimmed.startsWith("version:") -> {
                    require(version == null)
                    version = trimmed.substringAfter(':').trim()
                    inDeps = false
                }
                column0 && (trimmed == "deps:" || trimmed.startsWith("deps:")) -> {
                    require(!sawDeps && (trimmed == "deps:" || trimmed == "deps: []"))
                    sawDeps = true
                    inDeps = trimmed == "deps:"
                }
                inDeps && line.startsWith("  - ") -> {
                    val request = trimmed.removePrefix("- ").trim()
                    require(request.isNotEmpty() && !request.contains(' ') && request.count { it == ':' } <= 1)
                    val name = request.substringBefore(':')
                    val reference = request.substringAfter(':', "").ifEmpty { null }
                    require(bufModule.matches(name))
                    require(reference == null || bufReference.matches(reference))
                    require(deps.none { it.name == name })
                    if (deps.size >= MAX_LOCK_ENTRIES) error("Too many buf deps")
                    deps += BufDep(name, reference?.takeIf { bufCommit.matches(it) })
                }
                inDeps && column0 && trimmed.contains(':') -> inDeps = false
                inDeps && !column0 -> error("Unsupported buf dependency")
                else -> if (column0) inDeps = false
            }
        }
        require(version == "v2") { "Unsupported buf.yaml version" }
        return deps
    }

    private fun parseBufLock(text: String): Map<String, String> {
        require(!text.contains('\t') && !text.contains('\u0000'))
        val locked = linkedMapOf<String, String>()
        var version: String? = null
        var current: String? = null
        var commit: String? = null
        var digest = false
        fun flush() {
            val name = current ?: return
            require(commit != null && digest && name !in locked)
            if (locked.size >= MAX_LOCK_ENTRIES) error("Too many buf lock deps")
            locked[name] = commit!!
            current = null
            commit = null
            digest = false
        }
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore(" #").trimEnd()
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            require(!line.contains('\t'))
            val indent = line.takeWhile { it == ' ' }.length
            val trimmed = line.trim()
            when {
                indent == 0 && trimmed.startsWith("version:") -> {
                    require(version == null)
                    version = trimmed.substringAfter(':').trim()
                }
                indent == 0 && trimmed == "deps:" -> Unit
                indent == 2 && trimmed.startsWith("- name:") -> {
                    flush()
                    current = trimmed.substringAfter(':').trim()
                    require(bufModule.matches(current!!))
                }
                indent == 4 && trimmed.startsWith("commit:") -> {
                    require(current != null && commit == null)
                    commit = trimmed.substringAfter(':').trim()
                    require(bufCommit.matches(commit!!))
                }
                indent == 4 && trimmed.startsWith("digest:") -> {
                    require(current != null && !digest)
                    val value = trimmed.substringAfter(':').trim()
                    require(bufDigest.matches(value))
                    digest = true
                }
                else -> error("Unsupported buf.lock line")
            }
        }
        flush()
        require(version == "v2") { "Unsupported buf.lock version" }
        return locked
    }

    private val spagoName = Regex("""[a-z0-9][a-z0-9-]{0,63}""")
    private val spagoCommit = Regex("""[0-9a-fA-F]{40}""")
    private val spagoRegistry = Regex("""[0-9]+(?:\.[0-9]+){1,3}""")
    private data class SpagoDep(val section: String, val name: String)
    private data class SpagoExtra(val name: String, val version: String?, val git: String?, val ref: String?, val commit: String?)
    private data class SpagoManifest(val registry: String?, val dependencies: List<SpagoDep>, val extras: List<SpagoExtra>)
    private data class SpagoExtraLock(val version: String?, val git: String?, val ref: String?)
    private data class SpagoPackageLock(val type: String, val version: String?, val rev: String?)
    private data class SpagoLock(val registry: String?, val extras: Map<String, SpagoExtraLock>, val packages: Map<String, SpagoPackageLock>)
    private val bufModule = Regex("""[A-Za-z0-9](?:[A-Za-z0-9._-]{0,62}[A-Za-z0-9])?(?:/[A-Za-z0-9](?:[A-Za-z0-9._-]{0,62}[A-Za-z0-9])?){2}""")
    private val bufReference = Regex("""[A-Za-z0-9][A-Za-z0-9._+-]{0,127}""")
    private val bufCommit = Regex("""[0-9a-fA-F]{32}""")
    private val bufDigest = Regex("""b[0-9]+:[0-9a-f]{64,}""")
    private data class BufDep(val name: String, val commit: String?)

    private fun checkGopkgLock(project: File): Outcome {
        val manifestFile = File(project, "Gopkg.toml")
        require(present(manifestFile)) { "Gopkg.toml is required" }
        val lockFile = File(project, "Gopkg.lock")
        require(present(lockFile)) { "Gopkg.lock is required" }
        val declared = parseGopkgManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseGopkgLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val entry = gopkgLookup(locked, dep.name)
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.revision != null && dep.revision.equals(entry.revision, ignoreCase = true) -> Status.MATCH
                dep.revision != null -> Status.DIFFERENT
                dep.exact != null && entry.version != null && gopkgVersion(dep.exact) == gopkgVersion(entry.version) -> Status.MATCH
                dep.exact != null && entry.version != null -> Status.DIFFERENT
                else -> Status.UNCHECKED
            }
            Row("dep", dep.section, dep.name, status)
        }
        return Outcome(
            rows,
            "dep: compared ${declared.size} root Gopkg.toml constraints and overrides with Gopkg.lock. " +
                "A version prefixed with = compares with the locked version after ignoring one leading v. " +
                "A bare version is a caret range and stays unchecked, as do other ranges, branches, and source-only rules, when the lock contains that project. " +
                "A 40-character revision compares with the locked revision. A missing declared project is reported. " +
                "Duplicate names, symlinks, and malformed entries fail closed. Lock-only projects and full resolution are not compared. " +
                "No dep command was executed and no file was changed.",
        )
    }

    private fun gopkgLookup(locked: Map<String, GopkgProject>, name: String): GopkgProject? {
        locked[name]?.let { return it }
        val matches = locked.keys.filter { it.equals(name, ignoreCase = true) }
        require(matches.size <= 1)
        return matches.singleOrNull()?.let { locked[it] }
    }

    private fun gopkgVersion(value: String): String = value.removePrefix("v").removePrefix("V")

    private fun parseGopkgManifest(text: String): List<GopkgDep> {
        require(!text.contains('\t') && !text.contains('\u0000'))
        val deps = mutableListOf<GopkgDep>()
        var section: String? = null
        var name: String? = null
        var version: String? = null
        var branch: String? = null
        var revision: String? = null
        var skippingArray = false
        var skippingTable = false
        fun flush() {
            val current = name
            if (current == null) {
                require(version == null && branch == null && revision == null)
                return
            }
            require(gopkgName.matches(current))
            require(listOfNotNull(version, branch, revision).size <= 1)
            require(deps.none { it.name.equals(current, ignoreCase = true) })
            if (deps.size >= MAX_DECLARATIONS) error("Too many Gopkg constraints")
            val exact = version?.takeIf { it.startsWith("=") }?.removePrefix("=")?.trim()?.takeIf { gopkgExact.matches(it) }
            if (version != null && version!!.startsWith("=")) require(exact != null)
            val rev = revision?.takeIf { gopkgCommit.matches(it) }
            if (revision != null) require(rev != null)
            deps += GopkgDep(section!!, current, exact, rev)
            name = null
            version = null
            branch = null
            revision = null
        }
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore(" #").trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (skippingArray) {
                if (line.contains(']')) skippingArray = false
                continue
            }
            if (line.startsWith("[[") && line.endsWith("]]")) {
                flush()
                val table = line.removePrefix("[[").removeSuffix("]]")
                section = when (table) {
                    "constraint", "dependencies" -> "constraint"
                    "override" -> "override"
                    else -> null
                }
                skippingTable = section == null
                continue
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                flush()
                section = null
                skippingTable = true
                continue
            }
            if (section == null) {
                if (line.startsWith("required") || line.startsWith("ignored") || line.startsWith("noverify")) {
                    if (!line.contains(']')) skippingArray = true
                }
                continue
            }
            if (skippingTable) continue
            val key = line.substringBefore('=').trim()
            val value = line.substringAfter('=', "").trim().removeSurrounding("\"")
            when (key) {
                "name" -> { require(name == null); name = value }
                "version" -> { require(version == null); version = value }
                "branch" -> { require(branch == null); branch = value }
                "revision" -> { require(revision == null); revision = value }
                "source" -> require(value.isNotEmpty())
                else -> error("Unsupported Gopkg field")
            }
        }
        flush()
        return deps
    }

    private fun parseGopkgLock(text: String): Map<String, GopkgProject> {
        require(!text.contains('\t') && !text.contains('\u0000'))
        val locked = linkedMapOf<String, GopkgProject>()
        var inProject = false
        var name: String? = null
        var version: String? = null
        var revision: String? = null
        var skippingArray = false
        fun flush() {
            val current = name
            if (current == null) {
                require(version == null && revision == null)
                return
            }
            require(gopkgName.matches(current) && revision != null && gopkgCommit.matches(revision!!))
            require(locked.keys.none { it.equals(current, ignoreCase = true) })
            if (locked.size >= MAX_LOCK_ENTRIES) error("Too many Gopkg projects")
            locked[current] = GopkgProject(version, revision!!)
            name = null
            version = null
            revision = null
        }
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore(" #").trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (skippingArray) {
                if (line.contains(']')) skippingArray = false
                continue
            }
            if (line == "[[projects]]") {
                flush()
                inProject = true
                continue
            }
            if (line.startsWith("[")) {
                flush()
                inProject = false
                continue
            }
            if (!inProject) continue
            val key = line.substringBefore('=').trim()
            val value = line.substringAfter('=', "").trim().removeSurrounding("\"")
            when (key) {
                "name" -> { require(name == null); name = value }
                "version" -> { require(version == null); version = value }
                "revision" -> { require(revision == null); revision = value }
                "branch", "source", "digest", "pruneopts" -> Unit
                "packages" -> if (!line.contains(']')) skippingArray = true
                else -> error("Unsupported Gopkg.lock field")
            }
        }
        flush()
        return locked
    }

    private val gopkgName = Regex("""[A-Za-z0-9][A-Za-z0-9._~/-]{0,200}""")
    private val gopkgCommit = Regex("""[0-9a-fA-F]{40}""")
    private val gopkgExact = Regex("""v?[0-9][0-9A-Za-z.+_-]{0,63}""")
    private data class GopkgDep(val section: String, val name: String, val exact: String?, val revision: String?)
    private data class GopkgProject(val version: String?, val revision: String)

    private fun checkGlideLock(project: File): Outcome {
        val manifestFile = File(project, "glide.yaml")
        require(present(manifestFile)) { "glide.yaml is required" }
        val lockFile = File(project, "glide.lock")
        require(present(lockFile)) { "glide.lock is required" }
        val declared = parseGlideManifest(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseGlideLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val entry = locked[dep.section]?.get(dep.name)
            val status = when {
                entry == null -> Status.MISSING_FROM_LOCK
                dep.commit != null && glideCommit.matches(entry) && dep.commit.equals(entry, ignoreCase = true) -> Status.MATCH
                dep.commit != null && glideCommit.matches(entry) -> Status.DIFFERENT
                else -> Status.UNCHECKED
            }
            Row("glide", dep.section, dep.name, status)
        }
        return Outcome(
            rows,
            "glide: compared ${declared.size} root glide.yaml imports with glide.lock. " +
                "A 40-character version compares with the locked version when the lock also stores a commit. " +
                "A range, branch, tag, or unversioned import stays unchecked when the lock contains that package. " +
                "A missing declared package is reported. Duplicate names, symlinks, and malformed entries fail closed. " +
                "Lock-only packages and full resolution are not compared. No glide command was executed and no file was changed.",
        )
    }

    private fun parseGlideManifest(text: String): List<GlideDep> {
        require(!text.contains('\t') && !text.contains('\u0000'))
        val deps = mutableListOf<GlideDep>()
        var section: String? = null
        var name: String? = null
        var version: String? = null
        var inSubpackages = false
        fun flush() {
            val current = name ?: return
            require(glideName.matches(current))
            require(deps.none { it.section == section && it.name == current })
            if (deps.size >= MAX_DECLARATIONS) error("Too many glide imports")
            deps += GlideDep(section!!, current, version?.takeIf { glideCommit.matches(it) })
            name = null
            version = null
            inSubpackages = false
        }
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore(" #").trimEnd()
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val trimmed = line.trim()
            val column0 = !line.startsWith(" ") && !line.startsWith("-")
            when {
                column0 && (trimmed == "import:" || trimmed == "testImport:") -> {
                    flush()
                    section = if (trimmed.startsWith("test")) "testImport" else "import"
                    inSubpackages = false
                }
                column0 && trimmed.endsWith(":") -> {
                    flush()
                    section = null
                    inSubpackages = false
                }
                section != null && trimmed.startsWith("- package:") -> {
                    flush()
                    name = trimmed.substringAfter(':').trim()
                    require(name!!.isNotEmpty())
                }
                section != null && inSubpackages && trimmed.startsWith("- ") -> Unit
                section != null && trimmed == "subpackages:" -> inSubpackages = true
                section != null && trimmed.startsWith("version:") -> {
                    require(name != null && version == null)
                    version = trimmed.substringAfter(':').trim()
                    inSubpackages = false
                }
                section != null && (trimmed.startsWith("repo:") || trimmed.startsWith("vcs:") || trimmed.startsWith("os:") || trimmed.startsWith("arch:")) -> {
                    inSubpackages = false
                }
                section != null -> error("Unsupported glide import field")
            }
        }
        flush()
        return deps
    }

    private fun parseGlideLock(text: String): Map<String, Map<String, String>> {
        require(!text.contains('\t') && !text.contains('\u0000'))
        val locked = mutableMapOf("import" to linkedMapOf<String, String>(), "testImport" to linkedMapOf())
        var section: String? = null
        var name: String? = null
        var version: String? = null
        var inSubpackages = false
        fun flush() {
            val current = name ?: return
            require(glideName.matches(current) && version != null && version!!.isNotEmpty())
            val bucket = locked.getValue(section!!)
            require(current !in bucket)
            if (bucket.size >= MAX_LOCK_ENTRIES) error("Too many glide lock imports")
            bucket[current] = version!!
            name = null
            version = null
            inSubpackages = false
        }
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore(" #").trimEnd()
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val trimmed = line.trim()
            when {
                trimmed == "imports:" || trimmed == "testImports:" -> {
                    flush()
                    section = if (trimmed.startsWith("test")) "testImport" else "import"
                    inSubpackages = false
                }
                trimmed == "imports: []" || trimmed == "testImports: []" -> {
                    flush()
                    section = null
                }
                trimmed.startsWith("hash:") || trimmed.startsWith("updated:") -> {
                    flush()
                    section = null
                }
                section != null && trimmed.startsWith("- name:") -> {
                    flush()
                    name = trimmed.substringAfter(':').trim()
                }
                section != null && inSubpackages && trimmed.startsWith("- ") -> Unit
                section != null && trimmed == "subpackages:" -> inSubpackages = true
                section != null && trimmed.startsWith("version:") -> {
                    require(name != null && version == null)
                    version = trimmed.substringAfter(':').trim()
                    inSubpackages = false
                }
                section != null && (trimmed.startsWith("repo:") || trimmed.startsWith("vcs:") || trimmed.startsWith("os:") || trimmed.startsWith("arch:")) -> {
                    inSubpackages = false
                }
                else -> error("Unsupported glide.lock line")
            }
        }
        flush()
        return locked
    }

    private val glideName = Regex("""[A-Za-z0-9][A-Za-z0-9._~/-]{0,200}""")
    private val glideCommit = Regex("""[0-9a-fA-F]{40}""")
    private data class GlideDep(val section: String, val name: String, val commit: String?)

    private fun checkPuppetfileLock(project: File): Outcome {
        val manifestFile = File(project, "Puppetfile")
        require(present(manifestFile)) { "Puppetfile is required" }
        val lockFile = File(project, "Puppetfile.lock")
        require(present(lockFile)) { "Puppetfile.lock is required" }
        val declared = parsePuppetfile(readText(manifestFile, MANIFEST_BYTES))
        val locked = parsePuppetfileLock(readText(lockFile, LOCK_BYTES))
        val rows = declared.map { dep ->
            val version = locked[puppetKey(dep.name)]
            val status = when {
                version == null -> Status.MISSING_FROM_LOCK
                dep.exact != null && dep.exact == version -> Status.MATCH
                dep.exact != null -> Status.DIFFERENT
                else -> Status.UNCHECKED
            }
            Row("Puppetfile", "mod", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "Puppetfile",
            rows,
            "Only an exact quoted module version compares with the Puppetfile.lock spec version. " +
                "Unversioned modules, ranges, :latest, and git sources stay unchecked when the lock contains that module. " +
                "Lock names may use a slash or a hyphen between the author and module. " +
                "Lock-only modules and full resolution are not compared. No librarian-puppet command was executed.",
        )
    }

    private data class PuppetDep(val name: String, val exact: String?)

    private fun parsePuppetfile(text: String): List<PuppetDep> {
        val result = mutableListOf<PuppetDep>()
        val seen = mutableSetOf<String>()
        for (raw in text.lineSequence()) {
            val line = stripPuppetComment(raw).trim()
            if (line.isEmpty() || line.startsWith("#!")) continue
            if (puppetForge.matches(line)) continue
            val match = puppetMod.matchEntire(line) ?: error("Unsupported Puppetfile line")
            val name = match.groupValues[1].ifEmpty { match.groupValues[2] }
            require(puppetName.matches(name)) { "Unsupported Puppetfile module name" }
            require(seen.add(puppetKey(name))) { "Duplicate Puppetfile module" }
            val quoted = match.groupValues[3].ifEmpty { match.groupValues[4] }
            val flag = match.groupValues[5]
            val exact = when {
                quoted.isEmpty() && flag.isEmpty() -> null
                flag.isNotEmpty() -> null
                puppetExact.matches(quoted) -> quoted
                puppetRange.matches(quoted) -> null
                else -> error("Unsupported Puppetfile version")
            }
            result += PuppetDep(name, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many Puppetfile modules" }
        }
        return result
    }

    private fun parsePuppetfileLock(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var section: String? = null
        var inSpecs = false
        var sawSource = false
        for (raw in text.lineSequence()) {
            if (raw.isBlank()) continue
            when {
                raw == "FORGE" || raw == "GIT" || raw == "PATH" || raw == "DEPENDENCIES" -> {
                    require(section == null || inSpecs || section == "DEPENDENCIES" || sawSource) { "Puppetfile.lock section ended early" }
                    section = raw
                    inSpecs = false
                    sawSource = raw == "DEPENDENCIES"
                }
                section == null -> error("Puppetfile.lock content before a section")
                section == "DEPENDENCIES" -> {
                    require(raw.startsWith("  ") && !raw.startsWith("   ")) { "Unsupported Puppetfile.lock dependency" }
                    require(puppetDependency.matches(raw.trim())) { "Malformed Puppetfile.lock dependency" }
                }
                raw == "  specs:" -> {
                    require(section != "DEPENDENCIES" && sawSource) { "Puppetfile.lock specs before a source" }
                    inSpecs = true
                }
                !inSpecs && raw.startsWith("  ") && !raw.startsWith("    ") -> {
                    val field = raw.trim()
                    require(field.startsWith("remote: ") || field.startsWith("ref: ") || field.startsWith("sha: ") || field.startsWith("path: ")) {
                        "Unsupported Puppetfile.lock source field"
                    }
                    sawSource = true
                }
                inSpecs && raw.startsWith("      ") -> {
                    require(puppetLockDep.matches(raw.trim())) { "Malformed Puppetfile.lock nested dependency" }
                }
                inSpecs && raw.startsWith("    ") && !raw.startsWith("     ") -> {
                    val hit = puppetLockSpec.matchEntire(raw.trim()) ?: error("Malformed Puppetfile.lock spec")
                    val name = hit.groupValues[1]
                    val version = hit.groupValues[2]
                    require(puppetName.matches(name)) { "Unsupported Puppetfile.lock module name" }
                    require(puppetExact.matches(version)) { "Unsupported Puppetfile.lock version" }
                    require(result.put(puppetKey(name), version) == null) { "Duplicate Puppetfile.lock module" }
                    require(result.size <= MAX_LOCK_ENTRIES) { "Too many Puppetfile.lock modules" }
                }
                else -> error("Unsupported Puppetfile.lock line")
            }
        }
        require(result.isNotEmpty()) { "Empty Puppetfile.lock" }
        return result
    }

    private fun stripPuppetComment(line: String): String {
        var quote: Char? = null
        for (index in line.indices) {
            val char = line[index]
            if (quote == null && (char == '\'' || char == '"')) quote = char
            else if (quote != null && char == quote) quote = null
            else if (quote == null && char == '#') return line.substring(0, index)
        }
        require(quote == null) { "Unterminated Puppetfile quote" }
        return line
    }

    private fun puppetKey(name: String): String = name.replace('/', '-').lowercase()

    private val puppetName = Regex("""[A-Za-z0-9][A-Za-z0-9_-]{0,63}(?:[/-][A-Za-z0-9][A-Za-z0-9_-]{0,63})""")
    private val puppetExact = Regex("""[0-9]+(?:\.[0-9]+){1,3}(?:-[0-9A-Za-z.-]+)?""")
    private val puppetRange = Regex("""(?:>=|<=|~>|>|<|=)\s*[0-9][0-9A-Za-z.-]*""")
    private val puppetForge = Regex("""^forge\s+(?:"[^"]+"|'[^']+')\s*$""")
    private val puppetMod = Regex(
        """^mod\s+(?:'([^']+)'|"([^"]+)")(?:\s*,\s*(?:'([^']+)'|"([^"]+)"|(:latest)|:git\s*=>\s*(?:'[^']+'|"[^"]+")))?\s*$""",
    )
    private val puppetLockSpec = Regex("""^([A-Za-z0-9][A-Za-z0-9_./-]{0,140}) \(([^)]+)\)$""")
    private val puppetLockDep = Regex("""^[A-Za-z0-9][A-Za-z0-9_./-]{0,140} \(.+\)$""")
    private val puppetDependency = Regex("""^[A-Za-z0-9][A-Za-z0-9_./-]{0,140} \(.+\)$""")

    private fun checkCheffileLock(project: File): Outcome {
        val manifestFile = File(project, "Cheffile")
        require(present(manifestFile)) { "Cheffile is required" }
        val declared = parseCheffile(readText(manifestFile, MANIFEST_BYTES))
        val locked = parseCheffileLock(readText(File(project, "Cheffile.lock"), LOCK_BYTES))
        val rows = declared.map { dep ->
            val version = locked[dep.name]
            val status = when {
                version == null -> Status.MISSING_FROM_LOCK
                dep.exact != null && dep.exact == version -> Status.MATCH
                dep.exact != null -> Status.DIFFERENT
                else -> Status.UNCHECKED
            }
            Row("Cheffile", "cookbook", dep.name, status)
        }.sortedBy { it.name }
        return summary(
            "Cheffile",
            rows,
            "Only an exact quoted cookbook version compares with the Cheffile.lock spec version. " +
                "Unversioned cookbooks, ranges, empty option hashes, and git or GitHub sources stay unchecked when the lock contains that cookbook. " +
                "Lock-only cookbooks and full resolution are not compared. No Librarian-Chef command was executed.",
        )
    }

    private data class ChefDep(val name: String, val exact: String?)

    private fun parseCheffile(text: String): List<ChefDep> {
        val result = mutableListOf<ChefDep>()
        val seen = mutableSetOf<String>()
        for (raw in text.lineSequence()) {
            val line = stripPuppetComment(raw).trim()
            if (line.isEmpty() || line.startsWith("#!")) continue
            if (chefSite.matches(line)) continue
            val match = chefCookbook.matchEntire(line) ?: error("Unsupported Cheffile line")
            val name = match.groupValues[1].ifEmpty { match.groupValues[2] }
            require(chefName.matches(name)) { "Unsupported Cheffile cookbook name" }
            require(seen.add(name)) { "Duplicate Cheffile cookbook" }
            val quoted = match.groupValues[3].ifEmpty { match.groupValues[4] }
            val exact = when {
                quoted.isEmpty() -> null
                chefExact.matches(quoted) -> quoted
                chefRange.matches(quoted) -> null
                else -> error("Unsupported Cheffile version")
            }
            result += ChefDep(name, exact)
            require(result.size <= MAX_DECLARATIONS) { "Too many Cheffile cookbooks" }
        }
        return result
    }

    private fun parseCheffileLock(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var section: String? = null
        var inSpecs = false
        var sawSource = false
        for (raw in text.lineSequence()) {
            if (raw.isBlank()) continue
            when {
                raw == "SITE" || raw == "GIT" || raw == "PATH" || raw == "DEPENDENCIES" -> {
                    section = raw
                    inSpecs = false
                    sawSource = raw == "DEPENDENCIES"
                }
                section == null -> error("Cheffile.lock content before a section")
                section == "DEPENDENCIES" -> {
                    require(raw.startsWith("  ") && !raw.startsWith("   ")) { "Unsupported Cheffile.lock dependency" }
                    require(chefLockDep.matches(raw.trim())) { "Malformed Cheffile.lock dependency" }
                }
                raw == "  specs:" -> {
                    require(sawSource) { "Cheffile.lock specs before a source" }
                    inSpecs = true
                }
                !inSpecs && raw.startsWith("  ") && !raw.startsWith("    ") -> {
                    val field = raw.trim()
                    require(field.startsWith("remote: ") || field.startsWith("ref: ") || field.startsWith("sha: ") || field.startsWith("path: ")) {
                        "Unsupported Cheffile.lock source field"
                    }
                    sawSource = true
                }
                inSpecs && raw.startsWith("      ") -> require(chefLockDep.matches(raw.trim())) { "Malformed Cheffile.lock nested dependency" }
                inSpecs && raw.startsWith("    ") && !raw.startsWith("     ") -> {
                    val hit = chefLockSpec.matchEntire(raw.trim()) ?: error("Malformed Cheffile.lock spec")
                    require(chefName.matches(hit.groupValues[1])) { "Unsupported Cheffile.lock cookbook name" }
                    require(chefExact.matches(hit.groupValues[2])) { "Unsupported Cheffile.lock version" }
                    require(result.put(hit.groupValues[1], hit.groupValues[2]) == null) { "Duplicate Cheffile.lock cookbook" }
                    require(result.size <= MAX_LOCK_ENTRIES) { "Too many Cheffile.lock cookbooks" }
                }
                else -> error("Unsupported Cheffile.lock line")
            }
        }
        require(result.isNotEmpty()) { "Empty Cheffile.lock" }
        return result
    }

    private val chefName = Regex("""[A-Za-z0-9][A-Za-z0-9_-]{0,99}""")
    private val chefExact = Regex("""[0-9]+(?:\.[0-9]+){1,3}(?:-[0-9A-Za-z.-]+)?""")
    private val chefRange = Regex("""(?:>=|<=|~>|>|<|=)\s*[0-9][0-9A-Za-z.-]*""")
    private val chefSite = Regex("""^site\s+(?:"[^"]+"|'[^']+')\s*$""")
    private val chefCookbook = Regex(
        """^cookbook\s+(?:'([^']+)'|"([^"]+)")(?:\s*,\s*(?:'([^']+)'|"([^"]+)"|\{\}|git:\s*(?:'[^']+'|"[^"]+")|:(?:git|github)\s*=>\s*(?:'[^']+'|"[^"]+")(?:,\s*:ref\s*=>\s*(?:'[^']+'|"[^"]+"))?))?\s*$""",
    )
    private val chefLockSpec = Regex("""^([A-Za-z0-9][A-Za-z0-9_-]{0,99}) \(([^)]+)\)$""")
    private val chefLockDep = Regex("""^[A-Za-z0-9][A-Za-z0-9_-]{0,99} \(.+\)$""")
}
