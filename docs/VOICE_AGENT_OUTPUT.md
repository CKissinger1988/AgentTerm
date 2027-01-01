# Spoken agent output

The Agent Operations Center exposes an explicit **Speak recent output** action for a running OpenCode, Codex, Claude Code, Grok, or Freebuff CLI session.

- Speech is user-triggered; agent output is never read aloud automatically.
- The summary uses at most the latest 10 non-empty terminal lines and 1,000 characters.
- Common bearer credentials, named API/access/refresh tokens, OpenAI/GitHub-style tokens, and PEM private-key blocks are redacted before text-to-speech.
- The feature uses Android's configured text-to-speech engine through VoiceFeedback.
- This is a short recent-output summary, not continuous audio streaming or a guarantee that arbitrary secrets in terminal output can all be recognized.
