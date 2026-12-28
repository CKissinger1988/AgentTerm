package dev.clydevibe

import dev.clydevibe.env.UbuntuResolver
import dev.clydevibe.env.FileUtil
import dev.clydevibe.env.TarExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

class EnvTest {
    /** Tiny tar writer so tests need no fixtures. */
    private class TarBuilder {
        private val out = ByteArrayOutputStream()

        fun add(name: String, type: Char = '0', data: ByteArray = ByteArray(0), link: String = "", mode: Int = 420,
                size: Long = data.size.toLong()): TarBuilder {
            val h = ByteArray(512)
            fun put(s: String, off: Int, max: Int) { val b = s.toByteArray(); System.arraycopy(b, 0, h, off, minOf(b.size, max)) }
            put(name, 0, 100)
            put("%07o".format(mode), 100, 8)
            put("%07o".format(0), 108, 8); put("%07o".format(0), 116, 8)
            put("%011o".format(size), 124, 12)
            put("%011o".format(0), 136, 12)
            for (i in 148 until 156) h[i] = ' '.code.toByte()
            h[156] = type.code.toByte()
            put(link, 157, 100)
            put("ustar", 257, 6); h[263] = '0'.code.toByte(); h[264] = '0'.code.toByte()
            val sum = h.sumOf { it.toInt() and 0xFF }
            put("%06o".format(sum), 148, 6); h[154] = 0; h[155] = ' '.code.toByte()
            out.write(h)
            out.write(data)
            val pad = ((512 - data.size % 512) % 512)
            out.write(ByteArray(pad))
            return this
        }

        fun gnuLongName(name: String): TarBuilder = add("././@LongLink", 'L', (name + "\u0000").toByteArray())

        fun pax(path: String): TarBuilder {
            val body = " path=$path\n"
            var len = body.length + 1
            while ((len.toString() + body).length != len) len = (len.toString() + body).length
            return add("PaxHeader", 'x', (len.toString() + body).toByteArray())
        }

        fun raw(): ByteArray {
            out.write(ByteArray(1024))
            return out.toByteArray()
        }

        fun gz(): ByteArray {
            out.write(ByteArray(1024))
            val bos = ByteArrayOutputStream()
            GZIPOutputStream(bos).use { it.write(out.toByteArray()) }
            return bos.toByteArray()
        }
    }

    private fun tmp(): File = Files.createTempDirectory("clydevibe-test").toFile()

    private fun extract(tar: ByteArray, dest: File) =
        TarExtractor.extractTarGz(ByteArrayInputStream(tar), dest, tar.size.toLong())

    @Test fun extractsRawTarAssetsAsPackagedByAndroid() {
        val d = tmp()
        val tar = TarBuilder().add("root/bin/proot", '0', "proot-binary".toByteArray(), mode = 493).raw()
        extract(tar, d)
        assertEquals("proot-binary", File(d, "root/bin/proot").readText())
        assertTrue(File(d, "root/bin/proot").canExecute())
        FileUtil.deleteTree(d)
    }

    @Test fun extractsFilesDirsSymlinksAndModes() {
        val d = tmp()
        val tar = TarBuilder()
            .add("root/", '5', mode = 493)
            .add("root/bin/", '5', mode = 493)
            .add("root/bin/tool", '0', "#!/bin/sh\necho hi\n".toByteArray(), mode = 493)
            .add("root/data.txt", '0', "hello".toByteArray(), mode = 420)
            .add("root/link", '2', link = "data.txt")
            .add("root/abs-link", '2', link = "/bin/busybox")
            .gz()
        extract(tar, d)
        assertEquals("hello", File(d, "root/data.txt").readText())
        assertTrue(File(d, "root/bin/tool").canExecute())
        assertTrue(!File(d, "root/data.txt").canExecute())
        assertTrue(Files.isSymbolicLink(File(d, "root/link").toPath()))
        assertEquals("data.txt", Files.readSymbolicLink(File(d, "root/link").toPath()).toString())
        assertEquals("/bin/busybox", Files.readSymbolicLink(File(d, "root/abs-link").toPath()).toString())
        FileUtil.deleteTree(d)
    }

    @Test fun handlesGnuLongNamesAndPaxPaths() {
        val d = tmp()
        val longPath = "deep/" + "a".repeat(60) + "/" + "b".repeat(60) + "/file.txt"
        val paxPath = "pax/" + "c".repeat(120) + ".txt"
        val tar = TarBuilder()
            .gnuLongName(longPath).add("truncated-name", '0', "L".toByteArray())
            .pax(paxPath).add("ignored", '0', "P".toByteArray())
            .gz()
        extract(tar, d)
        assertEquals("L", File(d, longPath).readText())
        assertEquals("P", File(d, paxPath).readText())
        FileUtil.deleteTree(d)
    }

    @Test fun rejectsPathTraversal() {
        val d = tmp()
        val tar = TarBuilder().add("../evil.txt", '0', "x".toByteArray()).gz()
        try { extract(tar, d); fail("expected UnsafeArchiveException") } catch (_: TarExtractor.UnsafeArchiveException) {}
        assertTrue(!File(d.parentFile, "evil.txt").exists())
        FileUtil.deleteTree(d)
    }

    @Test fun rejectsWritingThroughSymlinkThatLeavesDestination() {
        val d = tmp()
        val outside = tmp()
        val tar = TarBuilder()
            .add("escape", '2', link = outside.absolutePath)
            .add("escape/pwned.txt", '0', "x".toByteArray())
            .gz()
        try { extract(tar, d); fail("expected UnsafeArchiveException") } catch (_: TarExtractor.UnsafeArchiveException) {}
        assertTrue(!File(outside, "pwned.txt").exists())
        FileUtil.deleteTree(d); FileUtil.deleteTree(outside)
    }

    @Test fun deleteTreeDoesNotFollowSymlinks() {
        val d = tmp()
        val other = tmp()
        File(other, "precious.txt").writeText("keep")
        Files.createSymbolicLink(File(d, "link").toPath(), other.toPath())
        File(d, "sub").mkdirs(); File(d, "sub/f").writeText("x")
        FileUtil.deleteTree(d)
        assertTrue(!d.exists())
        assertEquals("keep", File(other, "precious.txt").readText())
        FileUtil.deleteTree(other)
    }

    @Test fun copyTreePreservesUserFilesAndSymlinks() {
        val source = tmp()
        val destination = File(tmp(), "migrated")
        File(source, "projects/demo").mkdirs()
        File(source, "projects/demo/main.txt").writeText("keep this project")
        Files.createSymbolicLink(File(source, "project-link").toPath(), java.nio.file.Paths.get("projects/demo"))
        FileUtil.copyTree(source, destination)
        assertEquals("keep this project", File(destination, "projects/demo/main.txt").readText())
        assertTrue(Files.isSymbolicLink(File(destination, "project-link").toPath()))
        assertEquals("projects/demo", Files.readSymbolicLink(File(destination, "project-link").toPath()).toString())
        FileUtil.deleteTree(source)
        FileUtil.deleteTree(destination.parentFile)
    }

    @Test fun selectsNewestUbuntuBaseForBothSupportedArchitectures() {
        val index = """
            <a href="ubuntu-base-24.04.3-base-arm64.tar.gz">old arm64</a>
            <a href="ubuntu-base-24.04.5-base-arm64.tar.gz">new arm64</a>
            <a href="ubuntu-base-24.04.4-base-amd64.tar.gz">amd64</a>
        """.trimIndent()
        assertEquals("ubuntu-base-24.04.5-base-arm64.tar.gz", UbuntuResolver.parseIndex(index, "arm64"))
        assertEquals("ubuntu-base-24.04.4-base-amd64.tar.gz", UbuntuResolver.parseIndex(index, "amd64"))
        assertEquals(null, UbuntuResolver.parseIndex(index, "armhf"))
    }

    @Test fun parsesOnlyTheExactPublishedUbuntuChecksum() {
        val sums = """
            deadbeef
            aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa *ubuntu-base-24.04.5-base-arm64.tar.gz
            bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb  ubuntu-base-24.04.4-base-arm64.tar.gz
        """.trimIndent()
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            UbuntuResolver.parseChecksum(sums, "ubuntu-base-24.04.5-base-arm64.tar.gz"))
        assertEquals(null, UbuntuResolver.parseChecksum(sums, "missing.tar.gz"))
    }

}
