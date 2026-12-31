package dev.clydevibe.external

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Bridges one USB serial or Bluetooth SPP device to localhost port 35001.
 * AI and shell tools can connect with: nc 127.0.0.1 35001
 */
@SuppressLint("MissingPermission") // Bluetooth calls are guarded by runtime checks or SecurityException handling.
class ExternalDeviceManager(private val context: Context) {
    data class BleDeviceInfo(val name: String, val address: String, val rssi: Int)

    companion object {
        const val TCP_PORT = 35001
        private const val TAG = "ClydeVibe.Devices"
        const val ACTION_USB_PERMISSION = "dev.clydevibe.USB_PERMISSION"
        private const val EXTRA_USB_REQUEST_TOKEN = "dev.clydevibe.USB_REQUEST_TOKEN"
        private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
        private val NUS_SERVICE = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        private val NUS_WRITE = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        private val NUS_NOTIFY = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
    }

    private val usbManager: UsbManager? = context.getSystemService(UsbManager::class.java)
    private val bluetoothManager: BluetoothManager? = context.getSystemService(BluetoothManager::class.java)
    private val clients = CopyOnWriteArrayList<Socket>()
    private val obdResponses = LinkedBlockingQueue<ByteArray>()
    private val obdCommandLock = Any()
    @Volatile private var obdSession = false
    private val activeClient = AtomicReference<Socket?>()
    private val deviceLock = Any()
    private val usbPermissionGate = UsbPermissionRequestGate()
    private val bleLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scanResults = ConcurrentHashMap<String, BleDeviceInfo>()
    private val bleWriteQueue = ArrayDeque<ByteArray>()
    private val scanTimeout = Runnable { finishBleScan() }
    @Volatile private var writeTransport: ((ByteArray) -> Unit)? = null
    @Volatile var activeName: String = "No external device"
        private set
    @Volatile var tcpReady = false
        private set

    private var usbPermissionBridge: UsbPermissionBridge? = null
    @Volatile private var tcpServer: ServerSocket? = null
    @Volatile private var usbSerialPort: UsbSerialPort? = null
    @Volatile private var activeUsbDeviceId: Int? = null
    @Volatile private var bluetoothSocket: BluetoothSocket? = null
    @Volatile private var bleGatt: BluetoothGatt? = null
    @Volatile private var bleWriteCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile private var bleWriteBusy = false
    @Volatile private var scanCallback: ScanCallback? = null
    @Volatile private var scanFinished: ((List<BleDeviceInfo>) -> Unit)? = null
    @Volatile private var tcpError: String? = null
    @Volatile private var closed = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            synchronized(this@ExternalDeviceManager) {
                try {
                    if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                        val detached = parcelUsbDevice(intent) ?: return
                        usbPermissionGate.cancelDevice(detached.deviceId, detached.deviceName)
                        if (activeUsbDeviceId == detached.deviceId) disconnect()
                        return
                    }
                    if (intent.action != ACTION_USB_PERMISSION) return
                    val device = parcelUsbDevice(intent) ?: return
                    if (!usbPermissionGate.consume(intent.getStringExtra(EXTRA_USB_REQUEST_TOKEN), device.deviceId,
                            device.deviceName, android.os.SystemClock.elapsedRealtime()) || closed) return
                    val manager = usbManager ?: return
                    val attached = manager.deviceList[device.deviceName]
                    if (attached == null || attached.deviceId != device.deviceId) {
                        activeName = "Requested USB device is no longer attached"
                        return
                    }
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && manager.hasPermission(attached)) {
                        connectUsb(attached)
                    } else activeName = "USB permission denied"
                } catch (e: Exception) {
                    activeName = "USB device event failed: ${e.message ?: e.javaClass.simpleName}"
                    Log.w(TAG, "USB receiver callback failed", e)
                }
            }
        }

        private fun parcelUsbDevice(intent: Intent): UsbDevice? =
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
    }

    @Synchronized
    fun start() {
        if (tcpServer != null || !closed && tcpReady) return
        closed = false
        val filter = IntentFilter(ACTION_USB_PERMISSION).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(usbReceiver, filter)
        }
        Thread({ startTcpServer() }, "clydevibe-device-tcp").start()
        val manager = usbManager
        if (manager != null && usbPermissionBridge == null) {
            usbPermissionBridge = UsbPermissionBridge(
                devices = ::usbDevices,
                driverName = ::usbDriverName,
                hasPermission = manager::hasPermission,
                requestPermission = ::requestUsbPermission,
            )
            usbPermissionBridge?.start()
        }
    }

    @Synchronized
    fun stop() {
        closed = true
        usbPermissionBridge?.stop()
        usbPermissionBridge = null
        try { context.unregisterReceiver(usbReceiver) } catch (_: IllegalArgumentException) {}
        cancelBleScan(notify = false)
        disconnect()
        clients.toList().forEach { try { it.close() } catch (_: IOException) {} }
        try { tcpServer?.close() } catch (_: IOException) {}
        tcpServer = null
        tcpReady = false
    }

    fun usbDevices(): List<UsbDevice> = try {
        usbManager?.let { manager ->
            UsbSerialProber.getDefaultProber().findAllDrivers(manager).map { it.device }
        }.orEmpty()
    } catch (e: Exception) {
        Log.w(TAG, "Could not enumerate USB serial devices", e)
        emptyList()
    }

    fun usbDriverName(device: UsbDevice): String = try {
        UsbSerialProber.getDefaultProber().probeDevice(device)?.javaClass?.simpleName ?: "Unsupported USB serial"
    } catch (e: Exception) {
        Log.w(TAG, "Could not inspect USB serial device", e)
        "Unavailable USB serial"
    }

    @Synchronized
    fun requestUsbPermission(device: UsbDevice): Boolean {
        val manager = usbManager ?: run { activeName = "USB host service unavailable"; return false }
        if (closed) return false
        usbPermissionGate.cancel()
        val attached = manager.deviceList[device.deviceName]
        if (attached == null || attached.deviceId != device.deviceId) {
            activeName = "Requested USB device is no longer attached"
            return false
        }
        if (manager.hasPermission(attached)) {
            return connectUsb(attached)
        }
        val request = usbPermissionGate.create(attached.deviceId, attached.deviceName, android.os.SystemClock.elapsedRealtime())
        val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT or
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
            .putExtra(EXTRA_USB_REQUEST_TOKEN, request.token)
        var pendingIntent: PendingIntent? = null
        try {
            val pi = PendingIntent.getBroadcast(context, request.token.hashCode(), intent, flags)
            pendingIntent = pi
            manager.requestPermission(attached, pi)
            return true
        } catch (e: Exception) {
            usbPermissionGate.cancel(request)
            pendingIntent?.cancel()
            activeName = "USB permission request failed"
            Log.w(TAG, "USB permission request failed", e)
            return false
        }
    }

    @Synchronized
    fun connectUsb(device: UsbDevice, baudRate: Int = 115200): Boolean {
        val manager = usbManager ?: run { activeName = "USB host service unavailable"; return false }
        if (closed || !manager.hasPermission(device) ||
            manager.deviceList[device.deviceName]?.deviceId != device.deviceId) {
            activeName = "USB device is detached or not authorized"
            return false
        }
        val driver = UsbSerialProber.getDefaultProber().probeDevice(device) ?: run {
            activeName = "${device.productName ?: "USB device"}: unsupported USB-serial chipset"
            return false
        }
        val port = driver.ports.firstOrNull() ?: run {
            activeName = "${device.productName ?: "USB device"}: no serial ports"
            return false
        }
        disconnect()
        val connection = manager.openDevice(device) ?: run {
            activeName = "Could not open ${device.productName ?: "USB device"}"
            return false
        }
        try {
            port.open(connection)
            port.setParameters(baudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        } catch (e: Exception) {
            try { port.close() } catch (_: Exception) {}
            try { connection.close() } catch (_: Exception) {}
            activeName = "${device.productName ?: "USB device"}: ${e.message ?: "serial driver open failed"}"
            return false
        }
        usbSerialPort = port
        activeUsbDeviceId = device.deviceId
        activeName = "${device.productName ?: "USB serial"} (${driver.javaClass.simpleName}, $baudRate baud)"
        writeTransport = { data ->
            if (usbSerialPort !== port) throw IOException("USB serial device disconnected")
            port.write(data, 2000)
        }
        Thread({
            val buf = ByteArray(16384)
            while (!closed && usbSerialPort === port) {
                try {
                    val n = port.read(buf, 1000)
                    if (n > 0) broadcast(buf.copyOf(n))
                } catch (_: Exception) {
                    break
                }
            }
            if (usbSerialPort === port) disconnect()
        }, "clydevibe-usb-device").start()
        return true
    }

    fun bluetoothDevices(): List<android.bluetooth.BluetoothDevice> {
        return try {
            val adapter = bluetoothManager?.adapter ?: return emptyList()
            if (!adapter.isEnabled) return emptyList()
            adapter.bondedDevices.toList()
        } catch (e: Exception) {
            Log.w(TAG, "Could not enumerate paired Bluetooth devices", e)
            emptyList()
        }
    }

    fun connectBluetooth(address: String): Boolean {
        val adapter = bluetoothManager?.adapter ?: return false
        val device = try { adapter.getRemoteDevice(address) } catch (_: Exception) { return false }
        Thread({
            var socket: BluetoothSocket? = null
            try {
                if (Build.VERSION.SDK_INT >= 31 &&
                    context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                ) adapter.cancelDiscovery()
                disconnect()
                val connected = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socket = connected
                bluetoothSocket = connected
                connected.connect()
                activeName = device.name ?: "Bluetooth ${device.address}"
                writeTransport = { data -> connected.outputStream.write(data); connected.outputStream.flush() }
                val buf = ByteArray(16384)
                while (!closed && bluetoothSocket === connected) {
                    val n = connected.inputStream.read(buf)
                    if (n > 0) broadcast(buf.copyOf(n))
                }
            } catch (e: Exception) {
                if (bluetoothSocket === socket) {
                    if (!closed) activeName = "Bluetooth connection failed: ${e.message ?: "device unavailable"}"
                    try { socket?.close() } catch (_: IOException) {}
                    bluetoothSocket = null
                    writeTransport = null
                }
            }
        }, "clydevibe-bluetooth-device").start()
        return true
    }

    fun scanBleDevices(onComplete: (List<BleDeviceInfo>) -> Unit) {
        cancelBleScan(notify = false)
        val scanner = try { bluetoothManager?.adapter?.bluetoothLeScanner } catch (_: SecurityException) { null }
        if (scanner == null) {
            onComplete(emptyList())
            return
        }
        scanResults.clear()
        scanFinished = onComplete
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                try {
                    val name = result.scanRecord?.deviceName ?: try { device.name } catch (_: SecurityException) { null }
                    scanResults[device.address] = BleDeviceInfo(name ?: "BLE serial device", device.address, result.rssi)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read BLE scan result", e)
                }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                activeName = "BLE scan failed ($errorCode)"
                finishBleScan()
            }
        }
        scanCallback = callback
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            mainHandler.postDelayed(scanTimeout, 10_000)
        } catch (e: Exception) {
            scanCallback = null
            scanFinished = null
            onComplete(emptyList())
            activeName = "BLE scan failed: ${e.message ?: "permission or adapter error"}"
        }
    }

    private fun finishBleScan() {
        if (scanCallback == null) return
        cancelBleScan(notify = false)
        val results = scanResults.values.sortedByDescending { it.rssi }
        val finished = scanFinished
        scanFinished = null
        finished?.invoke(results)
    }

    private fun cancelBleScan(notify: Boolean) {
        mainHandler.removeCallbacks(scanTimeout)
        scanCallback?.let { callback ->
            try { bluetoothManager?.adapter?.bluetoothLeScanner?.stopScan(callback) } catch (_: Exception) {}
        }
        scanCallback = null
        if (notify) {
            val finished = scanFinished
            scanFinished = null
            finished?.invoke(scanResults.values.sortedByDescending { it.rssi })
        } else {
            scanFinished = null
        }
    }

    fun connectBle(address: String): Boolean {
        val adapter = bluetoothManager?.adapter ?: return false
        val device = try { adapter.getRemoteDevice(address) } catch (_: Exception) { return false }
        disconnect()
        val displayName = try { device.name ?: device.address } catch (_: SecurityException) { device.address }
        activeName = "Connecting BLE $displayName…"
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) =
                guardBleCallback(gatt, "BLE connection callback failed") {
                    if (bleGatt !== gatt) return@guardBleCallback
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        activeName = "BLE connection failed (GATT $status)"
                        closeGatt(gatt)
                    } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                        activeName = "Discovering BLE serial service…"
                        gatt.discoverServices()
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        activeName = "BLE device disconnected"
                        closeGatt(gatt)
                    }
                }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) =
                guardBleCallback(gatt, "BLE service-discovery callback failed") {
                    if (bleGatt !== gatt) return@guardBleCallback
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        activeName = "BLE service discovery failed (GATT $status)"
                        closeGatt(gatt)
                        return@guardBleCallback
                    }
                    val pair = findBleSerialCharacteristics(gatt)
                    if (pair == null) {
                        activeName = "BLE device has no supported UART characteristics"
                        closeGatt(gatt)
                        return@guardBleCallback
                    }
                    val (writeChar, notifyChar) = pair
                    bleWriteCharacteristic = writeChar
                    if (!gatt.setCharacteristicNotification(notifyChar, true)) {
                        activeName = "Could not enable BLE notifications"
                        closeGatt(gatt)
                        return@guardBleCallback
                    }
                    val descriptor = notifyChar.getDescriptor(CCCD_UUID)
                    if (descriptor == null) {
                        activeName = "BLE UART characteristic has no notification descriptor"
                        closeGatt(gatt)
                        return@guardBleCallback
                    }
                    val notifyValue = if (notifyChar.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 &&
                        notifyChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0
                    ) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    val started = if (Build.VERSION.SDK_INT >= 33) {
                        gatt.writeDescriptor(descriptor, notifyValue) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        descriptor.value = notifyValue
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(descriptor)
                    }
                    if (!started) {
                        activeName = "Could not enable BLE UART notifications"
                        closeGatt(gatt)
                    }
                }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
                guardBleCallback(gatt, "BLE descriptor callback failed") {
                    if (bleGatt !== gatt || descriptor.uuid != CCCD_UUID) return@guardBleCallback
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        activeName = "BLE notification setup failed (GATT $status)"
                        closeGatt(gatt)
                        return@guardBleCallback
                    }
                    activeName = "BLE UART ${device.name ?: device.address}"
                    writeTransport = { data -> enqueueBleWrite(data) }
                }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) =
                guardBleCallback(gatt, "BLE notification callback failed") {
                    if (bleGatt === gatt) characteristic.value?.let(::broadcast)
                }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) = guardBleCallback(gatt, "BLE notification callback failed") {
                if (bleGatt === gatt) broadcast(value)
            }

            override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
                guardBleCallback(gatt, "BLE write callback failed") {
                    if (bleGatt !== gatt || characteristic !== bleWriteCharacteristic) return@guardBleCallback
                    synchronized(bleLock) {
                        if (characteristic.writeType != BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
                            if (bleWriteQueue.isNotEmpty()) bleWriteQueue.removeFirst()
                            bleWriteBusy = false
                            if (status != BluetoothGatt.GATT_SUCCESS) activeName = "BLE serial write failed (GATT $status)"
                            writeNextBleLocked(gatt)
                        }
                    }
                }
        }
        return try {
            bleGatt = device.connectGatt(context, false, callback, android.bluetooth.BluetoothDevice.TRANSPORT_LE)
            if (bleGatt == null) {
                activeName = "Could not start BLE connection"
                false
            } else true
        } catch (e: Exception) {
            activeName = "BLE connection failed: ${e.message ?: "permission or adapter error"}"
            false
        }
    }

    private inline fun guardBleCallback(gatt: BluetoothGatt, label: String, action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            Log.w(TAG, label, e)
            activeName = "BLE operation failed: ${e.message ?: e.javaClass.simpleName}"
            closeGatt(gatt)
        }
    }

    private fun findBleSerialCharacteristics(gatt: BluetoothGatt): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        val services = gatt.services.sortedBy { service ->
            when (service.uuid) {
                NUS_SERVICE -> 0
                UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb"),
                UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb") -> 1
                else -> 2
            }
        }
        for (service in services) {
            val chars = service.characteristics
            val writes = chars.filter {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            }.sortedBy { if (it.uuid == NUS_WRITE) 0 else 1 }
            val notifications = chars.filter {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                    BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            }.sortedBy { if (it.uuid == NUS_NOTIFY) 0 else 1 }
            val write = writes.firstOrNull() ?: continue
            val notify = notifications.firstOrNull() ?: continue
            return write to notify
        }
        return null
    }

    private fun enqueueBleWrite(data: ByteArray) {
        val gatt = bleGatt ?: throw IOException("BLE serial device disconnected")
        synchronized(bleLock) {
            bleWriteQueue.addLast(data.copyOf())
            if (!bleWriteBusy) writeNextBleLocked(gatt)
        }
    }

    private fun writeNextBleLocked(gatt: BluetoothGatt) {
        val characteristic = bleWriteCharacteristic ?: return
        val data = bleWriteQueue.peekFirst() ?: return
        val noResponse = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0
        val writeType = if (noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        try {
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(characteristic, data, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.writeType = writeType
                @Suppress("DEPRECATION")
                characteristic.setValue(data) && gatt.writeCharacteristic(characteristic)
            }
            if (started) {
                bleWriteBusy = true
                if (noResponse) {
                    mainHandler.postDelayed({
                        synchronized(bleLock) {
                            if (bleGatt === gatt && bleWriteBusy) {
                                if (bleWriteQueue.isNotEmpty()) bleWriteQueue.removeFirst()
                                bleWriteBusy = false
                                writeNextBleLocked(gatt)
                            }
                        }
                    }, 20)
                }
            } else {
                bleWriteQueue.removeFirst()
                activeName = "BLE serial write could not be queued"
            }
        } catch (e: Exception) {
            Log.w(TAG, "BLE characteristic write failed", e)
            bleWriteQueue.clear()
            bleWriteBusy = false
            activeName = "BLE serial write failed: ${e.message ?: e.javaClass.simpleName}"
            closeGatt(gatt)
        }
    }

    private fun closeGatt(gatt: BluetoothGatt) {
        if (bleGatt !== gatt) return
        writeTransport = null
        bleGatt = null
        bleWriteCharacteristic = null
        synchronized(bleLock) {
            bleWriteQueue.clear()
            bleWriteBusy = false
        }
        try { gatt.disconnect() } catch (_: Exception) {}
        try { gatt.close() } catch (_: Exception) {}
    }

    @Synchronized
    fun disconnect() {
        usbPermissionGate.cancel()
        obdSession = false
        obdResponses.clear()
        writeTransport = null
        usbSerialPort?.let { try { it.close() } catch (_: IOException) {} }
        usbSerialPort = null
        activeUsbDeviceId = null
        try { bluetoothSocket?.close() } catch (_: IOException) {}
        bluetoothSocket = null
        bleGatt?.let(::closeGatt)
        activeName = "No external device"
        activeClient.getAndSet(null)?.let { try { it.close() } catch (_: IOException) {} }
    }

    /**
     * Reserve the serial transport for the native OBD workbench. Refuses to take
     * over a live shell bridge connection so terminal traffic cannot be corrupted.
     */
    fun beginObdSession(): Boolean = synchronized(deviceLock) {
        if (writeTransport == null || activeClient.get() != null || obdSession) return@synchronized false
        obdResponses.clear()
        obdSession = true
        true
    }

    @Throws(IOException::class)
    fun obdCommand(command: String, timeoutMs: Long = 6000): String = synchronized(obdCommandLock) {
        if (!obdSession) throw IOException("OBD session is not active")
        val transport = writeTransport ?: throw IOException("Vehicle adapter disconnected")
        transport((command.trim() + "\r").toByteArray(Charsets.US_ASCII))
        val output = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val chunk = obdResponses.poll(minOf(250L, deadline - System.currentTimeMillis()).coerceAtLeast(1L), TimeUnit.MILLISECONDS)
                ?: continue
            output.append(String(chunk, Charsets.US_ASCII))
            if (output.contains(">")) break
            if (output.length >= 8192) break
        }
        if (output.isEmpty()) throw IOException("No response from OBD adapter for $command")
        output.toString()
    }

    fun endObdSession() {
        synchronized(deviceLock) {
            obdSession = false
            obdResponses.clear()
        }
    }

    fun status(): String =
        "Bridge: ${if (tcpReady) "127.0.0.1:$TCP_PORT" else tcpError ?: "starting"} (USB permission control: ${if (usbPermissionBridge?.isReady == true) "127.0.0.1:${UsbPermissionBridgePolicy.PORT}" else "unavailable"})\nActive: $activeName"

    private fun startTcpServer() {
        try {
            val server = ServerSocket(TCP_PORT, 1, InetAddress.getByName("127.0.0.1"))
            tcpServer = server
            tcpError = null
            tcpReady = true
            while (!closed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                val accepted = synchronized(deviceLock) {
                    !obdSession && writeTransport != null && activeClient.compareAndSet(null, socket)
                }
                if (!accepted) {
                    try { socket.close() } catch (_: IOException) {}
                    continue
                }
                clients.add(socket)
                Thread({ relayClient(socket) }, "clydevibe-device-client").start()
            }
        } catch (e: Exception) {
            tcpReady = false
            if (!closed) tcpError = "Unavailable: ${e.message ?: "could not bind localhost port"}"
            Log.w(TAG, "Local device bridge could not start", e)
        }
    }

    private fun relayClient(socket: Socket) {
        val buf = ByteArray(16384)
        try {
            socket.use {
                while (!closed) {
                    val n = socket.getInputStream().read(buf)
                    if (n < 0) break
                    writeTransport?.invoke(buf.copyOf(n))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Local device bridge client stopped", e)
        } finally {
            clients.remove(socket)
            activeClient.compareAndSet(socket, null)
        }
    }

    private fun broadcast(data: ByteArray) {
        if (obdSession) {
            obdResponses.offer(data.copyOf())
            return
        }
        synchronized(deviceLock) {
            clients.toList().forEach { socket ->
                try { socket.getOutputStream().write(data); socket.getOutputStream().flush() }
                catch (_: Exception) { clients.remove(socket) }
            }
        }
    }
}
