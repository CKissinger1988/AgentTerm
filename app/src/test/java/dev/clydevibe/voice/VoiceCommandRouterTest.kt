package dev.clydevibe.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandRouterTest {
    @Test fun partialFeedbackContainsOnlyGenericStatusOrAllowListedAction() {
        assertNull(VoiceCommandRouter.partialFeedback("ordinary conversation"))
        assertNull(VoiceCommandRouter.partialFeedback("Hey"))
        assertEquals("Wake phrase heard · listening for command", VoiceCommandRouter.partialFeedback("Hey Clyde"))
        assertEquals("Possible command: build project · awaiting final recognition",
            VoiceCommandRouter.partialFeedback("Hey Clyde, build project"))
        assertEquals("Possible command: open file by name · awaiting final recognition",
            VoiceCommandRouter.partialFeedback("Hey Clyde open file private-secret.txt"))
        assertEquals("Command or dictation in progress · awaiting final recognition",
            VoiceCommandRouter.partialFeedback("Hey Clyde dictate a private password"))
    }

    @Test fun routesNavigationCommands() {
        assertEquals(VoiceCommandRouter.Action.OPEN_IDE, VoiceCommandRouter.parse("Hey Clyde, open project IDE"))
        assertEquals(VoiceCommandRouter.Action.OPEN_OBD, VoiceCommandRouter.parse("open vehicle diagnostics"))
        assertEquals(VoiceCommandRouter.Action.OPEN_SETTINGS, VoiceCommandRouter.parse("show settings"))
    }
    @Test fun routesAgentSessionCommands() {
        assertEquals(VoiceCommandRouter.Action.NEW_CODEX, VoiceCommandRouter.parse("new Codex session"))
        assertEquals(VoiceCommandRouter.Action.NEW_CLAUDE, VoiceCommandRouter.parse("open Claude Code"))
        assertEquals(VoiceCommandRouter.Action.NEW_GROK, VoiceCommandRouter.parse("new Grok session"))
        assertEquals(VoiceCommandRouter.Action.NEW_FREEBUFF, VoiceCommandRouter.parse("open Freebuff"))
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
    @Test fun sharedIdeRoutesCoverReviewableWorkflows() {
        val cases = mapOf(
            "show project intelligence" to "intelligence",
            "show device test history" to "device_history",
            "show agent worktrees" to "worktrees",
            "review proposed fix" to "review_patch",
            "show checkpoints" to "snapshots",
            "create checkpoint" to "checkpoint",
            "switch git branch" to "branches",
            "show pull requests" to "pull_requests",
            "review git conflicts" to "conflicts",
            "prepare git commit" to "commit",
            "prepare pull request" to "create_pr",
            "diagnose last failure" to "diagnosis",
            "review lockfile consistency" to "lockfile",
            "compare npm dependencies" to "npm_audit",
            "inspect go checksums" to "go_checksums",
            "close current editor tab" to "close_tab",
            "next editor tab" to "next_tab",
            "previous editor tab" to "previous_tab",
            "create new file" to "new_file",
            "build project" to "build",
            "run tests" to "test",
        )
        cases.forEach { (spoken, expected) ->
            assertEquals(expected, VoiceCommandRouter.ideRoute(VoiceCommandRouter.parse(spoken)))
            assertEquals(expected, VoiceCommandRouter.ideRoute(VoiceCommandRouter.parse("Hey Clyde, $spoken")))
        }
        assertNull(VoiceCommandRouter.ideRoute(VoiceCommandRouter.parse("git push --force")))
        assertEquals(VoiceCommandRouter.Action.OPEN_ENVIRONMENT_WORKBENCH, VoiceCommandRouter.parse("browse remote project"))
    }

    @Test fun secondaryWorkbenchRoutesNavigateOrOpenExplicitReviews() {
        val accepted = mapOf("show project files" to "files", "open file src/Main.kt" to "open_file",
            "search project for MainActivity" to "search_query", "show git changes" to "changes",
            "show tasks" to "tasks", "show device test history" to "device_history", "build help" to "tasks",
            "open device testing" to "android_device", "show checkpoints" to "snapshots",
            "review repair patch" to "review_patch", "open patch review" to "review_patch",
            "find in file" to "find", "find in current file" to "find", "refresh git" to "refresh_git",
            "next editor tab" to "next_tab", "previous editor tab" to "previous_tab",
            "show shortcuts" to "shortcuts", "keyboard shortcuts" to "shortcuts",
            "find foo in current file" to "find_prefill",
            "diagnose last failure" to "diagnosis", "prepare agent diagnosis" to "diagnosis",
            "review lockfile consistency" to "lockfile", "show lockfile consistency" to "lockfile",
            "compare npm dependencies" to "npm_audit", "show npm dependency audit" to "npm_audit",
            "inspect go checksums" to "go_checksums", "show go checksum inventory" to "go_checksums",
            "show project preview" to "preview_panel", "show preview" to "preview_panel", "show terminal" to "review_terminal",
            "close editor tab" to "review_close_tab", "toggle split workspace" to "review_split",
            "build project" to "build", "run tests" to "test")
        accepted.forEach { (spoken, route) ->
            assertEquals(route, VoiceCommandRouter.secondaryWorkbenchRoute(VoiceCommandRouter.parse(spoken)))
        }
        listOf("save file", "create checkpoint", "prepare git commit",
            "create pull request", "start live logcat", "clear codes", "create new file",
            "dictate show tasks").forEach { spoken ->
            assertNull(spoken, VoiceCommandRouter.secondaryWorkbenchRoute(VoiceCommandRouter.parse(spoken)))
        }
    }

    @Test fun secondaryWorkbenchProjectMustBeAnAvailableConfinedAbsolutePath() {
        val root = java.nio.file.Files.createTempDirectory("voice-project-root").toFile()
        val outside = java.nio.file.Files.createTempDirectory("voice-project-outside").toFile()
        try {
            java.io.File(root, "root/project").mkdirs()
            assertEquals("/root/project", VoiceCommandRouter.secondaryWorkbenchProject(root, "/root/project"))
            assertEquals("/", VoiceCommandRouter.secondaryWorkbenchProject(root, "/."))
            assertNull(VoiceCommandRouter.secondaryWorkbenchProject(root, "/root/missing"))
            assertNull(VoiceCommandRouter.secondaryWorkbenchProject(root, "root/project"))
            assertNull(VoiceCommandRouter.secondaryWorkbenchProject(root, "/root/../root/project"))
            java.nio.file.Files.createSymbolicLink(java.io.File(root, "escape").toPath(), outside.toPath())
            assertNull(VoiceCommandRouter.secondaryWorkbenchProject(root, "/escape"))
        } finally { root.deleteRecursively(); outside.deleteRecursively() }
    }

    @Test fun preservesArgumentsAndAllowsLiteralDictation() {
        assertEquals("src/My File.kt", VoiceCommandRouter.argument("Hey Clyde, open file src/My File.kt", VoiceCommandRouter.Action.OPEN_FILE_BY_NAME))
        assertEquals("onCreate()", VoiceCommandRouter.argument("Find onCreate() IN CURRENT FILE", VoiceCommandRouter.Action.FIND_TEXT_IN_FILE))
        assertEquals("A_B", VoiceCommandRouter.argument("search project for A_B", VoiceCommandRouter.Action.SEARCH_PROJECT_FOR))
        assertNull(VoiceCommandRouter.parse("Hey Clyde, dictate build project"))
        assertEquals("build project", VoiceCommandRouter.dictationText("Hey Clyde, dictate build project"))
        assertNull(VoiceCommandRouter.argument("open file " + "a".repeat(513), VoiceCommandRouter.Action.OPEN_FILE_BY_NAME))
    }

    @Test fun wakeMustStartUtteranceAndPreservesCompleteTail() {
        assertEquals("", VoiceCommandRouter.wakeTail("Hey Clyde"))
        assertEquals("open file MainActivity.kt", VoiceCommandRouter.wakeTail("Hey Clyde, open file MainActivity.kt"))
        assertNull(VoiceCommandRouter.wakeTail("I said hey Clyde yesterday"))
        assertNull(VoiceCommandRouter.wakeTail("Hey Clydebot"))
    }
    @Test fun agentNavigationIsExactAndDoesNotRouteMutations() {
        val routes = mapOf("open task board" to "task_board", "show task inbox" to "task_inbox",
            "show provider status" to "provider_status", "open failover rehearsal" to "failover_simulation",
            "open agent center" to "agent_center")
        val handoffs = dev.clydevibe.ui.ExternalLaunchReview.VoiceHandoffs()
        routes.forEach { (phrase, route) ->
            val action = VoiceCommandRouter.parse("Hey Clyde, $phrase")
            assertEquals(route, VoiceCommandRouter.agentNavigationRoute(action))
            assertNull(VoiceCommandRouter.ideRoute(action))
            val token = handoffs.issue(route, 100)
            org.junit.Assert.assertNotNull(token)
            org.junit.Assert.assertTrue(handoffs.consume(token, route, 101))
            org.junit.Assert.assertFalse(handoffs.consume(token, route, 102))
        }
        for (phrase in listOf("submit task", "prepare task", "override deadline", "refresh provider status",
                "run failover now", "delete task", "dictate open task inbox", "open task inbox and dispatch")) {
            assertNull(VoiceCommandRouter.agentNavigationRoute(VoiceCommandRouter.parse(phrase)))
        }
        val token = handoffs.issue("task_inbox", 100)
        org.junit.Assert.assertFalse(handoffs.consume(token, "new_shell", 101))
    }
}
