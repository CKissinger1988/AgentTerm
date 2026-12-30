package dev.clydevibe.ui

import java.security.MessageDigest

/** Pure reminder policy shared by alarm scheduling and notification delivery. */
internal object WorkflowReminderPolicy {
    const val CHANNEL_ID = "workflow_review_reminders"
    private const val CATCH_UP_DELAY_MS = 1_000L
    private const val MAX_PROJECT_PATH = 4096

    data class Due(val projectPath: String, val recipeId: String, val recipeName: String, val dueAt: Long)

    enum class AlarmMode { INEXACT, EXACT }

    /** Exact alarms are used only when the user opted in and Android allows exact alarms. */
    fun alarmMode(exactRequested: Boolean, exactAllowed: Boolean): AlarmMode =
        if (exactRequested && exactAllowed) AlarmMode.EXACT else AlarmMode.INEXACT

    /** Wake-up at the stored due time, or a short catch-up after boot/recovery. */
    fun alarmTime(trigger: WorkflowReviewTrigger.Trigger?, now: Long): Long? {
        if (trigger?.kind != WorkflowReviewTrigger.Kind.SCHEDULED) return null
        val dueAt = trigger.dueAt ?: return null
        if (now <= 0 || dueAt <= 0) return null
        if (dueAt > now) return dueAt
        if (now > Long.MAX_VALUE - CATCH_UP_DELAY_MS) return null
        return now + CATCH_UP_DELAY_MS
    }

    /** Revalidates stored state when an alarm or boot resync fires; stale alarms produce nothing. */
    fun dueReminder(projectPath: String, recipe: WorkflowRecipe.Recipe, now: Long): Due? {
        if (now <= 0 || !safeProject(projectPath)) return null
        val trigger = recipe.trigger ?: return null
        if (trigger.kind != WorkflowReviewTrigger.Kind.SCHEDULED) return null
        val dueAt = trigger.dueAt ?: return null
        if (dueAt <= 0 || now < dueAt) return null
        return Due(projectPath, recipe.id, recipe.name, dueAt)
    }

    fun isCurrentScheduledTrigger(trigger: WorkflowReviewTrigger.Trigger?, expectedDueAt: Long): Boolean =
        expectedDueAt > 0 && trigger?.kind == WorkflowReviewTrigger.Kind.SCHEDULED && trigger.dueAt == expectedDueAt

    fun summaryText(due: Due): String =
        "Review workflow \"${due.recipeName}\". No task was started. Open ClydeVibe to review, edit or dismiss this reminder."

    fun notificationId(projectPath: String, recipeId: String): Int {
        val digest = digest(projectPath, recipeId)
        val value = ((digest[0].toInt() and 0xff) shl 24) or
            ((digest[1].toInt() and 0xff) shl 16) or
            ((digest[2].toInt() and 0xff) shl 8) or
            (digest[3].toInt() and 0xff)
        return (value and 0x7fffffff).let { if (it == 0 || it == 47) it + 100 else it }
    }

    /** Full-length identity for internal alarm/dismiss intents; avoids hash collisions. */
    fun requestKey(projectPath: String, recipeId: String): String =
        digest(projectPath, recipeId).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun digest(projectPath: String, recipeId: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("$projectPath\u0000$recipeId".toByteArray(Charsets.UTF_8))

    private fun safeProject(path: String): Boolean =
        path.isNotBlank() && path.length <= MAX_PROJECT_PATH && '\u0000' !in path
}
