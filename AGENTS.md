# ClydeVibe project instructions

- Treat the entire `docs/DEVELOPMENT_EXPANSION_ROADMAP.md` as required scope. Preserve existing functionality; do not remove, silently defer, or declare unfinished roadmap items complete.
- Prioritize Android ARM64 and Samsung Galaxy/DeX, including external displays, physical keyboard and mouse, and CLI terminal workflows. Keep all builds Alpha until stable signing and owner-run hardware acceptance are completed.
- Use the least costly capable model for suitable implementation, tests, and other bounded work whenever model delegation is available. Keep context and usage lean: assign scoped tasks, avoid duplicate scans and builds, reuse verified evidence, and report concise results. The lead agent must review delegated changes, correct regressions, and verify the integration before merging; lower cost must not mean lower quality.
- Read the latest `docs/CODEX_HANDOFF.md` and check the current repository state before resuming. Keep handoff and roadmap evidence current, test changes, and merge only after CI passes. Never claim physical device, vehicle, or external service verification without actual evidence.
