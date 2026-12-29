package dev.clydevibe.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandRouterTest {
    @Test fun routesNavigationCommands() {
        assertEquals(VoiceCommandRouter.Action.OPEN_IDE, VoiceCommandRouter.parse("Hey Clyde, open project IDE"))
        assertEquals(VoiceCommandRouter.Action.OPEN_OBD, VoiceCommandRouter.parse("open vehicle diagnostics"))
        assertEquals(VoiceCommandRouter.Action.OPEN_SETTINGS, VoiceCommandRouter.parse("show settings"))
    }
    @Test fun routesAgentSessionCommands() {
        assertEquals(VoiceCommandRouter.Action.NEW_CODEX, VoiceCommandRouter.parse("new Codex session"))
        assertEquals(VoiceCommandRouter.Action.NEW_CLAUDE, VoiceCommandRouter.parse("open Claude Code"))
        assertEquals(VoiceCommandRouter.Action.NEW_SHELL, VoiceCommandRouter.parse("new shell"))
    }
    @Test fun buildAndTestAreRoutedToReviewableIdeEntryPoints() {
        assertEquals(VoiceCommandRouter.Action.BUILD_HELP, VoiceCommandRouter.parse("build project"))
        assertEquals(VoiceCommandRouter.Action.TEST_HELP, VoiceCommandRouter.parse("run project tests"))
    }
    @Test fun routesVehicleDiagnosticCommands() {
        assertEquals(VoiceCommandRouter.Action.READ_VIN, VoiceCommandRouter.parse("Hey Clyde read VIN"))
        assertEquals(VoiceCommandRouter.Action.READ_READINESS, VoiceCommandRouter.parse("check emissions readiness"))
        assertEquals(VoiceCommandRouter.Action.READ_PENDING_CODES, VoiceCommandRouter.parse("read pending codes"))
        assertEquals(VoiceCommandRouter.Action.CLEAR_CODES, VoiceCommandRouter.parse("clear trouble codes"))
        assertEquals(VoiceCommandRouter.Action.START_DATA_LOG, VoiceCommandRouter.parse("start data logging"))
        assertEquals(VoiceCommandRouter.Action.STOP_DATA_LOG, VoiceCommandRouter.parse("stop data logging"))
        assertEquals(VoiceCommandRouter.Action.OPEN_CALIBRATION, VoiceCommandRouter.parse("open calibration workbench"))
    }
    @Test fun routesAdvancedVehicleDiagnosticCommands() {
        assertEquals(VoiceCommandRouter.Action.DISCOVER_SUPPORTED_PIDS, VoiceCommandRouter.parse("Hey Clyde show supported PIDs"))
        assertEquals(VoiceCommandRouter.Action.READ_FREEZE_FRAME, VoiceCommandRouter.parse("read freeze frame data"))
    }
    @Test fun arbitrarySpeechIsNotAnExecutableCommand() {
        assertNull(VoiceCommandRouter.parse("delete all my files"))
    }
}
