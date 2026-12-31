package dev.clydevibe.external

import org.junit.Assert.*
import org.junit.Test

class UsbPermissionRequestGateTest {
    @Test fun acceptsOnlyExactCurrentRequestOnce() {
        val gate = UsbPermissionRequestGate()
        val request = gate.create(4, "/dev/bus/usb/001/004", 100)
        assertFalse(gate.consume(null, request.deviceId, request.deviceName, 101))
        assertFalse(gate.consume(request.token, 5, request.deviceName, 101))
        assertFalse(gate.consume(request.token, request.deviceId, "other", 101))
        assertTrue(gate.consume(request.token, request.deviceId, request.deviceName, 102))
        assertFalse(gate.consume(request.token, request.deviceId, request.deviceName, 103))
    }

    @Test fun staleAndExpiredCallbacksCannotConsumeNewerRequest() {
        val gate = UsbPermissionRequestGate()
        val old = gate.create(4, "device", 100)
        val latest = gate.create(4, "device", 105)
        gate.cancel(old)
        assertFalse(gate.consume(old.token, 4, "device", 106))
        assertTrue(gate.consume(latest.token, 4, "device", 107))
        val expired = gate.create(4, "device", 110)
        assertFalse(gate.consume(expired.token, 4, "device", 111 + UsbPermissionRequestGate.MAX_AGE_MS))
        assertFalse(gate.consume(expired.token, 4, "device", 111))
    }

    @Test fun detachCancellationAndMonotonicRollbackFailClosed() {
        val gate = UsbPermissionRequestGate()
        val request = gate.create(4, "device", 100)
        gate.cancelDevice(5, "device")
        gate.cancelDevice(4, "other")
        assertTrue(gate.consume(request.token, 4, "device", 101))
        val detached = gate.create(4, "device", 100)
        gate.cancelDevice(4, "device")
        assertFalse(gate.consume(detached.token, 4, "device", 101))
        val cancelled = gate.create(4, "device", 100)
        gate.cancel()
        assertFalse(gate.consume(cancelled.token, 4, "device", 101))
        val rollback = gate.create(4, "device", 100)
        assertFalse(gate.consume(rollback.token, 4, "device", 99))
    }
}
