package dev.agentterm.env

import java.io.IOException

/** Resolves the current Ubuntu 24.04 LTS Base root filesystem and its published SHA256. */
object UbuntuResolver {
    const val RELEASE_BASE = "https://cdimages.ubuntu.com/ubuntu-base/releases/noble/release"

    data class Release(val url: String, val file: String, val sha256: String)

    fun resolve(arch: String): Release {
        val imageArch = when (arch) {
            "aarch64" -> "arm64"
            "x86_64" -> "amd64"
            else -> throw AppEnv.UnsupportedAbiException(arch)
        }
        val file = parseIndex(Downloader.fetchText("$RELEASE_BASE/"), imageArch)
            ?: throw IOException("Ubuntu 24.04 Base image for $imageArch was not found in the official release index.")
        val checksum = parseChecksum(Downloader.fetchText("$RELEASE_BASE/SHA256SUMS"), file)
            ?: throw IOException("Ubuntu SHA256SUMS does not contain $file.")
        return Release("$RELEASE_BASE/$file", file, checksum)
    }

    /** Selects the newest 24.04 point-release archive for the requested Ubuntu architecture. */
    fun parseIndex(index: String, imageArch: String): String? {
        if (imageArch !in setOf("arm64", "amd64")) return null
        val pattern = Regex("ubuntu-base-(24\\.04\\.\\d+)-base-$imageArch\\.tar\\.gz")
        return pattern.findAll(index).mapNotNull { match ->
            val patch = match.groupValues[1].substringAfterLast('.').toIntOrNull() ?: return@mapNotNull null
            patch to match.value
        }.maxByOrNull { it.first }?.second
    }

    /** Reads the checksum only for the exact selected archive filename. */
    fun parseChecksum(sums: String, file: String): String? =
        sums.lineSequence().mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"), limit = 2)
            if (parts.size == 2 && parts[1].trimStart('*') == file &&
                parts[0].matches(Regex("[a-fA-F0-9]{64}"))) parts[0] else null
        }.firstOrNull()
}
