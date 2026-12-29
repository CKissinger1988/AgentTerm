package dev.clydevibe.voice

/** Allow-listed voice actions; unrecognized speech remains ordinary dictation. */
object VoiceCommandRouter {
    enum class Action {
        OPEN_IDE, OPEN_OBD, OPEN_EXTERNAL_DEVICES, OPEN_SETTINGS, SHOW_SHORTCUTS,
        NEW_OPENCODE, NEW_CODEX, NEW_CLAUDE, NEW_SHELL, BUILD_HELP, TEST_HELP, STOP_LISTENING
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
            text in setOf("show shortcuts", "keyboard shortcuts", "show keyboard shortcuts") -> Action.SHOW_SHORTCUTS
            text in setOf("new opencode", "new opencode session", "open opencode") -> Action.NEW_OPENCODE
            text in setOf("new codex", "new codex session", "open codex") -> Action.NEW_CODEX
            text in setOf("new claude", "new claude session", "open claude code") -> Action.NEW_CLAUDE
            text in setOf("new shell", "new shell session", "open terminal") -> Action.NEW_SHELL
            text in setOf("build project", "build this project", "compile project") -> Action.BUILD_HELP
            text in setOf("test project", "run tests", "run project tests") -> Action.TEST_HELP
            text in setOf("stop listening", "disable hey clyde", "mute voice assistant") -> Action.STOP_LISTENING
            else -> null
        }
    }
}
