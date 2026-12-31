package dev.clydevibe.external

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure policy for forwarding Android USB permission status and requests into the
 * Linux environment over a localhost-only control channel. No Android permission
 * is granted or bypassed here: `request` only triggers the system permission dialog.
 */
internal object UsbPermissionBridgePolicy {
    const val PORT = 35002
    private const val MAX_LINE = 256
    private val id = Regex("[0-9a-fA-F]{4}:[0-9a-fA-F]{4}")

    sealed class Command {
        object List : Command()
        data class Status(val vidPid: String) : Command()
        data class Request(val vidPid: String) : Command()
        object Help : Command()
        object Invalid : Command()
    }

    fun parse(raw: String): Command {
        val line = raw.trim().take(MAX_LINE)
        val parts = line.split(Regex("\\s+"), limit = 2)
        return when (parts.firstOrNull()?.lowercase(Locale.ROOT)) {
            "list" -> Command.List
            "help" -> Command.Help
            "status", "request" -> {
                val target = parts.getOrNull(1)?.trim()?.lowercase(Locale.ROOT).orEmpty()
                if (!id.matches(target)) Command.Invalid else {
                    if (parts[0].equals("status", true)) Command.Status(target)
                    else Command.Request(target)
                }
            }
            else -> Command.Invalid
        }
    }

    fun deviceId(device: UsbDevice): String = "%04x:%04x".format(device.vendorId, device.productId)
    fun matches(device: UsbDevice, vidPid: String): Boolean = deviceId(device) == vidPid.lowercase(Locale.ROOT)

    fun describe(device: UsbDevice, granted: Boolean, driver: String): String =
        "${deviceId(device)} ${device.productName ?: device.deviceName ?: "USB device"} " +
            "[$driver] ${if (granted) "GRANTED" else "DENIED"}"

    fun help(): String =
        "USB permission bridge (localhost $PORT); Android approval is always required.\n" +
            "Commands: list | status VID:PID | request VID:PID | help\n" +
            "Serial data (after approval) is bridged on localhost 35001."
}

/** Localhost-only control channel so Linux tools can inspect and request Android USB permissions. */
internal class UsbPermissionBridge(
    private val manager: UsbManager,
    private val devices: () -> List<UsbDevice>,
    private val driverName: (UsbDevice) -> String,
    private val hasPermission: (UsbDevice) -> Boolean,
    private val requestPermission: (UsbDevice) -> Unit,
) {
    private val server = AtomicReference<ServerSocket?>(null)
    @Volatile private var closed = false

    fun start() {
        if (server.get() != null) return
        closed = false
        Thread({ serve() }, "clydevibe-usb-permission").start()
    }

    fun stop() {
        closed = true
        try { server.getAndSet(null)?.close() } catch (_: IOException) {}
    }

    private fun serve() {
        val socket = try {
            ServerSocket(UsbPermissionBridgePolicy.PORT, 1, InetAddress.getByName("127.0.0.1"))
        } catch (_: IOException) {
            return
        }
        if (!server.compareAndSet(null, socket)) {
            try { socket.close() } catch (_: IOException) {}
            return
        }
        while (!closed) {
            val client = try { socket.accept() } catch (_: IOException) { break }
            try {
                client.soTimeout = 5000
                client.use { handle(it) }
            } catch (_: IOException) {}
        }
    }

    private fun handle(client: Socket) {
        val input = client.getInputStream().bufferedReader(Charsets.UTF_8)
        val line = input.readLine() ?: return
        val response = when (val command = UsbPermissionBridgePolicy.parse(line)) {
            UsbPermissionBridgePolicy.Command.List -> {
                val found = runCatching(devices).getOrDefault(emptyList()).take(32)
                if (found.isEmpty()) "No USB serial devices detected."
                else found.joinToString("\n") { device ->
                    UsbPermissionBridgePolicy.describe(device,
                        runCatching { hasPermission(device) }.getOrDefault(false),
                        runCatching { driverName(device) }.getOrDefault("USB"))
                }
            }
            is UsbPermissionBridgePolicy.Command.Status -> {
                val device = runCatching(devices).getOrDefault(emptyList())
                    .firstOrNull { UsbPermissionBridgePolicy.matches(it, command.vidPid) }
                if (device == null) "Unknown USB device ${command.vidPid}. Run 'list'."
                else UsbPermissionBridgePolicy.describe(device,
                    runCatching { hasPermission(device) }.getOrDefault(false),
                    runCatching { driverName(device) }.getOrDefault("USB"))
            }
            is UsbPermissionBridgePolicy.Command.Request -> {
                val device = runCatching(devices).getOrDefault(emptyList())
                    .firstOrNull { UsbPermissionBridgePolicy.matches(it, command.vidPid) }
                if (device == null) "Unknown USB device ${command.vidPid}. Run 'list'."
                else if (runCatching { hasPermission(device) }.getOrDefault(false)) {
                    runCatching { requestPermission(device) }
                    "ALREADY_GRANTED ${command.vidPid}; connecting serial bridge."
                } else {
                    runCatching { requestPermission(device) }
                    "REQUEST_SENT ${command.vidPid}; approve Android's USB permission dialog. No authorization is bypassed."
                }
            }
            UsbPermissionBridgePolicy.Command.Help -> UsbPermissionBridgePolicy.help()
            UsbPermissionBridgePolicy.Command.Invalid -> "Invalid command. ${UsbPermissionBridgePolicy.help()}"
        }
        client.getOutputStream().write((response + "\n").toByteArray(Charsets.UTF_8))
        client.getOutputStream().flush()
    }
}
