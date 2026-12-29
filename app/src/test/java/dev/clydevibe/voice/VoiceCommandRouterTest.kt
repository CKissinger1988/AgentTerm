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
        assertEquals(VoiceCommandRouter.Action.BUILD_PROJECT, VoiceCommandRouter.parse("build project"))
        assertEquals(VoiceCommandRouter.Action.RUN_PROJECT_TESTS, VoiceCommandRouter.parse("run project tests"))
    }
    @Test fun routesVehicleDiagnosticCommands() {
        assertEquals(VoiceCommandRouter.Action.READ_VIN, VoiceCommandRouter.parse("Hey Clyde read VIN"))
        assertEquals(VoiceCommandRouter.Action.READ_READINESS, VoiceCommandRouter.parse("check emissions readiness"))
        assertEquals(VoiceCommandRouter.Action.READ_PENDING_CODES, VoiceCommandRouter.parse("read pending codes"))
        assertEquals(VoiceCommandRouter.Action.CLEAR_CODES, VoiceCommandRouter.parse("clear trouble codes"))
        assertEquals(VoiceCommandRouter.Action.START_DATA_LOG, VoiceCommandRouter.parse("start data logging"))
        assertEquals(VoiceCommandRouter.Action.STOP_DATA_LOG, VoiceCommandRouter.parse("stop data logging"))
        assertEquals(VoiceCommandRouter.Action.START_LIVE_MONITOR, VoiceCommandRouter.parse("Hey Clyde start live monitor"))
        assertEquals(VoiceCommandRouter.Action.STOP_LIVE_MONITOR, VoiceCommandRouter.parse("stop monitoring"))
        assertEquals(VoiceCommandRouter.Action.OPEN_CALIBRATION, VoiceCommandRouter.parse("open calibration workbench"))
    }
    @Test fun routesAdvancedVehicleDiagnosticCommands() {
        assertEquals(VoiceCommandRouter.Action.DISCOVER_SUPPORTED_PIDS, VoiceCommandRouter.parse("Hey Clyde show supported PIDs"))
        assertEquals(VoiceCommandRouter.Action.READ_FREEZE_FRAME, VoiceCommandRouter.parse("read freeze frame data"))
    }
    @Test fun routesFullIdeVoiceControls() {
        assertEquals(VoiceCommandRouter.Action.OPEN_COMMAND_PALETTE, VoiceCommandRouter.parse("open command palette"))
        assertEquals(VoiceCommandRouter.Action.OPEN_PROJECT_FILES, VoiceCommandRouter.parse("browse project files"))
        assertEquals(VoiceCommandRouter.Action.QUICK_OPEN_FILE, VoiceCommandRouter.parse("quick open file"))
        assertEquals(VoiceCommandRouter.Action.SAVE_CURRENT_FILE, VoiceCommandRouter.parse("save current file"))
        assertEquals(VoiceCommandRouter.Action.SHOW_GIT_CHANGES, VoiceCommandRouter.parse("review git changes"))
        assertEquals(VoiceCommandRouter.Action.SHOW_TERMINAL, VoiceCommandRouter.parse("show terminal"))
        assertEquals(VoiceCommandRouter.Action.OPEN_FILE_BY_NAME, VoiceCommandRouter.parse("open file MainActivity.kt"))
        assertEquals(VoiceCommandRouter.Action.SEARCH_PROJECT_FOR, VoiceCommandRouter.parse("search project for terminal service"))
        assertEquals(VoiceCommandRouter.Action.FIND_TEXT_IN_FILE, VoiceCommandRouter.parse("find onCreate in current file"))
        assertEquals(VoiceCommandRouter.Action.OPEN_ANDROID_DEVICE, VoiceCommandRouter.parse("open android device testing"))
        assertEquals(VoiceCommandRouter.Action.OPEN_ANDROID_DEVICE, VoiceCommandRouter.parse("show android devices"))
        assertEquals(VoiceCommandRouter.Action.OPEN_ANDROID_DEVICE, VoiceCommandRouter.parse("hey clyde open device testing"))
        assertEquals(VoiceCommandRouter.Action.OPEN_AGENT_CENTER, VoiceCommandRouter.parse("open agent operations center"))
        assertEquals(VoiceCommandRouter.Action.OPEN_AGENT_CENTER, VoiceCommandRouter.parse("hey clyde show agent center"))
        assertEquals(VoiceCommandRouter.Action.OPEN_DATABASE_WORKBENCH, VoiceCommandRouter.parse("open database browser"))
        assertEquals(VoiceCommandRouter.Action.OPEN_DATABASE_WORKBENCH, VoiceCommandRouter.parse("hey clyde open sqlite workbench"))
        assertEquals(VoiceCommandRouter.Action.OPEN_ENVIRONMENT_WORKBENCH, VoiceCommandRouter.parse("hey clyde open toolchains"))
        assertEquals(VoiceCommandRouter.Action.OPEN_LINUX_DESKTOP, VoiceCommandRouter.parse("hey clyde start lxqt"))
        assertEquals(VoiceCommandRouter.Action.START_ANDROID_LOGCAT_STREAM, VoiceCommandRouter.parse("hey clyde start logcat stream"))
        assertEquals(VoiceCommandRouter.Action.START_ANDROID_LOGCAT_STREAM, VoiceCommandRouter.parse("stream Android logcat"))
        assertEquals(VoiceCommandRouter.Action.STOP_ANDROID_LOGCAT_STREAM, VoiceCommandRouter.parse("hey clyde stop live logcat"))
        assertEquals(VoiceCommandRouter.Action.OPEN_LINUX_DESKTOP, VoiceCommandRouter.parse("open Linux desktop"))
        assertEquals(VoiceCommandRouter.Action.OPEN_SPLIT_TERMINAL, VoiceCommandRouter.parse("hey clyde open second terminal"))
        assertEquals(VoiceCommandRouter.Action.OPEN_ENVIRONMENT_WORKBENCH, VoiceCommandRouter.parse("check linux environment"))
    }
    @Test fun arbitrarySpeechIsNotAnExecutableCommand() {
        assertNull(VoiceCommandRouter.parse("delete all my files"))
    }
}
