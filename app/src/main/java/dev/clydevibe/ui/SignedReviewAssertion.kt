package dev.clydevibe.ui

/** A detached signer assertion about the exact reviewed subject; never an approval to execute. */
internal object SignedReviewAssertion {
    enum class Verdict { APPROVE, CHANGES_REQUESTED, INCONCLUSIVE }

    fun repair(identity: TaskReproductionPolicy.RepairIdentity, verdict: Verdict): String {
        require(TaskReproductionPolicy.restoreRepairIdentity(identity.head, identity.digest) == identity)
        return "ClydeVibe-review-v1\nkind=repair\nhead=${identity.head}\npatch-sha256=${identity.digest}\nverdict=${verdict.name}\n"
    }

    fun diagnosis(identity: DiagnosisPeerReview.Identity, verdict: Verdict): String {
        require(identity.task in WorkflowRecipe.allowed && identity.startedAt > 0 && identity.digest.matches(Regex("[0-9a-f]{64}")))
        return "ClydeVibe-review-v1\nkind=diagnosis\ntask=${identity.task}\nstarted-at=${identity.startedAt}\nexit-code=${identity.exitCode}\nprompt-sha256=${identity.digest}\nverdict=${verdict.name}\n"
    }

    fun verify(statement: String, publicKey: String, fingerprint: String, signature: String): Boolean =
        RemoteSignedArtifact.verify(statement.toByteArray(Charsets.UTF_8), publicKey, fingerprint, signature)
}
