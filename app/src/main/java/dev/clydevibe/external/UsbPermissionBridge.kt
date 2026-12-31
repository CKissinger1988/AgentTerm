package dev.clydevibe.external

import android.hardware.usb.UsbDevice
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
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
        if (raw.length > MAX_LINE || raw.any { it.code !in 32..126 && it != '\t' }) return Command.Invalid
        val line = raw.trim()
        val parts = line.split(Regex("\\s+"), limit = 2)
        return when (parts.firstOrNull()?.lowercase(Locale.ROOT)) {
            "list" -> if (parts.size == 1) Command.List else Command.Invalid
            "help" -> if (parts.size == 1) Command.Help else Command.Invalid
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

    /** Read one bounded ASCII command; never execute a truncated or unterminated line. */
    fun readCommand(input: InputStream, beforeRead: () -> Unit = {}): Command {
        val line = StringBuilder()
        while (true) {
            beforeRead()
            val byte = input.read()
            if (byte == -1) return Command.Invalid
            if (byte == 10) return parse(line.toString().removeSuffix("\r"))
            if (line.length == MAX_LINE || byte > 126 || (byte < 32 && byte != 9 && byte != 13)) {
                return Command.Invalid
            }
            line.append(byte.toChar())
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
    private val devices: () -> List<UsbDevice>,
    private val driverName: (UsbDevice) -> String,
    private val hasPermission: (UsbDevice) -> Boolean,
    private val requestPermission: (UsbDevice) -> Boolean,
) {
    private val server = AtomicReference<ServerSocket?>(null)
    private val activeClient = AtomicReference<Socket?>(null)
    val isReady: Boolean get() = server.get()?.isClosed == false

    @Synchronized
    fun start() {
        if (server.get() != null) return
        val socket = try {
            ServerSocket(UsbPermissionBridgePolicy.PORT, 1, InetAddress.getByName("127.0.0.1"))
        } catch (_: IOException) {
            return
        }
        server.set(socket)
        Thread({ serve(socket) }, "clydevibe-usb-permission").start()
    }

    @Synchronized
    fun stop() {
        try { server.getAndSet(null)?.close() } catch (_: IOException) {}
        try { activeClient.getAndSet(null)?.close() } catch (_: IOException) {}
    }

    private fun serve(socket: ServerSocket) {
        try {
            while (server.get() === socket) {
                val client = try { socket.accept() } catch (_: IOException) { break }
                try {
                    client.use {
                        synchronized(this) {
                            if (server.get() !== socket) return
                            activeClient.set(client)
                        }
                        handle(client)
                    }
                } catch (_: IOException) {
                } finally {
                    activeClient.compareAndSet(client, null)
                }
            }
        } finally {
            try { socket.close() } catch (_: IOException) {}
            server.compareAndSet(socket, null)
        }
    }

    private fun handle(client: Socket) {
        val input = client.getInputStream().buffered()
        val deadline = System.nanoTime() + 5_000_000_000L
        val command = UsbPermissionBridgePolicy.readCommand(input) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw SocketTimeoutException("USB command timed out")
            client.soTimeout = (remaining / 1_000_000L).coerceAtLeast(1).toInt()
        }
        val response = when (command) {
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
                    .filter { UsbPermissionBridgePolicy.matches(it, command.vidPid) }.singleOrNull()
                if (device == null) "No unique USB device ${command.vidPid}. Run 'list'; disconnect duplicates before requesting."
                else UsbPermissionBridgePolicy.describe(device,
                    runCatching { hasPermission(device) }.getOrDefault(false),
                    runCatching { driverName(device) }.getOrDefault("USB"))
            }
            is UsbPermissionBridgePolicy.Command.Request -> {
                val device = runCatching(devices).getOrDefault(emptyList())
                    .filter { UsbPermissionBridgePolicy.matches(it, command.vidPid) }.singleOrNull()
                if (device == null) "No unique USB device ${command.vidPid}. Run 'list'; disconnect duplicates before requesting."
                else if (runCatching { hasPermission(device) }.getOrDefault(false)) {
                    if (runCatching { requestPermission(device) }.getOrDefault(false))
                        "ALREADY_GRANTED ${command.vidPid}; serial bridge connected."
                    else "REQUEST_FAILED ${command.vidPid}; check ClydeVibe device status."
                } else {
                    if (runCatching { requestPermission(device) }.getOrDefault(false))
                        "REQUEST_SENT ${command.vidPid}; approve Android's USB permission dialog. No authorization is bypassed."
                    else "REQUEST_FAILED ${command.vidPid}; check ClydeVibe device status."
                }
            }
            UsbPermissionBridgePolicy.Command.Help -> UsbPermissionBridgePolicy.help()
            UsbPermissionBridgePolicy.Command.Invalid -> "Invalid command. ${UsbPermissionBridgePolicy.help()}"
        }
        client.getOutputStream().write((response + "\n").toByteArray(Charsets.UTF_8))
        client.getOutputStream().flush()
    }
}
