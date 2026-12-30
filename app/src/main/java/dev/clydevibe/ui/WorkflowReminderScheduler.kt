package dev.clydevibe.ui

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import dev.clydevibe.R

/**
 * Schedules review-only alarms. Exact timing is optional and falls back to inexact alarms when
 * Android denies access. Every delivery re-reads persisted recipe state, so removed, changed or
 * acknowledged reminders cannot produce a notification.
 */
internal object WorkflowReminderScheduler {
    const val ACTION_DUE = "dev.clydevibe.workflow.REMINDER_DUE"
    const val ACTION_DISMISS = "dev.clydevibe.workflow.REMINDER_DISMISS"
    const val EXTRA_PROJECT = "dev.clydevibe.workflow.PROJECT"
    const val EXTRA_RECIPE = "dev.clydevibe.workflow.RECIPE"
    const val EXTRA_DUE_AT = "dev.clydevibe.workflow.DUE_AT"

    private const val URI_SCHEME = "clydevibe-workflow"
    private const val URI_HOST = "reminder"

    fun rescheduleProject(
        context: Context,
        projectPath: String,
        before: List<WorkflowRecipe.Recipe>,
        after: List<WorkflowRecipe.Recipe>,
    ) {
        before.forEach { previous ->
            val current = after.firstOrNull { it.id == previous.id }
            val unchangedSchedule = current?.trigger?.kind == WorkflowReviewTrigger.Kind.SCHEDULED &&
                current.trigger?.dueAt != null && current.trigger?.dueAt == previous.trigger?.dueAt
            if (!unchangedSchedule) {
                cancelAlarm(context, projectPath, previous.id)
                cancelNotification(context, projectPath, previous.id)
            } else if (current?.name != previous.name) {
                cancelNotification(context, projectPath, previous.id)
            }
        }
        after.forEach { recipe -> schedule(context, projectPath, recipe) }
    }

    fun syncProject(context: Context, projectPath: String, recipes: List<WorkflowRecipe.Recipe>) {
        rescheduleProject(context, projectPath, emptyList(), recipes)
    }

    /** Restores pending one-shot alarms after reboot, package replacement or clock changes. */
    fun syncAll(context: Context) {
        WorkflowRecipeStore.readAll(context).forEach { (projectPath, recipes) ->
            syncProject(context, projectPath, recipes)
        }
    }

    fun schedule(context: Context, projectPath: String, recipe: WorkflowRecipe.Recipe) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = alarmPendingIntent(context, projectPath, recipe.id) ?: return
        val at = WorkflowReminderPolicy.alarmTime(recipe.trigger, System.currentTimeMillis())
        if (at == null) {
            runCatching { alarmManager.cancel(pendingIntent) }
            return
        }
        val exact = WorkflowReminderPolicy.alarmMode(
            WorkflowReminderSettings.exactRequested(context),
            exactAlarmAllowed(context),
        ) == WorkflowReminderPolicy.AlarmMode.EXACT
        if (exact) {
            val exactSet = runCatching {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent)
            }.isSuccess
            if (exactSet) return
        }
        runCatching { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent) }
    }

    /** True when the platform supports exact alarms and the user has granted any required access. */
    fun exactAlarmAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    fun deliverDue(context: Context, projectPath: String, recipeId: String) {
        val recipe = WorkflowRecipeStore.read(context, projectPath).firstOrNull { it.id == recipeId } ?: return
        val now = System.currentTimeMillis()
        val due = WorkflowReminderPolicy.dueReminder(projectPath, recipe, now)
        if (due == null) {
            // A clock change can move a scheduled reminder into the future; arm it again.
            if (recipe.trigger?.kind == WorkflowReviewTrigger.Kind.SCHEDULED && (recipe.trigger?.dueAt ?: 0) > now) {
                schedule(context, projectPath, recipe)
            }
            return
        }
        postNotification(context, due)
    }

    fun dismiss(context: Context, projectPath: String, recipeId: String, expectedDueAt: Long) {
        val before = WorkflowRecipeStore.read(context, projectPath)
        val recipe = before.firstOrNull { it.id == recipeId } ?: return
        if (!WorkflowReminderPolicy.isCurrentScheduledTrigger(recipe.trigger, expectedDueAt)) return
        val after = before.map { if (it.id == recipeId) it.copy(trigger = null) else it }
        WorkflowRecipeStore.write(context, projectPath, after)
        rescheduleProject(context, projectPath, before, after)
        cancelNotification(context, projectPath, recipeId)
    }

    fun cancelNotification(context: Context, projectPath: String, recipeId: String) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(WorkflowReminderPolicy.notificationId(projectPath, recipeId))
        }
    }

    private fun cancelAlarm(context: Context, projectPath: String, recipeId: String) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = alarmPendingIntent(context, projectPath, recipeId) ?: return
        runCatching { alarmManager.cancel(pendingIntent) }
    }

    private fun alarmPendingIntent(context: Context, projectPath: String, recipeId: String): PendingIntent? {
        val data = Uri.Builder().scheme(URI_SCHEME).authority(URI_HOST)
            .appendPath("due").appendPath(key(projectPath, recipeId)).build()
        val intent = Intent(context, WorkflowReminderReceiver::class.java)
            .setAction(ACTION_DUE).setData(data)
            .putExtra(EXTRA_PROJECT, projectPath).putExtra(EXTRA_RECIPE, recipeId)
        return PendingIntent.getBroadcast(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun dismissPendingIntent(context: Context, due: WorkflowReminderPolicy.Due): PendingIntent {
        val data = Uri.Builder().scheme(URI_SCHEME).authority(URI_HOST)
            .appendPath("dismiss").appendPath(key(due.projectPath, due.recipeId))
            .appendPath(due.dueAt.toString()).build()
        val intent = Intent(context, WorkflowReminderReceiver::class.java)
            .setAction(ACTION_DISMISS).setData(data)
            .putExtra(EXTRA_PROJECT, due.projectPath).putExtra(EXTRA_RECIPE, due.recipeId)
            .putExtra(EXTRA_DUE_AT, due.dueAt)
        return PendingIntent.getBroadcast(
            context, WorkflowReminderPolicy.notificationId(due.projectPath, due.recipeId), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun postNotification(context: Context, due: WorkflowReminderPolicy.Due) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                WorkflowReminderPolicy.CHANNEL_ID,
                "Workflow review reminders",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "One-shot notifications when a saved workflow review is due. No task starts automatically."
            },
        )
        val id = WorkflowReminderPolicy.notificationId(due.projectPath, due.recipeId)
        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, ProjectIdeActivity::class.java)
                .putExtra(ProjectIdeActivity.EXTRA_PROJECT, due.projectPath)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = WorkflowReminderPolicy.summaryText(due)
        val notification = Notification.Builder(context, WorkflowReminderPolicy.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_term)
            .setContentTitle("Workflow review due")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setWhen(due.dueAt)
            .setShowWhen(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_term),
                    "Dismiss reminder",
                    dismissPendingIntent(context, due),
                ).build(),
            )
            .build()
        runCatching { manager.notify(id, notification) }
    }

    private fun key(projectPath: String, recipeId: String): String =
        WorkflowReminderPolicy.requestKey(projectPath, recipeId)
}

/** Persists the opt-in exact-alarm preference separately from project recipe records. */
internal object WorkflowReminderSettings {
    private const val PREFS = "workflow_reminder_settings"
    private const val EXACT_KEY = "exact_alarm_requested"

    fun exactRequested(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(EXACT_KEY, false)

    fun setExactRequested(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(EXACT_KEY, enabled).apply()
    }
}
