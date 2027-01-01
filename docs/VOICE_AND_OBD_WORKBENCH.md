# ClydeVibe voice and vehicle workbenches

## Hey Clyde voice control

The Android RecognizerIntent integration is push-to-talk dictation, not a wake-word engine and not a Google Assistant replacement. A true "Hey Clyde" experience requires a separately enabled on-device wake-word detector or a continuously running speech recognizer. It must be opt-in, disclose microphone use, expose a persistent foreground notification and immediate mute/stop control, and stop when disabled. Google speech services may provide command recognition after activation, but availability and offline behavior depend on the device's selected recognition provider.

Voice commands are routed through an allow-listed intent layer. The opt-in "Hey Clyde" foreground service uses Android's speech-recognition provider and keeps a persistent microphone notification with stop control. This is an app-local wake phrase, not Google Assistant's system wake word: Android does not provide a supported API for third-party apps to register "Hey Clyde" as a Google Assistant hotword. "Hey Google, open ClydeVibe" can launch the app, after which the app-local listener can hear "Hey Clyde" while enabled.

The IDE voice command set includes opening the command palette, project files, quick open, project search, current-file find, saving the current file, building, testing, switching Git/task/preview panels, opening the terminal dock, toggling the DeX split workspace, refreshing Git changes, and opening a named project file or searching for spoken text. Terminal and workbench session commands can open a new OpenCode, Codex, Claude, Grok, Freebuff, or shell session, including `new grok`, `new grok session`, `open grok`, `new freebuff`, `new freebuff session`, and `open freebuff`. Build/test use the IDE task runner and retain its unsaved-edit guard; opening a file retains the unsaved-change decision. Save writes the current editor buffer, as requested. Shell commands, arbitrary agent prompts, Git mutations, package installation, clearing vehicle DTCs, and ECU programming are not inferred from arbitrary speech and require explicit review/confirmation. Voice recognition must never turn arbitrary spoken text into an automatically executed shell command.

## OBD-II workbench

The app already supports USB serial, Bluetooth SPP, and supported BLE UART adapters through ExternalDeviceManager and its loopback-only TCP bridge. The OBD workbench reuses this transport and speaks ELM327-compatible serial commands.

The initial implementation supports:
- ELM adapter initialization and protocol auto-detection.
- Adapter-reported identity/description (`ATI` / `AT@1`) and detected ELM protocol (`ATDP` / `ATDPN`) are shown after connection. These strings are explicitly treated as adapter-reported and unverified; they do not prove adapter authenticity or identify the vehicle ECU.
- Standard Mode 01 supported-PID bitmap discovery across PID pages 00 through C0.
- Standard Mode 01 live-data decoders for engine load, coolant temperature, short/long fuel trims for banks 1 and 2, fuel pressure, intake manifold pressure, engine speed, vehicle speed, timing advance, intake temperature, mass airflow, throttle position, engine runtime, distance with MIL on, fuel tank level, barometric pressure, control-module voltage, ambient temperature, oil temperature, and engine fuel rate. Live reads and CSV logging first discover supported PID pages and query only supported sensors.
- Mode 02 freeze-frame reads for the implemented sensor catalogue when the ECU exposes a snapshot.
- Mode 09 PID 02 VIN extraction and Mode 01 PID 01 MIL/stored-code reporting with named spark-ignition and compression-ignition monitor readiness states.
- Mode 03 stored, Mode 07 pending, and Mode 0A permanent generic trouble-code reads.
- Standard Mode 04 clear/reset request behind an explicit confirmation.
- Periodic live-data recording with CSV export through Android's share sheet. Previously exported recordings can be imported from device storage and replayed offline at their recorded sample intervals; replay uses the recorded sensor labels/values and offers a chart-sensor selector, defaulting to engine speed when present and otherwise the first sensor column. The separate live-monitor control continuously refreshes only ECU-advertised sensor PIDs and plots up to 90 recent samples for engine RPM when available, otherwise the first supported decoded sensor. Live monitoring and CSV logging are mutually exclusive so they do not compete for the serial adapter.
- Voice intents for VIN, readiness, live data, supported-PID discovery, freeze-frame data, stored/pending/permanent codes, clear confirmation, and starting/stopping a data log and starting/stopping the live sensor monitor.

The generic ELM channel is not a universal ECU programming interface. Tuning/flashing requires a vehicle-specific ECU/TCU profile, supported adapter/interface, protocol and security implementation, verified calibration definitions, original readback/backup, stable external power, interruption recovery, and explicit user confirmation. The platform must not provide emissions-control defeat or safety-system defeat workflows. A future calibration workbench can safely start with file import, metadata, checksum/definition inspection, map visualization, diffs, and export without writing to a vehicle.

## Calibration file workbench

The calibration workbench currently imports ECU/TCU image files through Android's document picker, enforces a 128 MB inspection limit, stores private working copies, computes SHA-256 and header previews, compares original/modified images byte-for-byte, and exports a text report. It is intentionally read-only: no map definitions are guessed, no checksum correction is attempted, and no file is flashed to a vehicle. Map visualization/editing requires trusted definitions for the exact ECU software and calibration strategy.

## Validation and hardware requirements

- Parser unit tests use fixed standard OBD-II response vectors.
- No vehicle or adapter is assumed present in CI.
- Physical adapter compatibility, live data, DTC reads, and clear-request behavior require a stationary vehicle and user-supervised testing.
- Never test ECU programming on a running vehicle or without the correct service information and recovery plan.
