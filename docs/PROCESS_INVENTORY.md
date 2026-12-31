# Ubuntu process inventory

The Environment & Toolchains workbench can inspect the selected Ubuntu/PRoot environment with a read-only process snapshot.

- Shows PID, parent PID, process state, elapsed time, CPU/memory percentages, stable process start time, command name, and arguments.
- Sorts by CPU use and limits the view to the first 60 processes plus the header.
- Captures at most 32,000 characters in the Android UI and redacts common credential/token/password patterns before display.
- The separate, explicitly confirmed graceful-stop action rechecks PID, stable start time, command name and arguments before sending SIGTERM. Protected system/runtime names and rows without a start identity are not offered. It does not force-kill; refresh to verify exit. The checks reduce but cannot eliminate the narrow PID reuse race between inspection and signalling. Use owning terminal/session controls where possible.
- If `ps` is unavailable, the workbench reports that procps is missing rather than failing silently.

The inventory is a point-in-time snapshot, not a continuously running monitor.
