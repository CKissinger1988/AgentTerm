package dev.clydevibe.ui

import java.io.File
import java.net.URI

/** Only deterministic, existing local file candidates; never claim dynamic route source mapping. */
internal object PreviewSourceNavigation {
    private val textExtensions = setOf("html", "htm", "css", "js", "jsx", "ts", "tsx", "vue", "svelte", "json", "md", "svg")

    fun candidates(root: File, currentUrl: String): List<String> = runCatching {
        val uri = URI(currentUrl)
        if (uri.scheme !in setOf("http", "https") || uri.host?.lowercase() !in setOf("localhost", "127.0.0.1") ||
            uri.userInfo != null || uri.port == 0 || uri.port > 65535) return emptyList()
        val rawPath = uri.rawPath.orEmpty()
        if (rawPath.length > 2048 || Regex("%(?:2f|5c|25)", RegexOption.IGNORE_CASE).containsMatchIn(rawPath)) return emptyList()
        val path = uri.path.orEmpty()
        if (!path.startsWith("/") && path.isNotEmpty()) return emptyList()
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.size > 24 || segments.any { it == "." || it == ".." || it.startsWith(".") ||
                it.any { ch -> ch.isISOControl() || ch == '\\' || Character.getType(ch) == Character.FORMAT.toInt() } }) return emptyList()
        val relative = segments.joinToString("/")
        val leaf = segments.lastOrNull().orEmpty()
        val choices = linkedSetOf<String>()
        if (leaf.substringAfterLast('.', "").lowercase() in textExtensions) {
            choices += relative
            choices += "public/$relative"
        } else if (leaf.isEmpty() || !leaf.contains('.')) {
            val base = relative.takeIf { it.isNotEmpty() }?.plus("/").orEmpty()
            choices += "${base}index.html"
            choices += "public/${base}index.html"
        }
        choices.filter { resolve(root, it) != null }
    }.getOrDefault(emptyList())

    fun resolve(root: File, relative: String): File? {
        val entry = ProjectIntelligence.MapEntry(relative, "Preview source candidate", relative)
        return ProjectIntelligence.resolveMapFile(root, entry)?.takeIf {
            it.extension.lowercase() in textExtensions && it.length() <= 512 * 1024
        }
    }
}
