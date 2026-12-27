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
        val index = Downloader.fetchText("$RELEASE_BASE/")
        val pattern = Regex("ubuntu-base-(24\\.04\\.\\d+)-base-$imageArch\\.tar\\.gz")
        val versions = pattern.findAll(index).mapNotNull { match ->
            val version = match.groupValues[1]
            val patch = version.substringAfterLast('.').toIntOrNull() ?: return@mapNotNull null
            Triple(patch, version, match.value)
        }.toList()
        val selected = versions.maxByOrNull { it.first }
            ?: throw IOException("Ubuntu 24.04 Base image for $imageArch was not found in the official release index.")
        val sums = Downloader.fetchText("$RELEASE_BASE/SHA256SUMS")
        val checksum = sums.lineSequence().mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"), limit = 2)
            if (parts.size == 2 && parts[1].trimStart('*') == selected.third) parts[0] else null
        }.firstOrNull() ?: throw IOException("Ubuntu SHA256SUMS does not contain ${selected.third}.")
        return Release("$RELEASE_BASE/${selected.third}", selected.third, checksum)
    }
}
