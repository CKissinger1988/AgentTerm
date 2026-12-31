#!/usr/bin/env python3
"""Fake localhost RFB server tests for the LXQt resize capability probe."""

import importlib.util
import pathlib
import socket
import struct
import threading
import time
import unittest

SOURCE = pathlib.Path(__file__).with_name("probe-vnc-resize.py")
SPEC = importlib.util.spec_from_file_location("probe_vnc_resize", SOURCE)
probe = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(probe)


def read_exact(sock, size):
    data = bytearray()
    while len(data) < size:
        chunk = sock.recv(size - len(data))
        if not chunk:
            raise EOFError("client disconnected")
        data.extend(chunk)
    return bytes(data)


def send_extended_update(client, reason, result, width, height, screen_id=7, flags=5,
                         multi=False, records=None):
    # ExtendedDesktopSize plus a 1x1 Raw pixel, as a real bounded update can contain both.
    if records is None:
        screens = [(screen_id, 0, 0, width, height, flags)]
        if multi:
            screens.append((screen_id + 1, 0, 0, width, height, 0))
        records = [(reason, result, width, height, screens)]
    client.sendall(b"\x00\x00" + struct.pack("!H", len(records) + 1))
    for rec_reason, rec_result, rec_width, rec_height, screens in records:
        client.sendall(struct.pack("!HHHHi", rec_reason, rec_result, rec_width, rec_height, -308))
        client.sendall(bytes([len(screens)]) + b"\x00\x00\x00")
        for sid, sx, sy, sw, sh, sflags in screens:
            client.sendall(struct.pack("!IHHHHI", sid, sx, sy, sw, sh, sflags))
    client.sendall(struct.pack("!HHHHi", 0, 0, 1, 1, 0) + bytes(4))


class FakeRfbServer:
    def __init__(self, response="success"):
        self.response = response
        self.server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.server.bind(("127.0.0.1", 0))
        self.server.listen(1)
        self.port = self.server.getsockname()[1]
        self.error = None
        self.thread = threading.Thread(target=self.run, daemon=True)
        self.thread.start()

    @staticmethod
    def assert_equal(left, right):
        if left != right:
            raise AssertionError(f"{left!r} != {right!r}")

    def run(self):
        try:
            client, _ = self.server.accept()
            with client:
                client.settimeout(1)
                client.sendall(b"RFB 003.008\n")
                self.assert_equal(read_exact(client, 12), b"RFB 003.008\n")
                client.sendall(b"\x01\x01")
                self.assert_equal(read_exact(client, 1), b"\x01")
                client.sendall(struct.pack("!I", 0))
                self.assert_equal(read_exact(client, 1), b"\x01")
                pixel_format = struct.pack("!BBBBHHHBBB3s", 32, 24, 0, 1, 255, 255, 255, 16, 8, 0, bytes(3))
                client.sendall(struct.pack("!HH", 1280, 720) + pixel_format + struct.pack("!I", 0))

                encodings = read_exact(client, 12)
                self.assert_equal(encodings[:4], b"\x02\x00\x00\x02")
                self.assert_equal(struct.unpack("!ii", encodings[4:]), (-308, 0))
                initial_request = read_exact(client, 10)
                self.assert_equal(initial_request, struct.pack("!BBHHHH", 3, 0, 0, 0, 1, 1))
                initial = (0, 0, 1280, 720, [(7, 0, 0, 1280, 720, 5)])
                if self.response == "multi-initial":
                    send_extended_update(client, 0, 0, 1280, 720, multi=True)
                    return
                if self.response == "duplicate-initial":
                    send_extended_update(client, 0, 0, 1280, 720, records=[initial, initial])
                elif self.response == "conflicting-initial":
                    conflicting = (0, 0, 1280, 719, [(7, 0, 0, 1280, 719, 5)])
                    send_extended_update(client, 0, 0, 1280, 720, records=[initial, conflicting])
                    return
                else:
                    send_extended_update(client, 0, 0, 1280, 720)

                resize_header = read_exact(client, 8)
                self.assert_equal(resize_header, struct.pack("!BBHHBB", 251, 0, 1300, 760, 1, 0))
                screen = read_exact(client, 16)
                self.assert_equal(screen, struct.pack("!IHHHHI", 7, 0, 0, 1300, 760, 5))
                update_request = read_exact(client, 10)
                self.assert_equal(update_request, struct.pack("!BBHHHH", 3, 0, 0, 0, 1, 1))

                if self.response in ("success", "duplicate-initial"):
                    send_extended_update(client, 1, 0, 1300, 760)
                elif self.response == "tigervnc-observed":
                    target_report = (0, 0, 1300, 760, [(7, 0, 0, 1300, 760, 5)])
                    ack = (1, 0, 1300, 760, [(7, 0, 0, 1300, 760, 5)])
                    send_extended_update(client, 1, 0, 1300, 760,
                                         records=[target_report, target_report, target_report, ack, target_report])
                elif self.response == "stale-after-ack":
                    ack = (1, 0, 1300, 760, [(7, 0, 0, 1300, 760, 5)])
                    stale = (0, 0, 1280, 720, [(7, 0, 0, 1280, 720, 5)])
                    send_extended_update(client, 1, 0, 1300, 760, records=[ack, stale])
                elif self.response == "ack-unrelated":
                    records = [
                        (0, 0, 1280, 720, [(7, 0, 0, 1280, 720, 5)]),
                        (2, 0, 1300, 760, [(7, 0, 0, 1300, 760, 5)]),
                        (1, 0, 1300, 760, [(7, 0, 0, 1300, 760, 5)]),
                    ]
                    send_extended_update(client, 1, 0, 1300, 760, records=records)
                elif self.response == "ack-conflicting":
                    records = [
                        (2, 0, 1280, 720, [(7, 0, 0, 1280, 720, 5)]),
                        (1, 0, 1300, 760, [(7, 0, 0, 1300, 760, 5)]),
                    ]
                    send_extended_update(client, 1, 0, 1300, 760, records=records)
                elif self.response == "contradictory-ack":
                    send_extended_update(client, 1, 0, 1301, 760)
                elif self.response == "basic":
                    client.sendall(b"\x00\x00\x00\x01" + struct.pack("!HHHHi", 1, 0, 1300, 760, -223))
                elif self.response == "failed":
                    send_extended_update(client, 1, 1, 1280, 720)
                elif self.response == "malformed":
                    client.sendall(b"\x00\x00\x00\x01" + struct.pack("!HHHHi", 1, 0, 1300, 760, -308) + b"\x11\x00\x00\x00")
                elif self.response == "unrelated":
                    client.sendall(b"\x00\x00\x00\x01" + struct.pack("!HHHHi", 0, 0, 1300, 760, -999))
        except Exception as exc:  # surfaced by tests after join
            self.error = exc
        finally:
            self.server.close()


class ProbeTests(unittest.TestCase):
    def run_probe(self, response):
        server = FakeRfbServer(response)
        try:
            with socket.create_connection(("127.0.0.1", server.port), timeout=1) as client:
                client.settimeout(1)
                return probe.send_resize_request(client, 1300, 760)
        finally:
            server.thread.join(1)
            self.assertFalse(server.thread.is_alive())
            self.assertIsNone(server.error)

    def test_exact_extended_desktop_size_ack_confirms_dimensions(self):
        self.assertEqual(self.run_probe("success"), (1300, 760))

    def test_observed_tigervnc_reports_around_exact_client_ack_are_accepted(self):
        self.assertEqual(self.run_probe("tigervnc-observed"), (1300, 760))

    def test_initial_geometry_after_client_ack_is_rejected(self):
        with self.assertRaisesRegex(probe.ProbeUnavailable, "conflicting initialization"):
            self.run_probe("stale-after-ack")

    def test_basic_desktop_size_is_rejected(self):
        with self.assertRaisesRegex(probe.ProbeUnavailable, "basic DesktopSize"):
            self.run_probe("basic")

    def test_failed_extended_desktop_size_result_is_rejected(self):
        with self.assertRaisesRegex(probe.ProbeUnavailable, "client resize failed"):
            self.run_probe("failed")

    def test_malformed_or_unrelated_response_is_rejected(self):
        for response in ("malformed", "unrelated"):
            with self.subTest(response=response):
                with self.assertRaises(probe.ProbeUnavailable):
                    self.run_probe(response)

    def test_multi_screen_initial_layout_is_rejected(self):
        with self.assertRaisesRegex(probe.ProbeUnavailable, "multi-screen"):
            self.run_probe("multi-initial")

    def test_identical_initial_records_are_tolerated_but_conflicts_are_not(self):
        self.assertEqual(self.run_probe("duplicate-initial"), (1300, 760))
        with self.assertRaisesRegex(probe.ProbeUnavailable, "conflicting initialization"):
            self.run_probe("conflicting-initial")

    def test_unrelated_noncontradictory_ack_records_are_tolerated(self):
        self.assertEqual(self.run_probe("ack-unrelated"), (1300, 760))
        with self.assertRaisesRegex(probe.ProbeUnavailable, "conflicting server layout"):
            self.run_probe("ack-conflicting")
        with self.assertRaisesRegex(probe.ProbeUnavailable, "contradictory client"):
            self.run_probe("contradictory-ack")

    def test_server_must_offer_exact_rfb_38(self):
        client, server = socket.socketpair()
        try:
            server.sendall(b"RFB 003.007\n")
            with self.assertRaisesRegex(probe.ProbeUnavailable, "RFB 3.8"):
                probe.send_resize_request(client, 1300, 760)
        finally:
            client.close()
            server.close()

    def test_global_deadline_stops_slow_drip_response(self):
        client, server = socket.socketpair()
        deadline = time.monotonic() + 0.12

        def drip_banner():
            try:
                for byte in b"RFB 003.008\n":
                    server.send(bytes([byte]))
                    time.sleep(0.05)
            except OSError:
                pass
            finally:
                server.close()

        thread = threading.Thread(target=drip_banner, daemon=True)
        thread.start()
        try:
            with self.assertRaisesRegex(probe.ProbeUnavailable, "timed out"):
                probe.send_resize_request(client, 1300, 760, deadline)
        finally:
            client.close()
        thread.join(1)


if __name__ == "__main__":
    unittest.main()
