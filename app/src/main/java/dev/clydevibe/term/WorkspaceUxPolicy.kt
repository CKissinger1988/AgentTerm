package dev.clydevibe.term

/**
 * Cross-phase Progressive workspace UX policy.
 *
 * Required for all provider, task and automation phases. Organizes capabilities into a small
 * number of clear destinations (Work, Agents, Activity), uses progressive disclosure so advanced
 * features are revealed only from relevant task or workspace context, and keeps consistent names
 * and state labels across phone and DeX.
 *
 * Pure metadata policy: no Android UI dependencies, no file writes, no session or provider
 * invocation. Fail-closed on invalid input.
 */
internal object WorkspaceUxPolicy {

    /** The three primary user-facing destinations. */
    enum class Destination(val label: String, val description: String) {
        WORK("Work", "Projects and tasks — inbox, preparation, acceptance, artifacts"),
        AGENTS("Agents", "Providers and sessions — provider status, task board, handoffs"),
        ACTIVITY("Activity", "Handoffs, results and history — journal, checkpoints, recovery");
    }

    /** State labels used consistently across phone and DeX. */
    enum class TaskStateLabel(val label: String, val primaryAction: String) {
        SUGGESTED("Suggested", "Review"),
        RUNNING("Running", "Open session"),
        BLOCKED("Blocked", "Resolve blocker"),
        AWAITING_OWNER("Awaiting owner", "Review"),
        NEEDS_REVIEW("Needs review", "Review"),
        COMPLETE("Complete", "View");
    }

    /** Advanced capability groups revealed progressively from task/workspace context only. */
    enum class AdvancedCapability(val label: String, val revealFrom: Destination) {
        FAILOVER_RULES("Failover rules", Destination.AGENTS),
        MODEL_PREFERENCES("Model preferences", Destination.AGENTS),
        SCHEDULES("Schedules", Destination.WORK),
        CHANGE_BUDGETS("Change budgets", Destination.WORK),
        DEPENDENCY_GRAPHS("Dependency graphs", Destination.WORK),
        PORTABILITY_CONTROLS("Portability controls", Destination.ACTIVITY);
    }

    /** Whether an advanced capability should be revealed from the given destination context. */
    fun shouldReveal(capability: AdvancedCapability, from: Destination): Boolean =
        capability.revealFrom == from

    /** Returns the primary action label for a task state. */
    fun primaryActionFor(state: TaskStateLabel): String = state.primaryAction

    /** Bounded set of default destinations, never more than three. */
    val defaultDestinations: List<Destination> = listOf(Destination.WORK, Destination.AGENTS, Destination.ACTIVITY)

    /** Validates that a destination is one of the three primary destinations. */
    fun isValidDestination(destination: Destination): Boolean =
        destination in defaultDestinations
}

/**
 * Result of a progressive disclosure check. Indicates whether an advanced capability
 * should be shown and the reason if it should not.
 */
data class DisclosureResult(
    val revealed: Boolean,
    val reason: String? = null,   // null when revealed; non-null reason when hidden
    val capability: String? = null
)

/**
 * Progressive disclosure policy for advanced capabilities.
 *
 * Advanced features (failover rules, model preferences, schedules, change budgets,
 * dependency graphs, portability controls) are revealed only from the relevant
 * task or workspace context. Defaults hide all advanced capabilities.
 */
internal object ProgressiveDisclosure {

    private val hiddenByDefault = setOf(
        WorkspaceUxPolicy.AdvancedCapability.FAILOVER_RULES,
        WorkspaceUxPolicy.AdvancedCapability.MODEL_PREFERENCES,
        WorkspaceUxPolicy.AdvancedCapability.SCHEDULES,
        WorkspaceUxPolicy.AdvancedCapability.CHANGE_BUDGETS,
        WorkspaceUxPolicy.AdvancedCapability.DEPENDENCY_GRAPHS,
        WorkspaceUxPolicy.AdvancedCapability.PORTABILITY_CONTROLS
    )

    /** Check whether [capability] should be revealed from [destination] context.
     *  Returns revealed=true only when the capability belongs to the destination
     *  and has been explicitly enabled by the owner.
     */
    fun check(capability: WorkspaceUxPolicy.AdvancedCapability,
              destination: WorkspaceUxPolicy.Destination,
              ownerEnabled: Boolean = false): DisclosureResult {
        if (!WorkspaceUxPolicy.shouldReveal(capability, destination)) {
            return DisclosureResult(
                revealed = false,
                reason = "Capability ${capability.label} is only available from ${destination.label} context",
                capability = capability.label
            )
        }
        if (!ownerEnabled) {
            return DisclosureResult(
                revealed = false,
                reason = "Advanced capability ${capability.label} requires owner enablement",
                capability = capability.label
            )
        }
        return DisclosureResult(revealed = true, capability = capability.label)
    }

    /** Returns all capabilities hidden by default, for progressive disclosure setup. */
    val defaultHidden: Set<WorkspaceUxPolicy.AdvancedCapability> = hiddenByDefault
}

/**
 * First-run guidance and contextual help policy.
 *
 * Provides one next action for setup, dispatch, review or recovery without blocking
 * existing projects or terminal sessions. Guidance can be dismissed and restored from Help.
 */
internal object FirstRunGuidance {

    data class GuidanceEntry(
        val key: String,            // bounded identifier, max 64 chars
        val title: String,          // plain language, max 128 chars
        val action: String,         // one primary action, max 64 chars
        val destination: WorkspaceUxPolicy.Destination,
        val dismissible: Boolean = true
    )

    private val MAX_KEY_CHARS = 64
    private val MAX_TITLE_CHARS = 128
    private val MAX_ACTION_CHARS = 64

    /** Default guidance entries shown on first run. Not blocking. */
    val defaultEntries: List<GuidanceEntry> = listOf(
        GuidanceEntry(
            key = "setup_profile",
            title = "Set up your agent profile",
            action = "Open provider setup",
            destination = WorkspaceUxPolicy.Destination.AGENTS
        ),
        GuidanceEntry(
            key = "create_task",
            title = "Create your first task",
            action = "Open task inbox",
            destination = WorkspaceUxPolicy.Destination.WORK
        ),
        GuidanceEntry(
            key = "review_handoff",
            title = "Review recent handoffs",
            action = "Open activity timeline",
            destination = WorkspaceUxPolicy.Destination.ACTIVITY
        )
    )

    fun validateKey(key: String): Boolean =
        key.isNotBlank() && key.length <= MAX_KEY_CHARS && key.all { it.isLetterOrDigit() || it == '_' }

    fun validateTitle(title: String): Boolean =
        title.isNotBlank() && title.length <= MAX_TITLE_CHARS

    fun validateAction(action: String): Boolean =
        action.isNotBlank() && action.length <= MAX_ACTION_CHARS
}
