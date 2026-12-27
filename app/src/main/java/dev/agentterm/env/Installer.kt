package dev.agentterm.env

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

/** One-time install: unpack proot, download + verify + unpack Alpine, write glue files. */
class Installer(private val env: AppEnv) {
    /** [fraction] is 0..1, or -1 when the stage has no measurable progress. */
    fun interface Progress { fun update(stage: String, fraction: Float) }

    fun install(p: Progress) {
        installProot(p)
        installRootfs(p)
        p.update("Configuring…", -1f)
        RootfsConfigurator.apply(env)
        env.markInstalled()
    }

    private fun installProot(p: Progress) {
        p.update("Unpacking proot…", -1f)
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
        if (!env.prootBin.isFile || !env.prootBin.canExecute()) {
            throw IOException("PRoot executable is missing or not executable: ${env.prootBin.absolutePath}")
        }
        if (!env.loader.isFile || !env.loader.canExecute()) {
            throw IOException("PRoot ELF loader is missing or not executable: ${env.loader.absolutePath}")
        }
    }

    private fun installRootfs(p: Progress) {
        p.update("Looking up the latest Alpine Linux…", -1f)
        val rel = AlpineResolver.resolve(env.arch)

        val tgz = File(env.context.cacheDir, "rootfs.tar.gz")
        tgz.delete()
        Downloader.download(rel.url, tgz) { done, total ->
            val mb = done / 1_048_576f
            if (total > 0) p.update("Downloading Alpine Linux (%.1f / %.1f MB)".format(mb, total / 1_048_576f), done.toFloat() / total)
            else p.update("Downloading Alpine Linux (%.1f MB)".format(mb), -1f)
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
        FileUtil.deleteTree(env.rootfs)
        if (!partial.renameTo(env.rootfs)) throw IOException("Could not move the root filesystem into place")
        tgz.delete()
    }
}
