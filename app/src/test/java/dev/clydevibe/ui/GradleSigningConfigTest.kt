package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GradleSigningConfigTest {
    private val alias = "release-key"
    private val keystore = "/root/.clydevibe/signing/key.abc/project-signing.p12"

    private fun project(buildFileName: String?, content: String = "plugins { id(\"com.android.application\") }\nandroid {\n    namespace = \"dev.example\"\n}\n"): File {
        val root = Files.createTempDirectory("signing-project").toFile()
        val app = File(root, "app")
        app.mkdirs()
        if (buildFileName != null) File(app, buildFileName).writeText(content)
        return root
    }

    @Test fun groovyPlanIsAdditiveAndStoresNoPasswords() {
        val root = project("build.gradle")
        val inspected = GradleSigningConfig.inspect(root, alias, keystore)
        assertEquals(GradleSigningConfig.Status.READY, inspected.status)
        val plan = inspected.plan!!
        assertEquals("app/build.gradle", plan.buildFileRelative)
        assertEquals("app/clydevibe-signing.gradle", plan.scriptFileRelative)
        assertEquals("\n// Applied by ClydeVibe reviewed project signing configuration.\napply from: 'clydevibe-signing.gradle'\n", plan.buildFileAddition)
        assertTrue(plan.scriptContent.contains("System.getenv(\"CLYDEVIBE_SIGNING_STORE_PASSWORD\")"))
        assertTrue(plan.scriptContent.contains("System.getenv(\"CLYDEVIBE_SIGNING_KEY_PASSWORD\")"))
        assertTrue(plan.scriptContent.contains(keystore))
        assertTrue(plan.scriptContent.contains(alias))
        assertTrue(plan.scriptContent.contains("signingConfigs"))
        assertTrue(plan.scriptContent.contains("storePassword = clydevibeStorePassword"))
        assertFalse(plan.scriptContent.contains("storePassword = \""))
        assertTrue(plan.scriptContent.contains("assemble|bundle|package|install|sign|validateSigning"))
        val applied = GradleSigningConfig.applyPlan(root, plan)
        assertEquals(GradleSigningConfig.Status.APPLIED, applied.status)
        val build = File(root, "app/build.gradle").readText()
        assertTrue(build.endsWith(plan.buildFileAddition))
        assertTrue(build.startsWith("plugins { id(\"com.android.application\") }"))
        assertEquals(plan.scriptContent, File(root, "app/clydevibe-signing.gradle").readText())
        assertEquals(GradleSigningConfig.Status.ALREADY_CONFIGURED, GradleSigningConfig.inspect(root, alias, keystore).status)
    }

    @Test fun kotlinDslPlanUsesSharedDynamicGroovyScriptAndKotlinApply() {
        val root = project("build.gradle.kts")
        val inspected = GradleSigningConfig.inspect(root, alias, keystore)
        assertEquals(GradleSigningConfig.Status.READY, inspected.status)
        val plan = inspected.plan!!
        assertEquals("app/clydevibe-signing.gradle", plan.scriptFileRelative)
        assertTrue(plan.buildFileAddition.contains("apply(from = \"clydevibe-signing.gradle\")"))
        assertTrue(plan.scriptContent.contains("def clydevibeStorePassword = System.getenv"))
        assertTrue(plan.scriptContent.contains("create(\"release\")"))
        assertTrue(plan.scriptContent.contains("signingConfig = clydevibeRelease"))
        assertTrue(plan.scriptContent.contains("extensions.getByName(\"android\")"))
        assertEquals(GradleSigningConfig.Status.APPLIED, GradleSigningConfig.applyPlan(root, plan).status)
        assertTrue(File(root, "app/build.gradle.kts").readText().endsWith(plan.buildFileAddition))
        assertTrue(File(root, "app/clydevibe-signing.gradle").isFile)
    }

    @Test fun existingSigningOrScriptFileIsNeverOverwritten() {
        val signed = project("build.gradle", "android {\n    signingConfigs { release { } }\n}\n")
        assertEquals(GradleSigningConfig.Status.ALREADY_CONFIGURED, GradleSigningConfig.inspect(signed, alias, keystore).status)
        val withScript = project("build.gradle")
        File(withScript, "app/clydevibe-signing.gradle").writeText("existing")
        val inspected = GradleSigningConfig.inspect(withScript, alias, keystore)
        assertEquals(GradleSigningConfig.Status.ALREADY_CONFIGURED, inspected.status)
        assertEquals("existing", File(withScript, "app/clydevibe-signing.gradle").readText())
    }

    @Test fun legacyKotlinSigningScriptIsNeverOverwrittenOrDuplicated() {
        val root = project("build.gradle.kts")
        val legacy = File(root, "app/clydevibe-signing.gradle.kts").apply { writeText("existing") }
        assertEquals(GradleSigningConfig.Status.ALREADY_CONFIGURED, GradleSigningConfig.inspect(root, alias, keystore).status)
        assertEquals("existing", legacy.readText())
        assertFalse(File(root, "app/clydevibe-signing.gradle").exists())
    }

    @Test fun missingAmbiguousAndNonAndroidBuildFilesAreRejected() {
        assertEquals(GradleSigningConfig.Status.MISSING_BUILD_FILE, GradleSigningConfig.inspect(project(null), alias, keystore).status)
        val both = project("build.gradle")
        File(both, "app/build.gradle.kts").writeText("android {}\n")
        assertEquals(GradleSigningConfig.Status.INVALID_BUILD_FILE, GradleSigningConfig.inspect(both, alias, keystore).status)
        val plain = project("build.gradle", "plugins { id(\"java-library\") }\n")
        assertEquals(GradleSigningConfig.Status.INVALID_BUILD_FILE, GradleSigningConfig.inspect(plain, alias, keystore).status)
        val noApp = Files.createTempDirectory("signing-no-app").toFile()
        assertEquals(GradleSigningConfig.Status.MISSING_BUILD_FILE, GradleSigningConfig.inspect(noApp, alias, keystore).status)
    }

    @Test fun invalidAliasAndKeystorePathsAreRejected() {
        val root = project("build.gradle.kts")
        for (bad in listOf("", "-start", "has space", "quote\"", "a".repeat(65))) {
            assertEquals(GradleSigningConfig.Status.INVALID_INPUT, GradleSigningConfig.inspect(root, bad, keystore).status)
        }
        for (bad in listOf("", "relative.p12", "/tmp/../secret.p12", "/tmp/key.txt", "/tmp/my key.p12", "/tmp/key\"name.p12", "/tmp/key.p12\nx")) {
            assertEquals(GradleSigningConfig.Status.INVALID_INPUT, GradleSigningConfig.inspect(root, alias, bad).status)
        }
    }

    @Test fun changedBuildFileOrTamperedPlanIsNotApplied() {
        val tamperedRoot = project("build.gradle")
        val plan = GradleSigningConfig.inspect(tamperedRoot, alias, keystore).plan!!
        val tampered = GradleSigningConfig.applyPlan(tamperedRoot, plan.copy(scriptContent = plan.scriptContent + "\n// tampered\n"))
        assertEquals(GradleSigningConfig.Status.FAILED, tampered.status)
        assertFalse(File(tamperedRoot, "app/clydevibe-signing.gradle").exists())
        assertEquals(plan.buildFileSha256, GradleSigningConfig.inspect(tamperedRoot, alias, keystore).plan!!.buildFileSha256)
        val changedRoot = project("build.gradle")
        val changedPlan = GradleSigningConfig.inspect(changedRoot, alias, keystore).plan!!
        File(changedRoot, "app/build.gradle").appendText("// changed after review\n")
        val changed = GradleSigningConfig.applyPlan(changedRoot, changedPlan)
        assertEquals(GradleSigningConfig.Status.FAILED, changed.status)
        assertFalse(File(changedRoot, "app/clydevibe-signing.gradle").exists())
        assertFalse(File(changedRoot, "app/build.gradle").readText().contains("clydevibe-signing"))
    }

    @Test fun symlinkedBuildFileOrModuleIsRefused() {
        val root = project(null)
        val outside = Files.createTempDirectory("signing-outside").toFile()
        val target = File(outside, "build.gradle.kts").apply { writeText("android {}\n") }
        Files.createSymbolicLink(File(root, "app/build.gradle.kts").toPath(), target.toPath())
        assertNotEquals(GradleSigningConfig.Status.READY, GradleSigningConfig.inspect(root, alias, keystore).status)
        val linkedRoot = project(null)
        val elsewhere = Files.createTempDirectory("signing-linked-app").toFile()
        File(elsewhere, "build.gradle").writeText("android {}\n")
        File(linkedRoot, "app").delete()
        Files.createSymbolicLink(File(linkedRoot, "app").toPath(), elsewhere.toPath())
        assertNotEquals(GradleSigningConfig.Status.READY, GradleSigningConfig.inspect(linkedRoot, alias, keystore).status)
    }
    @Test fun invalidUtf8AndOversizedAdditionAreRefused() {
        val invalid = project("build.gradle")
        File(invalid, "app/build.gradle").appendBytes(byteArrayOf(0xc3.toByte(), 0x28))
        assertEquals(GradleSigningConfig.Status.INVALID_BUILD_FILE, GradleSigningConfig.inspect(invalid, alias, keystore).status)
        val huge = project("build.gradle", "android {}\n//" + "x".repeat(256 * 1024 - 13))
        assertEquals(GradleSigningConfig.Status.INVALID_BUILD_FILE, GradleSigningConfig.inspect(huge, alias, keystore).status)
        assertFalse(File(huge, "app/clydevibe-signing.gradle").exists())
    }
}
