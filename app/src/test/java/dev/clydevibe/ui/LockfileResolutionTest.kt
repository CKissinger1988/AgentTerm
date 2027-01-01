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
}
