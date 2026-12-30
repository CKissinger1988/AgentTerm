package dev.clydevibe.voice

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.clydevibe.MainActivity
import dev.clydevibe.env.AgentProfileStore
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
            val path = runCatching { project?.invoke() ?: AgentProfileStore(activity).active()?.projectPath }.getOrNull() ?: "/root"
            val target = when (action) {
                VoiceCommandRouter.Action.OPEN_IDE -> Intent(activity, ProjectIdeActivity::class.java).putExtra(ProjectIdeActivity.EXTRA_PROJECT, path)
                VoiceCommandRouter.Action.OPEN_ANDROID_DEVICE -> Intent(activity, ProjectIdeActivity::class.java)
                    .putExtra(ProjectIdeActivity.EXTRA_PROJECT, path).putExtra(ProjectIdeActivity.EXTRA_VOICE_ACTION, "android_device")
                VoiceCommandRouter.Action.OPEN_ENVIRONMENT_WORKBENCH -> Intent(activity, EnvironmentWorkbenchActivity::class.java)
                    .putExtra(EnvironmentWorkbenchActivity.EXTRA_PROJECT, path)
                VoiceCommandRouter.Action.OPEN_API_WORKBENCH -> Intent(activity, ApiWorkbenchActivity::class.java).putExtra(ApiWorkbenchActivity.EXTRA_PROJECT, path)
                VoiceCommandRouter.Action.OPEN_DATABASE_WORKBENCH -> Intent(activity, DatabaseWorkbenchActivity::class.java)
                    .putExtra(DatabaseWorkbenchActivity.EXTRA_PROJECT, path)
                VoiceCommandRouter.Action.OPEN_LINUX_DESKTOP -> Intent(activity, LinuxDesktopActivity::class.java)
                VoiceCommandRouter.Action.OPEN_OBD -> Intent(activity, ObdWorkbenchActivity::class.java)
                VoiceCommandRouter.Action.OPEN_CALIBRATION -> Intent(activity, CalibrationWorkbenchActivity::class.java)
                VoiceCommandRouter.Action.OPEN_AGENT_CENTER -> Intent(activity, MainActivity::class.java)
                    .putExtra(ProjectIdeActivity.EXTRA_OPEN_COMMAND_CENTER, true)
                VoiceCommandRouter.Action.NEW_SHELL -> session(SessionKind.SHELL)
                VoiceCommandRouter.Action.NEW_CODEX -> session(SessionKind.CODEX)
                VoiceCommandRouter.Action.NEW_CLAUDE -> session(SessionKind.CLAUDE)
                VoiceCommandRouter.Action.NEW_OPENCODE -> session(SessionKind.OPENCODE)
                else -> null
            }
            try {
                if (target == null) Toast.makeText(activity, "Say Hey Clyde followed by a navigation command, or open the IDE for coding actions.", Toast.LENGTH_LONG).show()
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

    private fun session(kind: SessionKind): Intent = SessionLaunchAuthority.authorize(
        Intent(activity, MainActivity::class.java), kind,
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
