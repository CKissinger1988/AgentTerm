package dev.clydevibe.term

import dev.clydevibe.env.SessionKind

/**
 * Pure, local setup guidance from bounded inventory observations only.
 *
 * This does not execute installs, access credentials, probe authentication, or claim that a
 * local command proves sign-in or working provider operation. Unsupported kinds and missing
 * evidence fail closed.
 */
internal object ProviderSetupAssistant {
    enum class SetupState {
        MISSING_COMMAND,
        ARCHITECTURE_MISMATCH,
        VERSION_UNKNOWN,
        PRESENT_UNVERIFIED,
        AUTH_UNVERIFIED,
    }

    data class Step(val title: String, val instruction: String)

    data class Guidance(
        val kind: SessionKind,
        val state: SetupState,
        val diagnostics: List<String>,
        val steps: List<Step>,
    ) {
        init {
            require(kind in supportedKinds) { "Unsupported provider kind" }
            require(diagnostics.isNotEmpty()) { "Diagnostics required" }
            require(steps.isNotEmpty()) { "Steps required" }
            require(diagnostics.all { it.isNotBlank() && it.length <= 240 }) { "Invalid diagnostic" }
            require(steps.all { it.title.isNotBlank() && it.instruction.isNotBlank() }) { "Invalid step" }
            require(steps.all { it.title.length <= 80 && it.instruction.length <= 320 }) { "Step too large" }
        }
    }

    private data class ProviderCopy(
        val displayName: String,
        val installSource: String,
        val signInFlow: String,
    )

    private val supportedKinds = linkedSetOf(
        SessionKind.CODEX,
        SessionKind.CLAUDE,
        SessionKind.OPENCODE,
        SessionKind.GROK,
        SessionKind.FREEBUFF,
    )

    private val copy = mapOf(
        SessionKind.CODEX to ProviderCopy(
            displayName = "Codex",
            installSource = "Install Codex CLI using the provider's official installation instructions for this device.",
            signInFlow = "Sign in with Codex using the provider's own authentication flow in a terminal. ClydeVibe does not handle credentials.",
        ),
        SessionKind.CLAUDE to ProviderCopy(
            displayName = "Claude Code",
            installSource = "Install Claude Code CLI using the provider's official installation instructions for this device.",
            signInFlow = "Sign in with Claude Code using the provider's own authentication flow in a terminal. ClydeVibe does not handle credentials.",
        ),
        SessionKind.OPENCODE to ProviderCopy(
            displayName = "OpenCode",
            installSource = "Install OpenCode using the provider's official installation instructions for this device.",
            signInFlow = "Configure or sign in to OpenCode using the provider's own authentication flow in a terminal. ClydeVibe does not handle credentials.",
        ),
        SessionKind.GROK to ProviderCopy(
            displayName = "Grok",
            installSource = "Install Grok CLI using the provider's official installation instructions for this device.",
            signInFlow = "Sign in with Grok using the provider's own authentication flow in a terminal. ClydeVibe does not handle credentials.",
        ),
        SessionKind.FREEBUFF to ProviderCopy(
            displayName = "FreeBuff",
            installSource = "Install FreeBuff using the provider's official installation instructions for this device.",
            signInFlow = "Sign in with FreeBuff using the provider's own authentication flow in a terminal. ClydeVibe does not handle credentials.",
        ),
    )

    fun supported(kind: SessionKind): Boolean = kind in supportedKinds

    fun guidance(
        kind: SessionKind,
        entry: ProviderLocalStatus.Entry?,
        observations: List<ProviderInventoryHistory.Observation> = emptyList(),
    ): Guidance? {
        if (kind !in supportedKinds || entry == null || entry.kind != kind) return null
        val provider = copy[kind] ?: return null
        val relevantObservations = sanitizeObservations(kind, observations)
        val state = classify(entry)
        val diagnostics = diagnosticsFor(provider, entry, state, relevantObservations)
        val steps = stepsFor(provider, entry, state)
        return runCatching { Guidance(kind, state, diagnostics, steps) }.getOrNull()
    }

    private fun sanitizeObservations(
        kind: SessionKind,
        observations: List<ProviderInventoryHistory.Observation>,
    ): List<ProviderInventoryHistory.Observation> {
        return observations.filter { observation ->
            observation.kind == kind && observation.at > 0
        }.take(ProviderInventoryHistory.LIMIT)
    }

    internal fun classify(entry: ProviderLocalStatus.Entry): SetupState {
        if (!entry.found) return SetupState.MISSING_COMMAND
        if (entry.architecture == ProviderLocalStatus.Architecture.MISMATCH) return SetupState.ARCHITECTURE_MISMATCH
        if (entry.packageVersion.isNullOrBlank()) return SetupState.VERSION_UNKNOWN
        if (entry.architecture == ProviderLocalStatus.Architecture.UNKNOWN ||
            entry.architecture == ProviderLocalStatus.Architecture.LAUNCHER
        ) {
            return SetupState.PRESENT_UNVERIFIED
        }
        return SetupState.AUTH_UNVERIFIED
    }

    private fun diagnosticsFor(
        provider: ProviderCopy,
        entry: ProviderLocalStatus.Entry,
        state: SetupState,
        observations: List<ProviderInventoryHistory.Observation>,
    ): List<String> {
        val items = mutableListOf<String>()
        items += "Local inventory observation only; not proof of sign-in, provider availability, or working operation."
        items += when (state) {
            SetupState.MISSING_COMMAND ->
                "${provider.displayName} command was not found in the local inventory."
            SetupState.ARCHITECTURE_MISMATCH ->
                "${provider.displayName} is present but its native payload architecture does not match this device."
            SetupState.VERSION_UNKNOWN ->
                "${provider.displayName} is present locally, but package version is unknown."
            SetupState.PRESENT_UNVERIFIED ->
                "${provider.displayName} is present locally, but architecture/execution evidence is unverified."
            SetupState.AUTH_UNVERIFIED ->
                "${provider.displayName} is present locally with matching architecture metadata, but authentication is unverified."
        }
        if (entry.found && entry.packageVersion != null) {
            items += "Observed package version metadata: ${entry.packageVersion}. Version metadata is not a health or sign-in check."
        }
        if (observations.isNotEmpty()) {
            val latest = observations.maxByOrNull { it.at }
            if (latest != null) {
                val seen = if (latest.found) "present" else "missing"
                items += "Latest local inventory change observed this provider as $seen. History is local metadata only."
            }
        }
        return items.take(5)
    }

    private fun stepsFor(
        provider: ProviderCopy,
        entry: ProviderLocalStatus.Entry,
        state: SetupState,
    ): List<Step> {
        val steps = mutableListOf<Step>()
        when (state) {
            SetupState.MISSING_COMMAND -> {
                steps += Step("Install provider CLI", provider.installSource)
                steps += Step("Verify local detection", "After installation, refresh local provider inventory in ClydeVibe. Detection does not confirm sign-in.")
                steps += Step("Sign in with provider", provider.signInFlow)
            }
            SetupState.ARCHITECTURE_MISMATCH -> {
                steps += Step("Check device architecture", "Confirm the installed ${provider.displayName} build matches this device architecture before using it.")
                steps += Step("Reinstall compatible build", provider.installSource)
                steps += Step("Sign in with provider", provider.signInFlow)
            }
            SetupState.VERSION_UNKNOWN -> {
                steps += Step("Verify installation", "Confirm ${provider.displayName} is installed from the provider's official source for this device.")
                steps += Step("Refresh local inventory", "Refresh local provider inventory to capture version metadata when available. Missing version is not proof of failure.")
                steps += Step("Sign in with provider", provider.signInFlow)
            }
            SetupState.PRESENT_UNVERIFIED -> {
                steps += Step("Review local evidence", "A local ${provider.displayName} command was observed, but local evidence is not enough to confirm it can run on this device.")
                steps += Step("Verify provider install", "Use the provider's official documentation to confirm the installation is complete for this device.")
                steps += Step("Sign in with provider", provider.signInFlow)
            }
            SetupState.AUTH_UNVERIFIED -> {
                steps += Step("Sign in with provider", provider.signInFlow)
                steps += Step("Confirm outside ClydeVibe", "Use the provider's own interface to confirm sign-in status. ClydeVibe does not read credentials or verify authentication.")
                steps += Step("If issues persist", "Collect actionable diagnostics from the provider's own output and official support docs. Do not share credentials.")
            }
        }
        if (entry.architecture == ProviderLocalStatus.Architecture.LAUNCHER && state != SetupState.MISSING_COMMAND) {
            steps += Step("Launcher note", "A script launcher was detected; native payload presence and execution remain unverified.")
        }
        return steps.take(4)
    }
}
