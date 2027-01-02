package dev.clydevibe.ui

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Handles only internal alarm/dismiss actions; user text and task commands are never accepted. */
class WorkflowReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val project = intent.getStringExtra(WorkflowReminderScheduler.EXTRA_PROJECT) ?: return
        val recipe = intent.getStringExtra(WorkflowReminderScheduler.EXTRA_RECIPE) ?: return
        runCatching {
            when (intent.action) {
                WorkflowReminderScheduler.ACTION_DUE ->
                    WorkflowReminderScheduler.deliverDue(appContext, project, recipe)
                WorkflowReminderScheduler.ACTION_DISMISS -> {
                    val dueAt = intent.getLongExtra(WorkflowReminderScheduler.EXTRA_DUE_AT, Long.MIN_VALUE)
                    if (dueAt != Long.MIN_VALUE) WorkflowReminderScheduler.dismiss(appContext, project, recipe, dueAt)
                }
            }
        }
    }
}

/** System-only lifecycle receiver that restores pending reminder alarms. It never runs tasks. */
class WorkflowReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            )
        ) return
        runCatching { WorkflowReminderScheduler.syncAll(context.applicationContext) }
        runCatching { TaskRepeatScheduler.deliver(context.applicationContext) }
    }
}
