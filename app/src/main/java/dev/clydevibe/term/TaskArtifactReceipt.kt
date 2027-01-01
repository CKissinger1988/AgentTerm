package dev.clydevibe.term

import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONObject

/** Owner-selected file fingerprint. Content is never retained. */
internal object TaskArtifactReceipt {
    const val MAX_BYTES = 8 * 1024 * 1024
    enum class Kind { SCREENSHOT, PATCH, REPORT }
    data class Receipt(val kind: Kind, val sourceSession: String, val digest: String, val bytes: Int, val at: Long)
    fun valid(r: Receipt) = r.sourceSession.length <= 100 && TaskInbox.validText(r.sourceSession) &&
        r.digest.matches(Regex("[a-f0-9]{64}")) && r.bytes in 1..MAX_BYTES && r.at > 0

    /** Checks the remaining stream against a valid receipt. The caller owns the stream. */
    fun verify(input: InputStream, receipt: Receipt): Boolean {
        if (!valid(receipt)) return false
        val (digest, bytes) = fingerprint(input) ?: return false
        return bytes == receipt.bytes && digest == receipt.digest
    }

    fun fingerprint(input: InputStream): Pair<String, Int>? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        var size = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(n > 0 && n <= MAX_BYTES - size)
            size += n
            digest.update(buffer, 0, n)
        }
        require(size > 0)
        digest.digest().joinToString("") { "%02x".format(it) } to size
    }.getOrNull()
    fun encode(r: Receipt): JSONObject {
        require(valid(r))
        return JSONObject().put("kind", r.kind.name).put("source", r.sourceSession)
            .put("digest", r.digest).put("bytes", r.bytes).put("at", r.at)
    }
    fun decode(o: JSONObject) = Receipt(Kind.valueOf(o.getString("kind")), o.getString("source"),
        o.getString("digest"), o.getInt("bytes"), o.getLong("at")).also { require(valid(it)) }
}
