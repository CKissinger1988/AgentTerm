package dev.clydevibe.voice

/** Allow-listed voice actions; unrecognized speech remains ordinary dictation. */
object VoiceCommandRouter {
    enum class Action {
        OPEN_IDE, OPEN_OBD, OPEN_ANDROID_DEVICE, OPEN_AGENT_CENTER, OPEN_TASK_BOARD, OPEN_TASK_INBOX, OPEN_PROVIDER_STATUS, OPEN_FAILOVER_SIMULATION, OPEN_DATABASE_WORKBENCH, OPEN_API_WORKBENCH, OPEN_ENVIRONMENT_WORKBENCH, OPEN_LINUX_DESKTOP, OPEN_SPLIT_TERMINAL, START_ANDROID_LOGCAT_STREAM, STOP_ANDROID_LOGCAT_STREAM, OPEN_EXTERNAL_DEVICES, OPEN_SETTINGS, SHOW_SHORTCUTS,
        NEW_OPENCODE, NEW_CODEX, NEW_CLAUDE, NEW_GROK, NEW_FREEBUFF, NEW_SHELL, BUILD_HELP, TEST_HELP, STOP_LISTENING,
        READ_LIVE_DATA, READ_VIN, READ_READINESS, READ_STORED_CODES, READ_PENDING_CODES,
        READ_PERMANENT_CODES, CLEAR_CODES, START_DATA_LOG, STOP_DATA_LOG, START_LIVE_MONITOR, STOP_LIVE_MONITOR, OPEN_CALIBRATION, DISCOVER_SUPPORTED_PIDS, READ_FREEZE_FRAME,
        OPEN_COMMAND_PALETTE, OPEN_PROJECT_FILES, QUICK_OPEN_FILE, SEARCH_PROJECT, FIND_IN_FILE,
        SAVE_CURRENT_FILE, BUILD_PROJECT, RUN_PROJECT_TESTS, SHOW_GIT_CHANGES, SHOW_TASKS,
        SHOW_PREVIEW, SHOW_TERMINAL, TOGGLE_SPLIT_WORKSPACE, REFRESH_GIT, OPEN_FILE_BY_NAME,
        SEARCH_PROJECT_FOR, FIND_TEXT_IN_FILE,
        SHOW_PROJECT_INTELLIGENCE, SHOW_DEVICE_HISTORY, SHOW_AGENT_WORKTREES, REVIEW_REPAIR_PATCH, SHOW_CHECKPOINTS, CREATE_CHECKPOINT, SHOW_GIT_BRANCHES, SHOW_PULL_REQUESTS, SHOW_GIT_CONFLICTS, PREPARE_GIT_COMMIT, PREPARE_PULL_REQUEST, PREPARE_FAILURE_DIAGNOSIS, SHOW_LOCKFILE_CONSISTENCY, SHOW_NPM_DEPENDENCY_AUDIT, SHOW_GO_CHECKSUM_INVENTORY, CLOSE_EDITOR_TAB, NEXT_EDITOR_TAB, PREVIOUS_EDITOR_TAB, CREATE_FILE
    }

    /** The same stable project route is used by terminal, wake and push-to-talk input. */
    /** Global navigation only; these routes must not start provider or task operations. */
    internal fun agentNavigationRoute(action: Action?): String? = when (action) {
        Action.OPEN_AGENT_CENTER -> "agent_center"
        Action.OPEN_TASK_BOARD -> "task_board"
        Action.OPEN_TASK_INBOX -> "task_inbox"
        Action.OPEN_PROVIDER_STATUS -> "provider_status"
        Action.OPEN_FAILOVER_SIMULATION -> "failover_simulation"
        else -> null
    }

    fun ideRoute(action: Action?): String? = when (action) {
        Action.OPEN_COMMAND_PALETTE -> "command_palette"
        Action.OPEN_PROJECT_FILES -> "files"
        Action.QUICK_OPEN_FILE -> "quick_open"
        Action.SEARCH_PROJECT -> "search"
        Action.FIND_IN_FILE -> "find"
        Action.SAVE_CURRENT_FILE -> "save"
        Action.BUILD_PROJECT -> "build"
        Action.RUN_PROJECT_TESTS -> "test"
        Action.SHOW_GIT_CHANGES -> "changes"
        Action.SHOW_TASKS -> "tasks"
        Action.SHOW_PREVIEW -> "preview"
        Action.SHOW_TERMINAL -> "terminal"
        Action.TOGGLE_SPLIT_WORKSPACE -> "split"
        Action.REFRESH_GIT -> "refresh_git"
        Action.OPEN_FILE_BY_NAME -> "open_file"
        Action.SEARCH_PROJECT_FOR -> "search_query"
        Action.FIND_TEXT_IN_FILE -> "find_query"
        Action.OPEN_ANDROID_DEVICE -> "android_device"
        Action.START_ANDROID_LOGCAT_STREAM -> "android_logcat_stream"
        Action.STOP_ANDROID_LOGCAT_STREAM -> "android_logcat_stop"
        Action.BUILD_HELP -> "tasks"
        Action.TEST_HELP -> "tasks"
        Action.SHOW_PROJECT_INTELLIGENCE -> "intelligence"
        Action.SHOW_DEVICE_HISTORY -> "device_history"
        Action.SHOW_AGENT_WORKTREES -> "worktrees"
        Action.REVIEW_REPAIR_PATCH -> "review_patch"
        Action.SHOW_CHECKPOINTS -> "snapshots"
        Action.CREATE_CHECKPOINT -> "checkpoint"
        Action.SHOW_GIT_BRANCHES -> "branches"
        Action.SHOW_PULL_REQUESTS -> "pull_requests"
        Action.SHOW_GIT_CONFLICTS -> "conflicts"
        Action.PREPARE_GIT_COMMIT -> "commit"
        Action.PREPARE_PULL_REQUEST -> "create_pr"
        Action.PREPARE_FAILURE_DIAGNOSIS -> "diagnosis"
        Action.SHOW_LOCKFILE_CONSISTENCY -> "lockfile"
        Action.SHOW_NPM_DEPENDENCY_AUDIT -> "npm_audit"
        Action.SHOW_GO_CHECKSUM_INVENTORY -> "go_checksums"
        Action.CLOSE_EDITOR_TAB -> "close_tab"
        Action.NEXT_EDITOR_TAB -> "next_tab"
        Action.PREVIOUS_EDITOR_TAB -> "previous_tab"
        Action.CREATE_FILE -> "new_file"
        else -> null
    }

    /** Secondary panels may navigate or open foreground action reviews without implicit execution. */
    internal fun secondaryWorkbenchRoute(action: Action?): String? = when (action) {
        Action.OPEN_COMMAND_PALETTE, Action.OPEN_PROJECT_FILES, Action.QUICK_OPEN_FILE,
        Action.SEARCH_PROJECT, Action.SEARCH_PROJECT_FOR, Action.OPEN_FILE_BY_NAME,
        Action.SHOW_GIT_CHANGES, Action.SHOW_TASKS, Action.SHOW_PROJECT_INTELLIGENCE,
        Action.SHOW_DEVICE_HISTORY, Action.SHOW_AGENT_WORKTREES, Action.SHOW_CHECKPOINTS,
        Action.SHOW_GIT_BRANCHES, Action.SHOW_PULL_REQUESTS, Action.SHOW_GIT_CONFLICTS,
        Action.REVIEW_REPAIR_PATCH, Action.FIND_IN_FILE, Action.REFRESH_GIT,
        Action.NEXT_EDITOR_TAB, Action.PREVIOUS_EDITOR_TAB,
        Action.OPEN_ANDROID_DEVICE, Action.BUILD_HELP, Action.TEST_HELP -> ideRoute(action)
        Action.SHOW_SHORTCUTS -> "shortcuts"
        // Prefill the find dialog only. Selecting a match still requires the dialog confirmation.
        Action.FIND_TEXT_IN_FILE -> "find_prefill"
        // Open the redacted diagnosis review only. Copying or sending the prompt still requires the dialog.
        Action.PREPARE_FAILURE_DIAGNOSIS -> "diagnosis"
        // Open the existing read-only lockfile report. Refresh only re-reads manifests and lockfiles.
        Action.SHOW_LOCKFILE_CONSISTENCY -> "lockfile"
        // Open the existing npm declaration comparison. Opening the manifest still requires the dialog button.
        Action.SHOW_NPM_DEPENDENCY_AUDIT -> "npm_audit"
        // Open the existing Go checksum inventory. Opening go.mod still requires the dialog button.
        Action.SHOW_GO_CHECKSUM_INVENTORY -> "go_checksums"
        // Show preview controls only; no URL is loaded by the secondary route.
        Action.SHOW_PREVIEW -> "preview_panel"
        // Actions with side effects have separate confirmation-only entry points.
        Action.SHOW_TERMINAL -> "review_terminal"
        Action.TOGGLE_SPLIT_WORKSPACE -> "review_split"
        Action.CLOSE_EDITOR_TAB -> "review_close_tab"
        Action.BUILD_PROJECT -> "build"
        Action.RUN_PROJECT_TESTS -> "test"
        else -> null
    }

    /** Canonicalize only bounded absolute paths to an existing Ubuntu project. */
    internal fun secondaryWorkbenchProject(rootfs: java.io.File, requested: String): String? = runCatching {
        // Workbench relativeTo(rootfs) reports "." for the root directory itself.
        val path = if (requested == "/.") "/" else requested
        if (!dev.clydevibe.env.SessionLaunchPolicy.validDirectory(path)) return null
        dev.clydevibe.env.LinuxWorkingDirectory.resolve(rootfs, path)
            .takeIf(dev.clydevibe.env.SessionLaunchPolicy::validDirectory)
    }.getOrNull()

    /** A wake phrase must start the utterance; a bare wake returns an empty command. */
    fun wakeTail(utterance: String): String? {
        val match = Regex("""^\s*hey\s+clyde\b[\s,:.!?]*""", RegexOption.IGNORE_CASE).find(utterance) ?: return null
        return utterance.substring(match.range.last + 1).trim()
    }

    /** Partial recognition is display-only: never expose raw speech or argument values. */
    internal fun partialFeedback(utterance: String): String? {
        val tail = wakeTail(utterance.take(1024)) ?: return null
        if (tail.isBlank()) return "Wake phrase heard · listening for command"
        val action = parse(tail)
        return if (action == null) "Command or dictation in progress · awaiting final recognition"
        else "Possible command: ${action.name.lowercase(java.util.Locale.ROOT).replace('_', ' ')} · awaiting final recognition"
    }

    /** Preserve filename case/punctuation and search text; never normalize the payload into a command. */
    fun argument(spoken: String, action: Action): String? {
        val pattern = when (action) {
            Action.OPEN_FILE_BY_NAME -> """open\s+file\s+(.+)"""
            Action.SEARCH_PROJECT_FOR -> """search\s+project\s+for\s+(.+)"""
            Action.FIND_TEXT_IN_FILE -> """find\s+(.+?)\s+in\s+current\s+file"""
            else -> return null
        }
        return Regex("""^\s*(?:hey\s+clyde[\s,:]+)?$pattern\s*$""", RegexOption.IGNORE_CASE)
            .matchEntire(spoken)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 512 }
    }

    /** An explicit dictation prefix lets users insert text that happens to resemble a command. */
    fun dictationText(spoken: String): String =
        spoken.replace(Regex("""^\s*(?:hey\s+clyde[\s,:]+)?(?:dictate|insert text)\s+""", RegexOption.IGNORE_CASE), "").trim()

    fun parse(spoken: String): Action? {
        val text = spoken.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .removePrefix("hey clyde ")
            .trim()
        return when {
            text.startsWith("dictate ") || text.startsWith("insert text ") -> null
            argument(spoken, Action.OPEN_FILE_BY_NAME) != null -> Action.OPEN_FILE_BY_NAME
            argument(spoken, Action.SEARCH_PROJECT_FOR) != null -> Action.SEARCH_PROJECT_FOR
            argument(spoken, Action.FIND_TEXT_IN_FILE) != null -> Action.FIND_TEXT_IN_FILE
            text in setOf("show project intelligence", "analyze project", "inspect project") -> Action.SHOW_PROJECT_INTELLIGENCE
            text in setOf("show device test history", "open device test history") -> Action.SHOW_DEVICE_HISTORY
            text in setOf("show agent worktrees", "manage worktrees") -> Action.SHOW_AGENT_WORKTREES
            text in setOf("review repair patch", "open patch review", "review proposed fix") -> Action.REVIEW_REPAIR_PATCH
            text in setOf("show project snapshots", "show checkpoints", "restore project snapshot") -> Action.SHOW_CHECKPOINTS
            text in setOf("create checkpoint", "create git checkpoint") -> Action.CREATE_CHECKPOINT
            text in setOf("show git branches", "open git branches", "switch git branch") -> Action.SHOW_GIT_BRANCHES
            text in setOf("show pull requests", "list pull requests") -> Action.SHOW_PULL_REQUESTS
            text in setOf("show merge conflicts", "review git conflicts") -> Action.SHOW_GIT_CONFLICTS
            text in setOf("prepare git commit", "commit staged changes") -> Action.PREPARE_GIT_COMMIT
            text in setOf("prepare pull request", "create pull request") -> Action.PREPARE_PULL_REQUEST
            text in setOf("diagnose last failure", "prepare agent diagnosis", "diagnose failed task") -> Action.PREPARE_FAILURE_DIAGNOSIS
            text in setOf("review lockfile consistency", "show lockfile consistency", "check lockfile consistency") -> Action.SHOW_LOCKFILE_CONSISTENCY
            text in setOf("compare npm dependencies", "show npm dependency audit", "review npm dependencies") -> Action.SHOW_NPM_DEPENDENCY_AUDIT
            text in setOf("inspect go checksums", "show go checksum inventory", "review go checksums") -> Action.SHOW_GO_CHECKSUM_INVENTORY
            text in setOf("close editor tab", "close current editor tab") -> Action.CLOSE_EDITOR_TAB
            text in setOf("next editor tab") -> Action.NEXT_EDITOR_TAB
            text in setOf("previous editor tab") -> Action.PREVIOUS_EDITOR_TAB
            text in setOf("create new file", "new project file") -> Action.CREATE_FILE
            text in setOf("how do i build", "show build help", "build help") -> Action.BUILD_HELP
            text in setOf("how do i test", "show test help", "test help") -> Action.TEST_HELP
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
            text in setOf("open preview", "show preview", "show project preview", "open browser preview") -> Action.SHOW_PREVIEW
            text in setOf("show terminal", "open terminal dock", "show integrated terminal") -> Action.SHOW_TERMINAL
            text in setOf("toggle split", "toggle split workspace", "split editor") -> Action.TOGGLE_SPLIT_WORKSPACE
            text in setOf("refresh git", "refresh git changes", "refresh source control") -> Action.REFRESH_GIT
            text.startsWith("open file ") && text.length > 10 -> Action.OPEN_FILE_BY_NAME
            text.startsWith("search project for ") && text.length > 19 -> Action.SEARCH_PROJECT_FOR
            text.startsWith("find ") && text.endsWith(" in current file") && text.length > 22 -> Action.FIND_TEXT_IN_FILE
            text in setOf("open api workbench", "open api requests", "open http workbench", "show api workbench") -> Action.OPEN_API_WORKBENCH
            text in setOf("open database browser", "show database browser", "open sqlite workbench", "open sqlite database", "show sqlite browser") -> Action.OPEN_DATABASE_WORKBENCH
            text in setOf("open environment workbench", "show environment workbench", "open toolchains", "manage developer tools", "check linux environment", "open remote workbench", "open remote development", "browse remote project") -> Action.OPEN_ENVIRONMENT_WORKBENCH
            text in setOf("open linux desktop", "show linux desktop", "start lxqt", "open lxqt", "open lxqt desktop", "launch desktop") -> Action.OPEN_LINUX_DESKTOP
            text in setOf("split terminal", "open split terminal", "show split terminal", "open second terminal", "show second terminal", "split terminals") -> Action.OPEN_SPLIT_TERMINAL
            text in setOf("open task board", "show task board", "show agent task board") -> Action.OPEN_TASK_BOARD
            text in setOf("open task inbox", "show task inbox", "show queued requests") -> Action.OPEN_TASK_INBOX
            text in setOf("open provider status", "show provider status", "open local provider status") -> Action.OPEN_PROVIDER_STATUS
            text in setOf("open failover simulation", "show failover rehearsal", "open failover rehearsal") -> Action.OPEN_FAILOVER_SIMULATION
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
            text in setOf("new grok", "new grok session", "open grok") -> Action.NEW_GROK
            text in setOf("new freebuff", "new freebuff session", "open freebuff") -> Action.NEW_FREEBUFF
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
