package dev.clydevibe.obd

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.clydevibe.external.ExternalDeviceManager
import dev.clydevibe.service.TerminalService
import java.util.concurrent.Executors

/** ELM327-compatible diagnostics over ClydeVibe's existing USB/Bluetooth serial bridge. */
class ObdWorkbenchActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var deviceManager: ExternalDeviceManager? = null
    private var bound = false
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            deviceManager = (binder as? TerminalService.LocalBinder)?.service?.externalDevices
            status.text = if (deviceManager == null) "Device bridge is unavailable. Restart the terminal service." else "Ready · connect an adapter from External devices."
        }
        override fun onServiceDisconnected(name: ComponentName?) { deviceManager = null; connected = false }
    }
    private lateinit var status: TextView
    private lateinit var readings: TextView
    private lateinit var connectButton: Button
    private lateinit var liveButton: Button
    private var connected = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF10151D.toInt()
        window.navigationBarColor = 0xFF10151D.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            setBackgroundColor(0xFF0B0F14.toInt())
        }
        root.addView(TextView(this).apply {
            text = "OBD / OBD-II WORKBENCH"
            textSize = 12f
            letterSpacing = .08f
            setTextColor(0xFF83CFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Connect an ELM327-compatible USB, Bluetooth SPP, or supported BLE UART adapter from ClydeVibe → External devices first."
            textSize = 13f
            setTextColor(0xFF9BAABD.toInt())
            setPadding(0, dp(8), 0, dp(12))
        })
        status = TextView(this).apply {
            text = "Not connected to the vehicle adapter"
            textSize = 13f
            setTextColor(0xFFFFC66D.toInt())
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(0xFF18222E.toInt())
        }
        root.addView(status)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        connectButton = button("Connect") { connectAdapter() }
        liveButton = button("Read live data") { readLiveData() }.apply { isEnabled = false }
        actions.addView(connectButton, weight())
        actions.addView(liveButton, weight())
        root.addView(actions)
        val dtcActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        dtcActions.addView(button("Read trouble codes") { readTroubleCodes() }, weight())
        dtcActions.addView(button("Clear codes…") { confirmClearCodes() }, weight())
        root.addView(dtcActions)
        readings = TextView(this).apply {
            text = "Vehicle data will appear here. Start with adapter connection, then read live data or diagnostic trouble codes."
            textSize = 13f
            setTextColor(0xFFE1E8F0.toInt())
            setPadding(dp(12), dp(14), dp(12), dp(14))
            setBackgroundColor(0xFF111A24.toInt())
        }
        val scroll = ScrollView(this)
        scroll.addView(readings)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(TextView(this).apply {
            text = "SAFETY: Generic OBD-II diagnostics only. ECU tuning/flashing requires vehicle-specific protocol support, verified calibration definitions, backup and recovery planning, stable power, and explicit confirmation. No emissions or safety-system defeat."
            textSize = 11f
            setTextColor(0xFFFFC66D.toInt())
            setPadding(dp(4), dp(10), dp(4), dp(4))
        })
        setContentView(root)
        bound = bindService(Intent(this, TerminalService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun connectAdapter() {
        val manager = deviceManager
        if (manager == null) {
            status.text = "Device bridge is starting. Wait a moment and retry."
            return
        }
        if (!manager.beginObdSession()) {
            status.text = "No adapter is connected, or another terminal client owns the serial bridge. Connect an adapter in External devices and close any clydevibe-device terminal bridge."
            return
        }
        status.text = "Connecting to the selected serial adapter…"
        connectButton.isEnabled = false
        worker.execute {
            try {
                manager.obdCommand("ATZ", 8000)
                manager.obdCommand("ATE0")
                manager.obdCommand("ATL0")
                manager.obdCommand("ATS0")
                manager.obdCommand("ATH0")
                manager.obdCommand("ATSP0")
                val protocol = manager.obdCommand("0100")
                runOnUiThread {
                    connected = true
                    status.text = "Adapter connected · ECU response: ${ObdProtocol.cleanResponse(protocol).ifBlank { "not detected" }}"
                    liveButton.isEnabled = true
                    connectButton.text = "Reconnect"
                    connectButton.isEnabled = true
                }
            } catch (e: Exception) {
                manager.endObdSession()
                runOnUiThread {
                    connected = false
                    status.text = "Connection failed: ${e.message ?: e.javaClass.simpleName}. Check External devices and adapter power."
                    connectButton.isEnabled = true
                }
            }
        }
    }

    private fun readLiveData() {
        if (!connected) return
        liveButton.isEnabled = false
        status.text = "Reading standard live-data PIDs…"
        worker.execute {
            val pids = listOf("04", "05", "0B", "0C", "0D", "0F", "11")
            val values = pids.mapNotNull { pid ->
                runCatching { ObdProtocol.decodeSensor(pid, command("01$pid")) }.getOrNull()
            }
            runOnUiThread {
                readings.text = if (values.isEmpty()) {
                    "No supported live-data responses. The vehicle may not support these PIDs, the ignition may be off, or the adapter/protocol may be incompatible."
                } else values.joinToString("\n") { "${it.label}:  ${it.value}" }
                status.text = "Live-data read complete · ${values.size} values"
                liveButton.isEnabled = connected
            }
        }
    }

    private fun readTroubleCodes() {
        if (!connected) return
        status.text = "Reading stored diagnostic trouble codes…"
        worker.execute {
            val response = runCatching { command("03") }.getOrElse { "ERROR: ${it.message}" }
            val codes = ObdProtocol.decodeTroubleCodes(response)
            runOnUiThread {
                readings.text = if (codes.isEmpty()) {
                    "No stored generic OBD-II trouble codes were returned. Raw response: ${ObdProtocol.cleanResponse(response).ifBlank { "(empty)" }}"
                } else "Stored diagnostic trouble codes:\n\n" + codes.joinToString("\n")
                status.text = "Trouble-code read complete · ${codes.size} codes"
            }
        }
    }

    private fun confirmClearCodes() {
        if (!connected) {
            status.text = "Connect an adapter first."
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Clear diagnostic trouble codes?")
            .setMessage("This sends the standard OBD-II Mode 04 clear/reset request. It may erase diagnostic information and readiness status. Fix the underlying fault first. Continue?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear codes") { _, _ ->
                status.text = "Sending Mode 04 clear request…"
                worker.execute {
                    val response = runCatching { command("04") }.getOrElse { "ERROR: ${it.message}" }
                    runOnUiThread {
                        readings.text = "Clear request response: ${ObdProtocol.cleanResponse(response)}\nRe-read codes and readiness after the vehicle completes its checks."
                        status.text = "Clear request sent · verify ECU response"
                    }
                }
            }
            .show()
    }

    private fun command(value: String): String =
        deviceManager?.obdCommand(value) ?: throw IllegalStateException("Vehicle adapter is not connected")

    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        setOnClickListener { click() }
    }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
        marginEnd = dp(5)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        deviceManager?.endObdSession()
        if (bound) try { unbindService(serviceConnection) } catch (_: IllegalArgumentException) {}
        worker.shutdownNow()
        super.onDestroy()
    }
}
