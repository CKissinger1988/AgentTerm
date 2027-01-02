package dev.clydevibe.term

import dev.clydevibe.env.SessionKind
import org.junit.Test
import org.junit.Before
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.ExpectedException
import kotlin.result.let

/**
 * JUnit4 tests for HandoffRehearsalPolicy.kt.
 * Covers draft lifecycle, separation labeling, expiration, invalid input rejection,
 * bounds, codec round trip, and no-mutation guarantees.
 */
class HandoffRehearsalPolicyTest {

    @get:Rule
    var exc: ExpectedException = ExpectedException.none()

    private var validRev: String = ""
    private var nowMs: Long = 0L

    @Before
    fun setUp() {
      // Build a valid lineage revision ID: profile:pid:revisionMs
      nowMs = System.currentTimeMillis()
      validRev = "profile:testpro:${nowMs}"
    }

    // ------------------------------------------------------------------
    // createDraft: valid/invalid paths
    // ------------------------------------------------------------------

    @Test
    fun `createDraft with valid inputs succeeds`() {
      val draft = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "rehearsal context summary"
      )
      assertNotNull("createDraft should return a draft for valid inputs", draft)
      assertEquals("revisionId should be validated", validRev, draft.revisionId)
      assertEquals(SessionKind.OPENCODE, draft.sourceKind)
      assertEquals(SessionKind.CLAUDE, draft.destKind)
      assertEquals(DraftState.DRAFT, draft.state)
    }

    @Test
    fun `createDraft with invalid lineage returns null`() {
      val result = HandoffRehearsalPolicy.createDraft(
        revisionId = "not-a-valid-lineage",
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "summary"
      )
      assertNull("createDraft must fail closed on invalid lineage", result)
    }

    @Test
    fun `createDraft with non-agent sourceKind returns null`() {
      val result = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.SHELL,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "summary"
      )
      assertNull("createDraft must fail closed on non-agent sourceKind", result)
    }

    @Test
    fun `createDraft with non-agent destKind returns null`() {
      val result = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.SHELL,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "summary"
      )
      assertNull("createDraft must fail closed on non-agent destKind", result)
    }

    @Test
    fun `createDraft with createdAtMs <= 0 returns null`() {
      val result = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = 0L,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "summary"
      )
      assertNull("createDraft must fail closed on createdAtMs <= 0", result)
    }

    @Test
    fun `createDraft with expiresAtMs <= 0 returns null`() {
      val result = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = 0L,
        contextSummary = "summary"
      )
      assertNull("createDraft must fail closed on expiresAtMs <= 0", result)
    }

    @Test
    fun `createDraft with createdAtMs > expiresAtMs returns null`() {
      val result = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs + 1000L,
        expiresAtMs = nowMs,
        contextSummary = "summary"
      )
      assertNull("createDraft must fail closed when createdAtMs > expiresAtMs", result)
    }

    @Test
    fun `createDraft with oversized contextSummary returns null`() {
      val longSummary = "x" * (HandoffRehearsalPolicy.CONTEXT_SUMMARY_MAX_BYTES + 1)
      val result = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = longSummary
      )
      assertNull("createDraft must fail closed on oversized summary", result)
    }

    @Test
    fun `createDraft with path in contextSummary returns null`() {
      val result = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "/path/to/some/file.kt"
      )
      assertNull("createDraft must fail closed on path in summary", result)
    }

    @Test
    fun `createDraft with credential-like text in summary returns null`() {
      val result = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "my password is secret123"
      )
      assertNull("createDraft must fail closed on credential-like text", result)
    }

    // ------------------------------------------------------------------
    // reviewDraft
    // ------------------------------------------------------------------

    @Test
    fun `reviewDraft produces outcome with separation statement`() {
      val draft = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "rehearsal context"
      )!!
      val outcome = HandoffRehearsalPolicy.reviewDraft(draft)
      assertNotNull("reviewReport should be non-null", outcome.reviewReport)
      assertTrue("separationStatement should contain explicit separation notice",
        outcome.separationStatement.contains("REHEARSAL SEPARATION"))
      assertTrue("separationStatement should say rehearsal output is not original task progress",
        outcome.separationStatement.contains("not original task progress"))
    }

    // ------------------------------------------------------------------
    // discardDraft
    // ------------------------------------------------------------------

    @Test
    fun `discardDraft changes state to DISCARDED`() {
      val draft = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "summary"
      )!!
      val discarded = HandoffRehearsalPolicy.discardDraft(draft)
      assertEquals("state should be DISCARDED after discardDraft", DraftState.DISCARDED, discarded.state)
    }

    // ------------------------------------------------------------------
    // isExpired
    // ------------------------------------------------------------------

    @Test
    fun `isExpired returns true after expiresAtMs`() {
      val draft = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs - 1000L, // already expired
        contextSummary = "summary"
      )!!
      assertTrue("isExpired should return true when now > expiresAtMs", HandoffRehearsalPolicy.isExpired(draft))
    }

    @Test
    fun `isExpired returns false before expiresAtMs`() {
      val futureMs = nowMs + 86400000L
      val draft = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = futureMs,
        contextSummary = "summary"
      )!!
      assertFalse("isExpired should return false when now < expiresAtMs", HandoffRehearsalPolicy.isExpired(draft))
    }

    // ------------------------------------------------------------------
    // encode / decode round trip
    // ------------------------------------------------------------------

    @Test
    fun `encodeDraft and decodeDraft round trip preserves all fields`() {
      val draft = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.GROK,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "rehearsal context data"
      )!!
      val encoded = HandoffRehearsalPolicy.encodeDraft(draft)
      assertFalse("encoded string should be non-empty", encoded.isBlank())
      val decoded = HandoffRehearsalPolicy.decodeDraft(encoded)
      assertNotNull("decodeDraft should return a draft", decoded)
      assertEquals("revisionId should round-trip", draft.revisionId, decoded.revisionId)
      assertEquals("sourceKind should round-trip", draft.sourceKind, decoded.sourceKind)
      assertEquals("destKind should round-trip", draft.destKind, decoded.destKind)
      assertEquals("createdAtMs should round-trip", draft.createdAtMs, decoded.createdAtMs)
      assertEquals("expiresAtMs should round-trip", draft.expiresAtMs, decoded.expiresAtMs)
      assertEquals("state should round-trip", draft.state, decoded.state)
      assertEquals("contextSummary should round-trip", draft.contextSummary, decoded.contextSummary)
    }

    @Test
    fun `decodeDraft with invalid lineage returns null`() {
      val bad = "invalid-rev\tOPENCODE\tCLAUDE\t${nowMs}\t${nowMs + 86400000}\tDRAFT\tsummary"
      val result = HandoffRehearsalPolicy.decodeDraft(bad)
      assertNull("decodeDraft must fail closed on invalid lineage", result)
    }

    @Test
    fun `decodeDraft with non-agent kind returns null`() {
      val bad = "${validRev}\tSHELL\tCLAUDE\t${nowMs}\t${nowMs + 86400000}\tDRAFT\tsummary"
      val result = HandoffRehearsalPolicy.decodeDraft(bad)
      assertNull("decodeDraft must fail closed on non-agent kind", result)
    }

    @Test
    fun `decodeDraft with oversized summary throws`() {
      val longSummary = "x" * (HandoffRehearsalPolicy.CONTEXT_SUMMARY_MAX_BYTES + 1)
      val encoded = "${validRev}\tOPENCODE\tCLAUDE\t${nowMs}\t${nowMs + 86400000}\tDRAFT\t$longSummary"
      val result = HandoffRehearsalPolicy.decodeDraft(encoded)
      assertNull("decodeDraft must fail closed on oversized summary", result)
    }

    @Test
    fun `decodeDraft with path in summary throws`() {
      val encoded = "${validRev}\tOPENCODE\tCLAUDE\t${nowMs}\t${nowMs + 86400000}\tDRAFT\t/path/to/file"
      val result = HandoffRehearsalPolicy.decodeDraft(encoded)
      assertNull("decodeDraft must fail closed on path in summary", result)
    }

    @Test
    fun `decodeDraft malformed field count returns null`() {
      val bad = "a\tb\tc\td\te\tf" + // only 6 fields
        "\tmore"
      val result = HandoffRehearsalPolicy.decodeDraft(bad)
      assertNull("decodeDraft must fail closed on malformed field count", result)
    }

    // ------------------------------------------------------------------
    // no-mutation guarantee: original draft unchanged after encode/decode
    // ------------------------------------------------------------------

    @Test
    fun `original draft unchanged after encode/decode round trip`() {
      val original = HandoffRehearsalPolicy.createDraft(
        revisionId = validRev,
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "preserve me"
      )!!
      val idBefore = original.revisionId
      val kindSrcBefore = original.sourceKind
      val kindDstBefore = original.destKind
      val tsCreatedBefore = original.createdAtMs
      val tsExpiresBefore = original.expiresAtMs
      val summaryBefore = original.contextSummary
      val stateBefore = original.state

      // Round trip should not mutate the original
      val encoded = HandoffRehearsalPolicy.encodeDraft(original)
      val decoded = HandoffRehearsalPolicy.decodeDraft(encoded)!!

      assertEquals("revisionId must not change", idBefore, decoded.revisionId)
      assertEquals("sourceKind must not change", kindSrcBefore, decoded.sourceKind)
      assertEquals("destKind must not change", kindDstBefore, decoded.destKind)
      assertEquals("createdAtMs must not change", tsCreatedBefore, decoded.createdAtMs)
      assertEquals("expiresAtMs must not change", tsExpiresBefore, decoded.expiresAtMs)
      assertEquals("contextSummary must not change", summaryBefore, decoded.contextSummary)
      assertEquals("state must not change", stateBefore, decoded.state)
    }

    // ------------------------------------------------------------------
    // encode fails closed on invalid draft
    // ------------------------------------------------------------------

    @Test
    fun `encodeDraft returns empty string on invalid draft`() {
      // Draft with invalid (non-lineage) revisionId
      val invalidDraft = object : RehearsalDraft(
        revisionId = "bad-lineage",
        sourceKind = SessionKind.OPENCODE,
        destKind = SessionKind.CLAUDE,
        createdAtMs = nowMs,
        expiresAtMs = nowMs + 86400000L,
        contextSummary = "summary"
      )
      val encoded = HandoffRehearsalPolicy.encodeDraft(invalidDraft)
      assertTrue("encodeDraft should return empty on invalid draft", encoded.isBlank())
    }
}