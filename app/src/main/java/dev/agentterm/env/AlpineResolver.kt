package dev.agentterm.env

import java.io.IOException

/**
 * Simple logging helper for resolver errors.
 */
private fun IOException.log(tag: String = "AlpineResolver") = printStackTrace()

/** Finds the current Alpine "mini root filesystem" tarball for a CPU architecture. */
object AlpineResolver {
    const val CDN = "https://dl-cdn.alpinelinux.org/alpine"

    /** Used only if the release index cannot be parsed; a known-good point release. */
    private const val FALLBACK_BRANCH = "v3.23"
    private const val FALLBACK_VERSION = "3.23.8"

    data class Release(val url: String, val file: String, val sha256: String?)

    fun resolve(arch: String): Release {
        val base = "$CDN/latest-stable/releases/$arch"
        try {
            val r = parse(Downloader.fetchText("$base/latest-releases.yaml"), base)
            if (r != null) return r
        } catch (e: IOException) {
            e.printStackTrace()
            // Fallback to pinned version below
        }
        // Fallback: pinned version, checksum taken from the sibling .sha256 file if reachable.
        val file = "alpine-minirootfs-$FALLBACK_VERSION-$arch.tar.gz"
        val url = "$CDN/$FALLBACK_BRANCH/releases/$arch/$file"
        val sum = try {
            Downloader.fetchText("$url.sha256").trim().split(Regex("\\s+")).firstOrNull()
        } catch (e: IOException) {
            e.printStackTrace()
            null
        }
        return Release(url, file, sum)
    }

    /** Parses Alpine's latest-releases.yaml (a flat list of key: value blocks). */
    fun parse(yaml: String, baseUrl: String): Release? {
        val blocks = ArrayList<MutableMap<String, String>>()
        var cur: MutableMap<String, String>? = null
        for (raw in yaml.lineSequence()) {
            val line = raw.trim()
            if (line == "-" || line.startsWith("- ")) {
                cur = HashMap<String, String>().also { blocks.add(it) }
                val inline = line.removePrefix("-").trim()
                if (inline.contains(':')) put(cur, inline)
            } else if (cur != null && line.contains(':')) {
                put(cur, line)
            }
        }
        for (b in blocks) {
            val file = b["file"] ?: b["iso"] ?: continue
            if (!file.startsWith("alpine-minirootfs-") || !file.endsWith(".tar.gz")) continue
            return Release("$baseUrl/$file", file, b["sha256"])
        }
        return null
    }

    private fun put(m: MutableMap<String, String>, line: String) {
        val i = line.indexOf(':')
        val k = line.substring(0, i).trim()
        val v = line.substring(i + 1).trim().trim('"', '\'')
        if (k.isNotEmpty()) m[k] = v
    }
}
