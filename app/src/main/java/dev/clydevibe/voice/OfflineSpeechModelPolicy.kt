package dev.clydevibe.voice

/** Exact language-tag evidence; a generic or regional near-match is not reported as installed. */
internal object OfflineSpeechModelPolicy {
    enum class Status(val label: String) {
        INSTALLED("Provider reports exact on-device language installed"),
        PENDING("Provider reports exact on-device language download pending"),
        DOWNLOADABLE("Provider reports exact on-device language supported but not installed"),
        ONLINE_ONLY("Only online support reported for the exact language"),
        UNKNOWN("No exact language support reported"),
    }

    fun classify(language: String, installed: List<String>, pending: List<String>,
                 supported: List<String>, online: List<String>): Status {
        fun contains(values: List<String>) = values.take(512).any {
            VoiceRecognitionSettings.normalizeLanguageTag(it)?.equals(language, ignoreCase = true) == true
        }
        return when {
            contains(installed) -> Status.INSTALLED
            contains(pending) -> Status.PENDING
            contains(supported) -> Status.DOWNLOADABLE
            contains(online) -> Status.ONLINE_ONLY
            else -> Status.UNKNOWN
        }
    }
}
