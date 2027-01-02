package dev.clydevibe.ui

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.clydevibe.term.TaskInbox
import dev.clydevibe.term.TaskInboxStore
import dev.clydevibe.term.TaskRepeat
import java.time.ZoneId

/** Advances opted-in completed requests in the background. Never launches an agent. */
internal object TaskRepeatScheduler {
    const val ACTION = "dev.clydevibe.TASK_REPEAT_DUE"

    fun nextDue(entries: List<TaskInbox.Entry>): Long? = entries.mapNotNull { entry ->
        if (entry.state != TaskInbox.State.COMPLETE) return@mapNotNull null
        val interval = entry.repeat ?: return@mapNotNull null
        val start = entry.schedule.earliest ?: return@mapNotNull null
        TaskRepeat.next(start, interval, ZoneId.systemDefault())
    }.minOrNull()

    private fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 29, Intent(context, TaskRepeatReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun sync(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val entries = TaskInboxStore.load(context) ?: return
        val due = if (entries.size >= TaskInbox.MAX_ITEMS) null else nextDue(entries)
        if (due != null && due <= System.currentTimeMillis() &&
            dev.clydevibe.term.TaskRepeat.advance(entries, System.currentTimeMillis(), ZoneId.systemDefault(), true) == entries) {
            manager.cancel(pending(context))
            return
        }
        val intent = pending(context)
        if (due == null) manager.cancel(intent)
        else runCatching {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(due, System.currentTimeMillis()), intent)
        }
    }

    fun deliver(context: Context) {
        TaskInboxStore.advanceRepeats(context, System.currentTimeMillis(), ZoneId.systemDefault(), dueOnly = true)
        sync(context)
    }
}

class TaskRepeatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == TaskRepeatScheduler.ACTION) runCatching { TaskRepeatScheduler.deliver(context.applicationContext) }
    }
}
