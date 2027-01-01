package dev.clydevibe.ui

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Metadata and AES-GCM envelope for explicitly saved foreground-only remote task recipes. */
internal object RemoteTaskRecipePolicy {
    const val MAX_RECIPES = 20
    const val MAX_NAME_LENGTH = 48
    const val MAX_COMMANDS = 5
    private const val MAX_INPUT_LENGTH = 8192
    private const val MAX_ENCODED_LENGTH = 1_000_000
    private val digestPattern = Regex("[a-f0-9]{64}")
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    data class Record(
        val id: String,
        val name: String,
        val projectBinding: String,
        val profileBinding: String,
        val createdAt: Long,
        val iv: String,
        val encryptedCommands: String,
    )

    fun projectBinding(canonicalProjectPath: String): String = sha256("project\u0000$canonicalProjectPath")

    /** Hashes only non-secret SSH profile identity; endpoint details are not stored in recipe records. */
    fun profileBinding(profile: RemoteSshProfile): String = sha256(
        "ssh-profile\u0000${profile.host}\u0000${profile.username}\u0000${profile.port}\u0000${profile.remotePath}")

    fun parseCommands(profile: RemoteSshProfile, input: String): List<String>? {
        if (input.length > MAX_INPUT_LENGTH || !validProfile(profile)) return null
        val commands = input.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (commands.size !in 2..MAX_COMMANDS || commands.any {
                it.length > 4096 || it.any { c -> c.isISOControl() } || hasFormat(it) || runCatching { profile.nativeTaskCommand(it) }.isFailure
            }) return null
        return commands
    }

    fun save(
        records: List<Record>, nameInput: String, projectBinding: String, profile: RemoteSshProfile,
        commands: List<String>, createdAt: Long, key: SecretKey,
    ): List<Record>? {
        val name = normalizeName(nameInput) ?: return null
        val profileBinding = profileBinding(profile)
        if (records.size >= MAX_RECIPES || records.any { it.name.equals(name, ignoreCase = true) } ||
            !digestPattern.matches(projectBinding) || !validProfile(profile) || createdAt <= 0 ||
            records.any { !validRecord(it) || it.projectBinding != projectBinding || open(it, key) == null } ||
            commands.size !in 2..MAX_COMMANDS || commands.joinToString("\n").length > MAX_INPUT_LENGTH || commands.any {
                it.length > 4096 || it.any { c -> c.isISOControl() } || hasFormat(it) || runCatching { profile.nativeTaskCommand(it) }.isFailure
            }) return null
        val id = UUID.randomUUID().toString()
        val ciphertext = runCatching { encrypt(key, projectBinding, profileBinding, id, name, commands) }.getOrNull() ?: return null
        val record = Record(id, name, projectBinding, profileBinding, createdAt, ciphertext.first, ciphertext.second)
        return (listOf(record) + records).take(MAX_RECIPES)
    }

    fun decrypt(record: Record, projectBinding: String, profile: RemoteSshProfile, key: SecretKey): List<String>? {
        if (!validRecord(record) || record.projectBinding != projectBinding ||
            record.profileBinding != profileBinding(profile) || !validProfile(profile)) return null
        return decryptedCommands(record, projectBinding, profile, key)
    }

    /** Decrypt with stored record bindings; destination profile must still accept the command list. */
    fun decryptForRebind(record: Record, projectBinding: String, destinationProfile: RemoteSshProfile, key: SecretKey): List<String>? {
        if (!validRecord(record) || record.projectBinding != projectBinding || !validProfile(destinationProfile)) return null
        return decryptedCommands(record, projectBinding, destinationProfile, key)
    }

    fun rebind(
        records: List<Record>, sourceId: String, nameInput: String, projectBinding: String, profile: RemoteSshProfile,
        commands: List<String>, createdAt: Long, key: SecretKey,
    ): List<Record>? {
        if (records.none { it.id == sourceId }) return null
        return save(delete(records, sourceId), nameInput, projectBinding, profile, commands, createdAt, key)
    }

    private fun decryptedCommands(record: Record, projectBinding: String, profile: RemoteSshProfile, key: SecretKey): List<String>? {
        if (record.projectBinding != projectBinding) return null
        val plaintext = open(record, key) ?: return null
        val commands = plaintext.split('\n')
        return commands.takeIf { it.joinToString("\n") == plaintext && parseCommands(profile, plaintext) == commands }
    }

    private fun open(record: Record, key: SecretKey): String? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, decoder.decode(record.iv)))
        cipher.updateAAD(aad(record.projectBinding, record.profileBinding, record.id, record.name))
        String(cipher.doFinal(decoder.decode(record.encryptedCommands)), StandardCharsets.UTF_8)
    }.getOrNull()

    fun delete(records: List<Record>, id: String): List<Record> = records.filterNot { it.id == id }.take(MAX_RECIPES)

    fun encode(records: List<Record>): String = records.take(MAX_RECIPES).filter(::validRecord)
        .distinctBy { it.id }.joinToString("\n") { record ->
            listOf(record.id, encodeText(record.name), record.projectBinding, record.profileBinding,
                record.createdAt.toString(), record.iv, record.encryptedCommands).joinToString("\t")
        }.let { if (it.length <= MAX_ENCODED_LENGTH) it else "" }

    fun decode(raw: String): List<Record> {
        return decodeStrict(raw).orEmpty()
    }

    /** Null means the persisted store was malformed; callers must not overwrite it silently. */
    fun decodeStrict(raw: String): List<Record>? {
        if (raw.isEmpty()) return emptyList()
        if (raw.length > MAX_ENCODED_LENGTH) return null
        val lines = raw.split('\n')
        if (lines.size > MAX_RECIPES || lines.any { it.isEmpty() }) return null
        val records = lines.map { line -> runCatching {
            val fields = line.split('\t')
            require(fields.size == 7)
            Record(fields[0], decodeText(fields[1]), fields[2], fields[3], fields[4].toLong(), fields[5], fields[6])
                .takeIf(::validRecord) ?: error("invalid record")
        }.getOrNull() ?: return null }
        if (records.map { it.id }.distinct().size != records.size ||
            records.map { it.name.lowercase() }.distinct().size != records.size) return null
        return records
    }

    fun normalizeName(value: String): String? {
        val name = value.trim()
        if (name.isEmpty() || name.length > MAX_NAME_LENGTH || name.any { it.isISOControl() } || hasFormat(name)) return null
        return name
    }

    private fun validProfile(profile: RemoteSshProfile): Boolean = profile.validationError() == null && !hasFormat(profile.remotePath)
    private fun hasFormat(value: String): Boolean = value.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() }

    private fun encrypt(key: SecretKey, projectBinding: String, profileBinding: String,
        id: String, name: String, commands: List<String>): Pair<String, String> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad(projectBinding, profileBinding, id, name))
        val bytes = commands.joinToString("\n").toByteArray(StandardCharsets.UTF_8)
        return encoder.encodeToString(cipher.iv) to encoder.encodeToString(cipher.doFinal(bytes))
    }

    private fun aad(project: String, profile: String, id: String, name: String) =
        "clydevibe-remote-recipe-v1\u0000$project\u0000$profile\u0000$id\u0000$name".toByteArray(StandardCharsets.UTF_8)

    private fun validRecord(record: Record): Boolean =
        runCatching {
            UUID.fromString(record.id).toString() == record.id && normalizeName(record.name) == record.name &&
                digestPattern.matches(record.projectBinding) && digestPattern.matches(record.profileBinding) && record.createdAt > 0 &&
                decoder.decode(record.iv).size == 12 && decoder.decode(record.encryptedCommands).size in 17..(MAX_INPUT_LENGTH * 4 + 16)
        }.getOrDefault(false)

    private fun encodeText(value: String) = encoder.encodeToString(value.toByteArray(StandardCharsets.UTF_8))
    private fun decodeText(value: String) = String(decoder.decode(value), StandardCharsets.UTF_8)
    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
