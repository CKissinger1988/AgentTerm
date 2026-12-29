package dev.clydevibe.ui

import java.net.URI
import java.net.URL

object ApiRequestSupport {
    private val sensitiveHeaders = setOf("authorization", "proxy-authorization", "cookie", "set-cookie", "x-api-key", "api-key")

    fun validateUrl(raw: String): URL {
        val value = raw.trim()
        require(value.isNotEmpty()) { "Enter a URL." }
        val uri = runCatching { URI(value) }.getOrElse { throw IllegalArgumentException("URL is malformed.") }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "https" || scheme == "http") { "Only HTTP and HTTPS URLs are supported." }
        require(!uri.host.isNullOrBlank()) { "URL must include a host." }
        if (scheme == "http") require(uri.host.lowercase() in setOf("localhost", "127.0.0.1")) {
            "Cleartext HTTP is restricted to localhost; use HTTPS for remote APIs."
        }
        require(uri.rawUserInfo == null) { "Credentials in URL are not allowed; use a request header instead." }
        require(uri.port == -1 || uri.port in 1..65535) { "URL port is invalid." }
        return uri.toURL()
    }

    fun parseHeaders(raw: String): List<Pair<String, String>> {
        require(raw.none { it == '\r' || it == '\u0000' }) { "Headers cannot contain carriage returns or NUL characters." }
        val result = mutableListOf<Pair<String, String>>()
        raw.lineSequence().forEachIndexed { index, line ->
            if (line.isBlank()) return@forEachIndexed
            val separator = line.indexOf(':')
            require(separator > 0) { "Header line ${index + 1} must use Name: value format." }
            val name = line.substring(0, separator).trim()
            val value = line.substring(separator + 1).trim()
            require(name.matches(Regex("[A-Za-z0-9-]+"))) { "Header name on line ${index + 1} is invalid." }
            require(value.none { it == '\r' || it == '\n' || it == '\u0000' }) { "Header value on line ${index + 1} contains a control character." }
            result += name to value
        }
        return result
    }

    fun removeSensitiveHeaders(raw: String): String =
        raw.lineSequence().filter { line ->
            val separator = line.indexOf(':')
            separator > 0 && line.substring(0, separator).trim().lowercase() !in sensitiveHeaders
        }.joinToString("\n")
}
