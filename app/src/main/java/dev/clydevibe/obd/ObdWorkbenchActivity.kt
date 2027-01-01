package dev.clydevibe.obd

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.speech.RecognizerIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.net.Uri
import androidx.core.content.FileProvider
import android.app.AlertDialog
import android.graphics.Typeface
import android.view.View
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.clydevibe.MainActivity
import dev.clydevibe.ui.ExternalLaunchReview
import dev.clydevibe.voice.HeyClydeWakeService
import dev.clydevibe.voice.VoiceCommandRouter
import dev.clydevibe.voice.VoiceRecognitionSettings
import dev.clydevibe.voice.VoiceFeedback
import dev.clydevibe.external.ExternalDeviceManager
import dev.clydevibe.service.TerminalService
import java.util.concurrent.Executors
import java.io.File

/** ELM327-compatible diagnostics over ClydeVibe's existing USB/Bluetooth serial bridge. */
class ObdWorkbenchActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var deviceManager: ExternalDeviceManager? = null
    private var bound = false
    private val heyClydeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val phrase = intent?.getStringExtra(HeyClydeWakeService.EXTRA_UTTERANCE).orEmpty()
            val tail = VoiceCommandRouter.wakeTail(phrase) ?: return
            if (!HeyClydeWakeService.claim(this@ObdWorkbenchActivity, intent)) return
            if (tail.isBlank()) { VoiceFeedback.speak(this@ObdWorkbenchActivity, "I'm listening."); startVoiceCommandInput() } else {
                handleVoiceCommand(tail)
                if (VoiceCommandRouter.parse(tail) != VoiceCommandRouter.Action.STOP_LISTENING) resumeHeyClyde()
            }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            deviceManager = (binder as? TerminalService.LocalBinder)?.service?.externalDevices
            status.text = if (deviceManager == null) "Device bridge is unavailable. Restart the terminal service." else "Ready · connect an adapter from External devices."
            if (!pendingVoiceAction.isNullOrBlank() && deviceManager != null) connectAdapter()
        }
        override fun onServiceDisconnected(name: ComponentName?) { deviceManager = null; connected = false }
    }
    private lateinit var status: TextView
    private lateinit var adapterInfo: TextView
    private lateinit var readings: TextView
    private lateinit var connectButton: Button
    private lateinit var liveButton: Button
    private lateinit var logButton: Button
    private lateinit var monitorButton: Button
    private lateinit var replayButton: Button
    private var replayRecording: ObdLogReplay.Recording? = null
    private var replayIndex = 0
    private var replayChartSensor: String? = null
    private lateinit var replaySensorButton: Button
    private var replaying = false
    private lateinit var liveChart: ObdLiveChartView
    private var monitoring = false
    private var monitorPids: List<String> = emptyList()
    private var monitorChartPid: String? = null
    private val logHandler = Handler(Looper.getMainLooper())
    private val logRows = mutableListOf<String>()
    private var logging = false
    private var loggingPids: List<String> = emptyList()
    private var pendingVoiceAction: String? = null
    private var connected = false
    private lateinit var customPidStore: CustomPidStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF10151D.toInt()
        window.navigationBarColor = 0xFF10151D.toInt()
        customPidStore = CustomPidStore(this)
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
        adapterInfo = TextView(this).apply {
            text = "Adapter details will appear after connection."
            textSize = 12f
            setTextColor(0xFF9BAABD.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(0xFF111A24.toInt())
        }
        root.addView(adapterInfo)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        connectButton = button("Connect") { connectAdapter() }
        liveButton = button("Read live data") { readLiveData() }.apply { isEnabled = false }
        actions.addView(connectButton, weight())
        actions.addView(liveButton, weight())
        monitorButton = button("Start monitor") { toggleLiveMonitor() }.apply { isEnabled = false }
        actions.addView(monitorButton, weight())
        root.addView(actions)
        logButton = button("Start data log") { toggleDataLogging() }.apply { isEnabled = false }
        root.addView(logButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val replayActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        replayActions.addView(button("Import CSV replay") { openCsvReplay() }, weight())
        replayButton = button("Play replay") { toggleCsvReplay() }.apply { isEnabled = false }
        replayActions.addView(replayButton, weight())
        root.addView(replayActions)
        replaySensorButton = button("Replay chart: automatic") { chooseReplayChartSensor() }.apply { isEnabled = false }
        root.addView(replaySensorButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        liveChart = ObdLiveChartView(this)
        root.addView(liveChart, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190)))
        val identifyActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        identifyActions.addView(button("Read VIN") { readVin() }, weight())
        identifyActions.addView(button("Read readiness") { readReadiness() }, weight())
        root.addView(identifyActions)
        val advancedActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        advancedActions.addView(button("Supported PIDs") { readSupportedPids() }, weight())
        advancedActions.addView(button("Freeze-frame data") { readFreezeFrame() }, weight())
        root.addView(advancedActions)
        val customActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        customActions.addView(button("Custom PIDs") { showCustomPidProfiles() }, weight())
        customActions.addView(button("Add custom PID") { addCustomPidProfile() }, weight())
        root.addView(customActions)
        val dtcActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        dtcActions.addView(button("Stored codes") { readTroubleCodes() }, weight())
        dtcActions.addView(button("Pending codes") { readTroubleCodes("07", "47", "Pending") }, weight())
        root.addView(dtcActions)
        val permanentActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        permanentActions.addView(button("Permanent codes") { readTroubleCodes("0A", "4A", "Permanent") }, weight())
        permanentActions.addView(button("Clear codes…") { confirmClearCodes() }, weight())
        root.addView(permanentActions)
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
        pendingVoiceAction = intent.getStringExtra("dev.clydevibe.obd.VOICE_ACTION")
        bound = bindService(Intent(this, TerminalService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun openCsvReplay() {
        if (logging || monitoring || replaying) {
            status.text = "Stop live monitoring, CSV recording, and any current replay before importing another file."
            return
        }
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { startActivityForResult(picker, 92) } catch (e: Exception) {
            status.text = "Could not open the CSV file picker: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun loadCsvReplay(uri: Uri) {
        try {
            val csvText = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalArgumentException("The selected file could not be read.")
            val recording = ObdLogReplay.parse(csvText)
            replaying = false
            logHandler.removeCallbacks(replayTick)
            replayRecording = recording
            replayIndex = 0
            replayChartSensor = ObdLogReplay.defaultChartSensor(recording)
            replaySensorButton.isEnabled = true
            replaySensorButton.text = "Replay chart: ${replayChartSensor ?: "automatic"}"
            replayButton.isEnabled = true
            replayButton.text = "Play replay"
            liveChart.clear()
            showReplaySample(0)
            status.text = "CSV replay loaded · ${recording.samples.size} samples · ${recording.sensorHeaders.size} sensors"
        } catch (e: Exception) {
            replayRecording = null
            replayChartSensor = null
            replaySensorButton.isEnabled = false
            replaySensorButton.text = "Replay chart: automatic"
            replayButton.isEnabled = false
            status.text = "Could not import OBD CSV: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun toggleCsvReplay() {
        val recording = replayRecording ?: return
        if (logging || monitoring) {
            status.text = "Stop live monitoring and CSV recording before replay."
            return
        }
        if (replaying) {
            replaying = false
            logHandler.removeCallbacks(replayTick)
            replayButton.text = "Resume replay"
            status.text = "Replay paused · sample ${replayIndex + 1} of ${recording.samples.size}"
            return
        }
        if (replayIndex >= recording.samples.size - 1) {
            replayIndex = 0
            liveChart.clear()
            showReplaySample(0)
        }
        if (recording.samples.size == 1) {
            replayButton.text = "Replay again"
            status.text = "Replay complete · 1 sample"
            return
        }
        replaying = true
        replayButton.text = "Pause replay"
        val firstDelay = (recording.samples[1].timestampMs - recording.samples[0].timestampMs).coerceIn(100L, 2000L)
        logHandler.postDelayed(replayTick, firstDelay)
    }

    private val replayTick: Runnable = object : Runnable {
        override fun run() {
            val recording = replayRecording ?: return
            if (!replaying) return
            if (replayIndex >= recording.samples.lastIndex) {
                replaying = false
                replayButton.text = "Replay again"
                status.text = "Replay complete · ${recording.samples.size} samples"
                return
            }
            replayIndex++
            showReplaySample(replayIndex)
            if (replayIndex >= recording.samples.lastIndex) {
                replaying = false
                replayButton.text = "Replay again"
                status.text = "Replay complete · ${recording.samples.size} samples"
            } else {
                val currentTime = recording.samples[replayIndex].timestampMs
                val nextTime = recording.samples[replayIndex + 1].timestampMs
                val delay = (nextTime - currentTime).coerceIn(100L, 2000L)
                logHandler.postDelayed(this, delay)
            }
        }
    }

    private fun chooseReplayChartSensor() {
        val recording = replayRecording ?: return
        val options = listOf("Automatic") + recording.sensorHeaders
        val selected = (replayChartSensor?.let { recording.sensorHeaders.indexOf(it) + 1 } ?: 0).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Choose replay chart sensor")
            .setSingleChoiceItems(options.toTypedArray(), selected) { dialog, which ->
                replayChartSensor = options.getOrNull(which)?.takeUnless { it == "Automatic" }
                    ?: ObdLogReplay.defaultChartSensor(recording)
                replaySensorButton.text = "Replay chart: ${replayChartSensor ?: "automatic"}"
                redrawReplayChart()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun redrawReplayChart() {
        liveChart.clear()
        if (replayRecording == null) return
        for (index in 0..replayIndex) {
            val recording = replayRecording ?: return
            if (recording.samples.getOrNull(index) == null) continue
            val header = replayChartSensor ?: recording.sensorHeaders.firstOrNull() ?: continue
            val point = ObdLogReplay.chartPoint(recording, header, index) ?: continue
            liveChart.addSample(point.label, point.displayValue, point.numericValue)
        }
    }

    private fun showReplaySample(index: Int) {
        val recording = replayRecording ?: return
        val sample = recording.samples.getOrNull(index) ?: return
        val chartHeader = replayChartSensor ?: recording.sensorHeaders.firstOrNull()
        val point = chartHeader?.let { ObdLogReplay.chartPoint(recording, it, index) }
        if (point != null) liveChart.addSample(point.label, point.displayValue, point.numericValue)
        readings.text = "Offline CSV replay · sample ${index + 1} / ${recording.samples.size}\n" +
            "Recorded: ${sample.timestampMs}\n\n" +
            sample.values.entries.joinToString("\n") { "${it.key}:  ${it.value}" }
        status.text = "Offline replay · ${index + 1} / ${recording.samples.size}"
    }

    private fun registerHeyClydeReceiver() {
        HeyClydeWakeService.register(this, heyClydeReceiver)
    }

    private fun startVoiceCommandInput() {
        if (HeyClydeWakeService.isEnabled(this)) {
            startService(Intent(this, HeyClydeWakeService::class.java).setAction(HeyClydeWakeService.ACTION_PAUSE))
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            VoiceRecognitionSettings.applyDictation(this@ObdWorkbenchActivity, this)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a vehicle workbench command")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try { startActivityForResult(intent, 91) } catch (_: Exception) {
            status.text = "Speech recognition is unavailable on this device."
            resumeHeyClyde()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 92) {
            if (resultCode == RESULT_OK) data?.data?.let(::loadCsvReplay)
            return
        }
        if (requestCode != 91) return
        if (resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                handleVoiceCommand(spoken)
                if (VoiceCommandRouter.parse(spoken) != VoiceCommandRouter.Action.STOP_LISTENING) resumeHeyClyde()
            } else resumeHeyClyde()
        } else resumeHeyClyde()
    }

    private fun handleVoiceCommand(spoken: String) {
        val action = VoiceCommandRouter.parse(spoken)
        VoiceCommandRouter.agentNavigationRoute(action)?.let {
            dispatchMainVoiceAction(it)
            return
        }
        when (action) {
            VoiceCommandRouter.Action.OPEN_IDE -> { VoiceFeedback.speak(this, "Returning to the project IDE."); dispatchMainVoiceAction("open_ide") }
            VoiceCommandRouter.Action.OPEN_OBD -> { VoiceFeedback.speak(this, "Vehicle workbench is already open."); status.text = "Vehicle workbench is already open." }
            VoiceCommandRouter.Action.OPEN_EXTERNAL_DEVICES -> dispatchMainVoiceAction("external_devices")
            VoiceCommandRouter.Action.OPEN_SETTINGS -> dispatchMainVoiceAction("settings")
            VoiceCommandRouter.Action.OPEN_API_WORKBENCH -> {
                val project = dev.clydevibe.env.AgentProfileStore(this).active()?.projectPath ?: "/root"
                startActivity(Intent(this, dev.clydevibe.ui.ApiWorkbenchActivity::class.java)
                    .putExtra(dev.clydevibe.ui.ApiWorkbenchActivity.EXTRA_PROJECT, project))
            }
            VoiceCommandRouter.Action.OPEN_CALIBRATION -> dispatchMainVoiceAction("calibration")
            VoiceCommandRouter.Action.SHOW_SHORTCUTS -> dispatchMainVoiceAction("shortcuts")
            VoiceCommandRouter.Action.NEW_OPENCODE -> dispatchMainVoiceAction("new_opencode")
            VoiceCommandRouter.Action.NEW_CODEX -> dispatchMainVoiceAction("new_codex")
            VoiceCommandRouter.Action.NEW_CLAUDE -> dispatchMainVoiceAction("new_claude")
            VoiceCommandRouter.Action.NEW_GROK -> dispatchMainVoiceAction("new_grok")
            VoiceCommandRouter.Action.NEW_FREEBUFF -> dispatchMainVoiceAction("new_freebuff")
            VoiceCommandRouter.Action.NEW_SHELL -> dispatchMainVoiceAction("new_shell")
            VoiceCommandRouter.Action.DISCOVER_SUPPORTED_PIDS -> runVoiceVehicleAction("pids")
            VoiceCommandRouter.Action.READ_FREEZE_FRAME -> runVoiceVehicleAction("freeze")
            VoiceCommandRouter.Action.READ_LIVE_DATA -> runVoiceVehicleAction("live")
            VoiceCommandRouter.Action.READ_VIN -> runVoiceVehicleAction("vin")
            VoiceCommandRouter.Action.READ_READINESS -> runVoiceVehicleAction("readiness")
            VoiceCommandRouter.Action.READ_STORED_CODES -> runVoiceVehicleAction("stored")
            VoiceCommandRouter.Action.READ_PENDING_CODES -> runVoiceVehicleAction("pending")
            VoiceCommandRouter.Action.READ_PERMANENT_CODES -> runVoiceVehicleAction("permanent")
            VoiceCommandRouter.Action.CLEAR_CODES -> runVoiceVehicleAction("clear")
            VoiceCommandRouter.Action.START_DATA_LOG -> runVoiceVehicleAction("log")
            VoiceCommandRouter.Action.STOP_DATA_LOG -> runVoiceVehicleAction("stoplog")
            VoiceCommandRouter.Action.START_LIVE_MONITOR -> runVoiceVehicleAction("monitor")
            VoiceCommandRouter.Action.STOP_LIVE_MONITOR -> runVoiceVehicleAction("stopmonitor")
            VoiceCommandRouter.Action.STOP_LISTENING -> {
                VoiceFeedback.speak(this, "Hey Clyde is stopping.")
                startService(Intent(this, HeyClydeWakeService::class.java).setAction(HeyClydeWakeService.ACTION_STOP))
            }
            VoiceCommandRouter.Action.BUILD_HELP, VoiceCommandRouter.Action.TEST_HELP -> {
                VoiceFeedback.speak(this, "Opening the project IDE. Review the build or test task before running.")
                dispatchMainVoiceAction("open_ide")
            }
            else -> {
                VoiceFeedback.speak(this, "I heard your request. Use the project IDE for coding and agent commands.")
                readings.text = "Voice request: $spoken\nUse the project IDE for coding and agent commands."
            }
        }
    }

    private fun dispatchMainVoiceAction(action: String) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(ExternalLaunchReview.EXTRA_VOICE_ACTION, action)
                .putExtra(ExternalLaunchReview.EXTRA_INTERNAL_VOICE_TOKEN,
                    ExternalLaunchReview.voiceHandoffs.issue(action, android.os.SystemClock.elapsedRealtime())),
        )
    }

    private fun resumeHeyClyde() {
        if (HeyClydeWakeService.isEnabled(this)) {
            startService(Intent(this, HeyClydeWakeService::class.java).setAction(HeyClydeWakeService.ACTION_RESUME))
        }
    }

    override fun onResume() {
        super.onResume()
        registerHeyClydeReceiver()
    }

    override fun onPause() {
        try { unregisterReceiver(heyClydeReceiver) } catch (_: IllegalArgumentException) {}
        super.onPause()
    }

    private fun connectAdapter() {
        val manager = deviceManager
        if (manager == null) {
            status.text = "Device bridge is starting. Wait a moment and retry."
            return
        }
        if (connected) manager.endObdSession()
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
                val adapterIdentity = runCatching { ObdProtocol.cleanResponse(manager.obdCommand("ATI")).ifBlank { "Not reported" } }.getOrDefault("Not reported")
                val adapterDescription = runCatching { ObdProtocol.cleanResponse(manager.obdCommand("AT@1")).ifBlank { "Not reported" } }.getOrDefault("Not reported")
                val detectedProtocol = runCatching { ObdProtocol.cleanResponse(manager.obdCommand("ATDP")).ifBlank { "Not reported" } }.getOrDefault("Not reported")
                val protocolNumber = runCatching { ObdProtocol.cleanResponse(manager.obdCommand("ATDPN")).ifBlank { "Not reported" } }.getOrDefault("Not reported")
                runOnUiThread {
                    connected = true
                    status.text = "Adapter connected · ECU response: ${ObdProtocol.cleanResponse(protocol).ifBlank { "not detected" }}"
                    adapterInfo.text = "Adapter-reported identity (unverified): $adapterIdentity\nDescription: $adapterDescription\nDetected protocol: $detectedProtocol · ELM protocol code: $protocolNumber"
                    liveButton.isEnabled = true
                    logButton.isEnabled = true
                    monitorButton.isEnabled = true
                    connectButton.text = "Reconnect"
                    connectButton.isEnabled = true
                    pendingVoiceAction?.let { action ->
                        pendingVoiceAction = null
                        runVoiceVehicleAction(action)
                    }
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
            // Query only PIDs the ECU advertised; unsupported requests waste adapter time.
            val supported = linkedSetOf<Int>()
            var base = 0
            while (base <= 0xC0) {
                val page = runCatching {
                    ObdProtocol.decodeSupportedPids(command("01%02X".format(base)), base)
                }.getOrDefault(emptyList())
                if (page.isEmpty()) break
                supported += page
                if (base + 0x20 !in page) break
                base += 0x20
            }
            val pids = ObdProtocol.liveSensorDefinitions
                .map { it.pid }
                .filter { it.toInt(16) in supported }
            val values = pids.mapNotNull { pid ->
                runCatching { ObdProtocol.decodeSensor(pid, command("01$pid")) }.getOrNull()
            }
            runOnUiThread {
                readings.text = if (values.isEmpty()) {
                    "No supported live-data responses. The vehicle may not support these PIDs, the ignition may be off, or the adapter/protocol may be incompatible."
                } else values.joinToString("\n") { "${it.label}:  ${it.value}" }
                status.text = "Live-data read complete · ${values.size} supported sensor values"
                liveButton.isEnabled = connected
            }
        }
    }

    private val monitorTick: Runnable = object : Runnable {
        override fun run() {
            if (!monitoring || !connected) return
            worker.execute {
                val values = monitorPids.mapNotNull { pid ->
                    runCatching { ObdProtocol.decodeSensor(pid, command("01$pid")) }.getOrNull()
                }
                val chartValue = values.firstOrNull { ObdProtocol.liveSensorDefinitions.firstOrNull { d -> d.pid == monitorChartPid }?.label == it.label }
                    ?: values.firstOrNull()
                val number = chartValue?.value?.let { Regex("-?\\d+(?:\\.\\d+)?").find(it)?.value?.toFloatOrNull() }
                runOnUiThread {
                    if (!monitoring) return@runOnUiThread
                    if (chartValue != null && number != null) liveChart.addSample(chartValue.label, chartValue.value, number)
                    readings.text = if (values.isEmpty()) "No supported live sensor responses. Check adapter connection and ignition state."
                        else values.joinToString("\n") { "${it.label}:  ${it.value}" }
                    status.text = "Live monitor · ${values.size} sensors · ${liveChart.sampleCount} chart samples"
                    logHandler.postDelayed(monitorTick, 1000)
                }
            }
        }
    }

    private fun toggleLiveMonitor() {
        if (!connected) return
        if (!monitoring && replaying) { status.text = "Pause the offline replay before starting live monitoring."; return }
        if (monitoring) {
            monitoring = false
            logHandler.removeCallbacks(monitorTick)
            monitorButton.text = "Start monitor"
            logButton.isEnabled = true
            status.text = "Live monitor stopped · ${liveChart.sampleCount} chart samples retained"
            return
        }
        if (logging) {
            status.text = "Stop the CSV logger before starting the live monitor."
            return
        }
        monitoring = true
        monitorButton.text = "Stop monitor"
        logButton.isEnabled = false
        liveChart.clear()
        status.text = "Discovering supported sensors for live monitoring…"
        worker.execute {
            val supported = linkedSetOf<Int>()
            var base = 0
            while (base <= 0xC0 && monitoring) {
                val page = runCatching {
                    ObdProtocol.decodeSupportedPids(command("01%02X".format(base)), base)
                }.getOrDefault(emptyList())
                if (page.isEmpty()) break
                supported += page
                if (base + 0x20 !in page) break
                base += 0x20
            }
            val selected = ObdProtocol.liveSensorDefinitions.map { it.pid }.filter { it.toInt(16) in supported }
            runOnUiThread {
                if (!monitoring) return@runOnUiThread
                if (selected.isEmpty()) {
                    monitoring = false
                    monitorButton.text = "Start monitor"
                    logButton.isEnabled = true
                    status.text = "No supported live sensors found; monitor not started."
                    return@runOnUiThread
                }
                monitorPids = selected
                monitorChartPid = selected.firstOrNull { it == "0C" } ?: selected.first()
                status.text = "Monitoring ${selected.size} ECU-supported sensors · chart: ${ObdProtocol.liveSensorDefinitions.first { it.pid == monitorChartPid }.label}"
                logHandler.post(monitorTick)
            }
        }
    }

    private fun readSupportedPids() {
        if (!connected) return
        status.text = "Discovering supported standard OBD-II PIDs…"
        worker.execute {
            val supported = linkedSetOf<Int>()
            var base = 0
            while (base <= 0xC0) {
                val response = runCatching { command("01%02X".format(base)) }.getOrNull() ?: break
                val page = ObdProtocol.decodeSupportedPids(response, base)
                if (page.isEmpty()) break
                supported += page
                if (base + 0x20 !in page) break
                base += 0x20
            }
            runOnUiThread {
                readings.text = if (supported.isEmpty()) {
                    "The ECU did not return a valid supported-PID bitmap. Check ignition state, protocol, and adapter."
                } else {
                    "Supported standard Mode 01 PIDs (${supported.size}):\n\n" +
                        supported.sorted().joinToString("  ") { "%02X".format(it) } +
                        "\n\nLive-data decoding is available for all listed sensor definitions."
                }
                status.text = "PID discovery complete · ${supported.size} supported"
            }
        }
    }

    private fun showCustomPidProfiles() {
        val profiles = customPidStore.all()
        if (profiles.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Custom read-only PIDs")
                .setMessage("No custom Mode 22 definitions are saved. Add a definition using the vehicle manufacturer's service documentation. Only read requests are sent; no ECU write service is available here.")
                .setPositiveButton("Add custom PID") { _, _ -> addCustomPidProfile() }
                .setNegativeButton("Close", null)
                .show()
            return
        }
        val labels = profiles.map { it.name + " · Mode 22 " + it.pid.uppercase() }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Custom read-only PIDs")
            .setItems(labels) { _, index ->
                val selected = profiles[index]
                AlertDialog.Builder(this)
                    .setTitle(selected.name)
                    .setMessage("Mode 22 PID: ${selected.pid.uppercase()}\nData bytes: ${selected.byteCount}\nSigned: ${selected.signed}\nScale: ${selected.scale}\nOffset: ${selected.offset}\nRange: ${selected.minValue ?: "—"} to ${selected.maxValue ?: "—"}\nUnits: ${selected.units.ifBlank { "raw" }}")
                    .setPositiveButton("Read now") { _, _ -> readCustomPid(selected) }
                    .setNeutralButton("Delete") { _, _ ->
                        AlertDialog.Builder(this)
                            .setTitle("Delete ${selected.name}?")
                            .setMessage("This removes the local PID definition. It does not change the vehicle.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete") { _, _ ->
                                customPidStore.delete(selected.name)
                                readings.text = "Deleted custom PID definition: ${selected.name}"
                            }
                            .show()
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
            .setNeutralButton("Add new") { _, _ -> addCustomPidProfile() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun addCustomPidProfile() {
        val name = android.widget.EditText(this).apply {
            hint = "Name (e.g. Transmission temperature)"
            setSingleLine(true)
            setTextColor(0xffdce6f2.toInt())
        }
        val pid = android.widget.EditText(this).apply {
            hint = "4-digit hex PID (e.g. F190)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(0xffdce6f2.toInt())
        }
        val bytes = android.widget.EditText(this).apply {
            hint = "Data bytes (1–4)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText("2")
            setTextColor(0xffdce6f2.toInt())
        }
        val scale = android.widget.EditText(this).apply {
            hint = "Scale"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            setText("1.0")
            setTextColor(0xffdce6f2.toInt())
        }
        val offset = android.widget.EditText(this).apply {
            hint = "Offset"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            setText("0.0")
            setTextColor(0xffdce6f2.toInt())
        }
        val units = android.widget.EditText(this).apply {
            hint = "Units (optional, e.g. °C, kPa)"
            setSingleLine(true)
            setTextColor(0xffdce6f2.toInt())
        }
        val minValue = android.widget.EditText(this).apply {
            hint = "Minimum value (optional)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            setTextColor(0xffdce6f2.toInt())
        }
        val maxValue = android.widget.EditText(this).apply {
            hint = "Maximum value (optional)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            setTextColor(0xffdce6f2.toInt())
        }
        val signed = android.widget.CheckBox(this).apply {
            text = "Signed two's-complement response"
            setTextColor(0xffdce6f2.toInt())
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            listOf(name, pid, bytes, scale, offset, units, minValue, maxValue, signed).forEach { addView(it, LinearLayout.LayoutParams(-1, dp(48))) }
        }
        AlertDialog.Builder(this)
            .setTitle("Add manufacturer-specific read-only PID")
            .setMessage("Use the exact Mode 22 PID, response length, signedness, scale, and offset from trusted service documentation. This creates a read-only request; it does not write or tune the ECU.")
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save definition") { _, _ ->
                val definition = runCatching {
                    CustomPidSupport.Definition(
                        name = name.text.toString().trim(),
                        pid = pid.text.toString().trim().uppercase(),
                        byteCount = bytes.text.toString().toInt(),
                        signed = signed.isChecked,
                        scale = scale.text.toString().toDouble(),
                        offset = offset.text.toString().toDouble(),
                        units = units.text.toString().trim(),
                        minValue = minValue.text.toString().trim().takeIf { it.isNotEmpty() }?.toDouble(),
                        maxValue = maxValue.text.toString().trim().takeIf { it.isNotEmpty() }?.toDouble(),
                    ).also(CustomPidSupport::validate)
                }.getOrElse {
                    readings.text = "Custom PID not saved: ${it.message ?: "invalid definition"}"
                    return@setPositiveButton
                }
                runCatching { customPidStore.save(definition) }.onSuccess {
                    readings.text = "Saved read-only Mode 22 PID: ${definition.name} · ${definition.pid.uppercase()}"
                }.onFailure {
                    readings.text = "Could not save custom PID: ${it.message ?: it.javaClass.simpleName}"
                }
            }
            .show()
    }

    private fun readCustomPid(definition: CustomPidSupport.Definition) {
        if (!connected) {
            status.text = "Connect to a vehicle adapter before reading custom PIDs."
            return
        }
        if (monitoring || logging || replaying) {
            status.text = "Stop live monitoring, CSV logging, and replay before reading a custom PID."
            return
        }
        status.text = "Reading custom Mode 22 PID ${definition.pid.uppercase()}…"
        worker.execute {
            val result = runCatching {
                val response = command("22" + definition.pid.uppercase())
                CustomPidSupport.decode(definition, response)
                    ?: throw IllegalStateException("The ECU did not return a complete response for this custom PID.")
            }
            runOnUiThread {
                result.onSuccess {
                    readings.text = "${it.label}: ${it.value}\n\nRead-only Mode 22 response."
                    status.text = "Custom PID read complete · ${definition.name}"
                }.onFailure {
                    readings.text = "Custom PID read failed: ${it.message ?: it.javaClass.simpleName}"
                    status.text = "Custom PID unavailable · verify the vehicle-specific PID definition and adapter."
                }
            }
        }
    }

    private fun readFreezeFrame() {
        if (!connected) return
        status.text = "Reading Mode 02 freeze-frame snapshot…"
        worker.execute {
            val pids = ObdProtocol.liveSensorDefinitions.map { it.pid }
            val values = pids.mapNotNull { pid ->
                val response = runCatching { command("02${pid}00") }.getOrNull() ?: return@mapNotNull null
                ObdProtocol.decodeFreezeFrameSensor(pid, response)
            }
            runOnUiThread {
                readings.text = if (values.isEmpty()) {
                    "No supported freeze-frame values were returned. Freeze-frame availability depends on ECU support and stored fault conditions."
                } else "Freeze-frame snapshot (Mode 02):\n\n" + values.joinToString("\n") { "${it.label}:  ${it.value}" }
                status.text = "Freeze-frame read complete · ${values.size} values"
            }
        }
    }

    private fun readTroubleCodes(mode: String = "03", responsePrefix: String = "43", label: String = "Stored") {
        if (!connected) return
        status.text = "Reading $label diagnostic trouble codes…"
        worker.execute {
            val response = runCatching { command(mode) }.getOrElse { "ERROR: ${it.message}" }
            val codes = ObdProtocol.decodeTroubleCodes(response, responsePrefix)
            runOnUiThread {
                readings.text = if (codes.isEmpty()) {
                    "No $label generic OBD-II trouble codes were returned. Raw response: ${ObdProtocol.cleanResponse(response).ifBlank { "(empty)" }}"
                } else "$label diagnostic trouble codes:\n\n" + codes.joinToString("\n")
                status.text = "$label-code read complete · ${codes.size} codes"
            }
        }
    }

    private fun readVin() {
        if (!connected) return
        status.text = "Requesting vehicle identification number…"
        worker.execute {
            val response = runCatching { command("0902") }.getOrElse { "ERROR: ${it.message}" }
            val vin = ObdProtocol.decodeVin(response)
            runOnUiThread {
                readings.text = vin?.let { "Vehicle identification number:\n$it" }
                    ?: "VIN was not returned by this ECU. Raw response: ${ObdProtocol.cleanResponse(response)}"
                status.text = if (vin == null) "VIN unavailable" else "Vehicle identified"
            }
        }
    }

    private fun readReadiness() {
        if (!connected) return
        status.text = "Reading emissions readiness status…"
        worker.execute {
            val response = runCatching { command("0101") }.getOrElse { "ERROR: ${it.message}" }
            val readiness = ObdProtocol.decodeReadiness(response)
            runOnUiThread {
                readings.text = readiness?.let {
                    val monitorSummary = if (it.monitors.isEmpty()) "No supported readiness monitors were reported." else
                        it.monitors.joinToString("\n") { monitor ->
                            "${if (monitor.complete) "✓" else "○"}  ${monitor.name}: ${if (monitor.complete) "Complete" else "Not complete"}"
                        }
                    "Readiness · ${if (it.compressionIgnition) "compression ignition" else "spark ignition"}\n" +
                        "Malfunction indicator lamp: ${if (it.malfunctionIndicatorOn) "ON" else "OFF"}\n" +
                        "Stored DTC count: ${it.storedTroubleCodeCount}\n\n" + monitorSummary +
                        "\n\nRaw monitor bytes: ${it.monitorBytes.joinToString(" ") { b -> "%02X".format(b) }}"
                } ?: "Readiness status unavailable. Raw response: ${ObdProtocol.cleanResponse(response)}"
                status.text = if (readiness == null) "Readiness unavailable" else "Readiness status read"
            }
        }
    }

    private fun runVoiceVehicleAction(action: String) {
        if (!connected) {
            pendingVoiceAction = action
            connectAdapter()
            return
        }
        when (action) {
            "pids" -> readSupportedPids()
            "freeze" -> readFreezeFrame()
            "vin" -> readVin()
            "readiness" -> readReadiness()
            "live" -> readLiveData()
            "stored" -> readTroubleCodes()
            "pending" -> readTroubleCodes("07", "47", "Pending")
            "permanent" -> readTroubleCodes("0A", "4A", "Permanent")
            "clear" -> confirmClearCodes()
            "log" -> if (!logging) toggleDataLogging()
            "stoplog" -> if (logging) toggleDataLogging() else status.text = "No vehicle data log is active."
            "monitor" -> if (!monitoring) toggleLiveMonitor() else status.text = "Live monitor is already running."
            "stopmonitor" -> if (monitoring) toggleLiveMonitor() else status.text = "No live monitor is active."
        }
    }

    private val logTick: Runnable = object : Runnable {
        override fun run() {
            if (!logging || !connected) return
            worker.execute {
                val timestamp = System.currentTimeMillis()
                val pids = loggingPids
                val values = pids.map { pid ->
                    runCatching { ObdProtocol.decodeSensor(pid, command("01$pid"))?.value.orEmpty() }.getOrDefault("")
                }
                synchronized(logRows) {
                    if (logging) logRows.add((listOf(timestamp.toString()) + values).joinToString(",") { csv(it) })
                }
                runOnUiThread {
                    if (logging) {
                        status.text = "Recording vehicle data · ${synchronized(logRows) { logRows.size - 1 }} samples"
                        logHandler.postDelayed(logTick, 500)
                    }
                }
            }
        }
    }

    private fun toggleDataLogging() {
        if (!connected) return
        if (!logging && monitoring) { status.text = "Stop the live monitor before starting CSV logging."; return }
        if (!logging && replaying) { status.text = "Pause the offline replay before starting CSV logging."; return }
        if (logging) {
            logging = false
            logHandler.removeCallbacks(logTick)
            logButton.text = "Start data log"
            status.text = "Data log stopped · ${logRows.size - 1} samples"
            exportDataLog()
        } else {
            logging = true
            loggingPids = emptyList()
            synchronized(logRows) { logRows.clear() }
            logButton.text = "Stop and export log"
            status.text = "Discovering supported sensors for the data log…"
            worker.execute {
                val supported = linkedSetOf<Int>()
                var base = 0
                while (base <= 0xC0 && logging) {
                    val page = runCatching {
                        ObdProtocol.decodeSupportedPids(command("01%02X".format(base)), base)
                    }.getOrDefault(emptyList())
                    if (page.isEmpty()) break
                    supported += page
                    if (base + 0x20 !in page) break
                    base += 0x20
                }
                val selected = ObdProtocol.liveSensorDefinitions
                    .map { it.pid }
                    .filter { it.toInt(16) in supported }
                runOnUiThread {
                    if (!logging) return@runOnUiThread
                    if (selected.isEmpty()) {
                        logging = false
                        logButton.text = "Start data log"
                        status.text = "No supported live sensors were found; data logging was not started."
                        return@runOnUiThread
                    }
                    loggingPids = selected
                    val headers = selected.mapNotNull { pid ->
                        ObdProtocol.liveSensorDefinitions.firstOrNull { it.pid == pid }?.label
                    }
                    synchronized(logRows) {
                        logRows.add((listOf("timestamp_ms") + headers).joinToString(",") { csv(it) })
                    }
                    status.text = "Recording ${selected.size} supported sensors…"
                    logHandler.post(logTick)
                }
            }
        }
    }

    private fun csv(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""

    private fun exportDataLog() {
        val rows = synchronized(logRows) { logRows.toList() }
        if (rows.size <= 1) {
            status.text = "No samples were recorded."
            return
        }
        try {
            val file = File(cacheDir, "obd-log-${System.currentTimeMillis()}.csv")
            file.writeText(rows.joinToString("\n"))
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "Export vehicle data log"))
        } catch (e: Exception) {
            status.text = "Could not export data log: ${e.message ?: e.javaClass.simpleName}"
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
        logging = false
        monitoring = false
        replaying = false
        logHandler.removeCallbacks(logTick)
        logHandler.removeCallbacks(monitorTick)
        logHandler.removeCallbacks(replayTick)
        if (::monitorButton.isInitialized) monitorButton.text = "Start monitor"
        try { unregisterReceiver(heyClydeReceiver) } catch (_: IllegalArgumentException) {}
        deviceManager?.endObdSession()
        if (bound) try { unbindService(serviceConnection) } catch (_: IllegalArgumentException) {}
        worker.shutdownNow()
        super.onDestroy()
    }
}
