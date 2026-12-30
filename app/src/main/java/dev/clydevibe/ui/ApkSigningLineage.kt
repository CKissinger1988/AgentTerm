package dev.clydevibe.ui

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.io.File

/**
 * Read-only verification of APK Signature Scheme v3/v3.1 proof-of-rotation lineages.
 * It verifies the certificate lineage and the parent signatures over each child node, checks
 * SDK-targeted signer consistency across v2/v3/v3.1 blocks, then binds the newest certificate
 * and the Android-reported signer to a verified block signer in the lineage.
 * It does not verify the APK content signature itself, apksigner validity, signing trust,
 * update eligibility, or release approval.
 */
internal object ApkSigningLineage {
    private const val EOCD_SIGNATURE = 0x06054b50
    private const val V2_BLOCK_ID = 0x7109871aL
    private const val V3_BLOCK_ID = 0xf05368c0L
    private const val V3_1_BLOCK_ID = 0x1b93ad61L
    private const val PROOF_OF_ROTATION_ATTR_ID = 1000370060
    private const val ROTATION_MIN_SDK_VERSION_ATTR_ID = 0x559f8b02
    private const val SIG_BLOCK_MAGIC = "APK Sig Block 42"
    private const val MAX_SIGNING_BLOCK_BYTES = 16L * 1024L * 1024L
    private const val MAX_V3_BLOCK_BYTES = 4 * 1024 * 1024
    private const val MAX_LINEAGE_BYTES = 256 * 1024
    private const val MAX_NODES = 16
    private const val MAX_SIGNERS = 8
    private const val MAX_ATTRIBUTES = 32
    private const val MAX_CERT_BYTES = 32 * 1024
    private const val MAX_SIGNATURE_BYTES = 16 * 1024
    private const val MAX_SIGNED_DATA_BYTES = 64 * 1024
    private val sha = Regex("[0-9a-f]{64}")

    enum class Status(val label: String) {
        VERIFIED("Verified"),
        NO_PROOF_OF_ROTATION("No proof-of-rotation lineage"),
        INVALID("Invalid or tampered lineage"),
        SIGNER_MISMATCH("Current signer mismatch"),
        UNAVAILABLE("Unavailable"),
    }

    data class Node(
        val index: Int,
        val subject: String,
        val sha256: String,
        val signedByParentAlgorithm: String?,
        val isLeaf: Boolean,
    )

    data class Chain(val currentSignerSha256: String, val nodes: List<Node>)

    data class SignerBinding(
        val block: String,
        val minSdk: Int?,
        val maxSdk: Int?,
        val sha256: String,
        val matchesExpected: Boolean,
    )

    data class Result(
        val status: Status,
        val apkSha256: String?,
        val block: String?,
        val chain: Chain?,
        val detail: String,
        val bindings: List<SignerBinding> = emptyList(),
    )

    private data class Signer(
        val currentCertSha256: String,
        val minSdk: Int?,
        val maxSdk: Int?,
        val rotationMinSdkVersion: Int?,
        val lineageValue: ByteArray?,
    )

    private data class ParsedBlocks(
        val v2: List<Signer>?,
        val v3: List<Signer>?,
        val v31: List<Signer>?,
    )

    private data class RawNode(
        val certificate: X509Certificate,
        val sha256: String,
        val signedData: ByteArray,
        val parentSigAlgorithmId: Int,
        val childSigAlgorithmId: Int,
        val signature: ByteArray,
    )

    private data class SigAlgorithm(
        val id: Int,
        val jcaName: String,
        val displayName: String,
        val pssParameters: PSSParameterSpec? = null,
    )

    private class BadLineage(message: String) : Exception(message)

    /**
     * Verify the proof-of-rotation lineage of one reviewed APK. The APK must stay inside [root],
     * must not change during reading, and must still match [expectedSha256] when supplied.
     */
    fun verify(
        root: File,
        file: File,
        expectedSigners: Set<String>,
        expectedSha256: String? = null,
        maxBytes: Long = ApkReleaseLab.MAX_INSPECT_BYTES,
    ): Result {
        val apk = runCatching { ApkReleaseLab.safeApk(root, file) }.getOrElse {
            return Result(Status.UNAVAILABLE, null, null, null,
                it.message ?: "APK is not a regular file inside this project.")
        }
        val before = runCatching { ApkReleaseLab.fingerprint(root, apk, maxBytes) }.getOrElse {
            return Result(Status.UNAVAILABLE, null, null, null,
                it.message ?: "Could not read the APK for lineage verification.")
        }
        if (expectedSha256 != null && expectedSha256 != before.sha256) {
            return Result(Status.UNAVAILABLE, before.sha256, null, null,
                "APK SHA-256 changed since inspection. Re-inspect the APK before verifying its lineage.")
        }
        val expected = expectedSigners.filter { sha.matches(it) }.toSet()
        if (expected.isEmpty() || expected.size != expectedSigners.size) {
            return Result(Status.UNAVAILABLE, before.sha256, null, null,
                "Current signer fingerprints from APK inspection are unavailable or invalid. Lineage cannot be bound to the reviewed signer.")
        }
        val parsed = try {
            readSigningBlocks(apk, before.size)
        } catch (error: BadLineage) {
            return Result(Status.INVALID, before.sha256, null, null,
                "Proof-of-rotation data could not be accepted: ${error.message}")
        } catch (error: IOException) {
            return Result(Status.UNAVAILABLE, before.sha256, null, null,
                "Could not read the APK signing block: ${error.message ?: "I/O error"}")
        } catch (error: Exception) {
            return Result(Status.UNAVAILABLE, before.sha256, null, null,
                "Could not inspect the APK signing block: ${error.message ?: error.javaClass.simpleName}")
        }
        val after = runCatching { ApkReleaseLab.fingerprint(root, apk, maxBytes) }.getOrElse {
            return Result(Status.UNAVAILABLE, before.sha256, null, null,
                "Could not re-read the APK after lineage verification.")
        }
        if (after != before) {
            return Result(Status.UNAVAILABLE, before.sha256, null, null,
                "APK changed during lineage verification. Re-inspect and try again.")
        }
        val v3Blocks = listOfNotNull(
            parsed.v3?.let { "v3" to it },
            parsed.v31?.let { "v3.1" to it },
        )
        if (v3Blocks.isEmpty()) {
            return Result(Status.NO_PROOF_OF_ROTATION, before.sha256, null, null,
                "The APK Signing Block has no v3 or v3.1 signer. A v2-only or unsigned APK has no proof-of-rotation lineage; this does not prove the signing key was never rotated.")
        }
        val oversized = v3Blocks.firstOrNull { it.second.size != 1 }
        if (oversized != null) {
            return Result(Status.UNAVAILABLE, before.sha256, oversized.first, null,
                "The ${oversized.first} block contains ${oversized.second.size} signers. Lineage verification supports one v3/v3.1 signer per block, including SDK-targeted rotation across v3 and v3.1; no lineage conclusion is reported.")
        }
        val blockSigners = v3Blocks.map { (label, signers) -> label to signers.single() }
        val lineageSigners = blockSigners.filter { it.second.lineageValue != null }
        if (lineageSigners.isEmpty()) {
            val labels = blockSigners.joinToString(" and ") { it.first }
            return Result(Status.NO_PROOF_OF_ROTATION, before.sha256, blockSigners.last().first, null,
                "The $labels signer has no proof-of-rotation attribute. A single-key or v2-only APK gives this result; it does not prove the signing key was never rotated.")
        }
        val primaryLabel = lineageSigners.last().first
        var verifiedLineage: Chain? = null
        for ((label, signer) in lineageSigners) {
            val verified = try {
                verifyLineageValue(signer.lineageValue!!)
            } catch (error: BadLineage) {
                return Result(Status.INVALID, before.sha256, primaryLabel, null,
                    "Proof-of-rotation lineage is present in the $label block but failed cryptographic or structural validation: ${error.message}")
            } catch (error: Exception) {
                return Result(Status.INVALID, before.sha256, primaryLabel, null,
                    "Proof-of-rotation lineage in the $label block could not be verified: ${error.message ?: error.javaClass.simpleName}")
            }
            val previous = verifiedLineage
            if (previous != null && previous != verified) {
                return Result(Status.INVALID, before.sha256, primaryLabel, null,
                    "The v3 and v3.1 blocks carry different proof-of-rotation lineages. No single certificate history can be accepted.")
            }
            verifiedLineage = verified
        }
        val chain = verifiedLineage ?: error("lineage signer is present")
        if (chain.nodes.size < 2) {
            return Result(Status.NO_PROOF_OF_ROTATION, before.sha256, primaryLabel, chain,
                "The proof-of-rotation attribute contains only the current certificate; no key rotation is recorded.")
        }
        for ((label, signer) in lineageSigners) {
            if (chain.currentSignerSha256 != signer.currentCertSha256) {
                return Result(Status.SIGNER_MISMATCH, before.sha256, primaryLabel, chain,
                    "The cryptographically verified lineage ends at ${chain.currentSignerSha256}, but the $label block signer is ${signer.currentCertSha256}. Do not treat this APK signer as a descendant of this lineage.")
            }
        }
        val chainHashes = chain.nodes.map { it.sha256 }.toSet()
        if (blockSigners.any { it.first == "v3.1" && it.second.lineageValue == null }) {
            return Result(Status.INVALID, before.sha256, primaryLabel, chain,
                "The v3.1 block signer has no proof-of-rotation attribute even though another block carries a lineage. The v3.1 signer cannot be bound to the verified history.")
        }
        for ((label, signer) in blockSigners.filter { it.second.lineageValue == null }) {
            if (signer.currentCertSha256 !in chainHashes) {
                return Result(Status.SIGNER_MISMATCH, before.sha256, primaryLabel, chain,
                    "The cryptographically verified lineage does not include the $label block signer ${signer.currentCertSha256}. SDK-targeted signers must come from the same certificate history.")
            }
        }
        val v3Signer = blockSigners.firstOrNull { it.first == "v3" }?.second
        val v31Signer = blockSigners.firstOrNull { it.first == "v3.1" }?.second
        if (v3Signer != null && v31Signer != null) {
            val rotationMin = v3Signer.rotationMinSdkVersion
                ?: return Result(Status.INVALID, before.sha256, primaryLabel, chain,
                    "The v3 block signer has no rotation-min-sdk-version attribute, so the v3.1 split cannot be accepted.")
            if (rotationMin != v31Signer.minSdk) {
                return Result(Status.INVALID, before.sha256, primaryLabel, chain,
                    "The v3 signer rotation-min-sdk-version $rotationMin does not match the v3.1 signer minSdk ${v31Signer.minSdk}.")
            }
            val v3Max = v3Signer.maxSdk ?: error("v3 signer has an SDK range")
            if (v3Max >= rotationMin) {
                return Result(Status.INVALID, before.sha256, primaryLabel, chain,
                    "The v3 signer maxSdk $v3Max overlaps rotation-min-sdk-version $rotationMin.")
            }
        }
        val v2Signer = parsed.v2?.singleOrNull()
        if (parsed.v2 != null && v2Signer == null) {
            return Result(Status.UNAVAILABLE, before.sha256, primaryLabel, chain,
                "The v2 block contains ${parsed.v2.size} signers. Lineage binding supports one legacy v2 signer; no lineage conclusion is reported.")
        }
        if (v2Signer != null && v2Signer.currentCertSha256 !in chainHashes) {
            return Result(Status.SIGNER_MISMATCH, before.sha256, primaryLabel, chain,
                "The cryptographically verified lineage does not include the legacy v2 block signer ${v2Signer.currentCertSha256}. Legacy signers must come from the same certificate history.")
        }
        val bindings = buildList {
            v2Signer?.let {
                add(SignerBinding("v2", null, null, it.currentCertSha256, expected == setOf(it.currentCertSha256)))
            }
            for ((label, signer) in blockSigners) {
                add(SignerBinding(label, signer.minSdk, signer.maxSdk, signer.currentCertSha256,
                    expected == setOf(signer.currentCertSha256)))
            }
        }
        val matching = bindings.filter { it.matchesExpected }
        if (matching.isEmpty()) {
            val expectedText = expected.sorted().joinToString(", ")
            return Result(Status.SIGNER_MISMATCH, before.sha256, primaryLabel, chain,
                "The lineage cryptographically verifies and ends at this APK's $primaryLabel signer (${chain.currentSignerSha256}), but Android-reported current signer fingerprints ($expectedText) do not match any verified v2/v3/v3.1 block signer. A platform may select an older signer from the same lineage on older Android versions; this result alone does not establish update compatibility.",
                bindings)
        }
        val newestMatch = matching.any { it.sha256 == chain.currentSignerSha256 }
        val detail = if (newestMatch) {
            val older = bindings.filter { it.sha256 != chain.currentSignerSha256 }
            val olderNote = if (older.isEmpty()) "" else
                " Older SDK-targeted bindings in the same lineage: ${older.joinToString(", ") { "${it.block}=${it.sha256.take(12)}…" }}."
            "Verified ${chain.nodes.size} proof-of-rotation certificates and every parent signature from oldest to newest. The newest certificate matches the $primaryLabel signer and the Android-reported current signer fingerprints for this APK.$olderNote"
        } else {
            val matchedBlocks = matching.joinToString(" and ") { it.block }
            "Verified ${chain.nodes.size} proof-of-rotation certificates and every parent signature from oldest to newest. The newest certificate matches the $primaryLabel signer. The Android-reported current signer fingerprints match the $matchedBlocks block signer (${matching.first().sha256}), which is a verified certificate in the same lineage. This binds signer identity per SDK/platform range; it does not verify the APK content signature or update eligibility."
        }
        return Result(Status.VERIFIED, before.sha256, primaryLabel, chain, detail, bindings)
    }

    fun format(result: Result): String = buildString {
        appendLine("Proof-of-rotation verification: ${result.status.label}")
        result.apkSha256?.let { appendLine("APK SHA-256: $it") }
        result.block?.let { appendLine("APK Signature Scheme block carrying lineage: $it") }
        result.bindings.forEach { binding ->
            val sdk = if (binding.minSdk != null && binding.maxSdk != null) {
                "SDK ${binding.minSdk}–${binding.maxSdk}"
            } else "legacy v2 signer (pre-v3 platforms)"
            val match = if (binding.matchesExpected) " · matches Android-reported signer" else ""
            appendLine("${binding.block} block signer · $sdk · ${binding.sha256}$match")
        }
        result.chain?.let { chain ->
            appendLine("Newest lineage certificate SHA-256: ${chain.currentSignerSha256}")
            appendLine("Certificates in lineage (oldest → newest):")
            chain.nodes.forEach { node ->
                appendLine("  ${node.index + 1}. ${node.subject}")
                appendLine("     SHA-256: ${node.sha256}")
                val role = if (node.isLeaf) "newest / leaf" else "parent of next node"
                val proof = node.signedByParentAlgorithm?.let { "signed by parent using $it" } ?: "lineage root (no parent signature)"
                appendLine("     $role · $proof")
            }
        }
        appendLine(result.detail)
        appendLine("Scope: this verifies the proof-of-rotation certificate chain and its parent signatures inside the v3/v3.1 signing block, checks SDK-targeted signer consistency across v2/v3/v3.1 blocks, and binds the newest certificate and Android-reported signer to verified block signers. It does not by itself verify the APK content signature, apksigner validity, signing-key trust, update eligibility, or release approval.")
    }

    /** Testable entry point for an encoded v3 proof-of-rotation attribute value. */
    internal fun verifyLineageForTest(value: ByteArray): Chain = verifyLineageValue(value)

    private fun verifyLineageValue(value: ByteArray): Chain {
        if (value.isEmpty() || value.size > MAX_LINEAGE_BYTES) throw BadLineage("Lineage size is outside the inspection limit.")
        val buffer = ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN)
        if (buffer.remaining() < 4) throw BadLineage("Lineage is truncated before its version.")
        val version = buffer.int
        if (version != 1) throw BadLineage("Unsupported proof-of-rotation lineage version $version.")
        val rawNodes = mutableListOf<RawNode>()
        val seen = mutableSetOf<String>()
        while (buffer.hasRemaining()) {
            if (rawNodes.size >= MAX_NODES) throw BadLineage("Lineage contains more than $MAX_NODES certificates.")
            val node = buffer.readSlice("lineage node")
            val signedData = node.readBytesField(MAX_SIGNED_DATA_BYTES, "lineage signed data")
            node.int // capabilities flags are not covered by the parent signature and are not trusted here
            val childAlgorithmId = node.int
            val signature = node.readBytesField(MAX_SIGNATURE_BYTES, "lineage node signature")
            if (node.hasRemaining()) throw BadLineage("Lineage node contains unexpected trailing bytes.")
            val signed = ByteBuffer.wrap(signedData).order(ByteOrder.LITTLE_ENDIAN)
            val certificateBytes = signed.readBytesField(MAX_CERT_BYTES, "lineage certificate")
            val parentAlgorithmId = signed.int
            if (signed.hasRemaining()) throw BadLineage("Lineage signed data contains unexpected trailing bytes.")
            val certificate = parseCertificate(certificateBytes)
            val fingerprint = ApkReleaseLab.certificateSha256(certificateBytes)
            if (!seen.add(fingerprint)) throw BadLineage("Lineage repeats certificate ${fingerprint.take(12)}…; all signing certificates must be unique.")
            rawNodes += RawNode(certificate, fingerprint, signedData, parentAlgorithmId, childAlgorithmId, signature)
        }
        if (rawNodes.isEmpty()) throw BadLineage("Lineage contains no certificates.")
        if (rawNodes.last().childSigAlgorithmId != 0) {
            throw BadLineage("The newest lineage node must not specify a child signing algorithm.")
        }
        rawNodes.forEachIndexed { index, node ->
            if (index == 0) {
                if (node.parentSigAlgorithmId != 0 || node.signature.isNotEmpty()) {
                    throw BadLineage("The oldest lineage node must not contain a parent signature.")
                }
            } else {
                val parent = rawNodes[index - 1]
                if (parent.childSigAlgorithmId == 0) throw BadLineage("Lineage node ${index} has no signing algorithm for its child.")
                if (node.parentSigAlgorithmId != parent.childSigAlgorithmId) {
                    throw BadLineage("Parent signature algorithm ID mismatch at lineage node ${index + 1}.")
                }
                val algorithm = algorithm(parent.childSigAlgorithmId)
                    ?: throw BadLineage("Unsupported lineage signature algorithm ID ${parent.childSigAlgorithmId} at node ${index + 1}.")
                if (node.signature.isEmpty()) throw BadLineage("Lineage node ${index + 1} has no parent signature.")
                val verifier = try {
                    signatureInstance(algorithm)
                } catch (error: Exception) {
                    throw BadLineage("Signature algorithm ${algorithm.displayName} is unavailable: ${error.message}")
                }
                verifier.initVerify(parent.certificate.publicKey)
                verifier.update(node.signedData)
                val verified = try { verifier.verify(node.signature) } catch (error: Exception) {
                    throw BadLineage("Lineage signature at node ${index + 1} is malformed: ${error.message}")
                }
                if (!verified) {
                    throw BadLineage("Parent signature did not verify for lineage node ${index + 1} (certificate ${node.sha256.take(12)}…). The lineage was tampered with or does not belong to this certificate chain.")
                }
            }
            if (index < rawNodes.lastIndex) {
                if (node.childSigAlgorithmId == 0) throw BadLineage("Lineage node ${index + 1} has no signing algorithm for its child.")
                algorithm(node.childSigAlgorithmId)
                    ?: throw BadLineage("Unsupported lineage signature algorithm ID ${node.childSigAlgorithmId} at node ${index + 1}.")
            }
        }
        val nodes = rawNodes.mapIndexed { index, node ->
            val parentAlgorithm = if (index == 0) null else algorithm(rawNodes[index - 1].childSigAlgorithmId)?.displayName
            Node(index, node.certificate.subjectX500Principal.name, node.sha256, parentAlgorithm, index == rawNodes.lastIndex)
        }
        return Chain(rawNodes.last().sha256, nodes)
    }

    private fun signatureInstance(algorithm: SigAlgorithm): Signature {
        val names = if (algorithm.pssParameters != null) listOf(algorithm.jcaName, "RSASSA-PSS") else listOf(algorithm.jcaName)
        var last: Exception? = null
        for (name in names) {
            try {
                val verifier = Signature.getInstance(name)
                algorithm.pssParameters?.let(verifier::setParameter)
                return verifier
            } catch (error: Exception) {
                last = error
            }
        }
        throw last ?: IllegalStateException("Signature algorithm unavailable.")
    }

    private fun algorithm(id: Int): SigAlgorithm? = when (id) {
        0x101 -> SigAlgorithm(id, "SHA256withRSA/PSS", "RSA-PSS-SHA256",
            PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, 32, 1))
        0x102 -> SigAlgorithm(id, "SHA512withRSA/PSS", "RSA-PSS-SHA512",
            PSSParameterSpec("SHA-512", "MGF1", MGF1ParameterSpec.SHA512, 64, 1))
        0x103 -> SigAlgorithm(id, "SHA256withRSA", "RSA-PKCS1-SHA256")
        0x104 -> SigAlgorithm(id, "SHA512withRSA", "RSA-PKCS1-SHA512")
        0x201 -> SigAlgorithm(id, "SHA256withECDSA", "ECDSA-SHA256")
        0x202 -> SigAlgorithm(id, "SHA512withECDSA", "ECDSA-SHA512")
        0x301 -> SigAlgorithm(id, "SHA256withDSA", "DSA-SHA256")
        else -> null
    }

    private fun readSigningBlocks(apk: File, fileSize: Long): ParsedBlocks {
        RandomAccessFile(apk, "r").use { input ->
            val cdOffset = findCentralDirectoryOffset(input, fileSize)
            val block = readSigningBlock(input, cdOffset) ?: return ParsedBlocks(null, null, null)
            val v3 = block.v3?.let { parseV3SignerBlock(it) }
            val v31 = block.v31?.let { parseV3SignerBlock(it) }
            // A v2-only APK has no lineage conclusion; parse v2 only when a v3/v3.1 lineage exists.
            val v2 = if (v3 != null || v31 != null) block.v2?.let { parseV2SignerBlock(it) } else null
            return ParsedBlocks(v2, v3, v31)
        }
    }

    private fun findCentralDirectoryOffset(input: RandomAccessFile, fileSize: Long): Long {
        if (fileSize < 22L) throw BadLineage("File is too small to be a ZIP/APK.")
        val tailLength = minOf(fileSize, 22L + 65535L).toInt()
        val tail = readAt(input, fileSize - tailLength, tailLength)
        var eocd = -1
        for (offset in tailLength - 22 downTo 0) {
            if (tail.leInt(offset) == EOCD_SIGNATURE && offset + 22 + tail.leShort(offset + 20) == tailLength) {
                eocd = offset
                break
            }
        }
        if (eocd < 0) throw BadLineage("File has no valid ZIP end-of-central-directory record.")
        val disk = tail.leShort(eocd + 4)
        val centralDirectoryDisk = tail.leShort(eocd + 6)
        if (disk != 0 || centralDirectoryDisk != 0) throw BadLineage("Multi-disk ZIP archives are not supported.")
        val cdSize = tail.leUInt(eocd + 12)
        val cdOffset = tail.leUInt(eocd + 16)
        if (cdSize == 0xffffffffL || cdOffset == 0xffffffffL) throw BadLineage("ZIP64 APKs are not supported for signing lineage inspection.")
        val eocdOffset = fileSize - tailLength + eocd
        if (cdOffset + cdSize > eocdOffset) throw BadLineage("ZIP central directory lies outside the APK.")
        return cdOffset
    }

    private data class SigningBlock(val v2: ByteArray?, val v3: ByteArray?, val v31: ByteArray?)

    private fun readSigningBlock(input: RandomAccessFile, cdOffset: Long): SigningBlock? {
        if (cdOffset < 32L) return null
        val footer = readAt(input, cdOffset - 24L, 24)
        if (String(footer, 8, 16, Charsets.US_ASCII) != SIG_BLOCK_MAGIC) return null
        val declaredSize = footer.leLong(0)
        if (declaredSize < 24L || declaredSize > MAX_SIGNING_BLOCK_BYTES) {
            throw BadLineage("APK Signing Block has an invalid size.")
        }
        val totalSize = declaredSize + 8L
        if (totalSize > cdOffset) throw BadLineage("APK Signing Block extends beyond the start of the APK.")
        val block = readAt(input, cdOffset - totalSize, totalSize.toInt())
        if (block.leLong(0) != declaredSize) throw BadLineage("APK Signing Block header and footer sizes do not match.")
        val pairsEnd = block.size - 24
        var position = 8
        var v2: ByteArray? = null
        var v3: ByteArray? = null
        var v31: ByteArray? = null
        while (position < pairsEnd) {
            if (pairsEnd - position < 8) throw BadLineage("APK Signing Block contains a truncated ID-value pair.")
            val pairLength = block.leLong(position)
            if (pairLength < 4L || pairLength > (pairsEnd - position - 8).toLong()) {
                throw BadLineage("APK Signing Block ID-value pair exceeds its bounds.")
            }
            val id = block.leUInt(position + 8)
            val valueLength = (pairLength - 4L).toInt()
            if (id == V2_BLOCK_ID || id == V3_BLOCK_ID || id == V3_1_BLOCK_ID) {
                if (valueLength > MAX_V3_BLOCK_BYTES) throw BadLineage("v2/v3 signer block exceeds the inspection limit.")
                val value = block.copyOfRange(position + 12, position + 12 + valueLength)
                when (id) {
                    V2_BLOCK_ID -> {
                        if (v2 != null) throw BadLineage("APK Signing Block contains duplicate v2 entries.")
                        v2 = value
                    }
                    V3_BLOCK_ID -> {
                        if (v3 != null) throw BadLineage("APK Signing Block contains duplicate v3 entries.")
                        v3 = value
                    }
                    else -> {
                        if (v31 != null) throw BadLineage("APK Signing Block contains duplicate v3.1 entries.")
                        v31 = value
                    }
                }
            }
            position += 8 + pairLength.toInt()
        }
        if (position != pairsEnd) throw BadLineage("APK Signing Block ends in a partial ID-value pair.")
        return SigningBlock(v2, v3, v31)
    }

    private fun parseV2SignerBlock(bytes: ByteArray): List<Signer> {
        if (bytes.isEmpty() || bytes.size > MAX_V3_BLOCK_BYTES) throw BadLineage("v2 signer block has an invalid size.")
        val root = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val signersSlice = root.readSlice("v2 signer sequence")
        if (root.hasRemaining()) throw BadLineage("v2 signer block contains trailing bytes.")
        val signers = mutableListOf<Signer>()
        while (signersSlice.hasRemaining()) {
            if (signers.size >= MAX_SIGNERS) throw BadLineage("v2 signer block contains more than $MAX_SIGNERS signers.")
            val signer = signersSlice.readSlice("v2 signer")
            val signedDataBytes = signer.readBytesField(MAX_SIGNED_DATA_BYTES, "v2 signed data")
            signer.readSlice("v2 signatures")
            signer.readBytesField(MAX_CERT_BYTES, "v2 public key")
            if (signer.hasRemaining()) throw BadLineage("v2 signer contains trailing bytes.")
            val signedData = ByteBuffer.wrap(signedDataBytes).order(ByteOrder.LITTLE_ENDIAN)
            signedData.readSlice("v2 digests")
            val certificates = signedData.readSlice("v2 certificates")
            signedData.readSlice("v2 additional attributes")
            // Current apksig v2 signed data ends with an empty length-prefixed field.
            if (signedData.hasRemaining()) signedData.readBytesField(0, "v2 signed data trailing field")
            if (signedData.hasRemaining()) throw BadLineage("v2 signed data contains trailing bytes.")
            val certSha256 = firstCertificateSha256(certificates, "v2 signer")
            signers += Signer(certSha256, null, null, null, null)
        }
        if (signers.isEmpty()) throw BadLineage("v2 signer block contains no signers.")
        return signers
    }

    private fun parseV3SignerBlock(bytes: ByteArray): List<Signer> {
        if (bytes.isEmpty() || bytes.size > MAX_V3_BLOCK_BYTES) throw BadLineage("v3 signer block has an invalid size.")
        val root = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val signersSlice = root.readSlice("v3 signer sequence")
        if (root.hasRemaining()) throw BadLineage("v3 signer block contains trailing bytes.")
        val signers = mutableListOf<Signer>()
        while (signersSlice.hasRemaining()) {
            if (signers.size >= MAX_SIGNERS) throw BadLineage("v3 signer block contains more than $MAX_SIGNERS signers.")
            val signer = signersSlice.readSlice("v3 signer")
            val signedDataBytes = signer.readBytesField(MAX_SIGNED_DATA_BYTES, "v3 signed data")
            val signerMinSdk = signer.int
            val signerMaxSdk = signer.int
            if (signerMinSdk > signerMaxSdk) throw BadLineage("v3 signer SDK range is invalid.")
            signer.readSlice("v3 signatures")
            signer.readBytesField(MAX_CERT_BYTES, "v3 public key")
            if (signer.hasRemaining()) throw BadLineage("v3 signer contains trailing bytes.")
            val signedData = ByteBuffer.wrap(signedDataBytes).order(ByteOrder.LITTLE_ENDIAN)
            signedData.readSlice("v3 digests")
            val certificates = signedData.readSlice("v3 certificates")
            val signedMinSdk = signedData.int
            val signedMaxSdk = signedData.int
            if (signedMinSdk != signerMinSdk || signedMaxSdk != signerMaxSdk) {
                throw BadLineage("v3 signer SDK range does not match its signed data.")
            }
            val attributes = signedData.readSlice("v3 additional attributes")
            if (signedData.hasRemaining()) throw BadLineage("v3 signed data contains trailing bytes.")
            val certSha256 = firstCertificateSha256(certificates, "v3 signer")
            var lineage: ByteArray? = null
            var rotationMinSdkVersion: Int? = null
            var attributeCount = 0
            while (attributes.hasRemaining()) {
                if (++attributeCount > MAX_ATTRIBUTES) throw BadLineage("v3 signer lists too many additional attributes.")
                val attribute = attributes.readSlice("v3 additional attribute")
                if (attribute.remaining() < 4) throw BadLineage("v3 additional attribute has no ID.")
                val id = attribute.int
                when (id) {
                    PROOF_OF_ROTATION_ATTR_ID -> {
                        if (lineage != null) throw BadLineage("v3 signer contains duplicate proof-of-rotation attributes.")
                        val remaining = attribute.remaining()
                        if (remaining < 4 || remaining > MAX_LINEAGE_BYTES) throw BadLineage("Proof-of-rotation attribute has an invalid size.")
                        val value = ByteArray(remaining)
                        attribute.get(value)
                        lineage = value
                    }
                    ROTATION_MIN_SDK_VERSION_ATTR_ID -> {
                        if (rotationMinSdkVersion != null) throw BadLineage("v3 signer contains duplicate rotation-min-sdk-version attributes.")
                        if (attribute.remaining() != 4) throw BadLineage("rotation-min-sdk-version attribute has an invalid size.")
                        val value = attribute.int
                        if (value < 1) throw BadLineage("rotation-min-sdk-version attribute is invalid.")
                        rotationMinSdkVersion = value
                    }
                }
            }
            signers += Signer(certSha256, signerMinSdk, signerMaxSdk, rotationMinSdkVersion, lineage)
        }
        if (signers.isEmpty()) throw BadLineage("v3 signer block contains no signers.")
        return signers
    }

    private fun firstCertificateSha256(certificates: ByteBuffer, label: String): String {
        var current: ByteArray? = null
        var count = 0
        while (certificates.hasRemaining()) {
            if (++count > MAX_SIGNERS) throw BadLineage("$label lists too many certificates.")
            val der = certificates.readBytesField(MAX_CERT_BYTES, "$label certificate")
            if (current == null) current = der
        }
        val first = current ?: throw BadLineage("$label has no certificates.")
        parseCertificate(first)
        return ApkReleaseLab.certificateSha256(first)
    }

    private fun parseCertificate(der: ByteArray): X509Certificate {
        if (der.isEmpty() || der.size > MAX_CERT_BYTES) throw BadLineage("Certificate size is outside the inspection limit.")
        return try {
            val factory = CertificateFactory.getInstance("X.509")
            factory.generateCertificate(ByteArrayInputStream(der)) as? X509Certificate
                ?: throw BadLineage("Signing certificate is not X.509.")
        } catch (error: BadLineage) {
            throw error
        } catch (error: Exception) {
            throw BadLineage("Signing certificate is malformed or unsupported.")
        }
    }

    private fun ByteBuffer.readSlice(what: String): ByteBuffer {
        if (remaining() < 4) throw BadLineage("Truncated length prefix for $what.")
        val length = int
        if (length < 0 || length > remaining()) throw BadLineage("$what length exceeds its container.")
        val end = position() + length
        val slice = duplicate()
        slice.position(position())
        slice.limit(end)
        position(end)
        return slice.slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun ByteBuffer.readBytesField(max: Int, what: String): ByteArray {
        if (remaining() < 4) throw BadLineage("Truncated length prefix for $what.")
        val length = int
        if (length < 0 || length > remaining()) throw BadLineage("$what length exceeds its container.")
        if (length > max) throw BadLineage("$what exceeds the inspection size limit.")
        val bytes = ByteArray(length)
        get(bytes)
        return bytes
    }

    private fun readAt(input: RandomAccessFile, offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || offset + length > input.length()) throw BadLineage("Requested APK region lies outside the file.")
        val bytes = ByteArray(length)
        input.seek(offset)
        input.readFully(bytes)
        return bytes
    }

    private fun ByteArray.leShort(offset: Int): Int =
        (this[offset].toInt() and 0xff) or ((this[offset + 1].toInt() and 0xff) shl 8)

    private fun ByteArray.leInt(offset: Int): Int =
        (this[offset].toInt() and 0xff) or
            ((this[offset + 1].toInt() and 0xff) shl 8) or
            ((this[offset + 2].toInt() and 0xff) shl 16) or
            ((this[offset + 3].toInt() and 0xff) shl 24)

    private fun ByteArray.leUInt(offset: Int): Long = leInt(offset).toLong() and 0xffffffffL

    private fun ByteArray.leLong(offset: Int): Long =
        leUInt(offset) or (leUInt(offset + 4) shl 32)
}
