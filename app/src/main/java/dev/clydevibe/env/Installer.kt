package dev.clydevibe.env

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** One-time install: unpack Android PRoot, download + verify Ubuntu Base, preserve user data, and write glue files. */
class Installer(private val env: AppEnv) {
    /** [fraction] is 0..1, or -1 when the stage has no measurable progress. */
    fun interface Progress { fun update(stage: String, fraction: Float) }

    fun install(p: Progress) {
        // An app update may need a new Android-side PRoot binary/loader. Refresh those
        // independently so an existing Ubuntu installation and the user's home survive.
        val rootfsAlreadyInstalled = env.isUbuntuRootfsInstalled()
        // Older builds defaulted PRoot seccomp acceleration off and persisted that value.
        // Changing the getter default does not update existing SharedPreferences, so migrate
        // every pre-v5 install to the Android-compatible seccomp execution path.
        env.useSeccomp = true
        installProot(p)
        if (!rootfsAlreadyInstalled) installRootfs(p)
        p.update("Configuring…", -1f)
        RootfsConfigurator.apply(env)
        env.markInstalled()
    }

    private fun installProot(p: Progress) {
        p.update("Refreshing device runtime…", -1f)
        val dest = File(env.home, "proot")
        FileUtil.deleteTree(dest)
        // Android may package .tar.gz assets as uncompressed .tar entries (without .gz).
        // Prefer that APK entry, while retaining compatibility with raw .tar.gz assets.
        val asset = try {
            env.context.assets.open("proot/proot-${env.arch}.tar")
        } catch (_: IOException) {
            env.context.assets.open("proot/proot-${env.arch}.tar.gz")
        }
        val bytes = asset.use { it.readBytes() }
        TarExtractor.extractTarGz(ByteArrayInputStream(bytes), dest, bytes.size.toLong())

        env.prootBin.setExecutable(true, false)
        env.loader.setExecutable(true, false)
        env.loader32.takeIf { it.isFile }?.setExecutable(true, false)
        verifyExecutableElf(env.prootBin, "PRoot")
        verifyExecutableElf(env.loader, "PRoot ELF loader")
    }

    /** Fail installation early for a wrong-architecture, truncated, or non-ELF runtime. */
    private fun verifyExecutableElf(file: File, label: String) {
        if (!file.isFile || !file.canExecute()) {
            throw IOException("$label is missing or not executable: ${file.absolutePath}")
        }
        val header = ByteArray(20)
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < header.size) {
                val count = input.read(header, offset, header.size - offset)
                if (count < 0) break
                offset += count
            }
            if (offset != header.size) throw IOException("$label has a truncated ELF header")
        }
        if (header[0] != 0x7f.toByte() || header[1] != 'E'.code.toByte() ||
            header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte()
        ) throw IOException("$label is not an ELF executable: ${file.absolutePath}")
        if (header[4].toInt() != 2 || header[5].toInt() != 1) {
            throw IOException("$label must be a 64-bit little-endian ELF file")
        }
        val machine = (header[18].toInt() and 0xff) or ((header[19].toInt() and 0xff) shl 8)
        val expected = when (env.arch) {
            "aarch64" -> 183
            "x86_64" -> 62
            else -> throw AppEnv.UnsupportedAbiException(env.arch)
        }
        if (machine != expected) {
            throw IOException("$label architecture mismatch: expected ${env.arch}, ELF machine=$machine")
        }
    }

    private fun installRootfs(p: Progress) {
        p.update("Looking up Ubuntu 24.04 LTS…", -1f)
        val rel = UbuntuResolver.resolve(env.arch)

        val tgz = File(env.context.cacheDir, "rootfs.tar.gz")
        // Retire only abandoned partial downloads; never discard a complete destination
        // until its replacement has been downloaded successfully.
        val stale = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        tgz.parentFile?.listFiles()?.filter {
            it.name.startsWith("rootfs.tar.gz") && it.name.endsWith(".part") && it.lastModified() in 1L until stale
        }?.forEach { it.delete() }
        Downloader.download(rel.url, tgz) { done, total ->
            val mb = done / 1_048_576f
            if (total > 0) p.update("Downloading Ubuntu Linux (%.1f / %.1f MB)".format(mb, total / 1_048_576f), done.toFloat() / total)
            else p.update("Downloading Ubuntu Linux (%.1f MB)".format(mb), -1f)
        }

        p.update("Verifying download…", -1f)
        val expected = rel.sha256
        if (expected != null && !FileUtil.sha256(tgz).equals(expected, ignoreCase = true)) {
            tgz.delete()
            throw IOException("Checksum mismatch for ${rel.file}; refusing to install.")
        }

        val partial = File(env.home, "rootfs.partial")
        FileUtil.deleteTree(partial)
        TarExtractor.extractTarGz(tgz, partial) { p.update("Unpacking Linux files…", it) }
        // Carry user-owned data across the Ubuntu -> Ubuntu transition. System package
        // directories are rebuilt from Ubuntu repositories; user-built binaries may need rebuilding.
        for (relative in listOf("root", "home", "workspace", "workspaces", "projects", "opt/clydevibe")) {
            val oldData = File(env.rootfs, relative)
            if (oldData.isDirectory) {
                val newData = File(partial, relative)
                FileUtil.deleteTree(newData)
                FileUtil.copyTree(oldData, newData)
            }
        }
        // Force Ubuntu-native provisioning while keeping projects, credentials, and settings.
        File(partial, "root/.clydevibe/setup.done").delete()
        val previous = File(env.home, "rootfs.previous")
        FileUtil.deleteTree(previous)
        if (env.rootfs.exists() && !env.rootfs.renameTo(previous)) {
            throw IOException("Could not stage the previous Linux rootfs safely")
        }
        if (!partial.renameTo(env.rootfs)) {
            if (previous.exists()) previous.renameTo(env.rootfs)
            throw IOException("Could not move the Ubuntu root filesystem into place")
        }
        FileUtil.deleteTree(previous)
        tgz.delete()
    }
}
