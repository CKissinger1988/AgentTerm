package dev.clydevibe.ui

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Stores API environment values encrypted with an Android Keystore AES-GCM key. */
internal class ApiEnvironmentStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("api_environment_profiles", Context.MODE_PRIVATE)

    fun names(): List<String> = preferences.all.keys.sortedBy { it.lowercase() }

    fun save(name: String, rawValues: String) {
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9 _.-]{0,39}"))) {
            "Environment name must be 1–40 safe characters."
        }
        ApiRequestSupport.parseEnvironment(rawValues)
        val encrypted = ApiEnvironmentCrypto.encrypt(rawValues, secretKey(), name.toByteArray(Charsets.UTF_8))
        preferences.edit().putString(name, Base64.encodeToString(encrypted, Base64.NO_WRAP)).apply()
    }

    fun load(name: String): String? {
        val encoded = preferences.getString(name, null) ?: return null
        val encrypted = Base64.decode(encoded, Base64.NO_WRAP)
        return ApiEnvironmentCrypto.decrypt(encrypted, secretKey(), name.toByteArray(Charsets.UTF_8))
    }

    fun delete(name: String) {
        preferences.edit().remove(name).apply()
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "dev.clydevibe.api-environments.v1"
    }
}
