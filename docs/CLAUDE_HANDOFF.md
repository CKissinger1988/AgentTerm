# Claude interim handoff

Append-only log kept by Claude while it works on ClydeVibe alongside Codex. Codex: read this when you resume, and
move anything still relevant into `docs/CODEX_HANDOFF.md`. Nothing here is marked done unless it was verified, and the
evidence is stated.

## How to use the signing status check

Actions -> **Signing status** -> *Run workflow*. It reports, for the persistent test-signing set and the stable
release-signing set: which secrets are present, whether the keystore opens, whether the alias exists, whether the key
password loads the key (the same operation Gradle performs), and the certificate SHA-256 and expiry. It prints no
password, key or keystore. Read the result in the run's annotations. Verified locally against throwaway PKCS12 and JKS
keystores with correct, missing and wrong passwords, and a check that no password appears in the output.

## Session log

### Session 1 (starting commit 93149025, PR #466 merge)

Verified facts
- CI on `main` was green at the start. 0 of the 4 test-signing secrets other than `CLYDEVIBE_TEST_KEYSTORE_BASE64`
  existed by name. `CLYDEVIBE_TEST_KEYSTORE_PASSWORD`, `CLYDEVIBE_TEST_KEY_ALIAS` and `CLYDEVIBE_TEST_KEY_PASSWORD` were
  absent from the repository secret list.
- `android-ci.yml` treats that as a warning, not a failure: the run reports green, builds with an ephemeral debug key,
  and skips "Publish signed ClydeVibe Alpha update". A green CI run therefore does NOT prove persistent test signing works.
- The stable release secrets (`CLYDEVIBE_KEYSTORE_BASE64`, `_KEYSTORE_PASSWORD`, `_KEY_ALIAS`, `_KEY_PASSWORD`) exist by name.
  Their values are unverified until the Signing status workflow has run.
- Repository text has no legacy AgentTerm branding. The historical `v0.1.0-debug` release still carries
  `AgentTerm-debug*.apk` assets.

Added
- `.github/workflows/signing-status.yml` (this log's section above).

Blockers (owner action)
- Add the three missing test-signing secrets with the values that belong to the existing test keystore. They cannot be derived.

Remaining roadmap work is tracked in `docs/DEVELOPMENT_EXPANSION_ROADMAP.md` and `docs/CODEX_HANDOFF.md`.
