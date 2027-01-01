# Android signing and release safeguards

See [Android CI](workflows/android-ci.yml) for the signing conditions. Keep the app Alpha until stable signing and owner-run acceptance are complete.

## Repository secret names

**Test/Alpha Signing**:
- `CLYDEVIBE_TEST_KEYSTORE_BASE64` - Base64-encoded keystore
- `CLYDEVIBE_TEST_KEYSTORE_PASSWORD` - Keystore password
- `CLYDEVIBE_TEST_KEY_ALIAS` - Key alias
- `CLYDEVIBE_TEST_KEY_PASSWORD` - Key password

**Release Signing** (for stable releases via workflow_dispatch):
- `CLYDEVIBE_KEYSTORE_BASE64` - Base64-encoded keystore
- `CLYDEVIBE_KEYSTORE_PASSWORD` - Keystore password
- `CLYDEVIBE_KEY_ALIAS` - Key alias
- `CLYDEVIBE_KEY_PASSWORD` - Key password

## Handling and verification

Configure each set of four values in GitHub Actions secrets. Keep keystores, encoded data and passwords out of Git, logs, screenshots and handoff documents. Base64 encoding does not protect a key. Keep separate protected backups and verify the signing certificate before updating an existing installation.

Pull requests targeting main and pushes to main or fix branches run Android CI. A test-signed push to main or a fix branch can publish an Alpha prerelease. For review branches use manual dispatch with `publish_stable=false` or a pull request. Without test signing credentials the workflow can build a temporary debug-signed Alpha. Update compatibility is unverified.

Stable publication requires an explicitly authorized manual run on main with `publish_stable=true` and valid release signing credentials. Do not trigger it during a temporary agent handoff.
