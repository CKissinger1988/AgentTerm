#!/usr/bin/env python3
"""Bounded localhost-only RFB ExtendedDesktopSize capability probe for CI."""

from __future__ import annotations

import argparse
import socket
import struct
import subprocess
import sys
import time

HOST = "127.0.0.1"
PORT = 5901
TIMEOUT_SECONDS = 3.0
EXTENDED_DESKTOP_SIZE_ENCODING = -308
DESKTOP_SIZE_ENCODING = -223
MAX_SCREENS = 16
MAX_RAW_RECT_BYTES = 1024 * 1024


class ProbeUnavailable(Exception):
    pass


def set_remaining_timeout(sock: socket.socket, deadline: float) -> None:
    remaining = deadline - time.monotonic()
    if remaining <= 0:
        raise ProbeUnavailable("RFB resize probe timed out")
    sock.settimeout(remaining)


def read_exact(sock: socket.socket, count: int, deadline: float) -> bytes:
    if count < 0 or count > 1024 * 1024:
        raise ProbeUnavailable("response exceeded the probe limit")
    parts = bytearray()
    while len(parts) < count:
        set_remaining_timeout(sock, deadline)
        try:
            chunk = sock.recv(count - len(parts))
        except TimeoutError as exc:
            raise ProbeUnavailable("RFB resize probe timed out") from exc
        if not chunk:
            raise ProbeUnavailable("server closed the connection")
        parts.extend(chunk)
    return bytes(parts)


def send_all(sock: socket.socket, payload: bytes, deadline: float) -> None:
    set_remaining_timeout(sock, deadline)
    try:
        sock.sendall(payload)
    except TimeoutError as exc:
        raise ProbeUnavailable("RFB resize probe timed out") from exc


def read_framebuffer_update(
    sock: socket.socket,
    deadline: float,
    pixel_bytes: int,
    bounds: tuple[int, int],
) -> tuple[int, int, int, int, list[tuple[int, int, int, int, int, int]]] | None:
    """Read one bounded update; consume only negotiated raw and ExtendedDesktopSize rects."""
    message_type = read_exact(sock, 1, deadline)[0]
    if message_type != 0:  # FramebufferUpdate only; other messages are inconclusive.
        raise ProbeUnavailable("server returned an unrelated RFB message")
    _padding, rectangle_count = struct.unpack("!BH", read_exact(sock, 3, deadline))
    if rectangle_count > 32:
        raise ProbeUnavailable("server update exceeded the rectangle limit")
    found = None
    for _ in range(rectangle_count):
        x, y, rect_width, rect_height, encoding = struct.unpack("!HHHHi", read_exact(sock, 12, deadline))
        if encoding == DESKTOP_SIZE_ENCODING:
            raise ProbeUnavailable("server returned basic DesktopSize only")
        if encoding == 0:  # Raw, explicitly included in SetEncodings.
            framebuffer_width, framebuffer_height = bounds
            if x + rect_width > framebuffer_width or y + rect_height > framebuffer_height:
                raise ProbeUnavailable("raw rectangle exceeded framebuffer bounds")
            byte_count = rect_width * rect_height * pixel_bytes
            if byte_count > MAX_RAW_RECT_BYTES:
                raise ProbeUnavailable("raw rectangle exceeded the pixel-data limit")
            read_exact(sock, byte_count, deadline)
            continue
        if encoding != EXTENDED_DESKTOP_SIZE_ENCODING:
            # Do not attempt to skip any unnegotiated pixel or pseudo-encoding payload.
            raise ProbeUnavailable("server returned an unrelated framebuffer encoding")
        reason, result = x, y
        # Protocol fields are: reason in x, result in y, framebuffer dimensions
        # in w/h, then an 8-bit screen count and three pad bytes.
        screen_count = read_exact(sock, 1, deadline)[0]
        read_exact(sock, 3, deadline)
        if screen_count < 1 or screen_count > MAX_SCREENS:
            raise ProbeUnavailable("server screen count exceeded the probe limit")
        screens = read_exact(sock, screen_count * 16, deadline)
        screen_specs = []
        seen_ids = set()
        for offset in range(0, len(screens), 16):
            screen_id, sx, sy, sw, sh, flags = struct.unpack("!IHHHHI", screens[offset:offset + 16])
            if screen_id in seen_ids:
                raise ProbeUnavailable("ExtendedDesktopSize screen IDs were duplicated")
            seen_ids.add(screen_id)
            if sw == 0 or sh == 0 or sx + sw > rect_width or sy + sh > rect_height:
                raise ProbeUnavailable("ExtendedDesktopSize screen bounds were malformed")
            screen_specs.append((screen_id, sx, sy, sw, sh, flags))
        current = (reason, result, rect_width, rect_height, screen_specs)
        if found is not None:
            raise ProbeUnavailable("server sent multiple ExtendedDesktopSize rectangles")
        found = current
    return found


def send_resize_request(
    sock: socket.socket, width: int, height: int, deadline: float | None = None,
) -> tuple[int, int]:
    """Negotiate RFB 3.8 and require an exact successful ExtendedDesktopSize ack."""
    if deadline is None:
        deadline = time.monotonic() + TIMEOUT_SECONDS
    version = read_exact(sock, 12, deadline)
    if version != b"RFB 003.008\n":
        raise ProbeUnavailable("server does not offer the supported RFB 3.8 protocol")
    send_all(sock, b"RFB 003.008\n", deadline)

    security_count = read_exact(sock, 1, deadline)[0]
    if security_count == 0:
        reason_length = struct.unpack("!I", read_exact(sock, 4, deadline))[0]
        reason = read_exact(sock, min(reason_length, 4096), deadline).decode("utf-8", "replace")
        raise ProbeUnavailable("RFB server rejected security negotiation: " + reason[:200])
    security_types = read_exact(sock, security_count, deadline)
    if 1 not in security_types:
        raise ProbeUnavailable("localhost RFB server does not offer the configured None security type")
    send_all(sock, b"\x01", deadline)
    if struct.unpack("!I", read_exact(sock, 4, deadline))[0] != 0:
        raise ProbeUnavailable("RFB security handshake failed")
    send_all(sock, b"\x01", deadline)  # shared desktop

    server_init = read_exact(sock, 24, deadline)
    initial_width, initial_height = struct.unpack("!HH", server_init[:4])
    pixel_format = server_init[4:20]
    bits_per_pixel, depth, _big_endian, _true_color = struct.unpack("!BBBB", pixel_format[:4])
    if bits_per_pixel not in (8, 16, 32) or depth < 1 or depth > bits_per_pixel:
        raise ProbeUnavailable("server announced an unsupported pixel format")
    pixel_bytes = bits_per_pixel // 8
    name_length = struct.unpack("!I", server_init[20:24])[0]
    if name_length > 4096:
        raise ProbeUnavailable("server name exceeded the probe limit")
    read_exact(sock, name_length, deadline)

    # ExtendedDesktopSize (-308) is required for a result-bearing SetDesktopSize
    # acknowledgement. Basic DesktopSize (-223) alone is deliberately rejected.
    send_all(sock, struct.pack("!BBHii", 2, 0, 2, EXTENDED_DESKTOP_SIZE_ENCODING, 0), deadline)
    send_all(sock, struct.pack("!BBHHHH", 3, 0, 0, 0, 1, 1), deadline)
    initial = read_framebuffer_update(sock, deadline, pixel_bytes, (initial_width, initial_height))
    if initial is None or initial[0:4] != (0, 0, initial_width, initial_height):
        raise ProbeUnavailable("server did not provide a valid initial ExtendedDesktopSize update")
    initial_screens = initial[4]
    if len(initial_screens) != 1:
        raise ProbeUnavailable("multi-screen layouts are not probed")
    screen_id, screen_x, screen_y, screen_width, screen_height, screen_flags = initial_screens[0]
    if (screen_x, screen_y, screen_width, screen_height) != (0, 0, initial_width, initial_height):
        raise ProbeUnavailable("initial screen does not match the full framebuffer")

    # SetDesktopSize is an 8-byte header followed by one 16-byte screen record.
    header = struct.pack("!BBHHBB", 251, 0, width, height, 1, 0)
    screen = struct.pack("!IHHHHI", screen_id, 0, 0, width, height, screen_flags)
    send_all(sock, header + screen, deadline)
    send_all(sock, struct.pack("!BBHHHH", 3, 0, 0, 0, 1, 1), deadline)
    ack = read_framebuffer_update(sock, deadline, pixel_bytes, (width, height))
    if ack is None:
        raise ProbeUnavailable("server did not acknowledge ExtendedDesktopSize")
    reason, result, ack_width, ack_height, ack_screens = ack
    if reason != 1:
        raise ProbeUnavailable("server returned a non-client-request resize response")
    if result != 0:
        raise ProbeUnavailable(f"server rejected SetDesktopSize with result {result}")
    if (ack_width, ack_height) != (width, height):
        raise ProbeUnavailable("server acknowledged different framebuffer dimensions")
    if len(ack_screens) != 1 or ack_screens[0][0] != screen_id:
        raise ProbeUnavailable("server changed the single-screen identity during resize")
    return ack_width, ack_height


def x_display_size() -> tuple[int, int] | None:
    try:
        result = subprocess.run(
            ["xdpyinfo", "-display", ":1"], capture_output=True, text=True,
            timeout=TIMEOUT_SECONDS, check=False,
        )
    except (OSError, subprocess.TimeoutExpired):
        return None
    if result.returncode != 0:
        return None
    for line in result.stdout.splitlines():
        if line.strip().startswith("dimensions:"):
            value = line.split(":", 1)[1].strip().split()[0]
            try:
                w, h = value.split("x", 1)
                return int(w), int(h)
            except (ValueError, TypeError):
                return None
    return None


def probe(width: int, height: int, host: str = HOST, port: int = PORT) -> tuple[str, str]:
    """Return supported|unsupported|inconclusive; CLI target remains localhost-only."""
    before = x_display_size()
    if before is None:
        return "inconclusive", "could not read X display :1 dimensions"
    if before == (width, height):
        return "inconclusive", "requested dimensions already match the X display"
    deadline = time.monotonic() + TIMEOUT_SECONDS
    try:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            return "inconclusive", "RFB resize probe timed out before connection"
        with socket.create_connection((host, port), timeout=remaining) as sock:
            acknowledged = send_resize_request(sock, width, height, deadline)
    except (OSError, ProbeUnavailable, struct.error) as exc:
        return "inconclusive", str(exc)[:240]
    if acknowledged != (width, height):
        return "unsupported", "server did not acknowledge the requested ExtendedDesktopSize"
    after = x_display_size()
    if after != (width, height):
        return "unsupported", "RFB acknowledged resize but xdpyinfo did not report the requested dimensions"
    return "supported", f"RFB and xdpyinfo confirmed {width}x{height}"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--width", type=int, default=1300)
    parser.add_argument("--height", type=int, default=760)
    args = parser.parse_args()
    if not (1024 <= args.width <= 2560 and 720 <= args.height <= 1440):
        print("VNC_RESIZE_INCONCLUSIVE: requested size is outside 1024..2560 x 720..1440", flush=True)
        return 0
    status, detail = probe(args.width, args.height)
    print(f"VNC_RESIZE_{status.upper()}: {detail}", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
