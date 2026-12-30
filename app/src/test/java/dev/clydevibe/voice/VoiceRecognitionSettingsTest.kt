package dev.clydevibe.voice

import org.junit.Assert.*
import org.junit.Test

class VoiceRecognitionSettingsTest {
    @Test fun strictDictationNeverSelectsSystemFallback() {
        val policy = VoiceRecognitionSettings
        assertEquals(VoiceRecognitionSettings.DictationRoute.ON_DEVICE, policy.dictationRoute(true, true))
        assertEquals(VoiceRecognitionSettings.DictationRoute.UNAVAILABLE, policy.dictationRoute(true, false))
        assertEquals(VoiceRecognitionSettings.DictationRoute.SYSTEM_ACTIVITY, policy.dictationRoute(false, false))
        assertFalse(VoiceRecognitionSettings.Config().onDeviceOnlyDictation)
    }

    @Test fun strictOnDeviceModeNeverProvidesSystemFallback() {
        val policy = VoiceRecognitionSettings
        val strict = VoiceRecognitionSettings.WakeProvider.ON_DEVICE_ONLY
        assertEquals(listOf(VoiceRecognitionSettings.Engine.ON_DEVICE), policy.wakeEngines(strict, true, true))
        assertTrue(policy.wakeEngines(strict, false, true).isEmpty())
        assertEquals(listOf(VoiceRecognitionSettings.Engine.ON_DEVICE, VoiceRecognitionSettings.Engine.SYSTEM),
            policy.wakeEngines(VoiceRecognitionSettings.WakeProvider.PREFER_ON_DEVICE, true, true))
        assertEquals(listOf(VoiceRecognitionSettings.Engine.SYSTEM),
            policy.wakeEngines(VoiceRecognitionSettings.WakeProvider.SYSTEM_PROVIDER, true, true))
        assertTrue(policy.wakeEngines(VoiceRecognitionSettings.WakeProvider.SYSTEM_PROVIDER, true, false).isEmpty())
    }

    @Test fun canonicalizesValidLanguageTagsAndRejectsInvalidInput() {
        assertEquals("", VoiceRecognitionSettings.normalizeLanguageTag(" "))
        assertEquals("en-US", VoiceRecognitionSettings.normalizeLanguageTag("EN-us"))
        assertEquals("pt-BR", VoiceRecognitionSettings.normalizeLanguageTag("pt-br"))
        assertEquals("zh-Hant-TW", VoiceRecognitionSettings.normalizeLanguageTag("zh-hant-tw"))
        assertNull(VoiceRecognitionSettings.normalizeLanguageTag("en_US"))
        assertNull(VoiceRecognitionSettings.normalizeLanguageTag("und"))
        assertNull(VoiceRecognitionSettings.normalizeLanguageTag("x".repeat(65)))
    }
}
