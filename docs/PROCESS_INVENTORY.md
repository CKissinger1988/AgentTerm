# Ubuntu process inventory

The Environment & Toolchains workbench can inspect the selected Ubuntu/PRoot environment with a read-only process snapshot.

- Shows PID, parent PID, process state, elapsed time, CPU/memory percentages, command name, and arguments.
- Sorts by CPU use and limits the view to the first 59 processes plus the header.
- Captures at most 32,000 characters in the Android UI and redacts common credential/token/password patterns before display.
- Does not signal or terminate processes. Use the owning terminal/session controls to stop a ClydeVibe session; use the Linux CLI for other process management.
- If `ps` is unavailable, the workbench reports that procps is missing rather than failing silently.

The inventory is a point-in-time snapshot, not a continuously running monitor.
