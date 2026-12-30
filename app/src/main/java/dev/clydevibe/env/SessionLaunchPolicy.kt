package dev.clydevibe.env

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Authenticates internal OPEN_SESSION handoffs without trusting exported activity extras. */
internal object SessionLaunchPolicy {
    const val WORKING_DIRECTORY_EXTRA = "dev.clydevibe.ide.WORKING_DIRECTORY"
    private const val MAX_AGE_MS = 5 * 60 * 1000L
    enum class Purpose { INTERNAL, NOTIFICATION }

    fun issue(secret: SecretKey, kind: String, workingDirectory: String, issuedAtMs: Long,
        purpose: Purpose = Purpose.INTERNAL): String = hmac(secret, payload(kind, workingDirectory, issuedAtMs, purpose))

    fun accepts(secret: ByteArray, kind: String, workingDirectory: String, issuedAtMs: Long,
        token: String?, nowMs: Long, purpose: Purpose = Purpose.INTERNAL): Boolean =
        secret.size >= 32 && accepts(SecretKeySpec(secret, "HmacSHA256"), kind, workingDirectory, issuedAtMs, token, nowMs, purpose)

    fun accepts(secret: SecretKey, kind: String, workingDirectory: String, issuedAtMs: Long,
        token: String?, nowMs: Long, purpose: Purpose = Purpose.INTERNAL): Boolean {
        if (token == null || !token.matches(Regex("[a-f0-9]{64}")) || issuedAtMs <= 0 ||
            kind !in SessionKind.entries.map { it.name } || !validDirectory(workingDirectory)) return false
        if (purpose == Purpose.INTERNAL && (nowMs < issuedAtMs || nowMs - issuedAtMs > MAX_AGE_MS)) return false
        if (purpose == Purpose.NOTIFICATION && (kind !in setOf("SHELL", "OPENCODE") || workingDirectory != "/root")) return false
        val expected = issue(secret, kind, workingDirectory, issuedAtMs, purpose)
        return runCatching { MessageDigest.isEqual(expected.toByteArray(StandardCharsets.US_ASCII),
            token.toByteArray(StandardCharsets.US_ASCII)) }.getOrDefault(false)
    }

    fun validDirectory(path: String): Boolean = path.length in 1..512 && path.startsWith('/') &&
        path.none { it.isISOControl() } && path.codePoints().noneMatch { Character.getType(it) == Character.FORMAT.toInt() } &&
        path.split('/').none { it == "." || it == ".." }

    private fun payload(kind: String, directory: String, issuedAtMs: Long, purpose: Purpose) =
        "clydevibe-open-session-v1\u0000${purpose.name}\u0000$kind\u0000$directory\u0000$issuedAtMs".toByteArray(StandardCharsets.UTF_8)

    private fun hmac(secret: SecretKey, bytes: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(secret)
        return mac.doFinal(bytes).joinToString("") { "%02x".format(it) }
    }
}
