package dev.clydevibe.ui

import org.json.JSONArray
import org.json.JSONObject

/** Metadata-only retained signed assertions. No stored fingerprint is a trust decision. */
internal object SignedArtifactProofStore {
    const val MAX_PROOFS = 10
    private const val MAX_JSON = 80_000
    data class Proof(
        val localName: String, val relativePath: String, val buildReference: String,
        val publicKey: String, val signature: String, val observedFingerprint: String,
        val observedSize: Long, val observedSha256: String,
    )

    private fun valid(proof: Proof): Boolean = runCatching {
        require(RemoteArtifactTransfer.validName(proof.localName))
        RemoteSignedArtifact.statement(RemoteSignedArtifact.Observation(proof.observedSize, proof.observedSha256),
            proof.relativePath, proof.buildReference)
        fun base64(value: String, max: Int) = value.isNotEmpty() && value.length <= max &&
            value.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "+/=" }
        require(base64(proof.publicKey, 4096) && base64(proof.signature, 1024) &&
            proof.observedFingerprint.matches(Regex("[0-9a-f]{64}")))
        true
    }.getOrDefault(false)

    fun read(raw: String?): List<Proof>? = runCatching {
        if (raw == null) return emptyList()
        require(raw.length <= MAX_JSON)
        val array = JSONArray(raw)
        require(array.length() <= MAX_PROOFS)
        List(array.length()) { index ->
            val item = array.getJSONObject(index)
            require(item.opt("schema") == 1)
            fun string(key: String) = item.opt(key) as? String ?: error("Invalid proof")
            val size = when (val value = item.opt("observedSize")) {
                is Int -> value.toLong()
                is Long -> value
                else -> error("Invalid size")
            }
            Proof(string("localName"), string("relativePath"), string("buildReference"),
                string("publicKey"), string("signature"), string("observedFingerprint"),
                size, string("observedSha256")).also { require(valid(it)) }
        }.also { require(it.distinct().size == it.size) }
    }.getOrNull()

    fun encode(proofs: List<Proof>): String {
        require(proofs.size <= MAX_PROOFS && proofs.distinct().size == proofs.size && proofs.all(::valid))
        return JSONArray().apply {
            proofs.forEach {
                put(JSONObject().put("schema", 1).put("localName", it.localName)
                    .put("relativePath", it.relativePath).put("buildReference", it.buildReference)
                    .put("publicKey", it.publicKey).put("signature", it.signature)
                    .put("observedFingerprint", it.observedFingerprint)
                    .put("observedSize", it.observedSize).put("observedSha256", it.observedSha256))
            }
        }.toString().also { require(it.length <= MAX_JSON) }
    }

    fun append(existing: List<Proof>, proof: Proof): List<Proof>? =
        if (!valid(proof) || (proof !in existing && existing.size >= MAX_PROOFS)) null
        else listOf(proof) + existing.filterNot { it == proof }
}
