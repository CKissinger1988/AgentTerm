package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/** Owner-authored profile field validation; never stores model values or credentials. */
internal object AgentProfileRules {
    /** Model flags are supported only by CLIs that accept --model; others choose models inside the CLI. */
    fun modelError(kind: SessionKind, model: String): String? {
        val trimmed = model.trim()
        return if (!kind.supportsModelFlag && trimmed.isNotEmpty()) {
            "Leave the model blank for ${kind.displayName}. Choose it inside the CLI."
        } else null
    }
}
