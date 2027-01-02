package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Schedule policy — manages scheduled work windows for queued tasks.
 *
 * Supports owner-entered one-shot work windows (inclusive start, exclusive end)
 * and deadline instants with explicit UTC offsets. Rules persist and advance
 * completed tasks to fresh queued occurrences while the terminal service runs.
 * Background delivery outside service lifetime and portable repeat rules remain
 * required; this module is purely advisory metadata.
 *
 * Fails closed on invalid input.
 */
internal object SchedulePolicy {

  /** A work window definition. */
  data class WorkWindow(
    val startInstantMs: Long,     // inclusive start time (epoch ms with UTC offset)
    val endInstantMs: Long,       // exclusive end time (epoch ms with UTC offset)
    val dayOfWeek: Int,           // 1=Monday .. 7=Sunday, or 0 for daily
    val description: String?,     // bounded advisory description (<= 128 chars)
    val repeat: RepeatRule?,
  ) {
    init {
      require(startInstantMs > 0L) { "startInstantMs must be positive" }
      require(endInstantMs > startInstantMs) { "endInstantMs must be > startInstantMs" }
      require(dayOfWeek >= 0 && dayOfWeek <= 7) { "dayOfWeek must be 1..7 daily, or 0" }
      require(description == null || description.length <= 128) {
        "description must be <= 128 chars"
      }
    }
  }

  /** Repeat rule for scheduled tasks. */
  enum class RepeatRule {
    NONE,          // one-shot
    DAILY,         // every day
    WEEKLY,        // same day-of-week each week
    MONTHLY,       // same day-of-month each month
  }

  /** Result of evaluating whether a task may start at the given time. */
  data class StartEvaluation(
    val allowed: Boolean,
    val reason: String,
    val nextEligibleAtMs: Long?, // earliest time task may start
  ) {
    init {
      require(reason.isNotBlank()) { "reason must not be blank" }
    }
  }

  /** Evaluate whether a task may start at the given time given its work windows. */
  fun evaluateStart(
    window: WorkWindow?,
    nowMs: Long,
  ): StartEvaluation {
    return if (window == null) StartEvaluation(
      allowed = false,
      reason = "No work window defined for this task; owner must define one.",
      nextEligibleAtMs = null,
    ) else {
      val isWithinWindow = window.startInstantMs <= nowMs && nowMs < window.endInstantMs
      val isRepeating = window.repeat != null

      if (isWithinWindow && isRepeating) {
        StartEvaluation(
          allowed = true,
          reason = "Within scheduled work window.",
          nextEligibleAtMs = null,
        )
      } else if (isWithinWindow && !isRepeating) {
        StartEvaluation(
          allowed = true,
          reason = "Within one-shot work window.",
          nextEligibleAtMs = null,
        )
      } else {
        val next = computeNextRepeatingWindow(window, nowMs)
        StartEvaluation(
          allowed = false,
          reason = "Current time outside scheduled work window. Next eligible at ${next?.toString() ?: "none defined"}.",
          nextEligibleAtMs = next,
        )
      }
    }
  }

  /** Compute the next eligible time for a repeating work window. */
  private fun computeNextRepeatingWindow(
    window: WorkWindow,
    nowMs: Long,
  ): Long? {
    return when {
      window.repeat == RepeatRule.DAILY -> dailyNext(window, nowMs)
      window.repeat == RepeatRule.WEEKLY -> weeklyNext(window, nowMs)
      window.repeat == RepeatRule.MONTHLY -> monthlyNext(window, nowMs)
      else -> null
    }
  }

  private fun dailyNext(window: WorkWindow, nowMs: Long): Long? {
    val calendar = java.util.Calendar.getInstance()
    calendar.timeInMillis = nowMs
    calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
    calendar.set(java.util.Calendar.MINUTE, 0)
    calendar.set(java.util.Calendar.SECOND, 0)
    calendar.set(java.util.Calendar.MILLISECOND, 0)
    val nextDay = calendar.timeInMillis + 24L * 60 * 60 * 1000
    val startMod = window.startInstantMs % (24L * 60 * 60 * 1000)
    val adjustment = (startMod - (nowMs % (24L * 60 * 60 * 1000)) + 24L * 60 * 60 * 1000) % (24L * 60 * 60 * 1000)
    return nextDay + adjustment
  }

  private fun weeklyNext(window: WorkWindow, nowMs: Long): Long? {
    val calendar = java.util.Calendar.getInstance()
    calendar.timeInMillis = nowMs
    calendar.set(java.util.Calendar.DAY_OF_WEEK, window.dayOfWeek)
    calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
    calendar.set(java.util.Calendar.MINUTE, 0)
    calendar.set(java.util.Calendar.SECOND, 0)
    calendar.set(java.util.Calendar.MILLISECOND, 0)
    return calendar.timeInMillis + (7L * 24 * 60 * 60 * 1000 - (nowMs - calendar.timeInMillis))
  }

  private fun monthlyNext(window: WorkWindow, nowMs: Long): Long? {
    // Simplified: next month same day
    return nowMs + (30L * 24 * 60 * 60 * 1000 - (nowMs - (nowMs / (30L * 24 * 60 * 60 * 1000)) * (30L * 24 * 60 * 60 * 1000)))
  }

  /** Check whether a deadline instant has passed. */
  fun isDeadlinePassed(deadlineInstantMs: Long, nowMs: Long): Boolean {
    return nowMs >= deadlineInstantMs
  }

  /** Result of deadline evaluation. */
  data class DeadlineResult(
    val isPassed: Boolean,
    val timeRemainingMs: Long?,
    val message: String,
  )
}