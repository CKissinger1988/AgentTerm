# ClydeVibe Linux Desktop (LXQt)

ClydeVibe can run an LXQt desktop inside the app's Ubuntu/PRoot environment. The desktop is a separate workspace from the normal terminal and agent sessions; starting or stopping LXQt does not replace those sessions.

## First launch

1. Complete the Ubuntu environment setup.
2. Open **Linux desktop** from the main menu (or say **Hey Clyde, open Linux desktop**).
3. Choose **Install** to install LXQt, TigerVNC, noVNC, SSH, and FreeRDP packages inside Ubuntu.
4. Choose **Check** to verify the installed binaries, noVNC viewer, and connection launchers.
5. Choose **Start** to launch the supervised desktop session.

The first package installation requires a network connection and can take several minutes. Re-running Install is safe; the package helper is idempotent.

## Display and input

- On a phone, ClydeVibe uses a compact 1280×720 virtual desktop.
- On wide displays such as Samsung DeX, the virtual desktop uses the available display dimensions, bounded to a supported range.
- noVNC scales the remote desktop into the Android view. Keyboard and mouse input are forwarded by the VNC client.
- On DeX and other wide layouts, ClydeVibe requests a bounded live framebuffer resize when the desktop window size changes. The LXQt session, TigerVNC server and terminal/agent sessions stay running. Phone layouts keep the compact 1280×720 framebuffer and continue using viewer scaling.
- If the live resize cannot be confirmed, the viewer keeps scaling the current framebuffer. Restarting the desktop remains available as a fallback.

## Network and process safety

- TigerVNC listens on loopback only.
- noVNC/websockify listens on 127.0.0.1:6080 only and serves the viewer locally inside ClydeVibe.
- VNC authentication is disabled because the VNC socket is loopback-only; do not change the bind address to a LAN or public interface.
- The desktop supervisor verifies the X display, LXQt session, and noVNC HTTP viewer before reporting readiness.
- Stop terminates the supervised VNC server, LXQt process group, and websockify proxy. A failed startup reports a specific dependency or readiness error.
- SSH and RDP connection details are entered when connecting; ClydeVibe does not save remote passwords in desktop profiles.

## Troubleshooting

1. Run **Check** and install any missing components.
2. If Start reports an X display timeout, stop any previous desktop session and retry.
3. If the viewer loads but shows a blank screen, check that the LXQt session stayed running and inspect the desktop log.
4. If SSH/RDP fails, verify the remote host, port, network reachability, and remote authentication separately from the local desktop.

The CI suite installs the actual LXQt packages in an Ubuntu chroot, starts the real TigerVNC/LXQt/noVNC stack, verifies the viewer endpoint, and checks that desktop processes stop cleanly. Physical Galaxy/DeX validation remains a separate release-acceptance check.

The LXQt supervisor waits until `setsid` establishes a dedicated process group and session before allowing group-wide cleanup. If isolation cannot be verified, startup fails closed and only individually tracked children are stopped; the parent terminal and CI runner are never selected for group cleanup.
