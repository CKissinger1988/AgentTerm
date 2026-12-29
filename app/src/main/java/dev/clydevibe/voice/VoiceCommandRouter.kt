package dev.clydevibe.voice

/** Allow-listed voice actions; unrecognized speech remains ordinary dictation. */
object VoiceCommandRouter {
    enum class Action {
        OPEN_IDE, OPEN_OBD, OPEN_EXTERNAL_DEVICES, OPEN_SETTINGS, SHOW_SHORTCUTS,
        NEW_OPENCODE, NEW_CODEX, NEW_CLAUDE, NEW_SHELL, BUILD_HELP, TEST_HELP, STOP_LISTENING,
        READ_LIVE_DATA, READ_VIN, READ_READINESS, READ_STORED_CODES, READ_PENDING_CODES,
        READ_PERMANENT_CODES, CLEAR_CODES, START_DATA_LOG, STOP_DATA_LOG, OPEN_CALIBRATION, DISCOVER_SUPPORTED_PIDS, READ_FREEZE_FRAME
    }

    fun parse(spoken: String): Action? {
        val text = spoken.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .removePrefix("hey clyde ")
            .trim()
        return when {
            text in setOf("open ide", "open project ide", "open editor", "show project") -> Action.OPEN_IDE
            text in setOf("open obd", "open obd2", "open obd ii", "open vehicle diagnostics", "open vehicle workbench") -> Action.OPEN_OBD
            text in setOf("open external devices", "show external devices", "connect vehicle adapter") -> Action.OPEN_EXTERNAL_DEVICES
            text in setOf("open settings", "show settings") -> Action.OPEN_SETTINGS
            text in setOf("open calibration workbench", "inspect calibration file", "compare calibration files", "open ecu image inspector") -> Action.OPEN_CALIBRATION
            text in setOf("show shortcuts", "keyboard shortcuts", "show keyboard shortcuts") -> Action.SHOW_SHORTCUTS
            text in setOf("new opencode", "new opencode session", "open opencode") -> Action.NEW_OPENCODE
            text in setOf("new codex", "new codex session", "open codex") -> Action.NEW_CODEX
            text in setOf("new claude", "new claude session", "open claude code") -> Action.NEW_CLAUDE
            text in setOf("new shell", "new shell session", "open terminal") -> Action.NEW_SHELL
            text in setOf("build project", "build this project", "compile project") -> Action.BUILD_HELP
            text in setOf("test project", "run tests", "run project tests") -> Action.TEST_HELP
            text in setOf("discover supported pids", "show supported pids", "list supported obd pids") -> Action.DISCOVER_SUPPORTED_PIDS
            text in setOf("read freeze frame", "read freeze frame data", "show freeze frame") -> Action.READ_FREEZE_FRAME
            text in setOf("read live data", "refresh vehicle data", "read engine data") -> Action.READ_LIVE_DATA
            text in setOf("read vin", "identify vehicle", "read vehicle identification") -> Action.READ_VIN
            text in setOf("read readiness", "check emissions readiness", "read monitor status") -> Action.READ_READINESS
            text in setOf("read trouble codes", "read stored codes", "scan trouble codes") -> Action.READ_STORED_CODES
            text in setOf("read pending codes", "scan pending codes") -> Action.READ_PENDING_CODES
            text in setOf("read permanent codes", "scan permanent codes") -> Action.READ_PERMANENT_CODES
            text in setOf("clear codes", "clear trouble codes", "clear dtcs") -> Action.CLEAR_CODES
            text in setOf("start data log", "start data logging", "log vehicle data") -> Action.START_DATA_LOG
            text in setOf("stop data log", "stop data logging", "finish vehicle log") -> Action.STOP_DATA_LOG
            text in setOf("stop listening", "disable hey clyde", "mute voice assistant") -> Action.STOP_LISTENING
            else -> null
        }
    }
}
