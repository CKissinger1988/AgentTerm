# Terminal bookmarks and transcript export

ClydeVibe keeps terminal scrollback in the live PTY session. This feature adds metadata-only bookmarks and a user-directed text export without replacing the terminal or agent process.

## Bookmarks
- Save a short label for the top line currently visible in the terminal viewport.
- Up to 50 bookmarks are retained per session; labels are trimmed, limited to 80 characters, and reject control characters.
- Bookmark metadata is saved with the existing session launch profile. Terminal output, shell history, environment variables, and credentials are not included.
- Each bookmark records the original session identity and a monotonic line serial from the terminal ring buffer.
- Navigation works only while the original session's line remains in scrollback. A bookmark from a restarted session or an expired ring-buffer line is clearly marked unavailable; it never silently jumps to an unrelated line.
- Full-screen alternate-screen terminal applications disable bookmark creation because their display is not the normal scrollback buffer.

## Transcript export
- Save the active terminal's retained scrollback through Android's document picker as a plain-text file.
- Export is bounded to 5,000 lines and 1,000,000 characters. When the retained scrollback exceeds 1,000,000 characters, the export keeps the newest characters.
- Export happens only after the user chooses a destination. No output is uploaded or sent automatically.
- Existing copy/share controls remain available.

## Session recovery boundary
Bookmarks and other safe session metadata can be restored after Android process recreation. The underlying PTY process and its scrollback are not restored; bookmarks from the prior process are therefore marked unavailable rather than misdirected.

## Workspace manager

Open Terminal workspaces in Settings or Agent Operations. Groups show attached terminal and pending recovery counts. Create a group, rename a custom group (including pending launch metadata), switch to an attached terminal, move selected attached sessions, or remove an empty custom group. Default and Remote cannot be renamed or removed. Moving or renaming groups does not restart PTYs, erase bookmarks, or replay remote commands.

## Reviewed agent handoffs

[Agent Operations](../README.md#agent-handoffs-in-alpha) can start a new CLI in the source workspace and launch directory with a reviewed task title and note. It leaves the source process open. No terminal transcript, shell history or command is sent. Review workspace changes and stop conflicting work before continuing.
