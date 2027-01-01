package dev.clydevibe.voice

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.clydevibe.MainActivity
import dev.clydevibe.ui.KeyboardShortcutBindings
import dev.clydevibe.ui.ExternalLaunchReview
import dev.clydevibe.env.AgentProfileStore
import dev.clydevibe.env.AppEnv
import dev.clydevibe.env.SessionKind
import dev.clydevibe.env.SessionLaunchAuthority
import dev.clydevibe.obd.CalibrationWorkbenchActivity
import dev.clydevibe.obd.ObdWorkbenchActivity
import dev.clydevibe.ui.DatabaseWorkbenchActivity
import dev.clydevibe.ui.ApiWorkbenchActivity
import dev.clydevibe.ui.EnvironmentWorkbenchActivity
import dev.clydevibe.ui.LinuxDesktopActivity
import dev.clydevibe.ui.ProjectIdeActivity

/** Navigation-only coverage for secondary workbenches. No commands, requests or writes are run. */
internal class WorkbenchWakeNavigation(private val activity: Activity, private val project: (() -> String)? = null) {
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val tail = VoiceCommandRouter.wakeTail(intent?.getStringExtra(HeyClydeWakeService.EXTRA_UTTERANCE).orEmpty()) ?: return
            if (!HeyClydeWakeService.claim(activity, intent)) return
            val action = VoiceCommandRouter.parse(tail)
            if (action == VoiceCommandRouter.Action.STOP_LISTENING) {
                activity.startService(Intent(activity, HeyClydeWakeService::class.java).setAction(HeyClydeWakeService.ACTION_STOP))
                return
            }
            // Resolve the actual project, not an arbitrary fallback when an explicit project disappeared.
            val path = runCatching {
                val requested = if (project != null) project.invoke()
                    else AgentProfileStore(activity).active()?.projectPath?.takeIf { it.isNotBlank() } ?: "/root"
                VoiceCommandRouter.secondaryWorkbenchProject(AppEnv(activity).rootfs, requested)
            }.getOrNull()
            val ideRoute = VoiceCommandRouter.secondaryWorkbenchRoute(action)
            if (ideRoute == "shortcuts") {
                try {
                    showReadOnlyShortcuts()
                } catch (_: Exception) {
                    Toast.makeText(activity, "Could not show keyboard shortcuts.", Toast.LENGTH_LONG).show()
                } finally {
                    if (HeyClydeWakeService.isEnabled(activity))
                        runCatching { activity.startService(Intent(activity, HeyClydeWakeService::class.java).setAction(HeyClydeWakeService.ACTION_RESUME)) }
                }
                return
            }
            // IDE/API/DB treat '/' as their default /root, so never silently redirect an explicit rootfs project.
            val projectPath = path?.takeUnless { it == "/" }
            fun ide(): Intent? = projectPath?.let {
                Intent(activity, ProjectIdeActivity::class.java).putExtra(ProjectIdeActivity.EXTRA_PROJECT, it).apply {
                    if (ideRoute != null) putExtra(ProjectIdeActivity.EXTRA_VOICE_ACTION, ideRoute)
                        .putExtra(ProjectIdeActivity.EXTRA_VOICE_TEXT, tail)
                }
            }
            val agentRoute = VoiceCommandRouter.agentNavigationRoute(action)
            val target = if (agentRoute != null) {
                Intent(activity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(ExternalLaunchReview.EXTRA_VOICE_ACTION, agentRoute)
                    .putExtra(ExternalLaunchReview.EXTRA_INTERNAL_VOICE_TOKEN,
                        ExternalLaunchReview.voiceHandoffs.issue(agentRoute, android.os.SystemClock.elapsedRealtime()))
            } else when (action) {
                VoiceCommandRouter.Action.OPEN_IDE -> ide()
                VoiceCommandRouter.Action.OPEN_ENVIRONMENT_WORKBENCH -> path?.let { Intent(activity, EnvironmentWorkbenchActivity::class.java).putExtra(EnvironmentWorkbenchActivity.EXTRA_PROJECT, it) }
                VoiceCommandRouter.Action.OPEN_API_WORKBENCH -> projectPath?.let { Intent(activity, ApiWorkbenchActivity::class.java).putExtra(ApiWorkbenchActivity.EXTRA_PROJECT, it) }
                VoiceCommandRouter.Action.OPEN_DATABASE_WORKBENCH -> projectPath?.let { Intent(activity, DatabaseWorkbenchActivity::class.java).putExtra(DatabaseWorkbenchActivity.EXTRA_PROJECT, it) }
                VoiceCommandRouter.Action.OPEN_LINUX_DESKTOP -> Intent(activity, LinuxDesktopActivity::class.java)
                VoiceCommandRouter.Action.OPEN_OBD -> Intent(activity, ObdWorkbenchActivity::class.java)
                VoiceCommandRouter.Action.OPEN_CALIBRATION -> Intent(activity, CalibrationWorkbenchActivity::class.java)
                VoiceCommandRouter.Action.NEW_SHELL -> path?.let { session(SessionKind.SHELL, it) }
                VoiceCommandRouter.Action.NEW_CODEX -> path?.let { session(SessionKind.CODEX, it) }
                VoiceCommandRouter.Action.NEW_CLAUDE -> path?.let { session(SessionKind.CLAUDE, it) }
                VoiceCommandRouter.Action.NEW_GROK -> path?.let { session(SessionKind.GROK, it) }
                VoiceCommandRouter.Action.NEW_FREEBUFF -> path?.let { session(SessionKind.FREEBUFF, it) }
                VoiceCommandRouter.Action.NEW_OPENCODE -> path?.let { session(SessionKind.OPENCODE, it) }
                else -> if (ideRoute != null) ide() else null
            }
            try {
                if (target == null) Toast.makeText(activity, if (path == null || path == "/") "Choose an available project directory for this action."
                    else "Say Hey Clyde followed by a navigation command, or open the IDE for coding actions.", Toast.LENGTH_LONG).show()
                else if (target.component?.className == activity.javaClass.name) {
                    Toast.makeText(activity, "This workbench is already open.", Toast.LENGTH_SHORT).show()
                } else activity.startActivity(target)
            } catch (_: Exception) {
                Toast.makeText(activity, "Could not open that workbench.", Toast.LENGTH_LONG).show()
            } finally {
                if (HeyClydeWakeService.isEnabled(activity))
                    runCatching { activity.startService(Intent(activity, HeyClydeWakeService::class.java).setAction(HeyClydeWakeService.ACTION_RESUME)) }
            }
        }
    }

    private fun showReadOnlyShortcuts() {
        val preferences = activity.getSharedPreferences("keyboard_shortcuts", Context.MODE_PRIVATE)
        val bindings = KeyboardShortcutBindings.load { action -> preferences.getString(action.name, null) }
        val message = buildString {
            appendLine("Ctrl + 1–9     Switch to session")
            KeyboardShortcutBindings.Action.values().forEach { action ->
                appendLine(action.label.padEnd(28) + " " + bindings.getValue(action).display())
            }
            append("Shortcut changes stay in Settings.")
        }
        AlertDialog.Builder(activity)
            .setTitle("Hardware keyboard shortcuts")
            .setMessage(message)
            .setPositiveButton("Got it", null)
            .show()
    }

    private fun session(kind: SessionKind, path: String): Intent = SessionLaunchAuthority.authorize(
        Intent(activity, MainActivity::class.java), kind, path,
    )

    fun resume() {
        if (registered) return
        HeyClydeWakeService.register(activity, receiver)
        registered = true
    }

    fun pause() {
        if (!registered) return
        registered = false
        runCatching { activity.unregisterReceiver(receiver) }
    }
}
