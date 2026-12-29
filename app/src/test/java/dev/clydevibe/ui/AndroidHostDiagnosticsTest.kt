package dev.clydevibe.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidHostDiagnosticsTest {
    @Test fun prefersArm64ForSamsungAndOtherModernAndroidDevices() {
        assertEquals("aarch64", AndroidHostDiagnostics.linuxArch(listOf("arm64-v8a", "armeabi-v7a")))
    }

    @Test fun supportsX8664AndroidEmulatorsAndDevices() {
        assertEquals("x86_64", AndroidHostDiagnostics.linuxArch(listOf("x86_64")))
    }

    @Test fun rejectsUnsupported32BitOnlyDevices() {
        assertEquals(null, AndroidHostDiagnostics.linuxArch(listOf("armeabi-v7a", "armeabi")))
    }

    @Test fun summaryCallsOutUnsupportedArchitectureAsABlocker() {
        assertTrue(
            AndroidHostDiagnostics.compatibilitySummary(listOf("armeabi-v7a"), 35)
                .contains("Unsupported CPU ABI")
        )
    }

    @Test fun summaryIncludesSelectedLinuxRuntimeAndAndroidApi() {
        assertEquals(
            "aarch64 Linux runtime · Android API 35",
            AndroidHostDiagnostics.compatibilitySummary(listOf("arm64-v8a"), 35)
        )
    }
}
