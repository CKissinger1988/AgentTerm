package dev.clydevibe.voice

/** Allow-listed voice actions; unrecognized speech remains ordinary dictation. */
object VoiceCommandRouter {
    enum class Action {
        OPEN_IDE, OPEN_OBD, OPEN_ANDROID_DEVICE, OPEN_AGENT_CENTER, OPEN_DATABASE_WORKBENCH, OPEN_ENVIRONMENT_WORKBENCH, OPEN_LINUX_DESKTOP, OPEN_SPLIT_TERMINAL, START_ANDROID_LOGCAT_STREAM, STOP_ANDROID_LOGCAT_STREAM, OPEN_EXTERNAL_DEVICES, OPEN_SETTINGS, SHOW_SHORTCUTS,
        NEW_OPENCODE, NEW_CODEX, NEW_CLAUDE, NEW_SHELL, BUILD_HELP, TEST_HELP, STOP_LISTENING,
        READ_LIVE_DATA, READ_VIN, READ_READINESS, READ_STORED_CODES, READ_PENDING_CODES,
        READ_PERMANENT_CODES, CLEAR_CODES, START_DATA_LOG, STOP_DATA_LOG, START_LIVE_MONITOR, STOP_LIVE_MONITOR, OPEN_CALIBRATION, DISCOVER_SUPPORTED_PIDS, READ_FREEZE_FRAME,
        OPEN_COMMAND_PALETTE, OPEN_PROJECT_FILES, QUICK_OPEN_FILE, SEARCH_PROJECT, FIND_IN_FILE,
        SAVE_CURRENT_FILE, BUILD_PROJECT, RUN_PROJECT_TESTS, SHOW_GIT_CHANGES, SHOW_TASKS,
        SHOW_PREVIEW, SHOW_TERMINAL, TOGGLE_SPLIT_WORKSPACE, REFRESH_GIT, OPEN_FILE_BY_NAME,
        SEARCH_PROJECT_FOR, FIND_TEXT_IN_FILE
    }

    fun parse(spoken: String): Action? {
        val text = spoken.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .removePrefix("hey clyde ")
            .trim()
        return when {
            text in setOf("open command palette", "show command palette", "show commands") -> Action.OPEN_COMMAND_PALETTE
            text in setOf("open project files", "show project files", "browse project files") -> Action.OPEN_PROJECT_FILES
            text in setOf("quick open", "quick open file", "show quick open") -> Action.QUICK_OPEN_FILE
            text in setOf("search project", "search project contents", "search source code") -> Action.SEARCH_PROJECT
            text in setOf("find in file", "find in current file", "search current file") -> Action.FIND_IN_FILE
            text in setOf("save file", "save current file", "save changes") -> Action.SAVE_CURRENT_FILE
            text in setOf("build project", "build this project", "compile project") -> Action.BUILD_PROJECT
            text in setOf("test project", "run tests", "run project tests") -> Action.RUN_PROJECT_TESTS
            text in setOf("show git changes", "review git changes", "open git changes") -> Action.SHOW_GIT_CHANGES
            text in setOf("show tasks", "open task panel", "show build output") -> Action.SHOW_TASKS
            text in setOf("open preview", "show project preview", "open browser preview") -> Action.SHOW_PREVIEW
            text in setOf("show terminal", "open terminal dock", "show integrated terminal") -> Action.SHOW_TERMINAL
            text in setOf("toggle split", "toggle split workspace", "split editor") -> Action.TOGGLE_SPLIT_WORKSPACE
            text in setOf("refresh git", "refresh git changes", "refresh source control") -> Action.REFRESH_GIT
            text.startsWith("open file ") && text.length > 10 -> Action.OPEN_FILE_BY_NAME
            text.startsWith("search project for ") && text.length > 19 -> Action.SEARCH_PROJECT_FOR
            text.startsWith("find ") && text.endsWith(" in current file") && text.length > 22 -> Action.FIND_TEXT_IN_FILE
            text in setOf("open database browser", "show database browser", "open sqlite workbench", "open sqlite database", "show sqlite browser") -> Action.OPEN_DATABASE_WORKBENCH
            text in setOf("open environment workbench", "show environment workbench", "open toolchains", "manage developer tools", "check linux environment") -> Action.OPEN_ENVIRONMENT_WORKBENCH
            text in setOf("open linux desktop", "show linux desktop", "start lxqt", "open lxqt", "open lxqt desktop", "launch desktop") -> Action.OPEN_LINUX_DESKTOP
            text in setOf("split terminal", "open split terminal", "show split terminal", "open second terminal", "show second terminal", "split terminals") -> Action.OPEN_SPLIT_TERMINAL
            text in setOf("open agent center", "show agent center", "open agent operations center", "show agent operations", "open vibe coding command center") -> Action.OPEN_AGENT_CENTER
            text in setOf("open android device testing", "show android devices", "open device testing", "show device panel", "open adb devices") -> Action.OPEN_ANDROID_DEVICE
            text in setOf("start logcat stream", "stream android logcat", "start live logcat", "start device logcat", "stream device logs") -> Action.START_ANDROID_LOGCAT_STREAM
            text in setOf("stop logcat stream", "stop live logcat", "stop device logcat", "stop streaming logs") -> Action.STOP_ANDROID_LOGCAT_STREAM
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
            text in setOf("discover supported pids", "show supported pids", "list supported obd pids") -> Action.DISCOVER_SUPPORTED_PIDS
            text in setOf("read freeze frame", "read freeze frame data", "show freeze frame") -> Action.READ_FREEZE_FRAME
            text in setOf("read live data", "refresh vehicle data", "read engine data") -> Action.READ_LIVE_DATA
            text in setOf("read vin", "identify vehicle", "read vehicle identification") -> Action.READ_VIN
            text in setOf("read readiness", "check emissions readiness", "read monitor status") -> Action.READ_READINESS
            text in setOf("read trouble codes", "read stored codes", "scan trouble codes") -> Action.READ_STORED_CODES
            text in setOf("read pending codes", "scan pending codes") -> Action.READ_PENDING_CODES
            text in setOf("read permanent codes", "scan permanent codes") -> Action.READ_PERMANENT_CODES
            text in setOf("clear codes", "clear trouble codes", "clear dtcs") -> Action.CLEAR_CODES
            text in setOf("start live monitor", "monitor live data", "start vehicle monitoring") -> Action.START_LIVE_MONITOR
            text in setOf("stop live monitor", "stop monitoring", "stop vehicle monitoring") -> Action.STOP_LIVE_MONITOR
            text in setOf("start data log", "start data logging", "log vehicle data") -> Action.START_DATA_LOG
            text in setOf("stop data log", "stop data logging", "finish vehicle log") -> Action.STOP_DATA_LOG
            text in setOf("stop listening", "disable hey clyde", "mute voice assistant") -> Action.STOP_LISTENING
            else -> null
        }
    }
}
