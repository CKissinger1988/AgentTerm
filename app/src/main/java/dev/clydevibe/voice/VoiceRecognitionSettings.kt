package dev.clydevibe.voice

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import java.util.Locale

/** Persisted speech preferences. System dictation's offline preference is advisory. */
internal object VoiceRecognitionSettings {
    enum class WakeProvider(val label: String) {
        PREFER_ON_DEVICE("Prefer on-device; allow system fallback"),
        ON_DEVICE_ONLY("On-device only (no fallback)"),
        SYSTEM_PROVIDER("Android system provider")
    }

    enum class Engine { ON_DEVICE, SYSTEM }
    enum class DictationRoute { SYSTEM_ACTIVITY, ON_DEVICE, UNAVAILABLE }

    fun dictationRoute(onDeviceOnly: Boolean, onDeviceAvailable: Boolean): DictationRoute =
        if (!onDeviceOnly) DictationRoute.SYSTEM_ACTIVITY
        else if (onDeviceAvailable) DictationRoute.ON_DEVICE
        else DictationRoute.UNAVAILABLE

    data class Config(
        val languageTag: String = "",
        val wakeProvider: WakeProvider = WakeProvider.PREFER_ON_DEVICE,
        val preferOfflineDictation: Boolean = true,
        val onDeviceOnlyDictation: Boolean = false,
    )

    private const val PREFS = "voice_recognition_settings"

    /** Empty means follow Android's system locale. Invalid tags are rejected, not silently changed. */
    fun normalizeLanguageTag(raw: String): String? {
        val tag = raw.trim()
        if (tag.isEmpty()) return ""
        if (tag.length > 64) return null
        return runCatching {
            val locale = Locale.Builder().setLanguageTag(tag).build()
            locale.toLanguageTag().takeIf { locale.language.isNotEmpty() && locale.language != "und" }
        }.getOrNull()
    }

    fun wakeEngines(provider: WakeProvider, onDeviceAvailable: Boolean, systemAvailable: Boolean): List<Engine> =
        when (provider) {
            WakeProvider.PREFER_ON_DEVICE -> buildList {
                if (onDeviceAvailable) add(Engine.ON_DEVICE)
                if (systemAvailable) add(Engine.SYSTEM)
            }
            WakeProvider.ON_DEVICE_ONLY -> if (onDeviceAvailable) listOf(Engine.ON_DEVICE) else emptyList()
            WakeProvider.SYSTEM_PROVIDER -> if (systemAvailable) listOf(Engine.SYSTEM) else emptyList()
        }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun read(context: Context): Config {
        val prefs = prefs(context)
        return Config(
            normalizeLanguageTag(prefs.getString("language", "").orEmpty()).orEmpty(),
            runCatching { WakeProvider.valueOf(prefs.getString("wake_provider", "").orEmpty()) }
                .getOrDefault(WakeProvider.PREFER_ON_DEVICE),
            prefs.getBoolean("offline_dictation", true),
            prefs.getBoolean("on_device_only_dictation", false),
        )
    }

    fun save(context: Context, config: Config) {
        val normalized = normalizeLanguageTag(config.languageTag) ?: error("Invalid speech language tag.")
        prefs(context).edit().putString("language", normalized)
            .putString("wake_provider", config.wakeProvider.name)
            .putBoolean("offline_dictation", config.preferOfflineDictation)
            .putBoolean("on_device_only_dictation", config.onDeviceOnlyDictation)
            .remove("wake_error").apply()
    }

    fun effectiveLanguage(config: Config): String = config.languageTag.ifBlank { Locale.getDefault().toLanguageTag() }

    fun applyDictation(context: Context, intent: Intent) {
        val config = read(context)
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, effectiveLanguage(config))
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, config.preferOfflineDictation)
    }

    fun reportWakeError(context: Context, message: String?) {
        val editor = prefs(context).edit()
        if (message == null) editor.remove("wake_error") else editor.putString("wake_error", message.take(240))
        editor.apply()
    }

    fun lastWakeError(context: Context): String? = prefs(context).getString("wake_error", null)
}
