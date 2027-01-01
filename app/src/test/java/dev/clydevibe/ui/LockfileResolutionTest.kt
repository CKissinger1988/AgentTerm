package dev.clydevibe.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class LockfileResolutionTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun capturesMissingLockfileAndDetectsChanges() {
        val root = folder.root.canonicalFile
        File(root, "package.json").writeText("""{"dependencies":{"example":"1.0.0"}}""")
        val before = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.NPM, root)!!
        assertNull(before.files["package-lock.json"])
        File(root, "package-lock.json").writeText("""{"lockfileVersion":3}""")
        val after = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.NPM, root)!!
        assertNotEquals(before, after)
        assertTrue(LockfileResolution.changes(before, after).contains("package-lock.json"))
        assertTrue(before.ecosystem.command.contains("--ignore-scripts"))
    }

    @Test fun refusesConflictingManagerAndSymlink() {
        val root = folder.root.canonicalFile
        File(root, "package.json").writeText("{}")
        val other = File(root, "yarn.lock").apply { writeText("# lock") }
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.NPM, root))
        other.delete()
        val elsewhere = folder.newFile().apply { writeText("{}") }
        Files.createSymbolicLink(File(root, "package-lock.json").toPath(), elsewhere.toPath())
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.NPM, root))
    }

    @Test fun usesFixedCommandsForCargoAndComposer() {
        val root = folder.root.canonicalFile
        File(root, "Cargo.toml").writeText("[package]\nname = \"demo\"")
        File(root, "composer.json").writeText("{}")
        assertTrue(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.CARGO, root)!!.ecosystem.command.contains("cargo locate-project --workspace"))
        val composer = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.COMPOSER, root)!!.ecosystem.command
        assertTrue(composer.contains("--no-install"))
        assertTrue(composer.contains("--no-scripts"))
        assertTrue(composer.contains("--no-plugins"))
    }

    @Test fun rejectsNestedRootsWithAncestorWorkspaceManifest() {
        val boundary = folder.root.canonicalFile
        File(boundary, "Cargo.toml").writeText("[workspace]")
        val nested = File(boundary, "nested").apply { mkdir() }
        File(nested, "Cargo.toml").writeText("[package]\nname = \"demo\"")
        assertNull(LockfileResolution.inspect(nested, LockfileResolution.Ecosystem.CARGO, boundary))
        File(boundary, "Cargo.toml").delete()
        assertNotNull(LockfileResolution.inspect(nested, LockfileResolution.Ecosystem.CARGO, boundary))
    }

    @Test fun additionalResolversExposeEffectsAndAcceptEmptyLockfiles() {
        val root = folder.root.canonicalFile
        File(root, "go.mod").writeText("module example.org/demo")
        File(root, "go.sum").createNewFile()
        val go = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.GO, root)!!
        assertTrue(LockfileResolution.describe(go).contains("both go.mod and go.sum"))
        File(root, "package.json").writeText("{}")
        val pnpm = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.PNPM, root)!!
        assertTrue(pnpm.ecosystem.command.contains("--ignore-pnpmfile"))
        File(root, "deno.json").writeText("{}")
        assertNotNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.DENO, root))
        File(root, "pyproject.toml").writeText("[project]")
        assertTrue(LockfileResolution.describe(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.UV, root)!!)
            .contains("build backends may still execute code"))
    }

    @Test fun additionalManagersUseReviewedRootAndVersionGuards() {
        val root = folder.root.canonicalFile
        File(root, "pyproject.toml").writeText("[project]")
        val poetry = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.POETRY, root)!!
        assertTrue(poetry.ecosystem.command.contains("--no-update"))
        assertTrue(poetry.ecosystem.command.contains("--no-plugins"))
        val pdm = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.PDM, root)!!
        assertTrue(pdm.ecosystem.command.contains("--skip=:all"))
        assertTrue(pdm.ecosystem.command.contains("pdm.lock"))
        File(root, "poetry.lock").writeText("lock")
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.PDM, root))
        File(root, "Pipfile").writeText("[packages]")
        val pipenv = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.PIPENV, root)!!
        assertTrue(pipenv.ecosystem.command.contains("PIPENV_DONT_LOAD_ENV=1"))
        File(root, "package.json").writeText("{}")
        val yarn = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.YARN, root)!!
        assertTrue(yarn.ecosystem.command.contains("case"))
        assertTrue(yarn.ecosystem.command.contains("--mode=update-lockfile"))
        val bun = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.BUN, root)!!
        assertTrue(bun.ecosystem.command.contains("case"))
        assertTrue(bun.ecosystem.command.contains("--lockfile-only --ignore-scripts"))
        File(root, "bun.lockb").writeText("legacy")
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.BUN, root))
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.YARN, root))
    }

    @Test fun rejectsEnclosingYarnLockWithoutManifest() {
        val boundary = folder.root.canonicalFile
        File(boundary, "yarn.lock").writeText("lock")
        val nested = File(boundary, "nested").apply { mkdir() }
        File(nested, "package.json").writeText("{}")
        assertNull(LockfileResolution.inspect(nested, LockfileResolution.Ecosystem.YARN, boundary))
    }

    @Test fun reviewsBundlerShardsAndConanWithoutInstallCommands() {
        val root = folder.root.canonicalFile
        File(root, "Gemfile").writeText("source 'https://rubygems.org'")
        val bundle = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.BUNDLER, root)!!
        assertTrue(bundle.ecosystem.command.contains("bundle lock"))
        assertTrue(LockfileResolution.describe(bundle).contains("executable Ruby"))
        File(root, "gems.rb").writeText("source 'https://rubygems.org'")
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.BUNDLER, root))
        File(root, "shard.yml").writeText("name: demo")
        assertEquals("shards lock", LockfileResolution.inspect(root, LockfileResolution.Ecosystem.SHARDS, root)!!.ecosystem.command)
        File(root, "conanfile.txt").writeText("[requires]")
        val conan = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.CONAN_TXT, root)!!
        assertTrue(conan.ecosystem.command.contains("conan lock create conanfile.txt"))
        File(root, "conanfile.py").writeText("recipe")
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.CONAN_TXT, root))
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.CONAN_PY, root))
    }

    @Test fun terraformReviewsAllBoundedRootSourcesAndDetectsNewFiles() {
        val root = folder.root.canonicalFile
        val terraform = LockfileResolution.Ecosystem.TERRAFORM
        assertNull(LockfileResolution.inspect(root, terraform, root))
        File(root, "providers.tf").writeText("terraform {}")
        File(root, "extra.tf.json").writeText("{}")
        val before = LockfileResolution.inspect(root, terraform, root)!!
        assertEquals(setOf("providers.tf", "extra.tf.json", ".terraform.lock.hcl"), before.files.keys)
        assertTrue(before.ecosystem.command.contains("providers lock"))
        File(root, "new.tf").writeText("terraform {}")
        val after = LockfileResolution.inspect(root, terraform, root)!!
        assertTrue(LockfileResolution.changes(before, after).contains("new.tf"))
        Files.createSymbolicLink(File(root, "alias.tf").toPath(), File(root, "new.tf").toPath())
        assertNull(LockfileResolution.inspect(root, terraform, root))
    }

    @Test fun reviewsPubHelmAndUniqueNimbleManifestWithEffects() {
        val root = folder.root.canonicalFile
        File(root, "pubspec.yaml").writeText("name: demo")
        val dart = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.DART, root)!!
        assertTrue(dart.ecosystem.command.contains("--no-precompile --no-example"))
        assertTrue(LockfileResolution.describe(dart).contains("package_config.json"))
        val flutter = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.FLUTTER, root)!!
        assertTrue(LockfileResolution.describe(flutter).contains("not lockfile-only"))
        File(root, "Chart.yaml").writeText("name: demo")
        val helm = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.HELM, root)!!
        assertTrue(LockfileResolution.describe(helm).contains("downloads charts"))
        File(root, "requirements.yaml").writeText("dependencies: []")
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.HELM, root))
        File(root, "demo.nimble").writeText("version = \"1.0.0\"")
        val nimble = LockfileResolution.inspect(root, LockfileResolution.Ecosystem.NIMBLE, root)!!
        assertEquals("nimble lock", nimble.ecosystem.command)
        assertTrue(nimble.files.containsKey("demo.nimble"))
        File(root, "other.nimble").writeText("version = \"1.0.0\"")
        assertNull(LockfileResolution.inspect(root, LockfileResolution.Ecosystem.NIMBLE, root))
    }
}
