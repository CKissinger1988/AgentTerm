package dev.clydevibe.ui

import java.util.UUID

/** An immutable foreground-only sequence; commands are never serialized. */
internal data class RemoteTaskSequence private constructor(
    val id: String,
    val profile: RemoteSshProfile,
    val commands: List<String>,
    val index: Int,
    val requiredProjectBinding: String? = null,
    val requiredProfileBinding: String? = null,
) {
    val command: String get() = commands[index]
    val step: Int get() = index + 1
    val total: Int get() = commands.size

    fun next(outcome: RemoteTaskHistory.Outcome): RemoteTaskSequence? =
        if (outcome == RemoteTaskHistory.Outcome.SUCCESS && step < total) copy(index = index + 1) else null

    fun bindTo(projectBinding: String, profileBinding: String): RemoteTaskSequence =
        copy(requiredProjectBinding = projectBinding, requiredProfileBinding = profileBinding)

    companion object {
        fun review(profile: RemoteSshProfile, input: String): RemoteTaskSequence? {
            if (input.length > 8192) return null
            val commands = input.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (commands.size !in 2..5 || commands.any { runCatching { profile.nativeTaskCommand(it) }.isFailure }) return null
            return RemoteTaskSequence(UUID.randomUUID().toString(), profile, commands, 0)
        }
    }
}
