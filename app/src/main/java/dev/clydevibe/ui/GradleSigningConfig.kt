package dev.clydevibe.ui

import java.io.File
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/**
 * Prepares a reviewed, additive Android release signing configuration for one Gradle app module.
 *
 * The generated Gradle script reads both passwords only from environment variables, so no secret
 * is written to project files. Inspection and application refuse existing signing configuration,
 * existing script files, symbolic links and changed build files. This never signs, builds or
 * publishes an artifact and never edits ClydeVibe's own release configuration.
 */
internal object GradleSigningConfig {
    const val STORE_PASSWORD_ENV = "CLYDEVIBE_SIGNING_STORE_PASSWORD"
    const val KEY_PASSWORD_ENV = "CLYDEVIBE_SIGNING_KEY_PASSWORD"
    const val STORE_FILE_ENV = "CLYDEVIBE_SIGNING_STORE_FILE"
    const val KEY_ALIAS_ENV = "CLYDEVIBE_SIGNING_KEY_ALIAS"
    const val GROOVY_SCRIPT_NAME = "clydevibe-signing.gradle"
    private const val LEGACY_KOTLIN_SCRIPT_NAME = "clydevibe-signing.gradle.kts"
    private const val BUILD_FILE_LIMIT = 256 * 1024L
    private val aliasPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val keystorePattern = Regex("^/(?:[A-Za-z0-9._-]+/)*[A-Za-z0-9._-]+\\.(p12|jks|keystore)$")
    private val existingSigning = Regex("(?m)(^|[^A-Za-z0-9_])signingConfigs?([^A-Za-z0-9_]|$)")
    private val androidBlock = Regex("(?m)(^|[^A-Za-z0-9_])android\\s*\\{")
    private const val APPLY_COMMENT = "// Applied by ClydeVibe reviewed project signing configuration."

    enum class Status { READY, ALREADY_CONFIGURED, MISSING_BUILD_FILE, INVALID_INPUT, UNSAFE_TARGET, INVALID_BUILD_FILE, APPLIED, FAILED }

    data class Plan(
        val alias: String,
        val keystoreLinuxPath: String,
        val buildFileRelative: String,
        val scriptFileRelative: String,
        val scriptContent: String,
        val buildFileAddition: String,
        val buildFileSha256: String,
    )

    data class Result(val status: Status, val message: String, val plan: Plan? = null)

    fun inspect(root: File, alias: String, keystoreLinuxPath: String): Result {
        val project = runCatching { root.canonicalFile }.getOrNull()
            ?: return Result(Status.INVALID_INPUT, "Project folder is unavailable.")
        if (!alias.matches(aliasPattern)) {
            return Result(Status.INVALID_INPUT, "Use 1–64 letters, digits, dots, underscores or hyphens for the key alias, starting with a letter or digit.")
        }
        if (keystoreLinuxPath.length > 400 || !keystorePattern.matches(keystoreLinuxPath) ||
            keystoreLinuxPath.split('/').any { it == "." || it == ".." }) {
            return Result(Status.INVALID_INPUT, "Use an absolute keystore path without spaces, quotes or '..', ending in .p12, .jks or .keystore.")
        }
        val appDir = File(project, "app")
        if (!safeDirectory(project, appDir)) {
            return Result(Status.MISSING_BUILD_FILE, "No safe app module folder was found in this project.")
        }
        val groovy = File(appDir, "build.gradle")
        val kotlin = File(appDir, "build.gradle.kts")
        val groovyPresent = runCatching { Files.exists(groovy.toPath(), LinkOption.NOFOLLOW_LINKS) }.getOrDefault(false) ||
            runCatching { Files.isSymbolicLink(groovy.toPath()) }.getOrDefault(false)
        val kotlinPresent = runCatching { Files.exists(kotlin.toPath(), LinkOption.NOFOLLOW_LINKS) }.getOrDefault(false) ||
            runCatching { Files.isSymbolicLink(kotlin.toPath()) }.getOrDefault(false)
        if (groovyPresent && kotlinPresent) {
            return Result(Status.INVALID_BUILD_FILE, "Both app/build.gradle and app/build.gradle.kts exist. Choose one build file manually before configuring signing.")
        }
        if (!groovyPresent && !kotlinPresent) {
            return Result(Status.MISSING_BUILD_FILE, "No app/build.gradle or app/build.gradle.kts Android module was found.")
        }
        val isKotlin = kotlinPresent
        val buildFile = if (isKotlin) kotlin else groovy
        val relativeBuild = "app/" + buildFile.name
        // Applied Kotlin script plugins lack generated type-safe Android accessors.
        // A single dynamic Groovy script works with both root build-file DSLs.
        val scriptName = GROOVY_SCRIPT_NAME
        val relativeScript = "app/$scriptName"
        val scriptFile = File(appDir, scriptName)
        if (!safeRegularFile(project, buildFile, BUILD_FILE_LIMIT)) {
            return Result(Status.UNSAFE_TARGET, "$relativeBuild must be a regular, non-linked text file of at most 256 KiB.")
        }
        val bytes = readBoundedBuildFile(buildFile)
            ?: return Result(Status.INVALID_BUILD_FILE, "$relativeBuild could not be read.")
        val buildText = runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()
        if (buildText == null || buildText.contains('\u0000')) {
            return Result(Status.INVALID_BUILD_FILE, "$relativeBuild is too large or is not a text file.")
        }
        if (existingSigning.containsMatchIn(buildText) || buildText.contains("clydevibe-signing.gradle")) {
            return Result(Status.ALREADY_CONFIGURED, "$relativeBuild already contains release signing or ClydeVibe signing configuration. Review it manually; nothing was changed.")
        }
        if (!androidBlock.containsMatchIn(buildText)) {
            return Result(Status.INVALID_BUILD_FILE, "$relativeBuild has no recognizable android { } block, so it is not a supported Android app module.")
        }
        val scriptExists = listOf(scriptFile, File(appDir, LEGACY_KOTLIN_SCRIPT_NAME)).any { candidate ->
            Files.exists(candidate.toPath(), LinkOption.NOFOLLOW_LINKS)
        }
        if (scriptExists) {
            return Result(Status.ALREADY_CONFIGURED, "$relativeScript already exists. Review it manually; nothing was overwritten.")
        }
        val addition = if (isKotlin) {
            "\n$APPLY_COMMENT\napply(from = \"$scriptName\")\n"
        } else {
            "\n$APPLY_COMMENT\napply from: '$scriptName'\n"
        }
        if (bytes.size + addition.toByteArray(Charsets.UTF_8).size > BUILD_FILE_LIMIT) {
            return Result(Status.INVALID_BUILD_FILE, "The reviewed apply line would exceed the build-file size limit.")
        }
        val plan = Plan(
            alias = alias,
            keystoreLinuxPath = keystoreLinuxPath,
            buildFileRelative = relativeBuild,
            scriptFileRelative = relativeScript,
            scriptContent = groovyScript(alias, keystoreLinuxPath),
            buildFileAddition = addition,
            buildFileSha256 = sha256(bytes),
        )
        return Result(Status.READY, "Review the new Gradle script and the one-time apply line before changing project files.", plan)
    }

    /** Revalidates the exact reviewed state, creates the new script without overwrite, then appends one apply line. */
    fun applyPlan(root: File, plan: Plan): Result {
        val current = inspect(root, plan.alias, plan.keystoreLinuxPath)
        if (current.status != Status.READY) return current
        val checked = current.plan ?: return Result(Status.FAILED, "Signing plan could not be revalidated.")
        if (checked.buildFileRelative != plan.buildFileRelative || checked.scriptFileRelative != plan.scriptFileRelative ||
            checked.buildFileSha256 != plan.buildFileSha256 || checked.scriptContent != plan.scriptContent ||
            checked.buildFileAddition != plan.buildFileAddition) {
            return Result(Status.FAILED, "Project signing inputs changed since review. Nothing was changed; inspect again.")
        }
        val project = root.canonicalFile
        val scriptFile = File(project, plan.scriptFileRelative)
        val buildFile = File(project, plan.buildFileRelative)
        val created = runCatching {
            Files.write(scriptFile.toPath(), plan.scriptContent.toByteArray(Charsets.UTF_8),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        }.isSuccess
        if (!created) return Result(Status.FAILED, "${plan.scriptFileRelative} could not be created; it may already exist. Nothing was changed.")
        val appended = runCatching {
            val bytes = readBoundedBuildFile(buildFile) ?: error("Build file unavailable before apply.")
            if (sha256(bytes) != plan.buildFileSha256) error("Build file changed before apply.")
            Files.write(buildFile.toPath(), plan.buildFileAddition.toByteArray(Charsets.UTF_8),
                StandardOpenOption.WRITE, StandardOpenOption.APPEND, LinkOption.NOFOLLOW_LINKS)
        }.isSuccess
        if (!appended) {
            // A failed append can be partial. Only remove the new script when the build file
            // is demonstrably unchanged; otherwise preserve evidence and ask for manual review.
            val unchanged = readBoundedBuildFile(buildFile)?.let { sha256(it) == plan.buildFileSha256 } == true
            val removed = unchanged && runCatching {
                readBoundedBuildFile(scriptFile)?.contentEquals(plan.scriptContent.toByteArray(Charsets.UTF_8)) == true &&
                    Files.deleteIfExists(scriptFile.toPath())
            }.getOrDefault(false)
            return Result(Status.FAILED, if (removed) {
                "The build file could not be updated. Its reviewed bytes are unchanged and the new signing script was removed."
            } else {
                "Signing configuration may be incomplete or the files changed concurrently. Review ${plan.buildFileRelative} and ${plan.scriptFileRelative} manually before retrying."
            })
        }
        return Result(Status.APPLIED, "Created ${plan.scriptFileRelative} and appended the reviewed apply line to ${plan.buildFileRelative}. " +
            "No secrets were stored. Set $STORE_PASSWORD_ENV and $KEY_PASSWORD_ENV in the Linux environment before a release build.")
    }

    /** Bounded, non-following read so a replaced or growing file cannot cause an unbounded allocation. */
    private fun readBoundedBuildFile(file: File): ByteArray? = runCatching {
        if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return null
        Files.newInputStream(file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (output.size().toLong() + n > BUILD_FILE_LIMIT) return null
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        }
    }.getOrNull()

    private fun safeDirectory(project: File, dir: File): Boolean {
        val path = dir.toPath()
        if (runCatching { Files.isSymbolicLink(path) }.getOrDefault(true)) return false
        val canonical = runCatching { dir.canonicalFile }.getOrNull() ?: return false
        return canonical == dir.absoluteFile && canonical.parentFile == project && canonical.isDirectory
    }

    private fun safeRegularFile(project: File, file: File, limit: Long): Boolean {
        val path = file.toPath()
        if (runCatching { Files.isSymbolicLink(path) }.getOrDefault(true)) return false
        if (runCatching { Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) }.getOrDefault(false).not()) return false
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        return canonical == file.absoluteFile && canonical.path.startsWith(project.path + File.separator) && canonical.length() <= limit
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun groovyScript(alias: String, keystore: String): String = """
        |$APPLY_COMMENT
        |// Passwords are read only from environment variables. Never commit them.
        |def clydevibeStorePassword = System.getenv("$STORE_PASSWORD_ENV")
        |def clydevibeKeyPassword = System.getenv("$KEY_PASSWORD_ENV")
        |def clydevibeStoreFile = System.getenv("$STORE_FILE_ENV") ?: "$keystore"
        |def clydevibeKeyAlias = System.getenv("$KEY_ALIAS_ENV") ?: "$alias"
        |def clydevibeSigningReady = clydevibeStorePassword && clydevibeKeyPassword && file(clydevibeStoreFile).isFile()
        |gradle.taskGraph.whenReady { graph ->
        |    if (graph.allTasks.any { task -> task.project == project && task.name ==~ /(?i)(assemble|bundle|package|install|sign|validateSigning).*release.*/ } && !clydevibeSigningReady) {
        |        throw new GradleException("Set $STORE_PASSWORD_ENV and $KEY_PASSWORD_ENV, and check the signing keystore path, before a release build.")
        |    }
        |}
        |def clydevibeAndroid = extensions.getByName("android")
        |def clydevibeRelease = clydevibeAndroid.signingConfigs.create("release")
        |if (clydevibeSigningReady) {
        |    clydevibeRelease.storeFile = file(clydevibeStoreFile)
        |    clydevibeRelease.storePassword = clydevibeStorePassword
        |    clydevibeRelease.keyAlias = clydevibeKeyAlias
        |    clydevibeRelease.keyPassword = clydevibeKeyPassword
        |}
        |clydevibeAndroid.buildTypes.getByName("release").signingConfig = clydevibeRelease
        |""".trimMargin()
}
