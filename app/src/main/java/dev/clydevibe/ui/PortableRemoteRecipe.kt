package dev.clydevibe.ui

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** A passphrase-protected single recipe without SSH or local project binding. */
internal object PortableRemoteRecipe {
    const val MAX_TEXT = 48_000
    private const val PREFIX = "CV_REMOTE_RECIPE_1."
    private const val ITERATIONS = 600_000
    private val random = SecureRandom()
    data class Recipe(val name: String, val commands: List<String>)

    private fun derive(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { SecretKeySpec(bytes, "AES") } finally { bytes.fill(0) }
        } finally { spec.clearPassword() }
    }

    fun seal(recipe: Recipe, profile: RemoteSshProfile, password: CharArray): String? = runCatching {
        require(password.size in 16..256)
        require(RemoteTaskRecipePolicy.normalizeName(recipe.name) == recipe.name)
        require(RemoteTaskRecipePolicy.parseCommands(profile, recipe.commands.joinToString("\n")) == recipe.commands)
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, derive(password, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(PREFIX.toByteArray(Charsets.US_ASCII))
        val plain = (recipe.name + "\n" + recipe.commands.joinToString("\n")).toByteArray(Charsets.UTF_8)
        val encrypted = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        (PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(salt + iv + encrypted))
            .also { require(it.length <= MAX_TEXT) }
    }.getOrNull()

    fun open(text: String, profile: RemoteSshProfile, password: CharArray): Recipe? = runCatching {
        require(password.size in 16..256 && text.length <= MAX_TEXT && text.startsWith(PREFIX))
        val encoded = text.removePrefix(PREFIX)
        require(encoded.matches(Regex("[A-Za-z0-9_-]+")))
        val bytes = Base64.getUrlDecoder().decode(encoded)
        require(bytes.size in 45..36_000)
        val salt = bytes.copyOfRange(0, 16)
        val iv = bytes.copyOfRange(16, 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, derive(password, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(PREFIX.toByteArray(Charsets.US_ASCII))
        val plain = cipher.doFinal(bytes.copyOfRange(28, bytes.size))
        val decoded = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(plain)).toString()
        } finally { plain.fill(0) }
        val name = decoded.substringBefore('\n')
        require(RemoteTaskRecipePolicy.normalizeName(name) == name && decoded.contains('\n'))
        val commands = decoded.substringAfter('\n')
        val validated = RemoteTaskRecipePolicy.parseCommands(profile, commands)
        require(validated != null && validated.joinToString("\n") == commands)
        Recipe(name, validated)
    }.getOrNull()
}
