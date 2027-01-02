package dev.clydevibe.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.clydevibe.MainActivity
import dev.clydevibe.R
import dev.clydevibe.env.AppEnv
import dev.clydevibe.env.LinuxWorkingDirectory
import dev.clydevibe.env.SessionKind
import dev.clydevibe.term.AgentBudgetPolicy
import dev.clydevibe.ui.ProjectCommandRunner
import dev.clydevibe.ui.WorkflowChangeBudget
import java.io.File

/** Main-thread coordinator. Read-only samples run outside the agent PTYs, one at a time. */
internal class AgentBudgetMonitor(private val service: TerminalService, private val env: AppEnv) {
    companion object {
        const val REVIEW_ACTION = "dev.clydevibe.REVIEW_AGENT_BUDGET"
        private const val CHANNEL = "agent_change_budget"
        private const val NOTIFICATION = 29
        private const val MAX_AGE = 180_000L
    }

    private val prefs = service.getSharedPreferences("agent_change_budgets", Context.MODE_PRIVATE)
    private val latest = mutableMapOf<AgentBudgetPolicy.Identity, AgentBudgetPolicy.Observation>()
    private val incidents = mutableMapOf<AgentBudgetPolicy.Identity, AgentBudgetPolicy.Observation>()
    private val repositories = mutableMapOf<AgentBudgetPolicy.Identity, String>()
    private val acknowledged = mutableMapOf<AgentBudgetPolicy.Identity, String>()
    private var runner: ProjectCommandRunner? = null
    private var closed = false

    private fun directory(raw: String): String? = runCatching { LinuxWorkingDirectory.resolve(env.rootfs, raw) }.getOrNull()

    private fun identities(): List<AgentBudgetPolicy.Identity> = service.sessions.mapNotNull { session ->
        if (session.kind == SessionKind.SHELL || !session.isRunning || session.userClosed ||
            session.remoteLaunchRequiresReview || session.remoteProfileBinding != null || session.remoteProjectPath != null ||
            session.startedAtMs <= 0) return@mapNotNull null
        val profile = service.stableSessionProfileId(session) ?: return@mapNotNull null
        val dir = directory(session.workingDirectory) ?: return@mapNotNull null
        AgentBudgetPolicy.Identity(profile, session.startedAtMs, dir)
    }

    fun directories(): List<String> = (identities().map { it.directory } +
        prefs.all.keys.mapNotNull(::directory)).distinct().sorted()

    fun config(dir: String): WorkflowChangeBudget.Config? =
        WorkflowChangeBudget.decode(prefs.getString(dir, null))

    fun save(dir: String, config: WorkflowChangeBudget.Config): Boolean {
        if (closed || directory(dir) != dir || !WorkflowChangeBudget.valid(config)) return false
        val ok = prefs.edit().putString(dir, WorkflowChangeBudget.encode(config)).commit()
        if (ok) {
            // Cancel any sample made under the old configuration.
            runner?.close()
            runner = null
            (latest.keys + incidents.keys).filter { it.directory == dir }.forEach { latest.remove(it); incidents.remove(it); acknowledged.remove(it) }
            tick()
        }
        return ok
    }

    fun observations(): List<AgentBudgetPolicy.Observation> =
        (latest + incidents).values.sortedBy { it.identity.directory }

    fun pending(observation: AgentBudgetPolicy.Observation): Boolean =
        AgentBudgetPolicy.needsReview(observation, acknowledged[observation.identity])

    fun acknowledge(observation: AgentBudgetPolicy.Observation, now: Long): Boolean {
        val id = observation.identity
        val token = AgentBudgetPolicy.token(observation) ?: return false
        if (incidents[id] != observation || config(id.directory) != observation.config ||
            now < observation.at) return false
        acknowledged[id] = token
        incidents.remove(id)
        updateNotification()
        return true
    }

    /** Explicitly accept a different repository after the owner reviews the binding change. */
    fun rebind(observation: AgentBudgetPolicy.Observation, now: Long): Boolean {
        val id = observation.identity
        if (id !in identities() || latest[id] != observation || config(id.directory) != observation.config ||
            observation.reasons != listOf("Repository binding changed") ||
            now < observation.at || now - observation.at > MAX_AGE) return false
        repositories.remove(id)
        incidents.remove(id)
        acknowledged.remove(id)
        latest.remove(id)
        runner?.close()
        runner = null
        tick()
        return true
    }

    fun tick() {
        if (closed || runner != null || !env.isInstalled()) return
        val active = identities().toSet()
        latest.keys.retainAll(active)
        incidents.entries.removeAll { it.key !in active && "Repository binding changed" in it.value.reasons }
        repositories.keys.retainAll(active)
        acknowledged.keys.retainAll(active)
        val queue = active.filter { config(it.directory)?.enabled == true }.iterator()
        next(queue)
    }

    private fun next(queue: Iterator<AgentBudgetPolicy.Identity>) {
        if (closed) return
        while (queue.hasNext()) {
            val id = queue.next()
            val config = config(id.directory) ?: continue
            if (!config.enabled || id !in identities()) continue
            val command = "/usr/bin/python3 -I /usr/local/bin/clydevibe-handoff-snapshot --agent-change-budget" +
                config.protectedAreas.joinToString("") { " '$it'" }
            val run = ProjectCommandRunner(env, File(env.rootfs, id.directory.trimStart('/')))
            runner = run
            val output = StringBuilder()
            var overflow = false
            run.run(command, object : ProjectCommandRunner.Listener {
                override fun onOutput(text: String) {
                    if (output.length + text.length > 512) overflow = true else if (!overflow) output.append(text)
                }
                override fun onFinished(exitCode: Int?, error: String?) {
                    if (runner !== run) return
                    runner = null
                    run.close()
                    if (id in identities() && config(id.directory) == config) {
                        val sample = if (exitCode == 0 && error == null && !overflow) AgentBudgetPolicy.parse(output.toString()) else null
                        val expected = repositories[id]
                        if (expected == null && sample != null) repositories[id] = sample.repository
                        val observation = AgentBudgetPolicy.observe(id, config, System.currentTimeMillis(), sample, expected)
                        latest[id] = observation
                        // Keep threshold evidence until reviewed, even if the worktree becomes clean.
                        if (sample != null && pending(observation)) incidents[id] = observation
                    }
                    updateNotification()
                    next(queue)
                }
            })
            return
        }
        updateNotification()
    }

    private fun updateNotification() {
        val manager = service.getSystemService(NotificationManager::class.java) ?: return
        val pending = incidents.values.any { pending(it) }
        runCatching {
            if (!pending) manager.cancel(NOTIFICATION)
            else if (manager.areNotificationsEnabled()) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Agent change budgets",
                    NotificationManager.IMPORTANCE_DEFAULT))
                val open = PendingIntent.getActivity(service, NOTIFICATION, Intent(service, MainActivity::class.java)
                    .setAction(REVIEW_ACTION).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                manager.notify(NOTIFICATION, Notification.Builder(service, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_term).setContentTitle("Agent change budget needs review")
                    .setContentText("Open ClydeVibe to review sampled changes.")
                    .setContentIntent(open).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).build())
            }
        }
    }

    fun close() {
        closed = true
        runner?.close()
        runner = null
        latest.clear()
        incidents.clear()
        repositories.clear()
        acknowledged.clear()
        runCatching { service.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION) }
    }
}
