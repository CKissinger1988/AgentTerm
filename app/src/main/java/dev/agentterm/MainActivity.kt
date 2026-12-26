package dev.agentterm

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.content.res.Configuration
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.widget.EditText
import dev.agentterm.env.AppEnv
import dev.agentterm.env.AppUpdateManager
import dev.agentterm.env.FileUtil
import dev.agentterm.env.Installer
import dev.agentterm.env.SessionKind
import dev.agentterm.service.TerminalService
import dev.agentterm.term.TerminalSession
import dev.agentterm.ui.ExtraKeysView
import dev.agentterm.ui.TerminalView

class MainActivity : Activity(), TerminalSession.Listener, TerminalView.Callbacks {
    private companion object {
        const val REQUEST_BLUETOOTH_CONNECT = 2
        const val REQUEST_BLE_SCAN = 3
    }

    private lateinit var env: AppEnv
    private lateinit var termView: TerminalView
    private lateinit var extraKeys: ExtraKeysView
    private lateinit var tabsRow: LinearLayout
    private lateinit var overlay: LinearLayout
    private lateinit var overlayStage: TextView
    private lateinit var overlayBar: ProgressBar
    private lateinit var overlayRetry: Button

    private var service: TerminalService? = null
    private var current: TerminalSession? = null
    private var installing = false
    private var pendingKind: SessionKind? = null

    private val dp get() = resources.displayMetrics.density

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val svc = (binder as TerminalService.LocalBinder).service
            service = svc
            svc.uiListener = this@MainActivity
            svc.onSessionsChanged = { refreshTabs() }
            svc.onExitRequested = { finish() }
            if (current == null || current?.isRunning != true) current = svc.sessions.lastOrNull()
            attachCurrent()
            maybeStartFirstSession()
        }

        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    // =========================================================================================
    // Lifecycle
    // =========================================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        env = AppEnv(this)
        buildUi()
        pendingKind = kindFrom(intent)
        if (env.autoUpdate) maybeCheckAppUpdate()

        val svcIntent = Intent(this, TerminalService::class.java)
        startForegroundService(svcIntent)
        bindService(svcIntent, connection, Context.BIND_AUTO_CREATE)

        if (!env.isInstalled()) startInstall() else maybeStartFirstSession()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        kindFrom(intent)?.let { openSession(it) }
    }

    override fun onDestroy() {
        service?.let {
            if (it.uiListener === this) it.uiListener = null
            it.onSessionsChanged = null
            it.onExitRequested = null
        }
        try { unbindService(connection) } catch (_: IllegalArgumentException) {}
        super.onDestroy()
    }

    override fun onBackPressed() {
        // Keep sessions running; use the notification's Exit action (or `exit` in each tab) to quit.
        moveTaskToBack(true)
    }

    @Deprecated("Deprecated in Android API 33; permission result is still delivered to this callback.")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_BLUETOOTH_CONNECT) {
            if (grantResults.isNotEmpty() &&
                grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED }
            ) {
                showExternalDevices()
            } else {
                Toast.makeText(this, "Bluetooth permissions are needed to list paired and scan for BLE serial devices.", Toast.LENGTH_LONG).show()
            }
        } else if (requestCode == REQUEST_BLE_SCAN) {
            if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) scanBleAdapters()
            else Toast.makeText(this, "Location permission is needed to scan for BLE devices on this Android version.", Toast.LENGTH_LONG).show()
        }
    }

    private fun kindFrom(i: Intent?): SessionKind? {
        if (i?.action != "dev.agentterm.OPEN_SESSION") return null
        return try { SessionKind.valueOf(i.getStringExtra("kind") ?: return null) } catch (_: IllegalArgumentException) { null }
    }

    // =========================================================================================
    // UI construction
    // =========================================================================================

    private fun buildUi() {
        val isTablet = (resources.configuration.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK) >=
            Configuration.SCREENLAYOUT_SIZE_LARGE
        val barHeight = if (isTablet) 48 else 44
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0E1116.toInt())
            fitsSystemWindows = true
        }

        // Top bar: tabs + new + menu
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF161B22.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }
        val tabsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        tabsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabsScroll.addView(tabsRow)
        bar.addView(tabsScroll, LinearLayout.LayoutParams(0, (barHeight * dp).toInt(), 1f))
        val plus = barButton("+") { showNewMenu(it) }
        val more = barButton("⋮") { showMainMenu(it) }
        bar.addView(plus)
        bar.addView(more)
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Terminal + install overlay
        val frame = FrameLayout(this)
        termView = TerminalView(this).apply {
            callbacks = this@MainActivity
            fontSizeSp = env.fontSizeSp
        }
        frame.addView(termView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay = buildOverlay()
        overlay.visibility = View.GONE
        frame.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        extraKeys = ExtraKeysView(this, termView)
        root.addView(extraKeys, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        setContentView(root)
    }

    private fun barButton(label: String, onClick: (View) -> Unit) = TextView(this).apply {
        text = label
        textSize = 20f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        minWidth = (44 * dp).toInt()
        minHeight = (44 * dp).toInt()
        setOnClickListener(onClick)
    }

    private fun buildOverlay(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF0E1116.toInt())
            setPadding((24 * dp).toInt(), 0, (24 * dp).toInt(), 0)
            isClickable = true
        }
        box.addView(TextView(this).apply {
            text = "Setting up Linux environment"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        overlayStage = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF9DA7B3.toInt())
            gravity = Gravity.CENTER
            setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
        }
        box.addView(overlayStage)
        overlayBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        box.addView(overlayBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        overlayRetry = Button(this).apply {
            text = "Retry"
            visibility = View.GONE
            setOnClickListener { startInstall() }
        }
        box.addView(overlayRetry)
        return box
    }

    // =========================================================================================
    // Install flow
    // =========================================================================================

    private fun startInstall() {
        if (installing) return
        installing = true
        overlay.visibility = View.VISIBLE
        overlayRetry.visibility = View.GONE
        overlayBar.isIndeterminate = true
        overlayStage.text = "Starting…"
        Thread({
            try {
                Installer(env).install { stage, fraction ->
                    runOnUiThread {
                        overlayStage.text = stage
                        if (fraction < 0f) overlayBar.isIndeterminate = true
                        else { overlayBar.isIndeterminate = false; overlayBar.progress = (fraction * 1000).toInt() }
                    }
                }
                runOnUiThread {
                    installing = false
                    overlay.visibility = View.GONE
                    maybeStartFirstSession()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    installing = false
                    overlayBar.isIndeterminate = false
                    overlayBar.progress = 0
                    overlayStage.text = "Setup failed: ${e.message ?: e.javaClass.simpleName}\n\nCheck your connection and try again."
                    overlayRetry.visibility = View.VISIBLE
                }
            }
        }, "installer").start()
    }

    private fun maybeStartFirstSession() {
        val svc = service ?: return
        if (!env.isInstalled() || installing) return
        if (svc.sessions.isEmpty()) {
            openSession(pendingKind ?: SessionKind.OPENCODE)
            pendingKind = null
        } else {
            pendingKind?.let { openSession(it); pendingKind = null }
        }
        maybeStartAutomaticEnvironmentUpdate()
    }

    private fun maybeStartAutomaticEnvironmentUpdate() {
        if (!env.autoUpdate || !env.isInstalled()) return
        val day = 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - env.lastEnvironmentUpdateMs < day) return
        env.lastEnvironmentUpdateMs = System.currentTimeMillis()
        openSession(SessionKind.SHELL)
        termView.postDelayed({
            termView.sendRaw("agentterm-update; exit\r")
        }, 750)
    }

    // =========================================================================================
    // Sessions & tabs
    // =========================================================================================

    private fun openSession(kind: SessionKind) {
        val svc = service ?: run { pendingKind = kind; return }
        if (!env.isInstalled()) { pendingKind = kind; return }
        val s = svc.createSession(kind, termView.gridCols, termView.gridRows)
        if (s == null) {
            Toast.makeText(this, "Could not start a session", Toast.LENGTH_LONG).show()
            return
        }
        current = s
        attachCurrent()
    }

    private fun attachCurrent() {
        termView.session = current
        refreshTabs()
        termView.requestFocus()
        val physicalKeyboard = resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS
        if (physicalKeyboard) termView.hideKeyboard()
    }

    private fun refreshTabs() {
        val svc = service
        tabsRow.removeAllViews()
        val list = svc?.sessions ?: return
        for ((i, s) in list.withIndex()) {
            val tab = TextView(this).apply {
                text = "${i + 1}: ${s.title}"
                maxEms = 14
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(if (s === current) Color.WHITE else 0xFF9DA7B3.toInt())
                setBackgroundColor(if (s === current) 0xFF0E1116.toInt() else 0xFF161B22.toInt())
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                setOnClickListener { current = s; attachCurrent() }
                setOnLongClickListener { showTabMenu(s, it); true }
            }
            tabsRow.addView(tab, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (44 * dp).toInt()))
        }
    }

    private fun showTabMenu(s: TerminalSession, anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Rename tab")
        m.menu.add(0, 2, 1, "Duplicate tab")
        m.menu.add(0, 3, 2, "Close tab")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> renameTab(s)
                2 -> openSession(s.kind)
                3 -> service?.closeSession(s)
            }
            true
        }
        m.show()
    }

    private fun renameTab(s: TerminalSession) {
        val input = EditText(this).apply {
            setText(s.title)
            setSelection(text.length)
            setHint("Tab name")
        }
        val padding = (16 * dp).toInt()
        input.setPadding(padding, padding / 2, padding, padding / 2)
        AlertDialog.Builder(this)
            .setTitle("Rename tab")
            .setView(input)
            .setPositiveButton("Rename") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    s.title = name
                    refreshTabs()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showNewMenu(anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 3, 0, "New OpenCode tab")
        m.menu.add(0, 2, 1, "New Codex tab")
        m.menu.add(0, 1, 2, "New shell")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> openSession(SessionKind.SHELL)
                2 -> openSession(SessionKind.CODEX)
                3 -> openSession(SessionKind.OPENCODE)
            }
            true
        }
        m.show()
    }

    private fun showMainMenu(anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Paste")
        m.menu.add(0, 2, 1, "Larger text")
        m.menu.add(0, 3, 2, "Smaller text")
        m.menu.add(0, 4, 3, "Keep CPU awake while sessions run").apply { isCheckable = true; isChecked = env.keepAwake }
        m.menu.add(0, 5, 4, "Faster proot (seccomp, experimental)").apply { isCheckable = true; isChecked = env.useSeccomp }
        m.menu.add(0, 17, 5, "Automatic updates").apply { isCheckable = true; isChecked = env.autoUpdate }
        m.menu.add(0, 18, 6, "Update everything now")
        m.menu.add(0, 6, 7, "Grant storage access (/sdcard)")
        m.menu.add(0, 7, 8, "Re-run environment setup")
        m.menu.add(0, 8, 9, "Reset Linux environment…")
        m.menu.add(0, 9, 10, "About")
        m.menu.add(0, 10, 11, "Bluetooth & keyboard devices")
        m.menu.add(0, 11, 12, "ADB & developer settings")
        m.menu.add(0, 12, 13, "USB/Bluetooth external devices")
        m.menu.add(0, 13, 14, "Find in terminal")
        m.menu.add(0, 14, 15, "Copy all terminal text")
        m.menu.add(0, 15, 16, "Scroll to top")
        m.menu.add(0, 16, 17, "Scroll to bottom")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> termView.pasteFromClipboard()
                2 -> changeFont(+1f)
                3 -> changeFont(-1f)
                4 -> { env.keepAwake = !env.keepAwake; service?.refreshWakeLock() }
                5 -> {
                    env.useSeccomp = !env.useSeccomp
                    Toast.makeText(this, "Applies to new tabs", Toast.LENGTH_SHORT).show()
                }
                17 -> env.autoUpdate = !env.autoUpdate
                18 -> updateEverything()
                6 -> requestStorage()
                7 -> { termView.sendRaw("agentterm-setup\r") }
                8 -> confirmReset()
                9 -> showAbout()
                10 -> openDeviceSettings()
                11 -> openAdbSettings()
                12 -> showExternalDevices()
                13 -> showFindDialog()
                14 -> { termView.copyAll(); Toast.makeText(this, "Terminal text copied", Toast.LENGTH_SHORT).show() }
                15 -> termView.scrollToTop()
                16 -> termView.scrollToBottom()
            }
            true
        }
        m.show()
    }

    private fun showFindDialog() {
        val input = EditText(this).apply { setHint("Text to find") }
        val padding = (16 * dp).toInt()
        input.setPadding(padding, padding / 2, padding, padding / 2)
        AlertDialog.Builder(this)
            .setTitle("Find in terminal")
            .setView(input)
            .setPositiveButton("Next") { _, _ -> findInTerminal(input.text.toString(), true) }
            .setNeutralButton("Previous") { _, _ -> findInTerminal(input.text.toString(), false) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun findInTerminal(query: String, forward: Boolean) {
        if (!termView.findInTerminal(query, forward)) {
            Toast.makeText(this, "No match found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun changeFont(delta: Float) {
        termView.fontSizeSp = termView.fontSizeSp + delta
        env.fontSizeSp = termView.fontSizeSp
    }

    private fun updateEverything() {
        if (!env.isInstalled()) {
            Toast.makeText(this, "Linux environment is still installing", Toast.LENGTH_LONG).show()
            return
        }
        if (current == null) openSession(SessionKind.SHELL)
        termView.sendRaw("agentterm-update\r")
        Toast.makeText(this, "Updating Alpine packages and coding agents…", Toast.LENGTH_LONG).show()
        checkAppUpdate(manual = true)
    }

    private fun maybeCheckAppUpdate() {
        val day = 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - env.lastUpdateCheckMs < day) return
        checkAppUpdate(manual = false)
    }

    private fun checkAppUpdate(manual: Boolean) {
        env.lastUpdateCheckMs = System.currentTimeMillis()
        val version = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
        AppUpdateManager.check(this, version) { result, error ->
            runOnUiThread {
                if (error != null) {
                    if (manual) Toast.makeText(this, "Update check failed: ${error.message}", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                if (result == null) {
                    if (manual) Toast.makeText(this, "AgentTerm is already up to date", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val parts = result.split("|", limit = 2)
                val apkUrl = parts.getOrNull(1)
                AlertDialog.Builder(this)
                    .setTitle("AgentTerm ${parts[0]} is available")
                    .setMessage(if (apkUrl == null || apkUrl == "no-apk") "An update is available, but no APK asset was published." else "Download and install the latest AgentTerm APK?")
                    .setPositiveButton(if (apkUrl == null || apkUrl == "no-apk") "OK" else "Download") { _, _ ->
                        if (apkUrl != null && apkUrl != "no-apk") {
                            AppUpdateManager.openInstallPermission(this)
                            Toast.makeText(this, "Downloading AgentTerm ${parts[0]}…", Toast.LENGTH_LONG).show()
                            AppUpdateManager.downloadAndInstall(this, apkUrl) {}
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    private fun openDeviceSettings() {
        val intents = listOf(
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {}
        }
    }

    private fun openAdbSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {}
        }
    }

    private fun showExternalDevices() {
        val manager = service?.externalDevices
        if (manager == null) {
            Toast.makeText(this, "Device bridge is starting…", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val required = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
            if (required.any { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }) {
                requestPermissions(required, REQUEST_BLUETOOTH_CONNECT)
                return
            }
        }

        val usb = manager.usbDevices()
        val bluetooth = manager.bluetoothDevices()
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        labels.add("Disconnect current device")
        actions.add { manager.disconnect(); refreshExternalDeviceStatus() }
        usb.forEach { device ->
            labels.add("USB ${manager.usbDriverName(device)}: ${device.productName ?: "serial device"}")
            actions.add { manager.requestUsbPermission(device); refreshExternalDeviceStatus() }
        }
        bluetooth.forEach { device ->
            labels.add("Bluetooth SPP: ${device.name ?: device.address}")
            actions.add {
                if (manager.connectBluetooth(device.address)) {
                    Toast.makeText(this, "Connecting to ${device.name ?: device.address}…", Toast.LENGTH_SHORT).show()
                } else refreshExternalDeviceStatus()
            }
        }
        labels.add("Scan for BLE UART / OBD-II adapters")
        actions.add { scanBleAdapters() }
        if (usb.isEmpty()) labels.add("USB: no devices found")
        if (bluetooth.isEmpty()) labels.add("Bluetooth: no paired devices found")

        AlertDialog.Builder(this)
            .setTitle("External devices")
            .setMessage("${manager.status()}\n\nBluetooth supports paired SPP plus BLE UART adapters. USB serial support uses chipset drivers for FTDI, CP210x, CH34x, PL2303, CDC-ACM, and others. After connecting, use `agentterm-device` in OpenCode or a shell.")
            .setItems(labels.toTypedArray()) { _, index ->
                if (index in actions.indices) actions[index]()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun scanBleAdapters() {
        val manager = service?.externalDevices ?: return
        if (Build.VERSION.SDK_INT >= 31) {
            val required = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
            if (required.any { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }) {
                requestPermissions(required, REQUEST_BLUETOOTH_CONNECT)
                return
            }
        } else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), REQUEST_BLE_SCAN)
            return
        }

        Toast.makeText(this, "Scanning for BLE serial adapters…", Toast.LENGTH_SHORT).show()
        manager.scanBleDevices { devices ->
            if (devices.isEmpty()) {
                Toast.makeText(this, "No BLE devices found. Ensure the adapter is powered and nearby.", Toast.LENGTH_LONG).show()
                return@scanBleDevices
            }
            val labels = devices.map { "${it.name} (${it.rssi} dBm) · ${it.address}" }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("BLE serial devices")
                .setItems(labels) { _, index ->
                    val device = devices[index]
                    if (manager.connectBle(device.address)) {
                        Toast.makeText(this, "Connecting to ${device.name}…", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun refreshExternalDeviceStatus() {
        val status = service?.externalDevices?.status() ?: "Device bridge unavailable"
        Toast.makeText(this, status, Toast.LENGTH_LONG).show()
    }

    private fun requestStorage() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
        Toast.makeText(this, "Open a new tab afterwards to see /sdcard", Toast.LENGTH_LONG).show()
    }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setTitle("Reset Linux environment?")
            .setMessage("This closes all tabs and deletes everything inside the Linux environment, including your projects in /root and any logins for Codex or OpenCode. It re-downloads Linux afterwards.")
            .setPositiveButton("Delete and reinstall") { _, _ ->
                service?.sessions?.toList()?.forEach { it.kill() }
                current = null
                termView.session = null
                Thread({
                    try {
                        env.clearInstalled()
                        FileUtil.deleteTree(env.rootfs)
                    } catch (_: Exception) {
                    }
                    runOnUiThread { startInstall() }
                }, "reset").start()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.app_name))
            .setMessage(
                "A terminal for coding agents.\n\n" +
                    "Runs Alpine Linux in an unprivileged proot container inside this app, with Node.js, " +
                    "Codex CLI and OpenCode installed on first launch.\n\n" +
                    "proot is GPL-2.0-or-later; see NOTICE in the source.",
            )
            .setPositiveButton("OK", null)
            .show()
    }

    // =========================================================================================
    // TerminalSession.Listener
    // =========================================================================================

    override fun onSessionChanged(s: TerminalSession) {
        if (s === current) termView.onSessionChanged()
    }

    override fun onSessionTitle(s: TerminalSession) = refreshTabs()

    override fun onSessionBell(s: TerminalSession) {
        if (s === current) termView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    override fun onSessionClipboard(s: TerminalSession, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    override fun onSessionOpenUrl(s: TerminalSession, url: String) = confirmOpenUrl(url)

    override fun onSessionFinished(s: TerminalSession, exitCode: Int) {
        val svc = service
        if (s === current) {
            current = svc?.sessions?.lastOrNull()
            if (current != null) attachCurrent()
            else if (!isFinishing && env.isInstalled()) openSession(SessionKind.OPENCODE)
        }
        refreshTabs()
    }

    // =========================================================================================
    // TerminalView.Callbacks
    // =========================================================================================

    override fun onUrlTapped(url: String) = confirmOpenUrl(url)

    override fun onModifiersChanged() = extraKeys.refresh()

    override fun onFontSizeChanged(sp: Float) { env.fontSizeSp = sp }

    private fun confirmOpenUrl(url: String) {
        if (!(url.startsWith("https://") || url.startsWith("http://"))) return
        AlertDialog.Builder(this)
            .setTitle("Open link?")
            .setMessage(url)
            .setPositiveButton("Open") { _, _ ->
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                catch (_: Exception) { Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show() }
            }
            .setNeutralButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("url", url))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
