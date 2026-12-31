package dev.clydevibe.external

import org.junit.Assert.*
import org.junit.Test

class UsbPermissionBridgePolicyTest {
    @Test fun parsesOnlyBoundedUsbPermissionCommands() {
        assertEquals(UsbPermissionBridgePolicy.Command.List, UsbPermissionBridgePolicy.parse("list"))
        assertEquals(UsbPermissionBridgePolicy.Command.Help, UsbPermissionBridgePolicy.parse("  HELP  "))
        assertEquals(UsbPermissionBridgePolicy.Command.Status("0403:6001"),
            UsbPermissionBridgePolicy.parse("status 0403:6001"))
        assertEquals(UsbPermissionBridgePolicy.Command.Request("2341:0043"),
            UsbPermissionBridgePolicy.parse("REQUEST 2341:0043"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid,
            UsbPermissionBridgePolicy.parse("request 0403:6001; rm -rf /"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid,
            UsbPermissionBridgePolicy.parse("status 0403:6001 extra"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid,
            UsbPermissionBridgePolicy.parse("connect 127.0.0.1 22"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid,
            UsbPermissionBridgePolicy.parse("request " + "a".repeat(400)))
    }

    @Test fun rejectsTruncatedOversizedAndAmbiguousFraming() {
        fun read(raw: String) = UsbPermissionBridgePolicy.readCommand(raw.byteInputStream())
        assertEquals(UsbPermissionBridgePolicy.Command.List, read("list\r\n"))
        assertEquals(UsbPermissionBridgePolicy.Command.Request("0403:6001"), read("request 0403:6001\n"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid, read("list"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid, read("list unexpected\n"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid, read("help unexpected\n"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid, read("list" + " ".repeat(300) + "\n"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid, read("list\u0000\n"))
        assertEquals(UsbPermissionBridgePolicy.Command.Invalid, UsbPermissionBridgePolicy.parse("list" + " ".repeat(300)))
    }

    @Test fun helpDocumentsAndroidApprovalAndSerialBridge() {
        val text = UsbPermissionBridgePolicy.help()
        assertTrue(text.contains("Android approval is always required"))
        assertTrue(text.contains(UsbPermissionBridgePolicy.PORT.toString()))
        assertTrue(text.contains("35001"))
    }
}
