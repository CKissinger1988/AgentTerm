package dev.clydevibe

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
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.content.res.Configuration
import android.view.Gravity
import dev.clydevibe.GitSidebar
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Switch
import android.widget.Toast
import android.widget.EditText
import java.io.File
import dev.clydevibe.env.AppEnv
import dev.clydevibe.env.AgentProfile
import dev.clydevibe.env.AgentProfileStore
import dev.clydevibe.env.AppUpdateManager
import dev.clydevibe.env.FileUtil
import dev.clydevibe.env.Installer
import dev.clydevibe.env.SessionKind
import dev.clydevibe.service.TerminalService
import dev.clydevibe.term.TerminalSession
import dev.clydevibe.ui.ExtraKeysView
import dev.clydevibe.ui.LayoutPolicy
import dev.clydevibe.ui.TerminalView
import dev.clydevibe.ui.ProjectIdeActivity
import dev.clydevibe.ui.ProjectCommandRunner

class MainActivity : Activity(), TerminalSession.Listener, TerminalView.Callbacks {
    private companion object {
        const val REQUEST_BLUETOOTH_CONNECT = 2
        const val REQUEST_BLE_SCAN = 3
        const val REQUEST_NOTIFICATION_PERMISSION = 4
        const val REQUEST_APP_INSTALL_PERMISSION = 5
    }

    private data class GitOperation(
        val session: TerminalSession,
        val action: String,
        val outputFile: java.io.File,
        val exitFile: java.io.File,
    )

    private lateinit var env: AppEnv
    private lateinit var agentProfiles: AgentProfileStore
    private lateinit var termView: TerminalView
    private lateinit var extraKeys: ExtraKeysView
    private lateinit var tabsRow: LinearLayout
    private lateinit var sessionRail: LinearLayout
    private lateinit var statusDot: TextView
    private lateinit var statusLabel: TextView
    private lateinit var statusGrid: TextView
    private lateinit var overlay: LinearLayout
    private lateinit var gitSidebar: GitSidebar
    private lateinit var overlayStage: TextView
    private lateinit var overlayBar: ProgressBar
    private lateinit var overlayRetry: Button

    private var service: TerminalService? = null
    private var current: TerminalSession? = null
    private var installing = false
    private var pendingKind: SessionKind? = null
    private var pendingInitCommand: String? = null
    private var pendingCommandCenter = false
    private var pendingAppUpdateUrl: String? = null
    private var suppressAutoOpen = false
    private var isDesktopLayout = false
    private var pendingGitOperation: GitOperation? = null
    private var dashboardProject: TextView? = null
    private var dashboardAgent: TextView? = null
    private var dashboardSessions: TextView? = null
    private var dashboardGitStatus: TextView? = null
    private var dashboardEnvironment: TextView? = null
    private var dashboardSavedProfiles: LinearLayout? = null
    private var dashboardRunner: ProjectCommandRunner? = null

    private val dp get() = resources.displayMetrics.density

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            try {
                val svc = (binder as TerminalService.LocalBinder).service
                service = svc
                svc.startupFailure?.let { failure ->
                    showStartupFailure(failure)
                    return
                }
                svc.uiListener = this@MainActivity
                svc.onSessionsChanged = { refreshTabs() }
                svc.onExitRequested = { finish() }
                if (current == null || current?.isRunning != true) current = svc.sessions.lastOrNull { !it.userClosed }
                attachCurrent()
                maybeStartFirstSession()
                pendingInitCommand?.let { command ->
                    pendingInitCommand = null
                    openSession(SessionKind.SHELL, initCommand = command + "\r")
                }
                if (pendingCommandCenter) {
                    pendingCommandCenter = false
                    showVibeCodingCommandCenter()
                }
                if (svc.sessions.isNotEmpty()) suppressAutoOpen = false
            } catch (e: Exception) {
                showStartupFailure(e)
            } catch (e: LinkageError) {
                showStartupFailure(e)
            }
        }

        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    // =========================================================================================
    // Lifecycle
    // =========================================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            env = AppEnv(this)
            agentProfiles = AgentProfileStore(this)
            buildUi()
            requestNotificationPermissionIfNeeded()
            pendingKind = kindFrom(intent)
            pendingCommandCenter = intent.getBooleanExtra(ProjectIdeActivity.EXTRA_OPEN_COMMAND_CENTER, false)
            handlePendingSendIntent(intent)
            if (env.autoUpdate) maybeCheckAppUpdate()

            val svcIntent = Intent(this, TerminalService::class.java)
            startForegroundService(svcIntent)
            bindService(svcIntent, connection, Context.BIND_AUTO_CREATE)

            if (!env.isInstalled()) startInstall() else maybeStartFirstSession()
        } catch (e: Exception) {
            android.util.Log.e("ClydeVibe.Startup", "Application startup failed", e)
            showStartupFailure(e)
        } catch (e: LinkageError) {
            android.util.Log.e("ClydeVibe.Startup", "Native or runtime component failed during startup", e)
            showStartupFailure(e)
        }
    }

    /**
     * Keep the Activity visible when initialization fails. Closing immediately hid the
     * underlying cause and made a launch failure indistinguishable from an app that never starts.
     */
    private fun showStartupFailure(error: Throwable) {
        val details = buildString {
            appendLine("ClydeVibe could not finish starting.")
            appendLine()
            appendLine("Error: ${error.javaClass.name}")
            appendLine(error.message ?: "No additional error message.")
            var cause = error.cause
            var depth = 0
            while (cause != null && depth < 5) {
                appendLine()
                appendLine("Caused by: ${cause.javaClass.name}")
                appendLine(cause.message ?: "No additional error message.")
                cause = cause.cause
                depth++
            }
            appendLine()
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Supported ABIs: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine()
            appendLine("Stack trace:")
            error.stackTrace.take(40).forEach { appendLine("  at $it") }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * resources.displayMetrics.density).toInt(), (28 * resources.displayMetrics.density).toInt(),
                (24 * resources.displayMetrics.density).toInt(), (24 * resources.displayMetrics.density).toInt())
            setBackgroundColor(0xFF0B0F14.toInt())
        }
        content.addView(TextView(this).apply {
            text = "ClydeVibe startup failed"
            textSize = 22f
            setTextColor(0xFFFFB86B.toInt())
            typeface = Typeface.DEFAULT_BOLD
        })
        content.addView(TextView(this).apply {
            text = "The app stayed open so the failure can be identified. Copy the details below and share them in this chat."
            textSize = 14f
            setTextColor(0xFFB8C6D6.toInt())
            setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, (16 * resources.displayMetrics.density).toInt())
        })
        val scroll = android.widget.ScrollView(this)
        scroll.addView(TextView(this).apply {
            text = details
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFE3EAF2.toInt())
            setTextIsSelectable(true)
        })
        content.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))
        content.addView(Button(this).apply {
            text = "Copy startup details"
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe startup failure", details))
                Toast.makeText(this@MainActivity, "Startup details copied", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(content)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        kindFrom(intent)?.let { openSession(it) }
        intent.getStringExtra(ProjectIdeActivity.EXTRA_COMMAND)?.let { command ->
            openSession(SessionKind.SHELL, initCommand = command + "\r")
        }
        if (intent.getBooleanExtra(ProjectIdeActivity.EXTRA_OPEN_COMMAND_CENTER, false)) {
            if (service == null) pendingCommandCenter = true else showVibeCodingCommandCenter()
        }
        handlePendingSendIntent(intent)
    }

    @Deprecated("Uses the system package installer permission activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_APP_INSTALL_PERMISSION) return
        val apkUrl = pendingAppUpdateUrl
        pendingAppUpdateUrl = null
        if (apkUrl == null) return
        if (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) {
            downloadAppUpdate(apkUrl)
        } else {
            Toast.makeText(this, "Install permission wasn’t granted. ClydeVibe wasn’t updated.", Toast.LENGTH_LONG).show()
        }
    }

    private fun openProjectIde(searchQuery: String? = null) {
        val project = agentProfiles.active()?.projectPath?.takeIf { it.isNotBlank() } ?: "/root"
        val intent = Intent(this, ProjectIdeActivity::class.java)
            .putExtra(ProjectIdeActivity.EXTRA_PROJECT, project)
        if (!searchQuery.isNullOrBlank()) intent.putExtra(ProjectIdeActivity.EXTRA_SEARCH_QUERY, searchQuery)
        startActivity(intent)
    }

    private fun openLinuxDesktop() {
        startActivity(Intent(this, dev.clydevibe.ui.LinuxDesktopActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun showSshConnectionDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * dp).toInt()
            setPadding(pad, pad, pad, 0)
        }
        val destination = EditText(this).apply {
            hint = "user@host or host"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val port = EditText(this).apply {
            hint = "Port (22)"
            setText("22")
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        form.addView(destination)
        form.addView(port)
        AlertDialog.Builder(this)
            .setTitle("SSH connection")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Connect", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val host = destination.text.toString().trim()
                        val portNumber = port.text.toString().trim().toIntOrNull()
                        if (host.isBlank() || portNumber == null || portNumber !in 1..65535) {
                            Toast.makeText(this, "Enter a host and a valid port.", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        if (!linuxClientInstalled("/usr/bin/ssh")) {
                            dialog.dismiss()
                            showDesktopInstallNeeded("SSH")
                            return@setOnClickListener
                        }
                        dialog.dismiss()
                        openSession(SessionKind.SHELL, initCommand = "ssh -p $portNumber -- ${shellQuote(host)}\r")
                    }
                }
                dialog.show()
            }
    }

    private fun showRdpConnectionDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * dp).toInt()
            setPadding(pad, pad, pad, 0)
        }
        val host = EditText(this).apply {
            hint = "RDP server (host or host:port)"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val user = EditText(this).apply {
            hint = "Username"
            isSingleLine = true
        }
        form.addView(host)
        form.addView(user)
        AlertDialog.Builder(this)
            .setTitle("RDP connection")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Connect", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val server = host.text.toString().trim()
                        val username = user.text.toString().trim()
                        if (server.isBlank() || username.isBlank()) {
                            Toast.makeText(this, "Enter the server and username.", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        if (!linuxClientInstalled("/usr/bin/xfreerdp")) {
                            dialog.dismiss()
                            showDesktopInstallNeeded("RDP")
                            return@setOnClickListener
                        }
                        dialog.dismiss()
                        val command = "xfreerdp /v:${shellQuote(server)} /u:${shellQuote(username)} /dynamic-resolution /cert:tofu"
                        startActivity(Intent(this, dev.clydevibe.ui.LinuxDesktopActivity::class.java)
                            .putExtra(dev.clydevibe.ui.LinuxDesktopActivity.EXTRA_RDP_COMMAND, command)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                dialog.show()
            }
    }

    private fun linuxClientInstalled(path: String): Boolean =
        java.io.File(env.rootfs, path.removePrefix("/")).isFile

    private fun showDesktopInstallNeeded(client: String) {
        AlertDialog.Builder(this)
            .setTitle("Install $client access")
            .setMessage("Install the optional LXQt desktop tools once. The $client client will remain installed and available from ClydeVibe after the desktop window closes.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open desktop setup") { _, _ -> openLinuxDesktop() }
            .show()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val useDesktop = LayoutPolicy.isDesktopLayout(
            newConfig.screenWidthDp,
            newConfig.orientation,
        )
        if (::termView.isInitialized && useDesktop != isDesktopLayout) {
            buildUi()
            attachCurrent()
            gitSidebar.refreshStatus()
        } else {
            refreshExtraKeys()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
        ) {
            val shift = event.isShiftPressed
            when {
                event.keyCode == KeyEvent.KEYCODE_TAB -> {
                    switchAdjacentTab(if (shift) -1 else 1)
                    return true
                }
                shift && event.keyCode == KeyEvent.KEYCODE_E -> {
                    openProjectIde()
                    return true
                }
                shift && event.keyCode == KeyEvent.KEYCODE_N -> {
                    val kind = when (env.defaultSessionKind) {
                        SessionKind.CODEX.name -> SessionKind.CODEX
                        SessionKind.CLAUDE.name -> SessionKind.CLAUDE
                        SessionKind.SHELL.name -> SessionKind.SHELL
                        else -> SessionKind.OPENCODE
                    }
                    openSession(kind)
                    return true
                }
                shift && event.keyCode == KeyEvent.KEYCODE_P -> {
                    showVibeCodingCommandCenter()
                    return true
                }
                shift && event.keyCode == KeyEvent.KEYCODE_S -> {
                    showSettingsDialog()
                    return true
                }
                shift && event.keyCode == KeyEvent.KEYCODE_W -> {
                    closeCurrentSessionWithConfirmation()
                    return true
                }
                event.keyCode == KeyEvent.KEYCODE_PLUS ||
                    event.keyCode == KeyEvent.KEYCODE_EQUALS -> {
                    changeFont(+1f)
                    return true
                }
                event.keyCode == KeyEvent.KEYCODE_MINUS -> {
                    changeFont(-1f)
                    return true
                }
                event.keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                    val index = event.keyCode - KeyEvent.KEYCODE_1
                    val target = service?.sessions?.filterNot { it.userClosed }?.getOrNull(index)
                    if (target != null) {
                        current = target
                        attachCurrent()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun closeCurrentSessionWithConfirmation() {
        val target = current ?: return
        AlertDialog.Builder(this)
            .setTitle("Close " + target.title + "?")
            .setMessage("The terminal process in this tab will be stopped.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Close") { _, _ -> service?.closeSession(target) }
            .show()
    }

    private fun showKeyboardShortcuts() {
        AlertDialog.Builder(this)
            .setTitle("Hardware keyboard shortcuts")
            .setMessage(
                "Ctrl + Tab     Next session\n" +
                "Ctrl + Shift + Tab     Previous session\n" +
                "Ctrl + 1–9     Switch to session\n" +
                "Ctrl + Shift + N     New default session\n" +
                "Ctrl + Shift + P     Vibe coding command center\n" +
                "Ctrl + Shift + E     Open project IDE\n" +
                "Ctrl + Shift + S     Settings\n" +
                "Ctrl + Shift + W     Close current session\n" +
                "Ctrl + + / -     Increase / decrease terminal text"
            )
            .setPositiveButton("Got it", null)
            .show()
    }

    private fun handlePendingSendIntent(i: Intent) {
        if (i.action != Intent.ACTION_SEND || i.type != "text/plain") return
        val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        if (text.isBlank()) return
        AlertDialog.Builder(this)
            .setTitle("Paste shared text?")
            .setMessage(if (text.length > 240) text.take(240) + "…" else text)
            .setPositiveButton("Paste") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("shared", text))
                termView.pasteFromClipboard()
            }
            .setNeutralButton("Send as text") { _, _ -> termView.sendRaw(text.replace("\r\n", "\r").replace("\n", "\r")) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onDestroy() {
        service?.let {
            // A replacement Activity may already be bound after configuration recreation.
            // Only clear callbacks if this instance still owns the service UI connection.
            if (it.uiListener === this) {
                it.uiListener = null
                it.onSessionsChanged = null
                it.onExitRequested = null
            }
        }
        dashboardRunner?.close()
        dashboardRunner = null
        try { unbindService(connection) } catch (_: IllegalArgumentException) {}
        super.onDestroy()
    }

    override fun onBackPressed() {
        // Selection/scrollback consume back first; otherwise keep sessions running in background.
        if (termView.consumeBackPress()) return
        moveTaskToBack(true)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        try {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATION_PERMISSION)
        } catch (_: Exception) {}
    }

    @Deprecated("Deprecated in Android API 33; permission result is still delivered to this callback.")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATION_PERMISSION) {
            if (grantResults.firstOrNull() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Notifications are needed to see session shortcuts and status in the shade.", Toast.LENGTH_LONG).show()
            }
        } else if (requestCode == REQUEST_BLUETOOTH_CONNECT) {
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
        if (i?.action != "dev.clydevibe.OPEN_SESSION") return null
        return try { SessionKind.valueOf(i.getStringExtra("kind") ?: return null) } catch (_: IllegalArgumentException) { null }
    }

    // =========================================================================================
    // UI construction
    // =========================================================================================

    /** The extra-key deck is a phone layout affordance; tablets and DeX use hardware keyboards. */
    private fun shouldShowPhoneExtraKeys(): Boolean =
        LayoutPolicy.showPhoneExtraKeys(isDesktopLayout, resources.configuration.smallestScreenWidthDp)

    private fun refreshExtraKeys() {
        if (::extraKeys.isInitialized) {
            extraKeys.visibility = if (shouldShowPhoneExtraKeys() && env.showExtraKeys) View.VISIBLE else View.GONE
        }
    }

    private fun buildUi() {
        val config = resources.configuration
        isDesktopLayout = LayoutPolicy.isDesktopLayout(config.screenWidthDp, config.orientation)
        val barHeight = if (isDesktopLayout) 52 else 48
        window.statusBarColor = 0xFF10151D.toInt()
        window.navigationBarColor = 0xFF10151D.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0B0F14.toInt())
            fitsSystemWindows = true
        }

        // Compact command deck: session chips stay visually distinct from controls.
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF10151D.toInt())
            gravity = Gravity.CENTER_VERTICAL
            setPadding((5 * dp).toInt(), (3 * dp).toInt(), (5 * dp).toInt(), (3 * dp).toInt())
        }
        val tabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
        }
        tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabsScroll.addView(tabsRow)
        tabsScroll.visibility = if (isDesktopLayout) View.GONE else View.VISIBLE
        val prev = barButton("‹") { switchAdjacentTab(-1) }.apply {
            visibility = if (isDesktopLayout) View.GONE else View.VISIBLE
        }
        val next = barButton("›") { switchAdjacentTab(1) }.apply {
            visibility = if (isDesktopLayout) View.GONE else View.VISIBLE
        }
        val vibe = barButton("✦") { showVibeCodingCommandCenter() }.apply {
            textSize = 19f
            setTextColor(0xFF9BE7C4.toInt())
            background = roundedSurface(0xFF173329.toInt(), 12f)
            contentDescription = "Vibe coding command center"
        }
        val plus = barButton("+") { showNewMenu(it) }.apply {
            setTextColor(0xFF8BD5FF.toInt())
            background = roundedSurface(0xFF183044.toInt(), 12f)
        }
        val more = barButton("⋮") { showMainMenu(it) }
        more.contentDescription = "Menu"
        plus.contentDescription = "New tab"
        prev.contentDescription = "Previous tab"
        next.contentDescription = "Next tab"
        bar.addView(prev)
        bar.addView(tabsScroll, LinearLayout.LayoutParams(0, (barHeight * dp).toInt(), 1f))
        bar.addView(next)
        bar.addView(vibe)
        bar.addView(plus)
        bar.addView(more)
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(View(this).apply { setBackgroundColor(0xFF26313D.toInt()) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))

        // Keep the terminal as the dominant surface; controls remain lightweight.
        val frame = FrameLayout(this)
        termView = TerminalView(this).apply {
            callbacks = this@MainActivity
            fontSizeSp = env.fontSizeSp
        }
        frame.addView(termView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay = buildOverlay()
        overlay.visibility = View.GONE
        frame.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val workspace = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF0B0F14.toInt())
        }
        gitSidebar = GitSidebar(this)
        sessionRail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val workspaceSidebar = WorkspaceSidebar(this)

        fun sectionContent(title: String, detail: String, actionLabel: String? = null, action: (() -> Unit)? = null): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), 0)
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 15f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(0xFFE3EAF2.toInt())
                })
                addView(TextView(this@MainActivity).apply {
                    text = detail
                    textSize = 12f
                    setTextColor(0xFF91A2B5.toInt())
                    setPadding(0, (8 * dp).toInt(), 0, (16 * dp).toInt())
                })
                if (actionLabel != null && action != null) {
                    addView(TextView(this@MainActivity).apply {
                        text = actionLabel
                        textSize = 13f
                        setTextColor(0xFF8BD5FF.toInt())
                        minHeight = (40 * dp).toInt()
                        gravity = Gravity.CENTER_VERTICAL
                        isClickable = true
                        isFocusable = true
                        tooltipText = actionLabel
                        setOnClickListener { action() }
                    })
                }
            }
        }

        val dashboardContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
            addView(TextView(this@MainActivity).apply {
                text = "WORKSPACE"
                textSize = 10f
                letterSpacing = 0.08f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xff83cfff.toInt())
            })
            addView(TextView(this@MainActivity).apply {
                text = "Active project"
                textSize = 13f
                setTextColor(0xff91a2b5.toInt())
                setPadding(0, (12 * dp).toInt(), 0, (3 * dp).toInt())
            })
            dashboardProject = TextView(this@MainActivity).apply {
                textSize = 13f
                setTextColor(0xffe3eaf2.toInt())
                maxLines = 2
            }
            addView(dashboardProject)
            addView(TextView(this@MainActivity).apply {
                text = "Agent profile"
                textSize = 13f
                setTextColor(0xff91a2b5.toInt())
                setPadding(0, (12 * dp).toInt(), 0, (3 * dp).toInt())
            })
            dashboardAgent = TextView(this@MainActivity).apply {
                textSize = 13f
                setTextColor(0xffe3eaf2.toInt())
            }
            addView(dashboardAgent)
            addView(TextView(this@MainActivity).apply {
                text = "Live sessions"
                textSize = 13f
                setTextColor(0xff91a2b5.toInt())
                setPadding(0, (12 * dp).toInt(), 0, (3 * dp).toInt())
            })
            dashboardSessions = TextView(this@MainActivity).apply {
                textSize = 13f
                setTextColor(0xffe3eaf2.toInt())
            }
            addView(dashboardSessions)
            addView(TextView(this@MainActivity).apply {
                text = "Git status"
                textSize = 13f
                setTextColor(0xff91a2b5.toInt())
                setPadding(0, (12 * dp).toInt(), 0, (3 * dp).toInt())
            })
            dashboardGitStatus = TextView(this@MainActivity).apply {
                text = "Refresh to load repository status"
                textSize = 12f
                setTextColor(0xffb9c9d9.toInt())
                maxLines = 2
            }
            addView(dashboardGitStatus)
            addView(TextView(this@MainActivity).apply {
                text = "Linux environment"
                textSize = 13f
                setTextColor(0xff91a2b5.toInt())
                setPadding(0, (12 * dp).toInt(), 0, (3 * dp).toInt())
            })
            dashboardEnvironment = TextView(this@MainActivity).apply {
                text = if (env.isInstalled()) "Ubuntu rootfs installed · health not checked" else "Ubuntu rootfs not installed"
                textSize = 12f
                setTextColor(0xffb9c9d9.toInt())
                maxLines = 4
            }
            addView(dashboardEnvironment)
            addView(TextView(this@MainActivity).apply {
                text = "Saved workspaces"
                textSize = 13f
                setTextColor(0xff91a2b5.toInt())
                setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
            })
            dashboardSavedProfiles = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            addView(dashboardSavedProfiles)
            fun action(label: String, description: String, callback: () -> Unit) {
                addView(TextView(this@MainActivity).apply {
                    text = label
                    textSize = 13f
                    setTextColor(0xff8bd5ff.toInt())
                    minHeight = (40 * dp).toInt()
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    isFocusable = true
                    tooltipText = description
                    setOnClickListener { callback() }
                })
            }
            action("Open project IDE", "Open the active project in the native editor.") { openProjectIde() }
            action("Open agent command center", "Open agent and session controls.") { showVibeCodingCommandCenter() }
            action("New default agent session", "Start another persistent coding session.") {
                val kind = runCatching { SessionKind.valueOf(env.defaultSessionKind) }.getOrDefault(SessionKind.OPENCODE)
                openSession(kind)
            }
            action("Refresh Git status", "Refresh branch and staged/modified file counts.") { runGitOperation("status") }
            action("Run Linux health check", "Check Ubuntu, CLI tools, and available storage.") { runEnvironmentHealthCheck() }
            action("Linux environment settings", "Open Linux setup and toolchain settings.") { showSettingsDialog() }
        }
        val explorerContent = sectionContent(
            "Project explorer",
            "Browse the active workspace and open the project IDE for files, editing, and on-device testing.",
            "Open project IDE",
        ) { openProjectIde() }
        val searchContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), 0)
            addView(TextView(this@MainActivity).apply {
                text = "Search workspace"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFE3EAF2.toInt())
            })
            val searchInput = EditText(this@MainActivity).apply {
                hint = "Search files and source contents"
                setSingleLine(true)
                textSize = 13f
                setTextColor(0xFFE3EAF2.toInt())
                setHintTextColor(0xFF718096.toInt())
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                        openProjectIde(text.toString())
                        true
                    } else false
                }
            }
            addView(searchInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (12 * dp).toInt()
            })
            addView(TextView(this@MainActivity).apply {
                text = "Search project"
                textSize = 13f
                setTextColor(0xFF8BD5FF.toInt())
                minHeight = (42 * dp).toInt()
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                tooltipText = "Search project files and source contents"
                setOnClickListener { openProjectIde(searchInput.text.toString()) }
            })
        }
        val extensionsContent = sectionContent(
            "Extensions",
            "Manage installed plugins and extensions from workspace settings.",
            "Open extension settings",
        ) { showSettingsDialog() }
        val agentsContent = sectionContent(
            "AI agents",
            "Choose OpenCode, Codex CLI, Claude Code CLI, or Shell and manage persistent agent profiles.",
            "Manage agent profiles",
        ) { showSettingsDialog() }

        gitSidebar.configure(desktopLayout = true, embeddedInRail = true)
        gitSidebar.onRefresh = { runGitOperation("status") }
        gitSidebar.onCommit = { message -> runGitOperation("commit", message) }
        gitSidebar.onPush = { runGitOperation("push") }
        gitSidebar.onPull = { runGitOperation("pull") }
        gitSidebar.onListRepositories = { runGitOperation("repos") }
        gitSidebar.onCloneRepository = { repository -> runGitOperation("clone", repository) }
        gitSidebar.onConnectGitHub = {
            openSession(SessionKind.SHELL, initCommand = "gh auth login\r")
        }

        workspaceSidebar.addSection("Workspace", "⌂", "Workspace dashboard", dashboardContent)
        workspaceSidebar.addSection("Explorer", "▤", "Explorer", explorerContent)
        workspaceSidebar.addSection("Search", "⌕", "Search", searchContent)
        workspaceSidebar.addSection("Git", "⑂", "Source Control", gitSidebar)
        workspaceSidebar.addSection("Sessions", "◷", "Sessions", sessionRail)
        workspaceSidebar.addSection("Extensions", "◇", "Extensions", extensionsContent)
        workspaceSidebar.addSection("Agents", "✧", "Agents", agentsContent)
        if (isDesktopLayout) workspaceSidebar.showSection("Workspace") else workspaceSidebar.collapsePanel()
        workspace.addView(
            workspaceSidebar,
            LinearLayout.LayoutParams(
                ((if (isDesktopLayout) 260 else 40) * dp).toInt(),
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        workspace.addView(frame, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

        root.addView(workspace, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        refreshDashboardStats()
        rebuildDashboardProfiles()

        // A quiet, information-dense footer gives the terminal a finished command-console feel.
        val statusBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF101720.toInt())
            setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
            minimumHeight = (30 * dp).toInt()
            isClickable = true
            setOnClickListener { showSessionInfo() }
            contentDescription = "Current session status. Tap for session details."
            tooltipText = "Show details for the active terminal session."
        }
        statusDot = TextView(this).apply {
            text = "●"
            textSize = 10f
            setTextColor(0xFF64748B.toInt())
            setPadding(0, 0, (8 * dp).toInt(), 0)
        }
        statusLabel = TextView(this).apply {
            text = "NO SESSION"
            textSize = 10.5f
            letterSpacing = 0.06f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(0xFFB8C6D6.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        statusGrid = TextView(this).apply {
            text = "— × —"
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFF8293A6.toInt())
            setPadding((8 * dp).toInt(), 0, 0, 0)
        }
        statusBar.addView(statusDot)
        statusBar.addView(statusLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        statusBar.addView(statusGrid)
        extraKeys = ExtraKeysView(this, termView)
        refreshExtraKeys()
        root.addView(extraKeys, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Keep session telemetry at the very bottom, beneath the optional extra-key deck.
        root.addView(View(this).apply { setBackgroundColor(0xFF26313D.toInt()) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        root.addView(statusBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (30 * dp).toInt()))

        setContentView(root)
        applyKeepScreenOn()
    }

    private fun refreshDashboardStats() {
        val profile = agentProfiles.active()
        dashboardProject?.text = profile?.projectPath?.ifBlank { "/root" } ?: "/root"
        dashboardAgent?.text = profile?.let { "${it.name} · ${it.agent}" } ?: env.defaultSessionKind
        val live = service?.sessions?.count { it.isRunning && !it.userClosed } ?: 0
        dashboardSessions?.text = "$live active · ${service?.sessions?.size ?: 0} total"
    }

    private fun rebuildDashboardProfiles() {
        val container = dashboardSavedProfiles ?: return
        container.removeAllViews()
        val profiles = agentProfiles.all().take(6)
        if (profiles.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "No saved profiles yet"
                textSize = 12f
                setTextColor(0xff718096.toInt())
            })
            return
        }
        profiles.forEach { profile ->
            container.addView(TextView(this).apply {
                text = "${profile.name}   ·   ${profile.projectPath}"
                textSize = 12f
                setTextColor(if (profile.id == agentProfiles.activeId) 0xff8bd5ff.toInt() else 0xffb9c9d9.toInt())
                maxLines = 2
                minHeight = (38 * dp).toInt()
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                tooltipText = "Activate ${profile.name} and open its workspace."
                setOnClickListener {
                    agentProfiles.activeId = profile.id
                    refreshDashboardStats()
                    rebuildDashboardProfiles()
                    openProjectIde()
                }
            })
        }
    }

    private fun runEnvironmentHealthCheck() {
        if (!env.isInstalled()) {
            dashboardEnvironment?.text = "Ubuntu rootfs is not installed or needs repair."
            return
        }
        dashboardRunner?.close()
        val runner = ProjectCommandRunner(env, File(env.rootfs, "root"))
        dashboardRunner = runner
        dashboardEnvironment?.text = "Checking Ubuntu, CLI tools, and storage…"
        val output = StringBuilder()
        val command = """
            . /etc/os-release 2>/dev/null || true
            printf 'OS: '
            grep '^PRETTY_NAME=' /etc/os-release | cut -d= -f2- | tr -d '"'
            command -v git >/dev/null 2>&1 && echo 'OK git' || echo 'MISSING git'
            command -v gh >/dev/null 2>&1 && echo 'OK gh' || echo 'MISSING gh'
            command -v node >/dev/null 2>&1 && echo 'OK node' || echo 'MISSING node'
            command -v npm >/dev/null 2>&1 && echo 'OK npm' || echo 'MISSING npm'
            command -v python3 >/dev/null 2>&1 && echo 'OK python3' || echo 'MISSING python3'
            command -v opencode >/dev/null 2>&1 && echo 'OK opencode' || echo 'MISSING opencode'
            command -v codex >/dev/null 2>&1 && echo 'OK codex' || echo 'MISSING codex'
            command -v claude >/dev/null 2>&1 && echo 'OK claude' || echo 'MISSING claude'
            command -v clydevibe-test >/dev/null 2>&1 && echo 'OK clydevibe-test' || echo 'MISSING clydevibe-test'
            printf 'DISK: '
            df -h /root | tail -n 1
        """.trimIndent()
        runner.run(command, object : ProjectCommandRunner.Listener {
            override fun onOutput(text: String) { output.append(text) }
            override fun onFinished(exitCode: Int?, error: String?) {
                val lines = output.toString().lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
                val os = lines.firstOrNull { it.startsWith("Ubuntu") || it.startsWith("Debian") } ?: "Ubuntu status unavailable"
                val ready = lines.filter { it.startsWith("OK ") }
                val missing = lines.filter { it.startsWith("MISSING ") }.map { it.removePrefix("MISSING ") }
                val disk = lines.firstOrNull { it.startsWith("DISK:") || it.startsWith("/dev/") }.orEmpty()
                val status = if (error != null) error else "$os\n${ready.size} tools available" +
                    (if (missing.isEmpty()) " · no missing tools" else "\nMissing: ${missing.joinToString()}")
                dashboardEnvironment?.text = status + if (disk.isNotBlank()) "\n$disk" else ""
                if (dashboardRunner === runner) dashboardRunner = null
                runner.close()
            }
        })
    }

    private fun updateStatusBar() {
        if (!::statusDot.isInitialized) return
        val session = current
        val running = session?.isRunning == true
        statusDot.setTextColor(when {
            session == null -> 0xFF64748B.toInt()
            running -> 0xFF55D6A7.toInt()
            else -> 0xFFE3B45B.toInt()
        })
        statusLabel.text = when {
            session == null -> "NO SESSION"
            else -> "${session.kind.label.uppercase()}  ·  ${session.title.uppercase()}"
        }
        statusLabel.setTextColor(if (running) 0xFFB8C6D6.toInt() else 0xFFE3B45B.toInt())
        statusGrid.text = session?.let { "${it.emulator.cols} × ${it.emulator.rows}" } ?: "— × —"
    }
    private fun roundedSurface(color: Int, radiusDp: Float, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * dp
            if (stroke != null) setStroke((1 * dp).toInt(), stroke)
        }

    private fun barButton(label: String, onClick: (View) -> Unit) = TextView(this).apply {
        text = label
        textSize = 21f
        typeface = Typeface.DEFAULT
        setTextColor(0xFFB8C4D2.toInt())
        gravity = Gravity.CENTER
        minWidth = (38 * dp).toInt()
        minHeight = (40 * dp).toInt()
        background = roundedSurface(0xFF1A222D.toInt(), 11f)
        tooltipText = when (label) {
            "‹" -> "Switch to the previous session tab."
            "›" -> "Switch to the next session tab."
            "✦" -> "Open the AI coding command center."
            "+" -> "Create a shell, OpenCode, Codex, or Claude Code session."
            "⋮" -> "Open ClydeVibe menu and settings."
            else -> label
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (40 * dp).toInt())
        lp.setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0)
        layoutParams = lp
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
                        overlayStage.text = if (fraction < 0f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                        if (fraction < 0f) overlayBar.isIndeterminate = true
                        else {
                            overlayBar.isIndeterminate = false
                            overlayBar.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                        }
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

    private fun runGitOperation(action: String, commitMessage: String? = null) {
        if (!env.isInstalled()) {
            gitSidebar.showStatusMessage("Linux environment is not installed")
            return
        }
        val svc = service ?: run {
            gitSidebar.showStatusMessage("Terminal service is unavailable")
            return
        }
        if (pendingGitOperation?.session?.isRunning == true) {
            Toast.makeText(this, "A Git operation is already running", Toast.LENGTH_SHORT).show()
            return
        }

        val projectPath = agentProfiles.active()?.projectPath?.takeIf { it.isNotBlank() } ?: "/root"
        val outputFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.out")
        val exitFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.exit")
        outputFile.parentFile?.mkdirs()
        outputFile.delete()
        exitFile.delete()

        val target = when (action) {
            "commit" -> {
                val message = commitMessage?.trim().orEmpty()
                if (message.isBlank()) {
                    gitSidebar.showStatusMessage("Enter a commit message first")
                    return
                }
                "git -C ${shellQuote(projectPath)} add -A && git -C ${shellQuote(projectPath)} commit -m ${shellQuote(message)}"
            }
            "push" -> "git -C ${shellQuote(projectPath)} push"
            "pull" -> "git -C ${shellQuote(projectPath)} pull --ff-only"
            "repos" -> "gh auth status >/dev/null 2>&1 && gh repo list --limit 100 --json nameWithOwner --jq '.[].nameWithOwner'"
            "clone" -> {
                val repository = commitMessage?.trim().orEmpty()
                if (!repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
                    gitSidebar.showStatusMessage("Select a valid owner/repository")
                    return
                }
                val projectsRoot = if (projectPath.endsWith("/projects")) projectPath else "/root/projects"
                val destination = "$projectsRoot/${repository.substringAfter('/')}"
                "mkdir -p ${shellQuote(projectsRoot)} && test ! -e ${shellQuote(destination)} && gh repo clone ${shellQuote(repository)} ${shellQuote(destination)} && echo CLYDEVIBE_CLONED_PATH=${shellQuote(destination)}"
            }
            else -> "mkdir -p ${shellQuote(projectPath)} && git -C ${shellQuote(projectPath)} status --short --branch"
        }
        val guestOutput = "/root/.clydevibe/git-operation.out"
        val guestExit = "/root/.clydevibe/git-operation.exit"
        val script = "mkdir -p /root/.clydevibe; ( $target ) > ${shellQuote(guestOutput)} 2>&1; result=\$?; printf '%s' \"\$result\" > ${shellQuote(guestExit)}; exit"

        val session = svc.createSession(SessionKind.SHELL, termView.gridCols, termView.gridRows)
        if (session == null) {
            gitSidebar.showStatusMessage("Could not start Git operation")
            return
        }
        session.userClosed = true
        pendingGitOperation = GitOperation(session, action, outputFile, exitFile)
        gitSidebar.showStatusMessage(when (action) {
            "commit" -> "Creating commit…"
            "push" -> "Pushing to remote…"
            "pull" -> "Pulling latest changes…"
            "repos" -> "Loading GitHub repositories…"
            "clone" -> "Cloning repository…"
            else -> "Refreshing Git status…"
        })
        refreshTabs()
        termView.postDelayed({
            if (session.isRunning) session.write(script + "\r")
        }, 750)
    }

    private fun finishGitOperation(session: TerminalSession, exitCode: Int) {
        val operation = pendingGitOperation?.takeIf { it.session === session } ?: return
        pendingGitOperation = null
        val output = runCatching { operation.outputFile.takeIf { it.isFile }?.readText()?.trim().orEmpty() }
            .getOrDefault("")
        val commandExit = runCatching { operation.exitFile.readText().trim().toInt() }.getOrDefault(exitCode)

        if (operation.action == "repos") {
            if (commandExit == 0) {
                gitSidebar.showRepositories(output.lines().map { it.trim() }.filter { it.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) })
            } else {
                gitSidebar.showStatusMessage("GitHub is not connected. Choose Connect GitHub, finish gh auth login, then refresh.")
            }
            return
        }

        if (operation.action == "status") {
            if (commandExit == 0) {
                val lines = output.lines()
                val branch = lines.firstOrNull()?.removePrefix("## ")?.substringBefore("...")?.ifBlank { "detached HEAD" }
                    ?: "no branch"
                val changes = lines.drop(1).filter { it.length >= 2 }
                val staged = changes.count { it[0] != ' ' && it[0] != '?' }
                val modified = changes.count { it[1] != ' ' || it.startsWith("??") }
                gitSidebar.updateStatus(branch, modified, staged)
                dashboardGitStatus?.text = "$branch · $modified modified · $staged staged"
            } else {
                val message = output.ifBlank { "Not a Git repository" }.take(180)
                gitSidebar.showStatusMessage(message)
                dashboardGitStatus?.text = message
            }
            return
        }

        if (commandExit == 0) {
            Toast.makeText(this, when (operation.action) {
                "commit" -> "Git commit created"
                "clone" -> "Repository cloned; opening project"
                "pull" -> "Git pull completed"
                else -> "Git push completed"
            }, Toast.LENGTH_SHORT).show()
            if (operation.action == "commit") gitSidebar.setCommitText("")
            if (operation.action == "clone") {
                val clonedPath = Regex("CLYDEVIBE_CLONED_PATH=([^\\r\\n]+)").find(output)?.groupValues?.get(1)?.trim()
                if (!clonedPath.isNullOrBlank()) {
                    val currentProfile = agentProfiles.active()
                    val updatedProfile = if (currentProfile != null) currentProfile.copy(projectPath = clonedPath)
                        else AgentProfile(name = clonedPath.substringAfterLast('/'), projectPath = clonedPath)
                    agentProfiles.save(updatedProfile)
                    agentProfiles.activeId = updatedProfile.id
                    refreshDashboardStats()
                    rebuildDashboardProfiles()
                    openProjectIde()
                }
            }
        } else {
            Toast.makeText(this, "Git ${operation.action} failed: ${output.take(160)}", Toast.LENGTH_LONG).show()
        }
        runGitOperation("status")
    }

    private var firstRunWizardShowing = false

    private fun maybeStartFirstSession() {
        val svc = service ?: return
        if (!env.isInstalled() || installing) return
        // Show onboarding after Ubuntu provisioning on the first app launch.
        // setupDone() is already true by this point for a fresh install, so it must
        // not be used to suppress the first-run workspace wizard.
        if (!env.firstRunComplete) {
            showFirstRunSetup()
            return
        }
        val defaultKind = runCatching { SessionKind.valueOf(env.defaultSessionKind) }.getOrDefault(SessionKind.OPENCODE)
        if (svc.sessions.isEmpty()) {
            val savedProfile = if (pendingKind == null) agentProfiles.active() else null
            if (savedProfile != null) {
                val profileKind = runCatching { SessionKind.valueOf(savedProfile.agent) }.getOrDefault(defaultKind)
                openSession(profileKind, initCommand = profileLaunchCommand(savedProfile))
            } else {
                openSession(pendingKind ?: defaultKind)
            }
            pendingKind = null
        } else {
            pendingKind?.let { openSession(it); pendingKind = null }
        }
        maybeStartAutomaticEnvironmentUpdate()
        gitSidebar.refreshStatus()
    }

    /** First-launch configuration is completed before the first agent session is launched. */
    private fun showFirstRunSetup() {
        if (firstRunWizardShowing || isFinishing) return
        firstRunWizardShowing = true
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        fun field(label: String, value: String, hint: String, multiline: Boolean = false): EditText {
            panel.addView(TextView(this).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF9BCFF0.toInt())
                setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            })
            return EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 14f
                setSingleLine(!multiline)
                if (multiline) {
                    minLines = 3
                    maxLines = 5
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 9f)
                setTextColor(0xFFE7EEF6.toInt())
            }.also { panel.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        }

        panel.addView(TextView(this).apply {
            text = "Configure your development workspace before opening the terminal. You can change these choices later in Settings."
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
        })
        val profileName = field("PROFILE NAME", "My workspace", "e.g. Android projects")
        val projectPath = field("PROJECT DIRECTORY", "/root/projects", "Absolute Linux path")
        panel.addView(TextView(this).apply {
            text = "DEFAULT CODING AGENT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val agent = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("OpenCode 2 (recommended)", "Codex CLI", "Claude Code CLI", "Shell only"))
            setSelection(0)
        }
        panel.addView(agent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val model = field("MODEL (OPTIONAL)", "", "Leave blank to use the agent default")
        val instructions = field("PROJECT INSTRUCTIONS (OPTIONAL)", "", "Shared instructions for this profile", multiline = true)
        val autoUpdates = android.widget.CheckBox(this).apply {
            text = "Automatically check for app and Linux tool updates"
            isChecked = env.autoUpdate
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
            setPadding(0, (10 * dp).toInt(), 0, 0)
        }
        panel.addView(autoUpdates)

        panel.addView(TextView(this).apply {
            text = "GITHUB ACCOUNT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val connectGitHub = CheckBox(this).apply {
            text = "Sign in to GitHub during setup"
            isChecked = true
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
        }
        panel.addView(connectGitHub)
        panel.addView(TextView(this).apply {
            text = "GitHub sign-in lets you browse your repositories, clone projects and pull changes. The secure GitHub CLI browser/device login opens after you save this setup. You can skip this and connect later from the Git section."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
        })

        panel.addView(TextView(this).apply {
            text = "Cloud storage and provider sign-in are optional and can be connected later from Settings → Cloud connections & storage. Your projects and agent profiles remain on this device."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (8 * dp).toInt(), 0, (6 * dp).toInt())
        })
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(panel)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Welcome to ClydeVibe")
            .setView(scroll)
            .setCancelable(false)
            .setNegativeButton("Configure later") { _, _ ->
                Toast.makeText(this, "Workspace setup will appear again next time you open ClydeVibe.", Toast.LENGTH_LONG).show()
            }
            .setPositiveButton("Save and launch", null)
            .create()
        dialog.setOnDismissListener { firstRunWizardShowing = false }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = profileName.text.toString().trim().ifBlank { "My workspace" }
                val pathValue = projectPath.text.toString().trim()
                if (!pathValue.startsWith("/") || pathValue.contains("\n") || pathValue.contains("\r")) {
                    projectPath.error = "Enter an absolute Linux path, such as /root/projects"
                    return@setOnClickListener
                }
                val kind = when (agent.selectedItemPosition) {
                    1 -> SessionKind.CODEX
                    2 -> SessionKind.CLAUDE
                    3 -> SessionKind.SHELL
                    else -> SessionKind.OPENCODE
                }
                env.defaultSessionKind = kind.name
                env.autoUpdate = autoUpdates.isChecked
                val profile = AgentProfile(
                    name = name,
                    agent = kind.name,
                    projectPath = pathValue,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString().trim(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                env.firstRunComplete = true
                val shouldConnectGitHub = connectGitHub.isChecked
                dialog.dismiss()
                Toast.makeText(this, "Workspace configuration saved", Toast.LENGTH_SHORT).show()
                if (shouldConnectGitHub) {
                    // GitHub CLI stores credentials in the Ubuntu user environment;
                    // interactive browser/device login avoids collecting a token in the app.
                    openSession(SessionKind.SHELL, initCommand = "gh auth login --hostname github.com --git-protocol https\r")
                } else {
                    maybeStartFirstSession()
                }
            }
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt(),
        )
    }

    private fun maybeStartAutomaticEnvironmentUpdate() {
        if (!env.autoUpdate || !env.isInstalled() || !env.setupDone()) return
        val day = 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - env.lastEnvironmentUpdateMs < day) return
        // Only run when an agent session is active (not during setup-only shell use).
        val svc = service ?: return
        if (svc.sessions.none { it.kind != SessionKind.SHELL && !it.userClosed }) return
        env.lastEnvironmentUpdateMs = System.currentTimeMillis()
        // Run quietly in a background shell tab without stealing focus.
        openSession(SessionKind.SHELL, makeCurrent = false, initCommand = "clydevibe-update; exit\r")
        Toast.makeText(this, "Updating packages in background…", Toast.LENGTH_SHORT).show()
    }

    // =========================================================================================
    // Sessions & tabs
    // =========================================================================================

    private fun openSession(kind: SessionKind, makeCurrent: Boolean = true, initCommand: String? = null) {
        val svc = service ?: run { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (!env.isInstalled()) { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (makeCurrent) suppressAutoOpen = false
        val s = svc.createSession(kind, termView.gridCols, termView.gridRows)
        if (s == null) {
            Toast.makeText(this, "Could not start a session", Toast.LENGTH_LONG).show()
            return
        }
        if (initCommand != null) {
            // Background/one-shot commands should not leave an empty tab behind on exit.
            s.userClosed = true
            termView.postDelayed({
                if (s.isRunning) s.write(initCommand)
            }, 750)
        }
        if (makeCurrent || current == null || current?.isRunning != true) {
            current = s
            attachCurrent()
        } else {
            refreshTabs()
        }
    }

    private fun attachCurrent() {
        termView.session = current
        updateStatusBar()
        refreshDashboardStats()
        refreshTabs()
        termView.requestFocus()
        val physicalKeyboard = resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS
        if (physicalKeyboard) termView.hideKeyboard()
    }

    private fun switchAdjacentTab(delta: Int) {
        val list = service?.sessions?.filterNot { it.userClosed } ?: return
        if (list.isEmpty()) return
        val idx = list.indexOf(current).let { if (it < 0) 0 else it }
        val size = list.size
        val next = ((idx + delta) % size + size) % size
        current = list[next]
        attachCurrent()
    }

    private fun refreshTabs() {
        updateStatusBar()
        val svc = service
        tabsRow.removeAllViews()
        val list = svc?.sessions?.filterNot { it.userClosed } ?: return
        for ((i, s) in list.withIndex()) {
            val tab = TextView(this).apply {
                val prefix = when (s.kind) {
                    SessionKind.OPENCODE -> "OC"
                    SessionKind.CODEX -> "CX"
                    SessionKind.CLAUDE -> "CL"
                    SessionKind.SHELL -> "SH"
                }
                val active = s === current
                val dot = if (s.isRunning) "●" else "○"
                val suffix = if (s.isRunning) "" else " · exited"
                text = "$dot  ${i + 1} $prefix  ${s.title}$suffix"
                maxEms = 18
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 12.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(
                    when {
                        !s.isRunning -> 0xFFD5A64A.toInt()
                        active -> 0xFFEAF6FF.toInt()
                        else -> 0xFF9EADBD.toInt()
                    },
                )
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                contentDescription = "Tab ${i + 1} ${s.title}, ${if (s.isRunning) "running" else "exited"}"
                tooltipText = "${s.kind.label}: ${s.title}${if (s.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    if (current === s) showTabMenu(s, this) else { current = s; attachCurrent() }
                }
                setOnLongClickListener { showTabMenu(s, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (38 * dp).toInt())
            params.setMargins((3 * dp).toInt(), 0, (3 * dp).toInt(), 0)
            tabsRow.addView(tab, params)
        }
        refreshSessionRail()
    }

    private fun refreshSessionRail() {
        if (!isDesktopLayout || !::sessionRail.isInitialized) return
        sessionRail.removeAllViews()
        val sessions = service?.sessions?.filterNot { it.userClosed } ?: return
        sessions.forEachIndexed { index, session ->
            val active = session === current
            val kind = when (session.kind) {
                SessionKind.OPENCODE -> "OPENCODE"
                SessionKind.CODEX -> "CODEX"
                SessionKind.CLAUDE -> "CLAUDE"
                SessionKind.SHELL -> "SHELL"
            }
            val item = TextView(this).apply {
                text = (if (session.isRunning) "●  " else "○  ") +
                    (index + 1).toString() + "  " + kind + "\n" + session.title +
                    (if (session.isRunning) "" else "  · exited")
                textSize = 11.5f
                maxLines = 3
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(when {
                    !session.isRunning -> 0xFFD5A64A.toInt()
                    active -> 0xFFEAF6FF.toInt()
                    else -> 0xFF9EADBD.toInt()
                })
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt())
                isClickable = true
                isFocusable = true
                tooltipText = "$kind session: ${session.title}${if (session.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    current = session
                    attachCurrent()
                }
                setOnLongClickListener { showTabMenu(session, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.setMargins(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
            sessionRail.addView(item, params)
        }
    }

    private fun showTabMenu(s: TerminalSession, anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Rename tab")
        m.menu.add(0, 2, 1, "Duplicate tab")
        m.menu.add(0, 4, 2, "Restart tab")
        m.menu.add(0, 5, 3, "Close other tabs")
        m.menu.add(0, 3, 4, "Close tab")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> renameTab(s)
                2 -> openSession(s.kind)
                4 -> {
                    val kind = s.kind
                    service?.closeSession(s)
                    termView.postDelayed({ openSession(kind) }, 150)
                }
                5 -> {
                    val svc = service ?: return@setOnMenuItemClickListener true
                    svc.sessions.filter { it !== s }.forEach { svc.closeSession(it) }
                    current = s
                    attachCurrent()
                }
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
        m.menu.add(0, 7, 2, "New Claude Code tab")
        m.menu.add(0, 1, 3, "New shell")
        m.menu.add(0, 4, 4, "Set OpenCode as default")
        m.menu.add(0, 5, 5, "Set Codex as default")
        m.menu.add(0, 8, 6, "Set Claude Code as default")
        m.menu.add(0, 6, 7, "Set Shell as default")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> openSession(SessionKind.SHELL)
                2 -> openSession(SessionKind.CODEX)
                3 -> openSession(SessionKind.OPENCODE)
                7 -> openSession(SessionKind.CLAUDE)
                4 -> { env.defaultSessionKind = SessionKind.OPENCODE.name; Toast.makeText(this, "Default: OpenCode", Toast.LENGTH_SHORT).show() }
                5 -> { env.defaultSessionKind = SessionKind.CODEX.name; Toast.makeText(this, "Default: Codex", Toast.LENGTH_SHORT).show() }
                8 -> { env.defaultSessionKind = SessionKind.CLAUDE.name; Toast.makeText(this, "Default: Claude Code", Toast.LENGTH_SHORT).show() }
                6 -> { env.defaultSessionKind = SessionKind.SHELL.name; Toast.makeText(this, "Default: Shell", Toast.LENGTH_SHORT).show() }
            }
            true
        }
        m.show()
    }

    private fun showMainMenu(anchor: View) {
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }
        val dialog = AlertDialog.Builder(this).setTitle("ClydeVibe menu").setView(scroll)
            .setNegativeButton("Done", null).create()

        fun section(title: String, subtitle: String? = null) {
            content.addView(TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.1f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((3 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            })
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 11f
                setTextColor(0xFF8293A6.toInt())
                setPadding((3 * dp).toInt(), 0, 0, (5 * dp).toInt())
            })
        }
        fun action(label: String, description: String, id: Int) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 10f)
                isClickable = true
                isFocusable = true
                tooltipText = description
                setOnClickListener {
                    dialog.dismiss()
                    when (id) {
                38 -> openProjectIde()
                39 -> openLinuxDesktop()
                40 -> showSshConnectionDialog()
                41 -> showRdpConnectionDialog()
                37 -> showKeyboardShortcuts()
                36 -> showSettingsDialog()
                1 -> termView.pasteFromClipboard()
                2 -> changeFont(+1f)
                3 -> changeFont(-1f)
                22 -> { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                19 -> termView.sendRaw("\u0003")
                20 -> termView.sendRaw("\u000c")
                23 -> termView.selectAll()
                24 -> shareTerminalText()
                31 -> termView.showKeyboard()
                18 -> updateEverything()
                6 -> requestStorage()
                29 -> { current?.emulator?.clearScrollback(); Toast.makeText(this@MainActivity, "Scrollback cleared", Toast.LENGTH_SHORT).show() }
                33 -> { current?.emulator?.let { it.clearScreen(); it.clearScrollback() }; Toast.makeText(this@MainActivity, "Screen and scrollback cleared", Toast.LENGTH_SHORT).show() }
                25 -> confirmCloseAllTabs()
                9 -> showAbout()
                12 -> showExternalDevices()
                21 -> showSessionInfo()
                35 -> copyDiagnostics()
                13 -> showFindDialog()
                32 -> showSendTextDialog()
                14 -> { termView.copyAll(); Toast.makeText(this@MainActivity, "Terminal text copied", Toast.LENGTH_SHORT).show() }
                34 -> { copyVisibleScreen(); Toast.makeText(this@MainActivity, "Visible screen copied", Toast.LENGTH_SHORT).show() }
                15 -> termView.scrollToTop()
                16 -> termView.scrollToBottom()
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            row.addView(TextView(this).apply {
                text = description
                textSize = 10.5f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (5 * dp).toInt()
            content.addView(row, lp)
        }

        section("Workspace", "Projects, desktop and remote connections")
        action("Project IDE", "Browse projects and preview files.", 38)
        action("LXQt desktop", "Open the optional desktop in its own window.", 39)
        action("Connect via SSH", "Open a remote shell connection.", 40)
        action("Connect via RDP", "Open a remote desktop connection.", 41)
        section("Terminal", "Input, selection and screen controls")
        action("Paste", "Paste clipboard text into the terminal.", 1)
        action("Find in terminal", "Search the current terminal buffer.", 13)
        action("Send text…", "Send a block of text to the active session.", 32)
        action("Show keyboard", "Open the Android on-screen keyboard.", 31)
        action("Select all", "Select terminal text for copying.", 23)
        action("Copy visible screen", "Copy the current visible terminal screen.", 34)
        action("Copy all terminal text", "Copy the terminal buffer.", 14)
        action("Share terminal text", "Share terminal output with another app.", 24)
        action("Send Ctrl+C", "Send an interrupt to the active process.", 19)
        action("Clear screen", "Clear the visible terminal screen.", 20)
        action("Scroll to top", "Move to the start of terminal history.", 15)
        action("Scroll to bottom", "Return to the newest terminal output.", 16)
        section("Sessions & app", "Session controls, settings and support")
        action("Hardware keyboard shortcuts", "View available keyboard shortcuts.", 37)
        action("Close all tabs", "Close every terminal session.", 25)
        action("Session info", "Inspect the active session and terminal dimensions.", 21)
        action("Update everything now", "Update installed tools and check for app updates.", 18)
        action("Grant storage access", "Allow access to shared Android storage.", 6)
        action("External devices", "Manage USB and Bluetooth serial devices.", 12)
        action("Copy diagnostics", "Copy device and runtime details.", 35)
        action("Settings", "Open appearance, Linux, agent and device settings.", 36)
        action("About ClydeVibe", "View version and open-source runtime information.", 9)
        scroll.addView(content)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.9f).toInt(),
            (resources.displayMetrics.heightPixels * 0.84f).toInt(),
        )
    }

    /**
     * Dedicated settings hub. Quick terminal actions remain in the overflow menu;
     * persistent preferences and environment/device management live here.
     */
    private fun showSettingsDialog() {
        val settingsHost = FrameLayout(this).apply {
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categories = listOf(
            "Getting started", "Appearance", "Terminal & input", "Linux environment",
            "Developer workspace", "AI context", "AI agents", "Devices", "App & support"
        )
        val categoryPages = linkedMapOf<String, Pair<android.widget.ScrollView, LinearLayout>>()
        categories.forEach { category ->
            val pageContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt())
            }
            val pageScroll = android.widget.ScrollView(this).apply {
                isFillViewport = true
                visibility = if (category == "Getting started") View.VISIBLE else View.GONE
                setBackgroundColor(0xFF0D141D.toInt())
                addView(pageContent)
            }
            categoryPages[category] = pageScroll to pageContent
            settingsHost.addView(pageScroll, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        var content = categoryPages.getValue("Getting started").second
        fun categoryFor(title: String) = when (title) {
            "Getting started" -> "Getting started"
            "Appearance" -> "Appearance"
            "Terminal & input" -> "Terminal & input"
            "Linux environment" -> "Linux environment"
            "Developer workspace" -> "Developer workspace"
            "AI context" -> "AI context"
            "AI agents" -> "AI agents"
            "Devices" -> "Devices"
            "App & support" -> "App & support"
            else -> "App & support"
        }
        fun section(title: String, subtitle: String? = null) {
            content = categoryPages.getValue(categoryFor(title)).second
            val heading = TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((2 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            }
            content.addView(heading)
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(0xFF8293A6.toInt())
                setPadding((2 * dp).toInt(), 0, 0, (7 * dp).toInt())
            })
        }

        fun row(title: String, description: String? = null, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
                tooltipText = description ?: title
                setOnClickListener { action() }
            }
            item.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            if (description != null) item.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        fun toggle(title: String, description: String, checked: Boolean, enabled: Boolean = true, changed: (Boolean) -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isEnabled = enabled
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (enabled) 0xFFE7EEF6.toInt() else 0xFF7A8A9B.toInt())
            })
            labels.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(if (enabled) 0xFF91A1B3.toInt() else 0xFF667789.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            item.addView(Switch(this).apply {
                isChecked = checked
                isEnabled = enabled
                contentDescription = title
                tooltipText = description
                setOnCheckedChangeListener { _, value -> changed(value) }
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        section("Getting started", "Reopen the guided workspace configuration at any time.")
        row("Workspace setup", "Configure your default agent, project directory, model, reusable instructions and update preferences.") {
            showFirstRunSetup()
        }

        section("Appearance", "Tune the terminal display.")
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        }
        val fontInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fontInfo.addView(TextView(this).apply {
            text = "Terminal font size"
            textSize = 14f
            setTextColor(0xFFE7EEF6.toInt())
        })
        val fontValue = TextView(this).apply {
            text = "${termView.fontSizeSp.toInt()} sp"
            textSize = 12f
            setTextColor(0xFF91A1B3.toInt())
        }
        fontInfo.addView(fontValue)
        fontRow.addView(fontInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun fontButton(label: String, delta: Float) = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            minWidth = (36 * dp).toInt()
            minHeight = (34 * dp).toInt()
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            tooltipText = when (label) {
                "−" -> "Decrease terminal font size."
                "+" -> "Increase terminal font size."
                else -> "Reset terminal font size."
            }
            setOnClickListener {
                if (delta == 0f) { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                else changeFont(delta)
                fontValue.text = "${termView.fontSizeSp.toInt()} sp"
            }
        }
        fontRow.addView(fontButton("−", -1f))
        fontRow.addView(fontButton("+", 1f))
        fontRow.addView(fontButton("Reset", 0f))
        val fontLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fontLp.bottomMargin = (7 * dp).toInt()
        content.addView(fontRow, fontLp)

        section("Terminal & input")
        toggle(
            "Show extra keys row",
            if (shouldShowPhoneExtraKeys()) "Keep the on-screen Esc, Ctrl, Alt and navigation keys visible."
            else "Available on phone layouts; tablets and DeX use hardware keys.",
            env.showExtraKeys,
            enabled = shouldShowPhoneExtraKeys(),
        ) {
            env.showExtraKeys = it
            refreshExtraKeys()
        }
        toggle("Vibrate on terminal bell", "Haptic feedback when a terminal bell is received.", env.vibrateOnBell) {
            env.vibrateOnBell = it
        }
        toggle("Keep screen awake", "Prevent the display from sleeping while ClydeVibe is open.", env.keepScreenOn) {
            env.keepScreenOn = it
            applyKeepScreenOn()
        }
        toggle("Keep CPU awake", "Hold a wake lock while terminal sessions are running.", env.keepAwake) {
            env.keepAwake = it
            service?.refreshWakeLock()
        }
        row("Show on-screen keyboard", "Open the Android keyboard for text entry.") { termView.showKeyboard() }
        row("Clear terminal scrollback", "Remove scrollback history for the current session.") {
            current?.emulator?.clearScrollback()
            Toast.makeText(this, "Scrollback cleared", Toast.LENGTH_SHORT).show()
        }
        row("Reset terminal state", "Reset the current terminal screen and modes.") {
            current?.emulator?.reset()
            Toast.makeText(this, "Terminal reset", Toast.LENGTH_SHORT).show()
        }

        section("Linux environment", "Runtime options apply to newly opened sessions.")
        toggle("PRoot seccomp acceleration", "Experimental performance option; applies to new tabs.", env.useSeccomp) {
            env.useSeccomp = it
        }
        row("Grant shared storage access", "Allow the Linux environment to access /sdcard.") { requestStorage() }
        row("Run environment setup again", "Repair or refresh installed Linux tools without deleting your home folder.") {
            termView.sendRaw("clydevibe-setup\r")
            Toast.makeText(this, "Environment setup started in the current terminal", Toast.LENGTH_SHORT).show()
        }
        row("Reset Linux environment…", "Delete the Linux environment, projects and agent sign-ins, then reinstall.") { confirmReset() }

        section("Developer workspace", "Build software, manage source code, and connect AI tooling.")
        row("On-device project testing", "Detect the current project's toolchain, check available build tools, and run its tests or build inside Ubuntu/PRoot.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-test detect; clydevibe-test doctor\r")
        }
        row("Project extensions & plugins", "Create, install, enable, disable and explicitly run local extensions. Review code before enabling.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-plugin list\r")
        }
        row("Open developer tool manager", "Browse and install optional language, editor, database and DevOps tool packs.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-tools list\r")
        }
        row("Project profiles", "Save and apply reusable tool-pack profiles per project without storing credentials.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-profile help\r")
        }
        row("Local and remote LLM setup", "Connect LM Studio or run a local llama.cpp model.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-llm help\r")
        }
        row("MCP servers and agent skills", "Configure MCP tools and create reusable project skills.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-mcp list; clydevibe-skill list\r")
        }
        row("Git and GitHub", "Open a shell with Git and GitHub CLI status.") {
            openSession(SessionKind.SHELL, initCommand = "git --version; gh auth status\r")
        }
        val activeProjectPath = agentProfiles.active()?.projectPath
        row("Git checkpoints & recovery", "Save a reversible snapshot before agent edits, inspect diffs and restore a checkpoint.") {
            val cd = activeProjectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = cd + "clydevibe-git status\r")
        }
        row("Cloud connections & storage", "Guided provider setup, connection checks, project backup and restore.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-cloud wizard\r")
        }

        section("AI context", "Reduce prompt usage by summarizing older conversation history.")
        row("Compact active agent chat", "Send /compact to the current OpenCode, Codex or Claude Code session. This asks the agent to summarize older context and continue with a smaller history.") {
            when (current?.kind) {
                SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE -> {
                    termView.sendRaw("/compact\r")
                    Toast.makeText(this, "Context compaction requested", Toast.LENGTH_SHORT).show()
                }
                else -> Toast.makeText(this, "Open an OpenCode, Codex or Claude Code chat first.", Toast.LENGTH_LONG).show()
            }
        }

        section("AI agents", "Profiles and instructions are saved on this device and survive app and Linux environment updates.")
        row("Agent profiles & instructions", "Create named OpenCode, Codex, Claude Code or shell profiles with a project folder, model and reusable AGENTS.md instructions.") {
            showAgentProfilesDialog()
        }

        section("AI agents", "Choose which terminal session opens by default.")
        row("Default agent: ${runCatching { SessionKind.valueOf(env.defaultSessionKind).label }.getOrDefault("OpenCode")}", "OpenCode is recommended; Codex, Claude Code and Shell remain available.") {
            val choices = arrayOf("OpenCode", "Codex", "Claude Code", "Shell")
            val kinds = arrayOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.SHELL)
            val selected = kinds.indexOfFirst { it.name == env.defaultSessionKind }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Default session")
                .setSingleChoiceItems(choices, selected) { dialog, which ->
                    env.defaultSessionKind = kinds[which].name
                    dialog.dismiss()
                    showSettingsDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        toggle("Automatic updates", "Check for ClydeVibe and Linux agent updates automatically.", env.autoUpdate) {
            env.autoUpdate = it
        }
        row("Update everything now", "Update Ubuntu packages, OpenCode, Codex and Claude Code when newer versions are available, and check for a ClydeVibe update.") { updateEverything() }

        section("Devices", "Connect external serial hardware and manage Android device settings.")
        row("USB / Bluetooth external devices", "Connect USB serial, Bluetooth SPP or BLE UART adapters.") { showExternalDevices() }
        row("Bluetooth & keyboard settings", "Open Android's Bluetooth and wireless settings.") { openDeviceSettings() }
        row("Android developer settings", "Open the system developer options page.") { openAdbSettings() }

        section("App & support")
        row("Session information", "Inspect the active session and terminal dimensions.") { showSessionInfo() }
        row("Copy diagnostics", "Copy device and runtime details without terminal output or project files.") { copyDiagnostics() }
        row("About ClydeVibe", "Version and open-source runtime information.") { showAbout() }
        val settingsShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categoryRail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt())
            setBackgroundColor(0xFF101923.toInt())
        }
        val categoryTabs = linkedMapOf<String, TextView>()
        var selectedCategory = "Getting started"
        fun selectCategory(category: String) {
            selectedCategory = category
            categories.forEach { name ->
                categoryPages.getValue(name).first.visibility = if (name == category) View.VISIBLE else View.GONE
                categoryTabs[name]?.apply {
                    setTextColor(if (name == category) 0xFF83CFFF.toInt() else 0xFF91A1B3.toInt())
                    setBackgroundColor(if (name == category) 0xFF1B2A38.toInt() else android.graphics.Color.TRANSPARENT)
                }
            }
        }
        categories.forEach { category ->
            val tab = TextView(this).apply {
                text = category
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFF91A1B3.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * dp).toInt(), 0, (5 * dp).toInt(), 0)
                minHeight = (39 * dp).toInt()
                isClickable = true
                isFocusable = true
                tooltipText = category
                setOnClickListener { selectCategory(category) }
            }
            categoryTabs[category] = tab
            categoryRail.addView(tab, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (2 * dp).toInt() })
        }
        settingsShell.addView(categoryRail, LinearLayout.LayoutParams(
            (154 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT
        ))
        settingsShell.addView(View(this).apply {
            setBackgroundColor(0xFF263442.toInt())
        }, LinearLayout.LayoutParams((1 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        settingsShell.addView(settingsHost, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
        ))
        selectCategory(selectedCategory)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(settingsShell)
            .setNegativeButton("Done", null)
            .create()
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.96f).toInt(),
            (resources.displayMetrics.heightPixels * 0.92f).toInt(),
        )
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

    private fun showVibeCodingCommandCenter() {
        val session = current?.takeIf(::isAgentSession)
            ?: service?.sessions?.lastOrNull(::isAgentSession)
        if (session == null) {
            AlertDialog.Builder(this)
                .setTitle("Vibe coding")
                .setMessage("Start an AI session to send it a project prompt.")
                .setPositiveButton("Open OpenCode") { _, _ -> openSession(SessionKind.OPENCODE) }
                .setNeutralButton("Open Codex") { _, _ -> openSession(SessionKind.CODEX) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (session !== current) {
            current = session
            attachCurrent()
        }
        val templates = listOf(
            "Plan a feature" to "Act as my senior software engineer. Inspect the current project and understand its architecture before proposing anything. Do not edit files yet. Give me a concise implementation plan, files likely to change, risks, and tests to run. Ask only essential clarifying questions.\n\nFeature request: ",
            "Implement a feature" to "Implement the following request in the current project. First inspect the existing code and conventions, then make the smallest coherent change. Add or update regression tests, run relevant checks, fix failures, and summarize changed files and results. Preserve existing behavior unless the request requires changing it. Do not delete user data or perform destructive Git operations.\n\nRequest: ",
            "Debug a problem" to "Debug the following problem in the current project. Inspect the relevant code and reproduce the failure where possible. Identify the root cause before changing code, implement a focused fix, add a regression test, run relevant checks, and explain the result. Do not hide errors or replace a real fix with a workaround.\n\nProblem and reproduction: ",
            "Review code changes" to "Review the current project's uncommitted changes and recent diff as a senior engineer. Do not modify files. Prioritize concrete correctness bugs, regressions, security issues, data loss risks, and missing tests. Report findings first with file and line references; if there are no findings, say so and list remaining test gaps.",
            "Add regression tests" to "Inspect the project's test framework and existing coverage. Identify the most important untested behavior related to the current work, add focused regression tests, run them, and fix any failures. Avoid unrelated refactoring.",
            "Explain this project" to "Explore this repository and explain how the application is structured, its important execution paths, key modules, build and test commands, and where a developer should make common changes. Keep it concise and cite actual file paths."
        )
        AlertDialog.Builder(this)
            .setTitle("Vibe coding")
            .setItems(templates.map { it.first }.toTypedArray()) { _, which ->
                showVibePromptEditor(templates[which].first, templates[which].second)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVibePromptEditor(title: String, template: String) {
        val target = current?.takeIf(::isAgentSession)
        val prompt = EditText(this).apply {
            setText(template)
            setSelection(text.length)
            hint = "Describe what you want the agent to do"
            minLines = 6
            maxLines = 14
            gravity = Gravity.TOP
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
            addView(TextView(this@MainActivity).apply {
                text = "Review the prompt, add your details, then send it to the active AI agent session."
                textSize = 12f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, 0, 0, (8 * dp).toInt())
            })
            addView(prompt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send to agent") { _, _ ->
                val text = prompt.text.toString().trim()
                if (text.isBlank() || target == null || !target.isRunning) {
                    Toast.makeText(this, "The agent session is no longer available. Open the command center again.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (current !== target) {
                    current = target
                    attachCurrent()
                }
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe AI task", text))
                termView.pasteFromClipboard()
                termView.sendRaw("\r")
                Toast.makeText(this, "Prompt sent to ${target.kind.label}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun isAgentSession(session: TerminalSession): Boolean =
        session.isRunning && (session.kind == SessionKind.OPENCODE || session.kind == SessionKind.CODEX || session.kind == SessionKind.CLAUDE)

    private fun showSendTextDialog() {
        val input = EditText(this).apply {
            hint = "Text to send"
            isSingleLine = false
            minLines = 2
        }
        val padding = (16 * dp).toInt()
        input.setPadding(padding, padding / 2, padding, padding / 2)
        AlertDialog.Builder(this)
            .setTitle("Send text to terminal")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setPositiveButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text)
            }
            .setNeutralButton("Send + Enter") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setNeutralButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text + "\r")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun findInTerminal(query: String, forward: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (!termView.findInTerminal(q, forward)) {
            Toast.makeText(this, "No match found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun changeFont(delta: Float) {
        termView.fontSizeSp = termView.fontSizeSp + delta
        env.fontSizeSp = termView.fontSizeSp
    }

    private fun applyKeepScreenOn() {
        termView.keepScreenOn = env.keepScreenOn
        if (env.keepScreenOn) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateEverything() {
        if (env.isInstalled()) {
            openSession(SessionKind.SHELL, makeCurrent = true, initCommand = "clydevibe-update\r")
            env.lastEnvironmentUpdateMs = System.currentTimeMillis()
            Toast.makeText(this, "Updating Ubuntu packages and newer coding-agent versions…", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Linux update skipped; checking ClydeVibe for an app update.", Toast.LENGTH_LONG).show()
        }
        checkAppUpdate(manual = true)
    }

    private fun maybeCheckAppUpdate() {
        // Run a lightweight background check on every fresh app launch.
        // AppUpdateManager performs network work off the UI thread and only
        // prompts when a newer public GitHub release with an APK is available.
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
                    if (manual) Toast.makeText(this, "ClydeVibe is already up to date", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val parts = result.split("|", limit = 2)
                val apkUrl = parts.getOrNull(1)
                AlertDialog.Builder(this)
                    .setTitle("ClydeVibe ${parts[0]} is available")
                    .setMessage(if (apkUrl == null || apkUrl == "no-apk") "An update is available, but no APK asset was published." else "Download and install the latest ClydeVibe APK?")
                    .setPositiveButton(if (apkUrl == null || apkUrl == "no-apk") "OK" else "Download") { _, _ ->
                        if (apkUrl != null && apkUrl != "no-apk") {
                            val permissionIntent = AppUpdateManager.installPermissionIntent(this)
                            if (permissionIntent != null) {
                                pendingAppUpdateUrl = apkUrl
                                try {
                                    startActivityForResult(permissionIntent, REQUEST_APP_INSTALL_PERMISSION)
                                } catch (e: Exception) {
                                    pendingAppUpdateUrl = null
                                    Toast.makeText(this, "Could not open install permission: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            } else downloadAppUpdate(apkUrl)
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    private fun downloadAppUpdate(apkUrl: String) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
        }
        val message = TextView(this).apply { text = "Downloading the ClydeVibe APK…" }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1000
        }
        content.addView(message)
        content.addView(progress)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Updating ClydeVibe")
            .setView(content)
            .setCancelable(false)
            .create()
        dialog.show()
        AppUpdateManager.downloadAndInstall(this, apkUrl, { stage, fraction ->
            runOnUiThread {
                if (fraction < 0f) {
                    progress.isIndeterminate = true
                    message.text = stage
                } else {
                    progress.isIndeterminate = false
                    progress.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                    message.text = if (fraction >= 1f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                }
            }
        }) { error ->
            runOnUiThread {
                dialog.dismiss()
                if (error != null) Toast.makeText(this, "ClydeVibe download failed: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun showAgentProfilesDialog() {
        val profiles = agentProfiles.all()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        if (profiles.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "No saved agent profiles yet. Create one to remember your agent, project folder, model and project instructions."
                textSize = 13f
                setTextColor(0xFFB8C6D6.toInt())
                setPadding(0, 0, 0, (12 * dp).toInt())
            })
        }
        profiles.forEach { profile ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 12f)
            }
            item.addView(TextView(this).apply {
                text = profile.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFE7EEF6.toInt())
            })
            item.addView(TextView(this).apply {
                text = "${profile.agent}  ·  ${profile.projectPath}" + if (profile.model.isBlank()) "" else "  ·  ${profile.model}"
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, (5 * dp).toInt())
            })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun action(label: String, callback: () -> Unit) {
                actions.addView(Button(this@MainActivity).apply {
                    text = label
                    setOnClickListener { callback() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            action("Launch") {
                agentProfiles.activeId = profile.id
                val kind = runCatching { SessionKind.valueOf(profile.agent) }.getOrDefault(SessionKind.OPENCODE)
                openSession(kind, initCommand = profileLaunchCommand(profile))
                gitSidebar.refreshStatus()
                Toast.makeText(this, "Launching ${profile.name}", Toast.LENGTH_SHORT).show()
            }
            action("Edit") { showAgentProfileEditor(profile) }
            action("Delete") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete ${profile.name}?")
                    .setMessage("This removes the saved profile from ClydeVibe. It does not delete the project or its AGENTS.md file.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        agentProfiles.delete(profile.id)
                        showAgentProfilesDialog()
                    }.show()
            }
            item.addView(actions)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (8 * dp).toInt()
            panel.addView(item, lp)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this)
            .setTitle("Agent profiles")
            .setView(scroll)
            .setNeutralButton("New profile") { _, _ -> showAgentProfileEditor(null) }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showAgentProfileEditor(existing: AgentProfile?) {
        val pad = (12 * dp).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun field(hintText: String, value: String, multiline: Boolean = false): EditText {
            val edit = EditText(this).apply {
                hint = hintText
                setText(value)
                textSize = 14f
                if (multiline) {
                    minLines = 4
                    maxLines = 10
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                } else {
                    setSingleLine(true)
            }
            }
            form.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return edit
        }
        val name = field("Profile name", existing?.name.orEmpty())
        val agent = field("Agent: OPENCODE, CODEX, CLAUDE or SHELL", existing?.agent ?: "OPENCODE")
        val project = field("Absolute project folder (e.g. /root/projects/app)", existing?.projectPath ?: "/root")
        val model = field("Model (optional)", existing?.model.orEmpty())
        val instructions = field("Persistent project instructions", existing?.instructions.orEmpty(), true)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create agent profile" else "Edit agent profile")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val profileName = name.text.toString().trim()
                val agentName = agent.text.toString().trim().uppercase()
                val projectPath = project.text.toString().trim()
                if (profileName.isBlank() || agentName !in setOf("OPENCODE", "CODEX", "CLAUDE", "SHELL") ||
                    !projectPath.startsWith("/") || projectPath.contains("\n") || projectPath.contains("\r")) {
                    Toast.makeText(this, "Enter a name, a supported agent and an absolute project path.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val profile = AgentProfile(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = profileName,
                    agent = agentName,
                    projectPath = projectPath,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                Toast.makeText(this, "Profile saved on this device", Toast.LENGTH_SHORT).show()
                showAgentProfilesDialog()
            }
            .show()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Applies a profile's instruction block without deleting user-authored AGENTS.md content. */
    private fun profileLaunchCommand(profile: AgentProfile): String {
        val begin = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->"
        val end = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->"
        val commands = ArrayList<String>()
        commands += "cd ${shellQuote(profile.projectPath)} || { echo 'Project folder is unavailable'; exec bash -l; }"
        commands += "mkdir -p .clydevibe"
        commands += "printf %s ${shellQuote(profile.instructions)} > .clydevibe/AGENT_INSTRUCTIONS.md"
        commands += "if [ -f AGENTS.md ]; then sed '/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->$/,/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->$/d' AGENTS.md > .clydevibe/AGENTS.md.tmp && mv .clydevibe/AGENTS.md.tmp AGENTS.md; else : > AGENTS.md; fi"
        if (profile.instructions.isNotBlank()) {
            commands += "printf '\\n$begin\\n' >> AGENTS.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> AGENTS.md"
            commands += "printf '\\n$end\\n' >> AGENTS.md"
        }
        // Claude Code reads CLAUDE.md; keep its generated block separate from user-authored text.
        val claudeBegin = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_BEGIN -->"
        val claudeEnd = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_END -->"
        commands += "if [ -f CLAUDE.md ]; then sed '/^$claudeBegin$/,/^$claudeEnd$/d' CLAUDE.md > .clydevibe/CLAUDE.md.tmp && mv .clydevibe/CLAUDE.md.tmp CLAUDE.md; else : > CLAUDE.md; fi"
        if (profile.agent == "CLAUDE" && profile.instructions.isNotBlank()) {
            commands += "printf '\\n$claudeBegin\\n' >> CLAUDE.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> CLAUDE.md"
            commands += "printf '\\n$claudeEnd\\n' >> CLAUDE.md"
        }
        val agentCommand = when (profile.agent) {
            "CODEX" -> "codex"
            "CLAUDE" -> "claude"
            "SHELL" -> "bash -l"
            else -> "opencode"
        }
        val args = if (profile.model.isBlank() || profile.agent == "SHELL") "" else " --model ${shellQuote(profile.model)}"
        commands += "exec $agentCommand$args"
        return commands.joinToString("; ") + "\r"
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
            .setMessage("${manager.status()}\n\nBluetooth supports paired SPP plus BLE UART adapters. USB serial support uses chipset drivers for FTDI, CP210x, CH34x, PL2303, CDC-ACM, and others. After connecting, use `clydevibe-device` in OpenCode or a shell.")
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
            val settingsIntents = listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
            var opened = false
            for (settingsIntent in settingsIntents) {
                try {
                    startActivity(settingsIntent)
                    opened = true
                    break
                } catch (_: Exception) {
                    // OEM builds may omit either settings screen; try the next supported action.
                }
            }
            if (!opened) {
                Toast.makeText(this, "This device does not provide the storage-permission settings screen.", Toast.LENGTH_LONG).show()
                return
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
                    "Runs Ubuntu Linux in an unprivileged proot container inside this app, with Node.js, " +
                    "Codex CLI, Claude Code and OpenCode installed on first launch.\n\n" +
                    "proot is GPL-2.0-or-later; see NOTICE in the source.",
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareTerminalText() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            emu.getText(0, 0, (emu.totalLines() - 1).coerceAtLeast(0), (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Nothing to share", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { startActivity(Intent.createChooser(intent, "Share terminal text")) }
        catch (_: Exception) { Toast.makeText(this, "No app can share text", Toast.LENGTH_SHORT).show() }
    }

    private fun copyVisibleScreen() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            val start = (emu.totalLines() - emu.rows).coerceAtLeast(0)
            val end = (emu.totalLines() - 1).coerceAtLeast(start)
            emu.getText(start, 0, end, (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isNotEmpty()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("terminal-screen", text))
        }
    }

    private fun confirmCloseAllTabs() {
        val svc = service ?: return
        if (svc.sessions.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Close all tabs?")
            .setMessage("This will stop all running sessions.")
            .setPositiveButton("Close all") { _, _ ->
                suppressAutoOpen = true
                svc.sessions.toList().forEach { svc.closeSession(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Copies a privacy-safe support report. It deliberately excludes terminal output,
     * commands, environment variables, and Linux-home contents.
     */
    private fun copyDiagnostics() {
        val sessions = service?.sessions.orEmpty()
        val active = sessions.count { it.isRunning }
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val abi = try { env.arch } catch (_: Exception) { Build.SUPPORTED_ABIS.joinToString() }
        val terminalSize = current?.let { session ->
            synchronized(session.emulator.lock) { "${session.emulator.cols}x${session.emulator.rows}" }
        } ?: "none"
        val report = buildString {
            appendLine("ClydeVibe diagnostics")
            appendLine("App version: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI: $abi")
            appendLine("Sessions: ${sessions.size} total, $active running")
            appendLine("Current terminal size: $terminalSize")
            appendLine("Current session kind: ${current?.kind?.name ?: "none"}")
            appendLine("External devices: ${service?.externalDevices?.status() ?: "unavailable"}")
            appendLine("Keep CPU awake: ${env.keepAwake}")
            appendLine("Keep screen on: ${env.keepScreenOn}")
            appendLine()
            appendLine("Privacy: this report contains device/app state only; no terminal text, commands, tokens, or credentials.")
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe diagnostics", report))
        Toast.makeText(this, "Privacy-safe diagnostics copied", Toast.LENGTH_SHORT).show()
    }

    private fun showSessionInfo() {
        val s = current
        val svc = service
        val msg = if (s == null || svc == null) {
            "No active session."
        } else {
            val details = synchronized(s.emulator.lock) {
                val emu = s.emulator
                "Size: ${emu.cols}x${emu.rows}\nHistory lines: ${emu.historySize()}\nMouse mode: ${emu.mouseMode}\nAlt screen: ${emu.altScreen}"
            }
            "Tab: ${s.title}\nKind: ${s.kind.label}\nRunning: ${s.isRunning}\nExit code: ${s.exitCode ?: "-"}\n$details\nFont size: ${"%.1f".format(env.fontSizeSp)}sp\n${svc.externalDevices?.status() ?: "Device bridge unavailable"}"
        }
        AlertDialog.Builder(this)
            .setTitle("Session info")
            .setMessage(msg)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("session-info", msg))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // =========================================================================================
    // TerminalSession.Listener
    // =========================================================================================

    override fun onSessionChanged(s: TerminalSession) {
        if (s === current) {
            termView.onSessionChanged()
            updateStatusBar()
        }
    }

    override fun onSessionTitle(s: TerminalSession) = refreshTabs()

    override fun onSessionBell(s: TerminalSession) {
        if (s === current && env.vibrateOnBell) termView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    override fun onSessionClipboard(s: TerminalSession, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    override fun onSessionOpenUrl(s: TerminalSession, url: String) = confirmOpenUrl(url)

    override fun onSessionFinished(s: TerminalSession, exitCode: Int) {
        finishGitOperation(s, exitCode)
        val svc = service
        if (s === current) Toast.makeText(this, "${s.title} exited ($exitCode)", Toast.LENGTH_SHORT).show()
        if (s === current) {
            current = svc?.sessions?.lastOrNull { !it.userClosed }
            if (current != null) attachCurrent()
            // Do not automatically respawn a session that exited. In particular, a PRoot
            // startup error can exit immediately; retrying here creates a rapid restart loop
            // that can make the app appear to crash. Keep the terminal visible for inspection
            // and let the user explicitly open a new session.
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
}}{PRETTY_NAME:-Ubuntu}"
            for tool in git gh node npm python3 opencode codex claude clydevibe-test; do
              if command -v "${'
        if (!::statusDot.isInitialized) return
        val session = current
        val running = session?.isRunning == true
        statusDot.setTextColor(when {
            session == null -> 0xFF64748B.toInt()
            running -> 0xFF55D6A7.toInt()
            else -> 0xFFE3B45B.toInt()
        })
        statusLabel.text = when {
            session == null -> "NO SESSION"
            else -> "${session.kind.label.uppercase()}  ·  ${session.title.uppercase()}"
        }
        statusLabel.setTextColor(if (running) 0xFFB8C6D6.toInt() else 0xFFE3B45B.toInt())
        statusGrid.text = session?.let { "${it.emulator.cols} × ${it.emulator.rows}" } ?: "— × —"
    }

    private fun roundedSurface(color: Int, radiusDp: Float, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * dp
            if (stroke != null) setStroke((1 * dp).toInt(), stroke)
        }

    private fun barButton(label: String, onClick: (View) -> Unit) = TextView(this).apply {
        text = label
        textSize = 21f
        typeface = Typeface.DEFAULT
        setTextColor(0xFFB8C4D2.toInt())
        gravity = Gravity.CENTER
        minWidth = (38 * dp).toInt()
        minHeight = (40 * dp).toInt()
        background = roundedSurface(0xFF1A222D.toInt(), 11f)
        tooltipText = when (label) {
            "‹" -> "Switch to the previous session tab."
            "›" -> "Switch to the next session tab."
            "✦" -> "Open the AI coding command center."
            "+" -> "Create a shell, OpenCode, Codex, or Claude Code session."
            "⋮" -> "Open ClydeVibe menu and settings."
            else -> label
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (40 * dp).toInt())
        lp.setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0)
        layoutParams = lp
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
                        overlayStage.text = if (fraction < 0f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                        if (fraction < 0f) overlayBar.isIndeterminate = true
                        else {
                            overlayBar.isIndeterminate = false
                            overlayBar.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                        }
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

    private fun runGitOperation(action: String, commitMessage: String? = null) {
        if (!env.isInstalled()) {
            gitSidebar.showStatusMessage("Linux environment is not installed")
            return
        }
        val svc = service ?: run {
            gitSidebar.showStatusMessage("Terminal service is unavailable")
            return
        }
        if (pendingGitOperation?.session?.isRunning == true) {
            Toast.makeText(this, "A Git operation is already running", Toast.LENGTH_SHORT).show()
            return
        }

        val projectPath = agentProfiles.active()?.projectPath?.takeIf { it.isNotBlank() } ?: "/root"
        val outputFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.out")
        val exitFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.exit")
        outputFile.parentFile?.mkdirs()
        outputFile.delete()
        exitFile.delete()

        val target = when (action) {
            "commit" -> {
                val message = commitMessage?.trim().orEmpty()
                if (message.isBlank()) {
                    gitSidebar.showStatusMessage("Enter a commit message first")
                    return
                }
                "git -C ${shellQuote(projectPath)} add -A && git -C ${shellQuote(projectPath)} commit -m ${shellQuote(message)}"
            }
            "push" -> "git -C ${shellQuote(projectPath)} push"
            "pull" -> "git -C ${shellQuote(projectPath)} pull --ff-only"
            "repos" -> "gh auth status >/dev/null 2>&1 && gh repo list --limit 100 --json nameWithOwner --jq '.[].nameWithOwner'"
            "clone" -> {
                val repository = commitMessage?.trim().orEmpty()
                if (!repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
                    gitSidebar.showStatusMessage("Select a valid owner/repository")
                    return
                }
                val projectsRoot = if (projectPath.endsWith("/projects")) projectPath else "/root/projects"
                val destination = "$projectsRoot/${repository.substringAfter('/')}"
                "mkdir -p ${shellQuote(projectsRoot)} && test ! -e ${shellQuote(destination)} && gh repo clone ${shellQuote(repository)} ${shellQuote(destination)} && echo CLYDEVIBE_CLONED_PATH=${shellQuote(destination)}"
            }
            else -> "mkdir -p ${shellQuote(projectPath)} && git -C ${shellQuote(projectPath)} status --short --branch"
        }
        val guestOutput = "/root/.clydevibe/git-operation.out"
        val guestExit = "/root/.clydevibe/git-operation.exit"
        val script = "mkdir -p /root/.clydevibe; ( $target ) > ${shellQuote(guestOutput)} 2>&1; result=\$?; printf '%s' \"\$result\" > ${shellQuote(guestExit)}; exit"

        val session = svc.createSession(SessionKind.SHELL, termView.gridCols, termView.gridRows)
        if (session == null) {
            gitSidebar.showStatusMessage("Could not start Git operation")
            return
        }
        session.userClosed = true
        pendingGitOperation = GitOperation(session, action, outputFile, exitFile)
        gitSidebar.showStatusMessage(when (action) {
            "commit" -> "Creating commit…"
            "push" -> "Pushing to remote…"
            "pull" -> "Pulling latest changes…"
            "repos" -> "Loading GitHub repositories…"
            "clone" -> "Cloning repository…"
            else -> "Refreshing Git status…"
        })
        refreshTabs()
        termView.postDelayed({
            if (session.isRunning) session.write(script + "\r")
        }, 750)
    }

    private fun finishGitOperation(session: TerminalSession, exitCode: Int) {
        val operation = pendingGitOperation?.takeIf { it.session === session } ?: return
        pendingGitOperation = null
        val output = runCatching { operation.outputFile.takeIf { it.isFile }?.readText()?.trim().orEmpty() }
            .getOrDefault("")
        val commandExit = runCatching { operation.exitFile.readText().trim().toInt() }.getOrDefault(exitCode)

        if (operation.action == "repos") {
            if (commandExit == 0) {
                gitSidebar.showRepositories(output.lines().map { it.trim() }.filter { it.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) })
            } else {
                gitSidebar.showStatusMessage("GitHub is not connected. Choose Connect GitHub, finish gh auth login, then refresh.")
            }
            return
        }

        if (operation.action == "status") {
            if (commandExit == 0) {
                val lines = output.lines()
                val branch = lines.firstOrNull()?.removePrefix("## ")?.substringBefore("...")?.ifBlank { "detached HEAD" }
                    ?: "no branch"
                val changes = lines.drop(1).filter { it.length >= 2 }
                val staged = changes.count { it[0] != ' ' && it[0] != '?' }
                val modified = changes.count { it[1] != ' ' || it.startsWith("??") }
                gitSidebar.updateStatus(branch, modified, staged)
            } else {
                gitSidebar.showStatusMessage(output.ifBlank { "Not a Git repository" }.take(180))
            }
            return
        }

        if (commandExit == 0) {
            Toast.makeText(this, when (operation.action) {
                "commit" -> "Git commit created"
                "clone" -> "Repository cloned; opening project"
                "pull" -> "Git pull completed"
                else -> "Git push completed"
            }, Toast.LENGTH_SHORT).show()
            if (operation.action == "commit") gitSidebar.setCommitText("")
            if (operation.action == "clone") {
                val clonedPath = Regex("CLYDEVIBE_CLONED_PATH=([^\\r\\n]+)").find(output)?.groupValues?.get(1)?.trim()
                if (!clonedPath.isNullOrBlank()) {
                    val currentProfile = agentProfiles.active()
                    val updatedProfile = if (currentProfile != null) currentProfile.copy(projectPath = clonedPath)
                        else AgentProfile(name = clonedPath.substringAfterLast('/'), projectPath = clonedPath)
                    agentProfiles.save(updatedProfile)
                    agentProfiles.activeId = updatedProfile.id
                    openProjectIde()
                }
            }
        } else {
            Toast.makeText(this, "Git ${operation.action} failed: ${output.take(160)}", Toast.LENGTH_LONG).show()
        }
        runGitOperation("status")
    }

    private var firstRunWizardShowing = false

    private fun maybeStartFirstSession() {
        val svc = service ?: return
        if (!env.isInstalled() || installing) return
        // Show onboarding after Ubuntu provisioning on the first app launch.
        // setupDone() is already true by this point for a fresh install, so it must
        // not be used to suppress the first-run workspace wizard.
        if (!env.firstRunComplete) {
            showFirstRunSetup()
            return
        }
        val defaultKind = runCatching { SessionKind.valueOf(env.defaultSessionKind) }.getOrDefault(SessionKind.OPENCODE)
        if (svc.sessions.isEmpty()) {
            val savedProfile = if (pendingKind == null) agentProfiles.active() else null
            if (savedProfile != null) {
                val profileKind = runCatching { SessionKind.valueOf(savedProfile.agent) }.getOrDefault(defaultKind)
                openSession(profileKind, initCommand = profileLaunchCommand(savedProfile))
            } else {
                openSession(pendingKind ?: defaultKind)
            }
            pendingKind = null
        } else {
            pendingKind?.let { openSession(it); pendingKind = null }
        }
        maybeStartAutomaticEnvironmentUpdate()
        gitSidebar.refreshStatus()
    }

    /** First-launch configuration is completed before the first agent session is launched. */
    private fun showFirstRunSetup() {
        if (firstRunWizardShowing || isFinishing) return
        firstRunWizardShowing = true
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        fun field(label: String, value: String, hint: String, multiline: Boolean = false): EditText {
            panel.addView(TextView(this).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF9BCFF0.toInt())
                setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            })
            return EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 14f
                setSingleLine(!multiline)
                if (multiline) {
                    minLines = 3
                    maxLines = 5
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 9f)
                setTextColor(0xFFE7EEF6.toInt())
            }.also { panel.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        }

        panel.addView(TextView(this).apply {
            text = "Configure your development workspace before opening the terminal. You can change these choices later in Settings."
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
        })
        val profileName = field("PROFILE NAME", "My workspace", "e.g. Android projects")
        val projectPath = field("PROJECT DIRECTORY", "/root/projects", "Absolute Linux path")
        panel.addView(TextView(this).apply {
            text = "DEFAULT CODING AGENT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val agent = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("OpenCode 2 (recommended)", "Codex CLI", "Claude Code CLI", "Shell only"))
            setSelection(0)
        }
        panel.addView(agent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val model = field("MODEL (OPTIONAL)", "", "Leave blank to use the agent default")
        val instructions = field("PROJECT INSTRUCTIONS (OPTIONAL)", "", "Shared instructions for this profile", multiline = true)
        val autoUpdates = android.widget.CheckBox(this).apply {
            text = "Automatically check for app and Linux tool updates"
            isChecked = env.autoUpdate
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
            setPadding(0, (10 * dp).toInt(), 0, 0)
        }
        panel.addView(autoUpdates)

        panel.addView(TextView(this).apply {
            text = "GITHUB ACCOUNT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val connectGitHub = CheckBox(this).apply {
            text = "Sign in to GitHub during setup"
            isChecked = true
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
        }
        panel.addView(connectGitHub)
        panel.addView(TextView(this).apply {
            text = "GitHub sign-in lets you browse your repositories, clone projects and pull changes. The secure GitHub CLI browser/device login opens after you save this setup. You can skip this and connect later from the Git section."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
        })

        panel.addView(TextView(this).apply {
            text = "Cloud storage and provider sign-in are optional and can be connected later from Settings → Cloud connections & storage. Your projects and agent profiles remain on this device."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (8 * dp).toInt(), 0, (6 * dp).toInt())
        })
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(panel)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Welcome to ClydeVibe")
            .setView(scroll)
            .setCancelable(false)
            .setNegativeButton("Configure later") { _, _ ->
                Toast.makeText(this, "Workspace setup will appear again next time you open ClydeVibe.", Toast.LENGTH_LONG).show()
            }
            .setPositiveButton("Save and launch", null)
            .create()
        dialog.setOnDismissListener { firstRunWizardShowing = false }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = profileName.text.toString().trim().ifBlank { "My workspace" }
                val pathValue = projectPath.text.toString().trim()
                if (!pathValue.startsWith("/") || pathValue.contains("\n") || pathValue.contains("\r")) {
                    projectPath.error = "Enter an absolute Linux path, such as /root/projects"
                    return@setOnClickListener
                }
                val kind = when (agent.selectedItemPosition) {
                    1 -> SessionKind.CODEX
                    2 -> SessionKind.CLAUDE
                    3 -> SessionKind.SHELL
                    else -> SessionKind.OPENCODE
                }
                env.defaultSessionKind = kind.name
                env.autoUpdate = autoUpdates.isChecked
                val profile = AgentProfile(
                    name = name,
                    agent = kind.name,
                    projectPath = pathValue,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString().trim(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                env.firstRunComplete = true
                val shouldConnectGitHub = connectGitHub.isChecked
                dialog.dismiss()
                Toast.makeText(this, "Workspace configuration saved", Toast.LENGTH_SHORT).show()
                if (shouldConnectGitHub) {
                    // GitHub CLI stores credentials in the Ubuntu user environment;
                    // interactive browser/device login avoids collecting a token in the app.
                    openSession(SessionKind.SHELL, initCommand = "gh auth login --hostname github.com --git-protocol https\r")
                } else {
                    maybeStartFirstSession()
                }
            }
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt(),
        )
    }

    private fun maybeStartAutomaticEnvironmentUpdate() {
        if (!env.autoUpdate || !env.isInstalled() || !env.setupDone()) return
        val day = 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - env.lastEnvironmentUpdateMs < day) return
        // Only run when an agent session is active (not during setup-only shell use).
        val svc = service ?: return
        if (svc.sessions.none { it.kind != SessionKind.SHELL && !it.userClosed }) return
        env.lastEnvironmentUpdateMs = System.currentTimeMillis()
        // Run quietly in a background shell tab without stealing focus.
        openSession(SessionKind.SHELL, makeCurrent = false, initCommand = "clydevibe-update; exit\r")
        Toast.makeText(this, "Updating packages in background…", Toast.LENGTH_SHORT).show()
    }

    // =========================================================================================
    // Sessions & tabs
    // =========================================================================================

    private fun openSession(kind: SessionKind, makeCurrent: Boolean = true, initCommand: String? = null) {
        val svc = service ?: run { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (!env.isInstalled()) { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (makeCurrent) suppressAutoOpen = false
        val s = svc.createSession(kind, termView.gridCols, termView.gridRows)
        if (s == null) {
            Toast.makeText(this, "Could not start a session", Toast.LENGTH_LONG).show()
            return
        }
        if (initCommand != null) {
            // Background/one-shot commands should not leave an empty tab behind on exit.
            s.userClosed = true
            termView.postDelayed({
                if (s.isRunning) s.write(initCommand)
            }, 750)
        }
        if (makeCurrent || current == null || current?.isRunning != true) {
            current = s
            attachCurrent()
        } else {
            refreshTabs()
        }
    }

    private fun attachCurrent() {
        termView.session = current
        updateStatusBar()
        refreshTabs()
        termView.requestFocus()
        val physicalKeyboard = resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS
        if (physicalKeyboard) termView.hideKeyboard()
    }

    private fun switchAdjacentTab(delta: Int) {
        val list = service?.sessions?.filterNot { it.userClosed } ?: return
        if (list.isEmpty()) return
        val idx = list.indexOf(current).let { if (it < 0) 0 else it }
        val size = list.size
        val next = ((idx + delta) % size + size) % size
        current = list[next]
        attachCurrent()
    }

    private fun refreshTabs() {
        updateStatusBar()
        val svc = service
        tabsRow.removeAllViews()
        val list = svc?.sessions?.filterNot { it.userClosed } ?: return
        for ((i, s) in list.withIndex()) {
            val tab = TextView(this).apply {
                val prefix = when (s.kind) {
                    SessionKind.OPENCODE -> "OC"
                    SessionKind.CODEX -> "CX"
                    SessionKind.CLAUDE -> "CL"
                    SessionKind.SHELL -> "SH"
                }
                val active = s === current
                val dot = if (s.isRunning) "●" else "○"
                val suffix = if (s.isRunning) "" else " · exited"
                text = "$dot  ${i + 1} $prefix  ${s.title}$suffix"
                maxEms = 18
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 12.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(
                    when {
                        !s.isRunning -> 0xFFD5A64A.toInt()
                        active -> 0xFFEAF6FF.toInt()
                        else -> 0xFF9EADBD.toInt()
                    },
                )
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                contentDescription = "Tab ${i + 1} ${s.title}, ${if (s.isRunning) "running" else "exited"}"
                tooltipText = "${s.kind.label}: ${s.title}${if (s.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    if (current === s) showTabMenu(s, this) else { current = s; attachCurrent() }
                }
                setOnLongClickListener { showTabMenu(s, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (38 * dp).toInt())
            params.setMargins((3 * dp).toInt(), 0, (3 * dp).toInt(), 0)
            tabsRow.addView(tab, params)
        }
        refreshSessionRail()
    }

    private fun refreshSessionRail() {
        if (!isDesktopLayout || !::sessionRail.isInitialized) return
        sessionRail.removeAllViews()
        val sessions = service?.sessions?.filterNot { it.userClosed } ?: return
        sessions.forEachIndexed { index, session ->
            val active = session === current
            val kind = when (session.kind) {
                SessionKind.OPENCODE -> "OPENCODE"
                SessionKind.CODEX -> "CODEX"
                SessionKind.CLAUDE -> "CLAUDE"
                SessionKind.SHELL -> "SHELL"
            }
            val item = TextView(this).apply {
                text = (if (session.isRunning) "●  " else "○  ") +
                    (index + 1).toString() + "  " + kind + "\n" + session.title +
                    (if (session.isRunning) "" else "  · exited")
                textSize = 11.5f
                maxLines = 3
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(when {
                    !session.isRunning -> 0xFFD5A64A.toInt()
                    active -> 0xFFEAF6FF.toInt()
                    else -> 0xFF9EADBD.toInt()
                })
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt())
                isClickable = true
                isFocusable = true
                tooltipText = "$kind session: ${session.title}${if (session.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    current = session
                    attachCurrent()
                }
                setOnLongClickListener { showTabMenu(session, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.setMargins(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
            sessionRail.addView(item, params)
        }
    }

    private fun showTabMenu(s: TerminalSession, anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Rename tab")
        m.menu.add(0, 2, 1, "Duplicate tab")
        m.menu.add(0, 4, 2, "Restart tab")
        m.menu.add(0, 5, 3, "Close other tabs")
        m.menu.add(0, 3, 4, "Close tab")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> renameTab(s)
                2 -> openSession(s.kind)
                4 -> {
                    val kind = s.kind
                    service?.closeSession(s)
                    termView.postDelayed({ openSession(kind) }, 150)
                }
                5 -> {
                    val svc = service ?: return@setOnMenuItemClickListener true
                    svc.sessions.filter { it !== s }.forEach { svc.closeSession(it) }
                    current = s
                    attachCurrent()
                }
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
        m.menu.add(0, 7, 2, "New Claude Code tab")
        m.menu.add(0, 1, 3, "New shell")
        m.menu.add(0, 4, 4, "Set OpenCode as default")
        m.menu.add(0, 5, 5, "Set Codex as default")
        m.menu.add(0, 8, 6, "Set Claude Code as default")
        m.menu.add(0, 6, 7, "Set Shell as default")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> openSession(SessionKind.SHELL)
                2 -> openSession(SessionKind.CODEX)
                3 -> openSession(SessionKind.OPENCODE)
                7 -> openSession(SessionKind.CLAUDE)
                4 -> { env.defaultSessionKind = SessionKind.OPENCODE.name; Toast.makeText(this, "Default: OpenCode", Toast.LENGTH_SHORT).show() }
                5 -> { env.defaultSessionKind = SessionKind.CODEX.name; Toast.makeText(this, "Default: Codex", Toast.LENGTH_SHORT).show() }
                8 -> { env.defaultSessionKind = SessionKind.CLAUDE.name; Toast.makeText(this, "Default: Claude Code", Toast.LENGTH_SHORT).show() }
                6 -> { env.defaultSessionKind = SessionKind.SHELL.name; Toast.makeText(this, "Default: Shell", Toast.LENGTH_SHORT).show() }
            }
            true
        }
        m.show()
    }

    private fun showMainMenu(anchor: View) {
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }
        val dialog = AlertDialog.Builder(this).setTitle("ClydeVibe menu").setView(scroll)
            .setNegativeButton("Done", null).create()

        fun section(title: String, subtitle: String? = null) {
            content.addView(TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.1f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((3 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            })
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 11f
                setTextColor(0xFF8293A6.toInt())
                setPadding((3 * dp).toInt(), 0, 0, (5 * dp).toInt())
            })
        }
        fun action(label: String, description: String, id: Int) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 10f)
                isClickable = true
                isFocusable = true
                tooltipText = description
                setOnClickListener {
                    dialog.dismiss()
                    when (id) {
                38 -> openProjectIde()
                39 -> openLinuxDesktop()
                40 -> showSshConnectionDialog()
                41 -> showRdpConnectionDialog()
                37 -> showKeyboardShortcuts()
                36 -> showSettingsDialog()
                1 -> termView.pasteFromClipboard()
                2 -> changeFont(+1f)
                3 -> changeFont(-1f)
                22 -> { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                19 -> termView.sendRaw("\u0003")
                20 -> termView.sendRaw("\u000c")
                23 -> termView.selectAll()
                24 -> shareTerminalText()
                31 -> termView.showKeyboard()
                18 -> updateEverything()
                6 -> requestStorage()
                29 -> { current?.emulator?.clearScrollback(); Toast.makeText(this@MainActivity, "Scrollback cleared", Toast.LENGTH_SHORT).show() }
                33 -> { current?.emulator?.let { it.clearScreen(); it.clearScrollback() }; Toast.makeText(this@MainActivity, "Screen and scrollback cleared", Toast.LENGTH_SHORT).show() }
                25 -> confirmCloseAllTabs()
                9 -> showAbout()
                12 -> showExternalDevices()
                21 -> showSessionInfo()
                35 -> copyDiagnostics()
                13 -> showFindDialog()
                32 -> showSendTextDialog()
                14 -> { termView.copyAll(); Toast.makeText(this@MainActivity, "Terminal text copied", Toast.LENGTH_SHORT).show() }
                34 -> { copyVisibleScreen(); Toast.makeText(this@MainActivity, "Visible screen copied", Toast.LENGTH_SHORT).show() }
                15 -> termView.scrollToTop()
                16 -> termView.scrollToBottom()
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            row.addView(TextView(this).apply {
                text = description
                textSize = 10.5f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (5 * dp).toInt()
            content.addView(row, lp)
        }

        section("Workspace", "Projects, desktop and remote connections")
        action("Project IDE", "Browse projects and preview files.", 38)
        action("LXQt desktop", "Open the optional desktop in its own window.", 39)
        action("Connect via SSH", "Open a remote shell connection.", 40)
        action("Connect via RDP", "Open a remote desktop connection.", 41)
        section("Terminal", "Input, selection and screen controls")
        action("Paste", "Paste clipboard text into the terminal.", 1)
        action("Find in terminal", "Search the current terminal buffer.", 13)
        action("Send text…", "Send a block of text to the active session.", 32)
        action("Show keyboard", "Open the Android on-screen keyboard.", 31)
        action("Select all", "Select terminal text for copying.", 23)
        action("Copy visible screen", "Copy the current visible terminal screen.", 34)
        action("Copy all terminal text", "Copy the terminal buffer.", 14)
        action("Share terminal text", "Share terminal output with another app.", 24)
        action("Send Ctrl+C", "Send an interrupt to the active process.", 19)
        action("Clear screen", "Clear the visible terminal screen.", 20)
        action("Scroll to top", "Move to the start of terminal history.", 15)
        action("Scroll to bottom", "Return to the newest terminal output.", 16)
        section("Sessions & app", "Session controls, settings and support")
        action("Hardware keyboard shortcuts", "View available keyboard shortcuts.", 37)
        action("Close all tabs", "Close every terminal session.", 25)
        action("Session info", "Inspect the active session and terminal dimensions.", 21)
        action("Update everything now", "Update installed tools and check for app updates.", 18)
        action("Grant storage access", "Allow access to shared Android storage.", 6)
        action("External devices", "Manage USB and Bluetooth serial devices.", 12)
        action("Copy diagnostics", "Copy device and runtime details.", 35)
        action("Settings", "Open appearance, Linux, agent and device settings.", 36)
        action("About ClydeVibe", "View version and open-source runtime information.", 9)
        scroll.addView(content)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.9f).toInt(),
            (resources.displayMetrics.heightPixels * 0.84f).toInt(),
        )
    }

    /**
     * Dedicated settings hub. Quick terminal actions remain in the overflow menu;
     * persistent preferences and environment/device management live here.
     */
    private fun showSettingsDialog() {
        val settingsHost = FrameLayout(this).apply {
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categories = listOf(
            "Getting started", "Appearance", "Terminal & input", "Linux environment",
            "Developer workspace", "AI context", "AI agents", "Devices", "App & support"
        )
        val categoryPages = linkedMapOf<String, Pair<android.widget.ScrollView, LinearLayout>>()
        categories.forEach { category ->
            val pageContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt())
            }
            val pageScroll = android.widget.ScrollView(this).apply {
                isFillViewport = true
                visibility = if (category == "Getting started") View.VISIBLE else View.GONE
                setBackgroundColor(0xFF0D141D.toInt())
                addView(pageContent)
            }
            categoryPages[category] = pageScroll to pageContent
            settingsHost.addView(pageScroll, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        var content = categoryPages.getValue("Getting started").second
        fun categoryFor(title: String) = when (title) {
            "Getting started" -> "Getting started"
            "Appearance" -> "Appearance"
            "Terminal & input" -> "Terminal & input"
            "Linux environment" -> "Linux environment"
            "Developer workspace" -> "Developer workspace"
            "AI context" -> "AI context"
            "AI agents" -> "AI agents"
            "Devices" -> "Devices"
            "App & support" -> "App & support"
            else -> "App & support"
        }
        fun section(title: String, subtitle: String? = null) {
            content = categoryPages.getValue(categoryFor(title)).second
            val heading = TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((2 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            }
            content.addView(heading)
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(0xFF8293A6.toInt())
                setPadding((2 * dp).toInt(), 0, 0, (7 * dp).toInt())
            })
        }

        fun row(title: String, description: String? = null, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
                tooltipText = description ?: title
                setOnClickListener { action() }
            }
            item.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            if (description != null) item.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        fun toggle(title: String, description: String, checked: Boolean, enabled: Boolean = true, changed: (Boolean) -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isEnabled = enabled
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (enabled) 0xFFE7EEF6.toInt() else 0xFF7A8A9B.toInt())
            })
            labels.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(if (enabled) 0xFF91A1B3.toInt() else 0xFF667789.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            item.addView(Switch(this).apply {
                isChecked = checked
                isEnabled = enabled
                contentDescription = title
                tooltipText = description
                setOnCheckedChangeListener { _, value -> changed(value) }
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        section("Getting started", "Reopen the guided workspace configuration at any time.")
        row("Workspace setup", "Configure your default agent, project directory, model, reusable instructions and update preferences.") {
            showFirstRunSetup()
        }

        section("Appearance", "Tune the terminal display.")
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        }
        val fontInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fontInfo.addView(TextView(this).apply {
            text = "Terminal font size"
            textSize = 14f
            setTextColor(0xFFE7EEF6.toInt())
        })
        val fontValue = TextView(this).apply {
            text = "${termView.fontSizeSp.toInt()} sp"
            textSize = 12f
            setTextColor(0xFF91A1B3.toInt())
        }
        fontInfo.addView(fontValue)
        fontRow.addView(fontInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun fontButton(label: String, delta: Float) = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            minWidth = (36 * dp).toInt()
            minHeight = (34 * dp).toInt()
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            tooltipText = when (label) {
                "−" -> "Decrease terminal font size."
                "+" -> "Increase terminal font size."
                else -> "Reset terminal font size."
            }
            setOnClickListener {
                if (delta == 0f) { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                else changeFont(delta)
                fontValue.text = "${termView.fontSizeSp.toInt()} sp"
            }
        }
        fontRow.addView(fontButton("−", -1f))
        fontRow.addView(fontButton("+", 1f))
        fontRow.addView(fontButton("Reset", 0f))
        val fontLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fontLp.bottomMargin = (7 * dp).toInt()
        content.addView(fontRow, fontLp)

        section("Terminal & input")
        toggle(
            "Show extra keys row",
            if (shouldShowPhoneExtraKeys()) "Keep the on-screen Esc, Ctrl, Alt and navigation keys visible."
            else "Available on phone layouts; tablets and DeX use hardware keys.",
            env.showExtraKeys,
            enabled = shouldShowPhoneExtraKeys(),
        ) {
            env.showExtraKeys = it
            refreshExtraKeys()
        }
        toggle("Vibrate on terminal bell", "Haptic feedback when a terminal bell is received.", env.vibrateOnBell) {
            env.vibrateOnBell = it
        }
        toggle("Keep screen awake", "Prevent the display from sleeping while ClydeVibe is open.", env.keepScreenOn) {
            env.keepScreenOn = it
            applyKeepScreenOn()
        }
        toggle("Keep CPU awake", "Hold a wake lock while terminal sessions are running.", env.keepAwake) {
            env.keepAwake = it
            service?.refreshWakeLock()
        }
        row("Show on-screen keyboard", "Open the Android keyboard for text entry.") { termView.showKeyboard() }
        row("Clear terminal scrollback", "Remove scrollback history for the current session.") {
            current?.emulator?.clearScrollback()
            Toast.makeText(this, "Scrollback cleared", Toast.LENGTH_SHORT).show()
        }
        row("Reset terminal state", "Reset the current terminal screen and modes.") {
            current?.emulator?.reset()
            Toast.makeText(this, "Terminal reset", Toast.LENGTH_SHORT).show()
        }

        section("Linux environment", "Runtime options apply to newly opened sessions.")
        toggle("PRoot seccomp acceleration", "Experimental performance option; applies to new tabs.", env.useSeccomp) {
            env.useSeccomp = it
        }
        row("Grant shared storage access", "Allow the Linux environment to access /sdcard.") { requestStorage() }
        row("Run environment setup again", "Repair or refresh installed Linux tools without deleting your home folder.") {
            termView.sendRaw("clydevibe-setup\r")
            Toast.makeText(this, "Environment setup started in the current terminal", Toast.LENGTH_SHORT).show()
        }
        row("Reset Linux environment…", "Delete the Linux environment, projects and agent sign-ins, then reinstall.") { confirmReset() }

        section("Developer workspace", "Build software, manage source code, and connect AI tooling.")
        row("On-device project testing", "Detect the current project's toolchain, check available build tools, and run its tests or build inside Ubuntu/PRoot.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-test detect; clydevibe-test doctor\r")
        }
        row("Project extensions & plugins", "Create, install, enable, disable and explicitly run local extensions. Review code before enabling.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-plugin list\r")
        }
        row("Open developer tool manager", "Browse and install optional language, editor, database and DevOps tool packs.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-tools list\r")
        }
        row("Project profiles", "Save and apply reusable tool-pack profiles per project without storing credentials.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-profile help\r")
        }
        row("Local and remote LLM setup", "Connect LM Studio or run a local llama.cpp model.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-llm help\r")
        }
        row("MCP servers and agent skills", "Configure MCP tools and create reusable project skills.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-mcp list; clydevibe-skill list\r")
        }
        row("Git and GitHub", "Open a shell with Git and GitHub CLI status.") {
            openSession(SessionKind.SHELL, initCommand = "git --version; gh auth status\r")
        }
        val activeProjectPath = agentProfiles.active()?.projectPath
        row("Git checkpoints & recovery", "Save a reversible snapshot before agent edits, inspect diffs and restore a checkpoint.") {
            val cd = activeProjectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = cd + "clydevibe-git status\r")
        }
        row("Cloud connections & storage", "Guided provider setup, connection checks, project backup and restore.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-cloud wizard\r")
        }

        section("AI context", "Reduce prompt usage by summarizing older conversation history.")
        row("Compact active agent chat", "Send /compact to the current OpenCode, Codex or Claude Code session. This asks the agent to summarize older context and continue with a smaller history.") {
            when (current?.kind) {
                SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE -> {
                    termView.sendRaw("/compact\r")
                    Toast.makeText(this, "Context compaction requested", Toast.LENGTH_SHORT).show()
                }
                else -> Toast.makeText(this, "Open an OpenCode, Codex or Claude Code chat first.", Toast.LENGTH_LONG).show()
            }
        }

        section("AI agents", "Profiles and instructions are saved on this device and survive app and Linux environment updates.")
        row("Agent profiles & instructions", "Create named OpenCode, Codex, Claude Code or shell profiles with a project folder, model and reusable AGENTS.md instructions.") {
            showAgentProfilesDialog()
        }

        section("AI agents", "Choose which terminal session opens by default.")
        row("Default agent: ${runCatching { SessionKind.valueOf(env.defaultSessionKind).label }.getOrDefault("OpenCode")}", "OpenCode is recommended; Codex, Claude Code and Shell remain available.") {
            val choices = arrayOf("OpenCode", "Codex", "Claude Code", "Shell")
            val kinds = arrayOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.SHELL)
            val selected = kinds.indexOfFirst { it.name == env.defaultSessionKind }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Default session")
                .setSingleChoiceItems(choices, selected) { dialog, which ->
                    env.defaultSessionKind = kinds[which].name
                    dialog.dismiss()
                    showSettingsDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        toggle("Automatic updates", "Check for ClydeVibe and Linux agent updates automatically.", env.autoUpdate) {
            env.autoUpdate = it
        }
        row("Update everything now", "Update Ubuntu packages, OpenCode, Codex and Claude Code when newer versions are available, and check for a ClydeVibe update.") { updateEverything() }

        section("Devices", "Connect external serial hardware and manage Android device settings.")
        row("USB / Bluetooth external devices", "Connect USB serial, Bluetooth SPP or BLE UART adapters.") { showExternalDevices() }
        row("Bluetooth & keyboard settings", "Open Android's Bluetooth and wireless settings.") { openDeviceSettings() }
        row("Android developer settings", "Open the system developer options page.") { openAdbSettings() }

        section("App & support")
        row("Session information", "Inspect the active session and terminal dimensions.") { showSessionInfo() }
        row("Copy diagnostics", "Copy device and runtime details without terminal output or project files.") { copyDiagnostics() }
        row("About ClydeVibe", "Version and open-source runtime information.") { showAbout() }
        val settingsShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categoryRail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt())
            setBackgroundColor(0xFF101923.toInt())
        }
        val categoryTabs = linkedMapOf<String, TextView>()
        var selectedCategory = "Getting started"
        fun selectCategory(category: String) {
            selectedCategory = category
            categories.forEach { name ->
                categoryPages.getValue(name).first.visibility = if (name == category) View.VISIBLE else View.GONE
                categoryTabs[name]?.apply {
                    setTextColor(if (name == category) 0xFF83CFFF.toInt() else 0xFF91A1B3.toInt())
                    setBackgroundColor(if (name == category) 0xFF1B2A38.toInt() else android.graphics.Color.TRANSPARENT)
                }
            }
        }
        categories.forEach { category ->
            val tab = TextView(this).apply {
                text = category
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFF91A1B3.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * dp).toInt(), 0, (5 * dp).toInt(), 0)
                minHeight = (39 * dp).toInt()
                isClickable = true
                isFocusable = true
                tooltipText = category
                setOnClickListener { selectCategory(category) }
            }
            categoryTabs[category] = tab
            categoryRail.addView(tab, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (2 * dp).toInt() })
        }
        settingsShell.addView(categoryRail, LinearLayout.LayoutParams(
            (154 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT
        ))
        settingsShell.addView(View(this).apply {
            setBackgroundColor(0xFF263442.toInt())
        }, LinearLayout.LayoutParams((1 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        settingsShell.addView(settingsHost, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
        ))
        selectCategory(selectedCategory)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(settingsShell)
            .setNegativeButton("Done", null)
            .create()
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.96f).toInt(),
            (resources.displayMetrics.heightPixels * 0.92f).toInt(),
        )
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

    private fun showVibeCodingCommandCenter() {
        val session = current?.takeIf(::isAgentSession)
            ?: service?.sessions?.lastOrNull(::isAgentSession)
        if (session == null) {
            AlertDialog.Builder(this)
                .setTitle("Vibe coding")
                .setMessage("Start an AI session to send it a project prompt.")
                .setPositiveButton("Open OpenCode") { _, _ -> openSession(SessionKind.OPENCODE) }
                .setNeutralButton("Open Codex") { _, _ -> openSession(SessionKind.CODEX) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (session !== current) {
            current = session
            attachCurrent()
        }
        val templates = listOf(
            "Plan a feature" to "Act as my senior software engineer. Inspect the current project and understand its architecture before proposing anything. Do not edit files yet. Give me a concise implementation plan, files likely to change, risks, and tests to run. Ask only essential clarifying questions.\n\nFeature request: ",
            "Implement a feature" to "Implement the following request in the current project. First inspect the existing code and conventions, then make the smallest coherent change. Add or update regression tests, run relevant checks, fix failures, and summarize changed files and results. Preserve existing behavior unless the request requires changing it. Do not delete user data or perform destructive Git operations.\n\nRequest: ",
            "Debug a problem" to "Debug the following problem in the current project. Inspect the relevant code and reproduce the failure where possible. Identify the root cause before changing code, implement a focused fix, add a regression test, run relevant checks, and explain the result. Do not hide errors or replace a real fix with a workaround.\n\nProblem and reproduction: ",
            "Review code changes" to "Review the current project's uncommitted changes and recent diff as a senior engineer. Do not modify files. Prioritize concrete correctness bugs, regressions, security issues, data loss risks, and missing tests. Report findings first with file and line references; if there are no findings, say so and list remaining test gaps.",
            "Add regression tests" to "Inspect the project's test framework and existing coverage. Identify the most important untested behavior related to the current work, add focused regression tests, run them, and fix any failures. Avoid unrelated refactoring.",
            "Explain this project" to "Explore this repository and explain how the application is structured, its important execution paths, key modules, build and test commands, and where a developer should make common changes. Keep it concise and cite actual file paths."
        )
        AlertDialog.Builder(this)
            .setTitle("Vibe coding")
            .setItems(templates.map { it.first }.toTypedArray()) { _, which ->
                showVibePromptEditor(templates[which].first, templates[which].second)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVibePromptEditor(title: String, template: String) {
        val target = current?.takeIf(::isAgentSession)
        val prompt = EditText(this).apply {
            setText(template)
            setSelection(text.length)
            hint = "Describe what you want the agent to do"
            minLines = 6
            maxLines = 14
            gravity = Gravity.TOP
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
            addView(TextView(this@MainActivity).apply {
                text = "Review the prompt, add your details, then send it to the active AI agent session."
                textSize = 12f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, 0, 0, (8 * dp).toInt())
            })
            addView(prompt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send to agent") { _, _ ->
                val text = prompt.text.toString().trim()
                if (text.isBlank() || target == null || !target.isRunning) {
                    Toast.makeText(this, "The agent session is no longer available. Open the command center again.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (current !== target) {
                    current = target
                    attachCurrent()
                }
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe AI task", text))
                termView.pasteFromClipboard()
                termView.sendRaw("\r")
                Toast.makeText(this, "Prompt sent to ${target.kind.label}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun isAgentSession(session: TerminalSession): Boolean =
        session.isRunning && (session.kind == SessionKind.OPENCODE || session.kind == SessionKind.CODEX || session.kind == SessionKind.CLAUDE)

    private fun showSendTextDialog() {
        val input = EditText(this).apply {
            hint = "Text to send"
            isSingleLine = false
            minLines = 2
        }
        val padding = (16 * dp).toInt()
        input.setPadding(padding, padding / 2, padding, padding / 2)
        AlertDialog.Builder(this)
            .setTitle("Send text to terminal")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setPositiveButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text)
            }
            .setNeutralButton("Send + Enter") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setNeutralButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text + "\r")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun findInTerminal(query: String, forward: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (!termView.findInTerminal(q, forward)) {
            Toast.makeText(this, "No match found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun changeFont(delta: Float) {
        termView.fontSizeSp = termView.fontSizeSp + delta
        env.fontSizeSp = termView.fontSizeSp
    }

    private fun applyKeepScreenOn() {
        termView.keepScreenOn = env.keepScreenOn
        if (env.keepScreenOn) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateEverything() {
        if (env.isInstalled()) {
            openSession(SessionKind.SHELL, makeCurrent = true, initCommand = "clydevibe-update\r")
            env.lastEnvironmentUpdateMs = System.currentTimeMillis()
            Toast.makeText(this, "Updating Ubuntu packages and newer coding-agent versions…", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Linux update skipped; checking ClydeVibe for an app update.", Toast.LENGTH_LONG).show()
        }
        checkAppUpdate(manual = true)
    }

    private fun maybeCheckAppUpdate() {
        // Run a lightweight background check on every fresh app launch.
        // AppUpdateManager performs network work off the UI thread and only
        // prompts when a newer public GitHub release with an APK is available.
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
                    if (manual) Toast.makeText(this, "ClydeVibe is already up to date", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val parts = result.split("|", limit = 2)
                val apkUrl = parts.getOrNull(1)
                AlertDialog.Builder(this)
                    .setTitle("ClydeVibe ${parts[0]} is available")
                    .setMessage(if (apkUrl == null || apkUrl == "no-apk") "An update is available, but no APK asset was published." else "Download and install the latest ClydeVibe APK?")
                    .setPositiveButton(if (apkUrl == null || apkUrl == "no-apk") "OK" else "Download") { _, _ ->
                        if (apkUrl != null && apkUrl != "no-apk") {
                            val permissionIntent = AppUpdateManager.installPermissionIntent(this)
                            if (permissionIntent != null) {
                                pendingAppUpdateUrl = apkUrl
                                try {
                                    startActivityForResult(permissionIntent, REQUEST_APP_INSTALL_PERMISSION)
                                } catch (e: Exception) {
                                    pendingAppUpdateUrl = null
                                    Toast.makeText(this, "Could not open install permission: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            } else downloadAppUpdate(apkUrl)
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    private fun downloadAppUpdate(apkUrl: String) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
        }
        val message = TextView(this).apply { text = "Downloading the ClydeVibe APK…" }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1000
        }
        content.addView(message)
        content.addView(progress)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Updating ClydeVibe")
            .setView(content)
            .setCancelable(false)
            .create()
        dialog.show()
        AppUpdateManager.downloadAndInstall(this, apkUrl, { stage, fraction ->
            runOnUiThread {
                if (fraction < 0f) {
                    progress.isIndeterminate = true
                    message.text = stage
                } else {
                    progress.isIndeterminate = false
                    progress.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                    message.text = if (fraction >= 1f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                }
            }
        }) { error ->
            runOnUiThread {
                dialog.dismiss()
                if (error != null) Toast.makeText(this, "ClydeVibe download failed: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun showAgentProfilesDialog() {
        val profiles = agentProfiles.all()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        if (profiles.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "No saved agent profiles yet. Create one to remember your agent, project folder, model and project instructions."
                textSize = 13f
                setTextColor(0xFFB8C6D6.toInt())
                setPadding(0, 0, 0, (12 * dp).toInt())
            })
        }
        profiles.forEach { profile ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 12f)
            }
            item.addView(TextView(this).apply {
                text = profile.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFE7EEF6.toInt())
            })
            item.addView(TextView(this).apply {
                text = "${profile.agent}  ·  ${profile.projectPath}" + if (profile.model.isBlank()) "" else "  ·  ${profile.model}"
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, (5 * dp).toInt())
            })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun action(label: String, callback: () -> Unit) {
                actions.addView(Button(this@MainActivity).apply {
                    text = label
                    setOnClickListener { callback() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            action("Launch") {
                agentProfiles.activeId = profile.id
                val kind = runCatching { SessionKind.valueOf(profile.agent) }.getOrDefault(SessionKind.OPENCODE)
                openSession(kind, initCommand = profileLaunchCommand(profile))
                gitSidebar.refreshStatus()
                Toast.makeText(this, "Launching ${profile.name}", Toast.LENGTH_SHORT).show()
            }
            action("Edit") { showAgentProfileEditor(profile) }
            action("Delete") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete ${profile.name}?")
                    .setMessage("This removes the saved profile from ClydeVibe. It does not delete the project or its AGENTS.md file.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        agentProfiles.delete(profile.id)
                        showAgentProfilesDialog()
                    }.show()
            }
            item.addView(actions)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (8 * dp).toInt()
            panel.addView(item, lp)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this)
            .setTitle("Agent profiles")
            .setView(scroll)
            .setNeutralButton("New profile") { _, _ -> showAgentProfileEditor(null) }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showAgentProfileEditor(existing: AgentProfile?) {
        val pad = (12 * dp).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun field(hintText: String, value: String, multiline: Boolean = false): EditText {
            val edit = EditText(this).apply {
                hint = hintText
                setText(value)
                textSize = 14f
                if (multiline) {
                    minLines = 4
                    maxLines = 10
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                } else {
                    setSingleLine(true)
            }
            }
            form.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return edit
        }
        val name = field("Profile name", existing?.name.orEmpty())
        val agent = field("Agent: OPENCODE, CODEX, CLAUDE or SHELL", existing?.agent ?: "OPENCODE")
        val project = field("Absolute project folder (e.g. /root/projects/app)", existing?.projectPath ?: "/root")
        val model = field("Model (optional)", existing?.model.orEmpty())
        val instructions = field("Persistent project instructions", existing?.instructions.orEmpty(), true)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create agent profile" else "Edit agent profile")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val profileName = name.text.toString().trim()
                val agentName = agent.text.toString().trim().uppercase()
                val projectPath = project.text.toString().trim()
                if (profileName.isBlank() || agentName !in setOf("OPENCODE", "CODEX", "CLAUDE", "SHELL") ||
                    !projectPath.startsWith("/") || projectPath.contains("\n") || projectPath.contains("\r")) {
                    Toast.makeText(this, "Enter a name, a supported agent and an absolute project path.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val profile = AgentProfile(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = profileName,
                    agent = agentName,
                    projectPath = projectPath,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                Toast.makeText(this, "Profile saved on this device", Toast.LENGTH_SHORT).show()
                showAgentProfilesDialog()
            }
            .show()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Applies a profile's instruction block without deleting user-authored AGENTS.md content. */
    private fun profileLaunchCommand(profile: AgentProfile): String {
        val begin = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->"
        val end = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->"
        val commands = ArrayList<String>()
        commands += "cd ${shellQuote(profile.projectPath)} || { echo 'Project folder is unavailable'; exec bash -l; }"
        commands += "mkdir -p .clydevibe"
        commands += "printf %s ${shellQuote(profile.instructions)} > .clydevibe/AGENT_INSTRUCTIONS.md"
        commands += "if [ -f AGENTS.md ]; then sed '/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->$/,/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->$/d' AGENTS.md > .clydevibe/AGENTS.md.tmp && mv .clydevibe/AGENTS.md.tmp AGENTS.md; else : > AGENTS.md; fi"
        if (profile.instructions.isNotBlank()) {
            commands += "printf '\\n$begin\\n' >> AGENTS.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> AGENTS.md"
            commands += "printf '\\n$end\\n' >> AGENTS.md"
        }
        // Claude Code reads CLAUDE.md; keep its generated block separate from user-authored text.
        val claudeBegin = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_BEGIN -->"
        val claudeEnd = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_END -->"
        commands += "if [ -f CLAUDE.md ]; then sed '/^$claudeBegin$/,/^$claudeEnd$/d' CLAUDE.md > .clydevibe/CLAUDE.md.tmp && mv .clydevibe/CLAUDE.md.tmp CLAUDE.md; else : > CLAUDE.md; fi"
        if (profile.agent == "CLAUDE" && profile.instructions.isNotBlank()) {
            commands += "printf '\\n$claudeBegin\\n' >> CLAUDE.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> CLAUDE.md"
            commands += "printf '\\n$claudeEnd\\n' >> CLAUDE.md"
        }
        val agentCommand = when (profile.agent) {
            "CODEX" -> "codex"
            "CLAUDE" -> "claude"
            "SHELL" -> "bash -l"
            else -> "opencode"
        }
        val args = if (profile.model.isBlank() || profile.agent == "SHELL") "" else " --model ${shellQuote(profile.model)}"
        commands += "exec $agentCommand$args"
        return commands.joinToString("; ") + "\r"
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
            .setMessage("${manager.status()}\n\nBluetooth supports paired SPP plus BLE UART adapters. USB serial support uses chipset drivers for FTDI, CP210x, CH34x, PL2303, CDC-ACM, and others. After connecting, use `clydevibe-device` in OpenCode or a shell.")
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
            val settingsIntents = listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
            var opened = false
            for (settingsIntent in settingsIntents) {
                try {
                    startActivity(settingsIntent)
                    opened = true
                    break
                } catch (_: Exception) {
                    // OEM builds may omit either settings screen; try the next supported action.
                }
            }
            if (!opened) {
                Toast.makeText(this, "This device does not provide the storage-permission settings screen.", Toast.LENGTH_LONG).show()
                return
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
                    "Runs Ubuntu Linux in an unprivileged proot container inside this app, with Node.js, " +
                    "Codex CLI, Claude Code and OpenCode installed on first launch.\n\n" +
                    "proot is GPL-2.0-or-later; see NOTICE in the source.",
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareTerminalText() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            emu.getText(0, 0, (emu.totalLines() - 1).coerceAtLeast(0), (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Nothing to share", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { startActivity(Intent.createChooser(intent, "Share terminal text")) }
        catch (_: Exception) { Toast.makeText(this, "No app can share text", Toast.LENGTH_SHORT).show() }
    }

    private fun copyVisibleScreen() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            val start = (emu.totalLines() - emu.rows).coerceAtLeast(0)
            val end = (emu.totalLines() - 1).coerceAtLeast(start)
            emu.getText(start, 0, end, (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isNotEmpty()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("terminal-screen", text))
        }
    }

    private fun confirmCloseAllTabs() {
        val svc = service ?: return
        if (svc.sessions.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Close all tabs?")
            .setMessage("This will stop all running sessions.")
            .setPositiveButton("Close all") { _, _ ->
                suppressAutoOpen = true
                svc.sessions.toList().forEach { svc.closeSession(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Copies a privacy-safe support report. It deliberately excludes terminal output,
     * commands, environment variables, and Linux-home contents.
     */
    private fun copyDiagnostics() {
        val sessions = service?.sessions.orEmpty()
        val active = sessions.count { it.isRunning }
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val abi = try { env.arch } catch (_: Exception) { Build.SUPPORTED_ABIS.joinToString() }
        val terminalSize = current?.let { session ->
            synchronized(session.emulator.lock) { "${session.emulator.cols}x${session.emulator.rows}" }
        } ?: "none"
        val report = buildString {
            appendLine("ClydeVibe diagnostics")
            appendLine("App version: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI: $abi")
            appendLine("Sessions: ${sessions.size} total, $active running")
            appendLine("Current terminal size: $terminalSize")
            appendLine("Current session kind: ${current?.kind?.name ?: "none"}")
            appendLine("External devices: ${service?.externalDevices?.status() ?: "unavailable"}")
            appendLine("Keep CPU awake: ${env.keepAwake}")
            appendLine("Keep screen on: ${env.keepScreenOn}")
            appendLine()
            appendLine("Privacy: this report contains device/app state only; no terminal text, commands, tokens, or credentials.")
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe diagnostics", report))
        Toast.makeText(this, "Privacy-safe diagnostics copied", Toast.LENGTH_SHORT).show()
    }

    private fun showSessionInfo() {
        val s = current
        val svc = service
        val msg = if (s == null || svc == null) {
            "No active session."
        } else {
            val details = synchronized(s.emulator.lock) {
                val emu = s.emulator
                "Size: ${emu.cols}x${emu.rows}\nHistory lines: ${emu.historySize()}\nMouse mode: ${emu.mouseMode}\nAlt screen: ${emu.altScreen}"
            }
            "Tab: ${s.title}\nKind: ${s.kind.label}\nRunning: ${s.isRunning}\nExit code: ${s.exitCode ?: "-"}\n$details\nFont size: ${"%.1f".format(env.fontSizeSp)}sp\n${svc.externalDevices?.status() ?: "Device bridge unavailable"}"
        }
        AlertDialog.Builder(this)
            .setTitle("Session info")
            .setMessage(msg)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("session-info", msg))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // =========================================================================================
    // TerminalSession.Listener
    // =========================================================================================

    override fun onSessionChanged(s: TerminalSession) {
        if (s === current) {
            termView.onSessionChanged()
            updateStatusBar()
        }
    }

    override fun onSessionTitle(s: TerminalSession) = refreshTabs()

    override fun onSessionBell(s: TerminalSession) {
        if (s === current && env.vibrateOnBell) termView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    override fun onSessionClipboard(s: TerminalSession, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    override fun onSessionOpenUrl(s: TerminalSession, url: String) = confirmOpenUrl(url)

    override fun onSessionFinished(s: TerminalSession, exitCode: Int) {
        finishGitOperation(s, exitCode)
        val svc = service
        if (s === current) Toast.makeText(this, "${s.title} exited ($exitCode)", Toast.LENGTH_SHORT).show()
        if (s === current) {
            current = svc?.sessions?.lastOrNull { !it.userClosed }
            if (current != null) attachCurrent()
            // Do not automatically respawn a session that exited. In particular, a PRoot
            // startup error can exit immediately; retrying here creates a rapid restart loop
            // that can make the app appear to crash. Keep the terminal visible for inspection
            // and let the user explicitly open a new session.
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
}}tool" >/dev/null 2>&1; then
                printf 'OK\t%s\t%s\n' "${'
        if (!::statusDot.isInitialized) return
        val session = current
        val running = session?.isRunning == true
        statusDot.setTextColor(when {
            session == null -> 0xFF64748B.toInt()
            running -> 0xFF55D6A7.toInt()
            else -> 0xFFE3B45B.toInt()
        })
        statusLabel.text = when {
            session == null -> "NO SESSION"
            else -> "${session.kind.label.uppercase()}  ·  ${session.title.uppercase()}"
        }
        statusLabel.setTextColor(if (running) 0xFFB8C6D6.toInt() else 0xFFE3B45B.toInt())
        statusGrid.text = session?.let { "${it.emulator.cols} × ${it.emulator.rows}" } ?: "— × —"
    }

    private fun roundedSurface(color: Int, radiusDp: Float, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * dp
            if (stroke != null) setStroke((1 * dp).toInt(), stroke)
        }

    private fun barButton(label: String, onClick: (View) -> Unit) = TextView(this).apply {
        text = label
        textSize = 21f
        typeface = Typeface.DEFAULT
        setTextColor(0xFFB8C4D2.toInt())
        gravity = Gravity.CENTER
        minWidth = (38 * dp).toInt()
        minHeight = (40 * dp).toInt()
        background = roundedSurface(0xFF1A222D.toInt(), 11f)
        tooltipText = when (label) {
            "‹" -> "Switch to the previous session tab."
            "›" -> "Switch to the next session tab."
            "✦" -> "Open the AI coding command center."
            "+" -> "Create a shell, OpenCode, Codex, or Claude Code session."
            "⋮" -> "Open ClydeVibe menu and settings."
            else -> label
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (40 * dp).toInt())
        lp.setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0)
        layoutParams = lp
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
                        overlayStage.text = if (fraction < 0f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                        if (fraction < 0f) overlayBar.isIndeterminate = true
                        else {
                            overlayBar.isIndeterminate = false
                            overlayBar.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                        }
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

    private fun runGitOperation(action: String, commitMessage: String? = null) {
        if (!env.isInstalled()) {
            gitSidebar.showStatusMessage("Linux environment is not installed")
            return
        }
        val svc = service ?: run {
            gitSidebar.showStatusMessage("Terminal service is unavailable")
            return
        }
        if (pendingGitOperation?.session?.isRunning == true) {
            Toast.makeText(this, "A Git operation is already running", Toast.LENGTH_SHORT).show()
            return
        }

        val projectPath = agentProfiles.active()?.projectPath?.takeIf { it.isNotBlank() } ?: "/root"
        val outputFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.out")
        val exitFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.exit")
        outputFile.parentFile?.mkdirs()
        outputFile.delete()
        exitFile.delete()

        val target = when (action) {
            "commit" -> {
                val message = commitMessage?.trim().orEmpty()
                if (message.isBlank()) {
                    gitSidebar.showStatusMessage("Enter a commit message first")
                    return
                }
                "git -C ${shellQuote(projectPath)} add -A && git -C ${shellQuote(projectPath)} commit -m ${shellQuote(message)}"
            }
            "push" -> "git -C ${shellQuote(projectPath)} push"
            "pull" -> "git -C ${shellQuote(projectPath)} pull --ff-only"
            "repos" -> "gh auth status >/dev/null 2>&1 && gh repo list --limit 100 --json nameWithOwner --jq '.[].nameWithOwner'"
            "clone" -> {
                val repository = commitMessage?.trim().orEmpty()
                if (!repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
                    gitSidebar.showStatusMessage("Select a valid owner/repository")
                    return
                }
                val projectsRoot = if (projectPath.endsWith("/projects")) projectPath else "/root/projects"
                val destination = "$projectsRoot/${repository.substringAfter('/')}"
                "mkdir -p ${shellQuote(projectsRoot)} && test ! -e ${shellQuote(destination)} && gh repo clone ${shellQuote(repository)} ${shellQuote(destination)} && echo CLYDEVIBE_CLONED_PATH=${shellQuote(destination)}"
            }
            else -> "mkdir -p ${shellQuote(projectPath)} && git -C ${shellQuote(projectPath)} status --short --branch"
        }
        val guestOutput = "/root/.clydevibe/git-operation.out"
        val guestExit = "/root/.clydevibe/git-operation.exit"
        val script = "mkdir -p /root/.clydevibe; ( $target ) > ${shellQuote(guestOutput)} 2>&1; result=\$?; printf '%s' \"\$result\" > ${shellQuote(guestExit)}; exit"

        val session = svc.createSession(SessionKind.SHELL, termView.gridCols, termView.gridRows)
        if (session == null) {
            gitSidebar.showStatusMessage("Could not start Git operation")
            return
        }
        session.userClosed = true
        pendingGitOperation = GitOperation(session, action, outputFile, exitFile)
        gitSidebar.showStatusMessage(when (action) {
            "commit" -> "Creating commit…"
            "push" -> "Pushing to remote…"
            "pull" -> "Pulling latest changes…"
            "repos" -> "Loading GitHub repositories…"
            "clone" -> "Cloning repository…"
            else -> "Refreshing Git status…"
        })
        refreshTabs()
        termView.postDelayed({
            if (session.isRunning) session.write(script + "\r")
        }, 750)
    }

    private fun finishGitOperation(session: TerminalSession, exitCode: Int) {
        val operation = pendingGitOperation?.takeIf { it.session === session } ?: return
        pendingGitOperation = null
        val output = runCatching { operation.outputFile.takeIf { it.isFile }?.readText()?.trim().orEmpty() }
            .getOrDefault("")
        val commandExit = runCatching { operation.exitFile.readText().trim().toInt() }.getOrDefault(exitCode)

        if (operation.action == "repos") {
            if (commandExit == 0) {
                gitSidebar.showRepositories(output.lines().map { it.trim() }.filter { it.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) })
            } else {
                gitSidebar.showStatusMessage("GitHub is not connected. Choose Connect GitHub, finish gh auth login, then refresh.")
            }
            return
        }

        if (operation.action == "status") {
            if (commandExit == 0) {
                val lines = output.lines()
                val branch = lines.firstOrNull()?.removePrefix("## ")?.substringBefore("...")?.ifBlank { "detached HEAD" }
                    ?: "no branch"
                val changes = lines.drop(1).filter { it.length >= 2 }
                val staged = changes.count { it[0] != ' ' && it[0] != '?' }
                val modified = changes.count { it[1] != ' ' || it.startsWith("??") }
                gitSidebar.updateStatus(branch, modified, staged)
            } else {
                gitSidebar.showStatusMessage(output.ifBlank { "Not a Git repository" }.take(180))
            }
            return
        }

        if (commandExit == 0) {
            Toast.makeText(this, when (operation.action) {
                "commit" -> "Git commit created"
                "clone" -> "Repository cloned; opening project"
                "pull" -> "Git pull completed"
                else -> "Git push completed"
            }, Toast.LENGTH_SHORT).show()
            if (operation.action == "commit") gitSidebar.setCommitText("")
            if (operation.action == "clone") {
                val clonedPath = Regex("CLYDEVIBE_CLONED_PATH=([^\\r\\n]+)").find(output)?.groupValues?.get(1)?.trim()
                if (!clonedPath.isNullOrBlank()) {
                    val currentProfile = agentProfiles.active()
                    val updatedProfile = if (currentProfile != null) currentProfile.copy(projectPath = clonedPath)
                        else AgentProfile(name = clonedPath.substringAfterLast('/'), projectPath = clonedPath)
                    agentProfiles.save(updatedProfile)
                    agentProfiles.activeId = updatedProfile.id
                    openProjectIde()
                }
            }
        } else {
            Toast.makeText(this, "Git ${operation.action} failed: ${output.take(160)}", Toast.LENGTH_LONG).show()
        }
        runGitOperation("status")
    }

    private var firstRunWizardShowing = false

    private fun maybeStartFirstSession() {
        val svc = service ?: return
        if (!env.isInstalled() || installing) return
        // Show onboarding after Ubuntu provisioning on the first app launch.
        // setupDone() is already true by this point for a fresh install, so it must
        // not be used to suppress the first-run workspace wizard.
        if (!env.firstRunComplete) {
            showFirstRunSetup()
            return
        }
        val defaultKind = runCatching { SessionKind.valueOf(env.defaultSessionKind) }.getOrDefault(SessionKind.OPENCODE)
        if (svc.sessions.isEmpty()) {
            val savedProfile = if (pendingKind == null) agentProfiles.active() else null
            if (savedProfile != null) {
                val profileKind = runCatching { SessionKind.valueOf(savedProfile.agent) }.getOrDefault(defaultKind)
                openSession(profileKind, initCommand = profileLaunchCommand(savedProfile))
            } else {
                openSession(pendingKind ?: defaultKind)
            }
            pendingKind = null
        } else {
            pendingKind?.let { openSession(it); pendingKind = null }
        }
        maybeStartAutomaticEnvironmentUpdate()
        gitSidebar.refreshStatus()
    }

    /** First-launch configuration is completed before the first agent session is launched. */
    private fun showFirstRunSetup() {
        if (firstRunWizardShowing || isFinishing) return
        firstRunWizardShowing = true
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        fun field(label: String, value: String, hint: String, multiline: Boolean = false): EditText {
            panel.addView(TextView(this).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF9BCFF0.toInt())
                setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            })
            return EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 14f
                setSingleLine(!multiline)
                if (multiline) {
                    minLines = 3
                    maxLines = 5
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 9f)
                setTextColor(0xFFE7EEF6.toInt())
            }.also { panel.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        }

        panel.addView(TextView(this).apply {
            text = "Configure your development workspace before opening the terminal. You can change these choices later in Settings."
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
        })
        val profileName = field("PROFILE NAME", "My workspace", "e.g. Android projects")
        val projectPath = field("PROJECT DIRECTORY", "/root/projects", "Absolute Linux path")
        panel.addView(TextView(this).apply {
            text = "DEFAULT CODING AGENT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val agent = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("OpenCode 2 (recommended)", "Codex CLI", "Claude Code CLI", "Shell only"))
            setSelection(0)
        }
        panel.addView(agent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val model = field("MODEL (OPTIONAL)", "", "Leave blank to use the agent default")
        val instructions = field("PROJECT INSTRUCTIONS (OPTIONAL)", "", "Shared instructions for this profile", multiline = true)
        val autoUpdates = android.widget.CheckBox(this).apply {
            text = "Automatically check for app and Linux tool updates"
            isChecked = env.autoUpdate
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
            setPadding(0, (10 * dp).toInt(), 0, 0)
        }
        panel.addView(autoUpdates)

        panel.addView(TextView(this).apply {
            text = "GITHUB ACCOUNT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val connectGitHub = CheckBox(this).apply {
            text = "Sign in to GitHub during setup"
            isChecked = true
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
        }
        panel.addView(connectGitHub)
        panel.addView(TextView(this).apply {
            text = "GitHub sign-in lets you browse your repositories, clone projects and pull changes. The secure GitHub CLI browser/device login opens after you save this setup. You can skip this and connect later from the Git section."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
        })

        panel.addView(TextView(this).apply {
            text = "Cloud storage and provider sign-in are optional and can be connected later from Settings → Cloud connections & storage. Your projects and agent profiles remain on this device."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (8 * dp).toInt(), 0, (6 * dp).toInt())
        })
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(panel)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Welcome to ClydeVibe")
            .setView(scroll)
            .setCancelable(false)
            .setNegativeButton("Configure later") { _, _ ->
                Toast.makeText(this, "Workspace setup will appear again next time you open ClydeVibe.", Toast.LENGTH_LONG).show()
            }
            .setPositiveButton("Save and launch", null)
            .create()
        dialog.setOnDismissListener { firstRunWizardShowing = false }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = profileName.text.toString().trim().ifBlank { "My workspace" }
                val pathValue = projectPath.text.toString().trim()
                if (!pathValue.startsWith("/") || pathValue.contains("\n") || pathValue.contains("\r")) {
                    projectPath.error = "Enter an absolute Linux path, such as /root/projects"
                    return@setOnClickListener
                }
                val kind = when (agent.selectedItemPosition) {
                    1 -> SessionKind.CODEX
                    2 -> SessionKind.CLAUDE
                    3 -> SessionKind.SHELL
                    else -> SessionKind.OPENCODE
                }
                env.defaultSessionKind = kind.name
                env.autoUpdate = autoUpdates.isChecked
                val profile = AgentProfile(
                    name = name,
                    agent = kind.name,
                    projectPath = pathValue,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString().trim(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                env.firstRunComplete = true
                val shouldConnectGitHub = connectGitHub.isChecked
                dialog.dismiss()
                Toast.makeText(this, "Workspace configuration saved", Toast.LENGTH_SHORT).show()
                if (shouldConnectGitHub) {
                    // GitHub CLI stores credentials in the Ubuntu user environment;
                    // interactive browser/device login avoids collecting a token in the app.
                    openSession(SessionKind.SHELL, initCommand = "gh auth login --hostname github.com --git-protocol https\r")
                } else {
                    maybeStartFirstSession()
                }
            }
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt(),
        )
    }

    private fun maybeStartAutomaticEnvironmentUpdate() {
        if (!env.autoUpdate || !env.isInstalled() || !env.setupDone()) return
        val day = 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - env.lastEnvironmentUpdateMs < day) return
        // Only run when an agent session is active (not during setup-only shell use).
        val svc = service ?: return
        if (svc.sessions.none { it.kind != SessionKind.SHELL && !it.userClosed }) return
        env.lastEnvironmentUpdateMs = System.currentTimeMillis()
        // Run quietly in a background shell tab without stealing focus.
        openSession(SessionKind.SHELL, makeCurrent = false, initCommand = "clydevibe-update; exit\r")
        Toast.makeText(this, "Updating packages in background…", Toast.LENGTH_SHORT).show()
    }

    // =========================================================================================
    // Sessions & tabs
    // =========================================================================================

    private fun openSession(kind: SessionKind, makeCurrent: Boolean = true, initCommand: String? = null) {
        val svc = service ?: run { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (!env.isInstalled()) { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (makeCurrent) suppressAutoOpen = false
        val s = svc.createSession(kind, termView.gridCols, termView.gridRows)
        if (s == null) {
            Toast.makeText(this, "Could not start a session", Toast.LENGTH_LONG).show()
            return
        }
        if (initCommand != null) {
            // Background/one-shot commands should not leave an empty tab behind on exit.
            s.userClosed = true
            termView.postDelayed({
                if (s.isRunning) s.write(initCommand)
            }, 750)
        }
        if (makeCurrent || current == null || current?.isRunning != true) {
            current = s
            attachCurrent()
        } else {
            refreshTabs()
        }
    }

    private fun attachCurrent() {
        termView.session = current
        updateStatusBar()
        refreshTabs()
        termView.requestFocus()
        val physicalKeyboard = resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS
        if (physicalKeyboard) termView.hideKeyboard()
    }

    private fun switchAdjacentTab(delta: Int) {
        val list = service?.sessions?.filterNot { it.userClosed } ?: return
        if (list.isEmpty()) return
        val idx = list.indexOf(current).let { if (it < 0) 0 else it }
        val size = list.size
        val next = ((idx + delta) % size + size) % size
        current = list[next]
        attachCurrent()
    }

    private fun refreshTabs() {
        updateStatusBar()
        val svc = service
        tabsRow.removeAllViews()
        val list = svc?.sessions?.filterNot { it.userClosed } ?: return
        for ((i, s) in list.withIndex()) {
            val tab = TextView(this).apply {
                val prefix = when (s.kind) {
                    SessionKind.OPENCODE -> "OC"
                    SessionKind.CODEX -> "CX"
                    SessionKind.CLAUDE -> "CL"
                    SessionKind.SHELL -> "SH"
                }
                val active = s === current
                val dot = if (s.isRunning) "●" else "○"
                val suffix = if (s.isRunning) "" else " · exited"
                text = "$dot  ${i + 1} $prefix  ${s.title}$suffix"
                maxEms = 18
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 12.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(
                    when {
                        !s.isRunning -> 0xFFD5A64A.toInt()
                        active -> 0xFFEAF6FF.toInt()
                        else -> 0xFF9EADBD.toInt()
                    },
                )
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                contentDescription = "Tab ${i + 1} ${s.title}, ${if (s.isRunning) "running" else "exited"}"
                tooltipText = "${s.kind.label}: ${s.title}${if (s.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    if (current === s) showTabMenu(s, this) else { current = s; attachCurrent() }
                }
                setOnLongClickListener { showTabMenu(s, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (38 * dp).toInt())
            params.setMargins((3 * dp).toInt(), 0, (3 * dp).toInt(), 0)
            tabsRow.addView(tab, params)
        }
        refreshSessionRail()
    }

    private fun refreshSessionRail() {
        if (!isDesktopLayout || !::sessionRail.isInitialized) return
        sessionRail.removeAllViews()
        val sessions = service?.sessions?.filterNot { it.userClosed } ?: return
        sessions.forEachIndexed { index, session ->
            val active = session === current
            val kind = when (session.kind) {
                SessionKind.OPENCODE -> "OPENCODE"
                SessionKind.CODEX -> "CODEX"
                SessionKind.CLAUDE -> "CLAUDE"
                SessionKind.SHELL -> "SHELL"
            }
            val item = TextView(this).apply {
                text = (if (session.isRunning) "●  " else "○  ") +
                    (index + 1).toString() + "  " + kind + "\n" + session.title +
                    (if (session.isRunning) "" else "  · exited")
                textSize = 11.5f
                maxLines = 3
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(when {
                    !session.isRunning -> 0xFFD5A64A.toInt()
                    active -> 0xFFEAF6FF.toInt()
                    else -> 0xFF9EADBD.toInt()
                })
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt())
                isClickable = true
                isFocusable = true
                tooltipText = "$kind session: ${session.title}${if (session.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    current = session
                    attachCurrent()
                }
                setOnLongClickListener { showTabMenu(session, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.setMargins(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
            sessionRail.addView(item, params)
        }
    }

    private fun showTabMenu(s: TerminalSession, anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Rename tab")
        m.menu.add(0, 2, 1, "Duplicate tab")
        m.menu.add(0, 4, 2, "Restart tab")
        m.menu.add(0, 5, 3, "Close other tabs")
        m.menu.add(0, 3, 4, "Close tab")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> renameTab(s)
                2 -> openSession(s.kind)
                4 -> {
                    val kind = s.kind
                    service?.closeSession(s)
                    termView.postDelayed({ openSession(kind) }, 150)
                }
                5 -> {
                    val svc = service ?: return@setOnMenuItemClickListener true
                    svc.sessions.filter { it !== s }.forEach { svc.closeSession(it) }
                    current = s
                    attachCurrent()
                }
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
        m.menu.add(0, 7, 2, "New Claude Code tab")
        m.menu.add(0, 1, 3, "New shell")
        m.menu.add(0, 4, 4, "Set OpenCode as default")
        m.menu.add(0, 5, 5, "Set Codex as default")
        m.menu.add(0, 8, 6, "Set Claude Code as default")
        m.menu.add(0, 6, 7, "Set Shell as default")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> openSession(SessionKind.SHELL)
                2 -> openSession(SessionKind.CODEX)
                3 -> openSession(SessionKind.OPENCODE)
                7 -> openSession(SessionKind.CLAUDE)
                4 -> { env.defaultSessionKind = SessionKind.OPENCODE.name; Toast.makeText(this, "Default: OpenCode", Toast.LENGTH_SHORT).show() }
                5 -> { env.defaultSessionKind = SessionKind.CODEX.name; Toast.makeText(this, "Default: Codex", Toast.LENGTH_SHORT).show() }
                8 -> { env.defaultSessionKind = SessionKind.CLAUDE.name; Toast.makeText(this, "Default: Claude Code", Toast.LENGTH_SHORT).show() }
                6 -> { env.defaultSessionKind = SessionKind.SHELL.name; Toast.makeText(this, "Default: Shell", Toast.LENGTH_SHORT).show() }
            }
            true
        }
        m.show()
    }

    private fun showMainMenu(anchor: View) {
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }
        val dialog = AlertDialog.Builder(this).setTitle("ClydeVibe menu").setView(scroll)
            .setNegativeButton("Done", null).create()

        fun section(title: String, subtitle: String? = null) {
            content.addView(TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.1f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((3 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            })
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 11f
                setTextColor(0xFF8293A6.toInt())
                setPadding((3 * dp).toInt(), 0, 0, (5 * dp).toInt())
            })
        }
        fun action(label: String, description: String, id: Int) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 10f)
                isClickable = true
                isFocusable = true
                tooltipText = description
                setOnClickListener {
                    dialog.dismiss()
                    when (id) {
                38 -> openProjectIde()
                39 -> openLinuxDesktop()
                40 -> showSshConnectionDialog()
                41 -> showRdpConnectionDialog()
                37 -> showKeyboardShortcuts()
                36 -> showSettingsDialog()
                1 -> termView.pasteFromClipboard()
                2 -> changeFont(+1f)
                3 -> changeFont(-1f)
                22 -> { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                19 -> termView.sendRaw("\u0003")
                20 -> termView.sendRaw("\u000c")
                23 -> termView.selectAll()
                24 -> shareTerminalText()
                31 -> termView.showKeyboard()
                18 -> updateEverything()
                6 -> requestStorage()
                29 -> { current?.emulator?.clearScrollback(); Toast.makeText(this@MainActivity, "Scrollback cleared", Toast.LENGTH_SHORT).show() }
                33 -> { current?.emulator?.let { it.clearScreen(); it.clearScrollback() }; Toast.makeText(this@MainActivity, "Screen and scrollback cleared", Toast.LENGTH_SHORT).show() }
                25 -> confirmCloseAllTabs()
                9 -> showAbout()
                12 -> showExternalDevices()
                21 -> showSessionInfo()
                35 -> copyDiagnostics()
                13 -> showFindDialog()
                32 -> showSendTextDialog()
                14 -> { termView.copyAll(); Toast.makeText(this@MainActivity, "Terminal text copied", Toast.LENGTH_SHORT).show() }
                34 -> { copyVisibleScreen(); Toast.makeText(this@MainActivity, "Visible screen copied", Toast.LENGTH_SHORT).show() }
                15 -> termView.scrollToTop()
                16 -> termView.scrollToBottom()
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            row.addView(TextView(this).apply {
                text = description
                textSize = 10.5f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (5 * dp).toInt()
            content.addView(row, lp)
        }

        section("Workspace", "Projects, desktop and remote connections")
        action("Project IDE", "Browse projects and preview files.", 38)
        action("LXQt desktop", "Open the optional desktop in its own window.", 39)
        action("Connect via SSH", "Open a remote shell connection.", 40)
        action("Connect via RDP", "Open a remote desktop connection.", 41)
        section("Terminal", "Input, selection and screen controls")
        action("Paste", "Paste clipboard text into the terminal.", 1)
        action("Find in terminal", "Search the current terminal buffer.", 13)
        action("Send text…", "Send a block of text to the active session.", 32)
        action("Show keyboard", "Open the Android on-screen keyboard.", 31)
        action("Select all", "Select terminal text for copying.", 23)
        action("Copy visible screen", "Copy the current visible terminal screen.", 34)
        action("Copy all terminal text", "Copy the terminal buffer.", 14)
        action("Share terminal text", "Share terminal output with another app.", 24)
        action("Send Ctrl+C", "Send an interrupt to the active process.", 19)
        action("Clear screen", "Clear the visible terminal screen.", 20)
        action("Scroll to top", "Move to the start of terminal history.", 15)
        action("Scroll to bottom", "Return to the newest terminal output.", 16)
        section("Sessions & app", "Session controls, settings and support")
        action("Hardware keyboard shortcuts", "View available keyboard shortcuts.", 37)
        action("Close all tabs", "Close every terminal session.", 25)
        action("Session info", "Inspect the active session and terminal dimensions.", 21)
        action("Update everything now", "Update installed tools and check for app updates.", 18)
        action("Grant storage access", "Allow access to shared Android storage.", 6)
        action("External devices", "Manage USB and Bluetooth serial devices.", 12)
        action("Copy diagnostics", "Copy device and runtime details.", 35)
        action("Settings", "Open appearance, Linux, agent and device settings.", 36)
        action("About ClydeVibe", "View version and open-source runtime information.", 9)
        scroll.addView(content)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.9f).toInt(),
            (resources.displayMetrics.heightPixels * 0.84f).toInt(),
        )
    }

    /**
     * Dedicated settings hub. Quick terminal actions remain in the overflow menu;
     * persistent preferences and environment/device management live here.
     */
    private fun showSettingsDialog() {
        val settingsHost = FrameLayout(this).apply {
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categories = listOf(
            "Getting started", "Appearance", "Terminal & input", "Linux environment",
            "Developer workspace", "AI context", "AI agents", "Devices", "App & support"
        )
        val categoryPages = linkedMapOf<String, Pair<android.widget.ScrollView, LinearLayout>>()
        categories.forEach { category ->
            val pageContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt())
            }
            val pageScroll = android.widget.ScrollView(this).apply {
                isFillViewport = true
                visibility = if (category == "Getting started") View.VISIBLE else View.GONE
                setBackgroundColor(0xFF0D141D.toInt())
                addView(pageContent)
            }
            categoryPages[category] = pageScroll to pageContent
            settingsHost.addView(pageScroll, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        var content = categoryPages.getValue("Getting started").second
        fun categoryFor(title: String) = when (title) {
            "Getting started" -> "Getting started"
            "Appearance" -> "Appearance"
            "Terminal & input" -> "Terminal & input"
            "Linux environment" -> "Linux environment"
            "Developer workspace" -> "Developer workspace"
            "AI context" -> "AI context"
            "AI agents" -> "AI agents"
            "Devices" -> "Devices"
            "App & support" -> "App & support"
            else -> "App & support"
        }
        fun section(title: String, subtitle: String? = null) {
            content = categoryPages.getValue(categoryFor(title)).second
            val heading = TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((2 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            }
            content.addView(heading)
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(0xFF8293A6.toInt())
                setPadding((2 * dp).toInt(), 0, 0, (7 * dp).toInt())
            })
        }

        fun row(title: String, description: String? = null, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
                tooltipText = description ?: title
                setOnClickListener { action() }
            }
            item.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            if (description != null) item.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        fun toggle(title: String, description: String, checked: Boolean, enabled: Boolean = true, changed: (Boolean) -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isEnabled = enabled
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (enabled) 0xFFE7EEF6.toInt() else 0xFF7A8A9B.toInt())
            })
            labels.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(if (enabled) 0xFF91A1B3.toInt() else 0xFF667789.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            item.addView(Switch(this).apply {
                isChecked = checked
                isEnabled = enabled
                contentDescription = title
                tooltipText = description
                setOnCheckedChangeListener { _, value -> changed(value) }
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        section("Getting started", "Reopen the guided workspace configuration at any time.")
        row("Workspace setup", "Configure your default agent, project directory, model, reusable instructions and update preferences.") {
            showFirstRunSetup()
        }

        section("Appearance", "Tune the terminal display.")
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        }
        val fontInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fontInfo.addView(TextView(this).apply {
            text = "Terminal font size"
            textSize = 14f
            setTextColor(0xFFE7EEF6.toInt())
        })
        val fontValue = TextView(this).apply {
            text = "${termView.fontSizeSp.toInt()} sp"
            textSize = 12f
            setTextColor(0xFF91A1B3.toInt())
        }
        fontInfo.addView(fontValue)
        fontRow.addView(fontInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun fontButton(label: String, delta: Float) = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            minWidth = (36 * dp).toInt()
            minHeight = (34 * dp).toInt()
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            tooltipText = when (label) {
                "−" -> "Decrease terminal font size."
                "+" -> "Increase terminal font size."
                else -> "Reset terminal font size."
            }
            setOnClickListener {
                if (delta == 0f) { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                else changeFont(delta)
                fontValue.text = "${termView.fontSizeSp.toInt()} sp"
            }
        }
        fontRow.addView(fontButton("−", -1f))
        fontRow.addView(fontButton("+", 1f))
        fontRow.addView(fontButton("Reset", 0f))
        val fontLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fontLp.bottomMargin = (7 * dp).toInt()
        content.addView(fontRow, fontLp)

        section("Terminal & input")
        toggle(
            "Show extra keys row",
            if (shouldShowPhoneExtraKeys()) "Keep the on-screen Esc, Ctrl, Alt and navigation keys visible."
            else "Available on phone layouts; tablets and DeX use hardware keys.",
            env.showExtraKeys,
            enabled = shouldShowPhoneExtraKeys(),
        ) {
            env.showExtraKeys = it
            refreshExtraKeys()
        }
        toggle("Vibrate on terminal bell", "Haptic feedback when a terminal bell is received.", env.vibrateOnBell) {
            env.vibrateOnBell = it
        }
        toggle("Keep screen awake", "Prevent the display from sleeping while ClydeVibe is open.", env.keepScreenOn) {
            env.keepScreenOn = it
            applyKeepScreenOn()
        }
        toggle("Keep CPU awake", "Hold a wake lock while terminal sessions are running.", env.keepAwake) {
            env.keepAwake = it
            service?.refreshWakeLock()
        }
        row("Show on-screen keyboard", "Open the Android keyboard for text entry.") { termView.showKeyboard() }
        row("Clear terminal scrollback", "Remove scrollback history for the current session.") {
            current?.emulator?.clearScrollback()
            Toast.makeText(this, "Scrollback cleared", Toast.LENGTH_SHORT).show()
        }
        row("Reset terminal state", "Reset the current terminal screen and modes.") {
            current?.emulator?.reset()
            Toast.makeText(this, "Terminal reset", Toast.LENGTH_SHORT).show()
        }

        section("Linux environment", "Runtime options apply to newly opened sessions.")
        toggle("PRoot seccomp acceleration", "Experimental performance option; applies to new tabs.", env.useSeccomp) {
            env.useSeccomp = it
        }
        row("Grant shared storage access", "Allow the Linux environment to access /sdcard.") { requestStorage() }
        row("Run environment setup again", "Repair or refresh installed Linux tools without deleting your home folder.") {
            termView.sendRaw("clydevibe-setup\r")
            Toast.makeText(this, "Environment setup started in the current terminal", Toast.LENGTH_SHORT).show()
        }
        row("Reset Linux environment…", "Delete the Linux environment, projects and agent sign-ins, then reinstall.") { confirmReset() }

        section("Developer workspace", "Build software, manage source code, and connect AI tooling.")
        row("On-device project testing", "Detect the current project's toolchain, check available build tools, and run its tests or build inside Ubuntu/PRoot.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-test detect; clydevibe-test doctor\r")
        }
        row("Project extensions & plugins", "Create, install, enable, disable and explicitly run local extensions. Review code before enabling.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-plugin list\r")
        }
        row("Open developer tool manager", "Browse and install optional language, editor, database and DevOps tool packs.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-tools list\r")
        }
        row("Project profiles", "Save and apply reusable tool-pack profiles per project without storing credentials.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-profile help\r")
        }
        row("Local and remote LLM setup", "Connect LM Studio or run a local llama.cpp model.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-llm help\r")
        }
        row("MCP servers and agent skills", "Configure MCP tools and create reusable project skills.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-mcp list; clydevibe-skill list\r")
        }
        row("Git and GitHub", "Open a shell with Git and GitHub CLI status.") {
            openSession(SessionKind.SHELL, initCommand = "git --version; gh auth status\r")
        }
        val activeProjectPath = agentProfiles.active()?.projectPath
        row("Git checkpoints & recovery", "Save a reversible snapshot before agent edits, inspect diffs and restore a checkpoint.") {
            val cd = activeProjectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = cd + "clydevibe-git status\r")
        }
        row("Cloud connections & storage", "Guided provider setup, connection checks, project backup and restore.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-cloud wizard\r")
        }

        section("AI context", "Reduce prompt usage by summarizing older conversation history.")
        row("Compact active agent chat", "Send /compact to the current OpenCode, Codex or Claude Code session. This asks the agent to summarize older context and continue with a smaller history.") {
            when (current?.kind) {
                SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE -> {
                    termView.sendRaw("/compact\r")
                    Toast.makeText(this, "Context compaction requested", Toast.LENGTH_SHORT).show()
                }
                else -> Toast.makeText(this, "Open an OpenCode, Codex or Claude Code chat first.", Toast.LENGTH_LONG).show()
            }
        }

        section("AI agents", "Profiles and instructions are saved on this device and survive app and Linux environment updates.")
        row("Agent profiles & instructions", "Create named OpenCode, Codex, Claude Code or shell profiles with a project folder, model and reusable AGENTS.md instructions.") {
            showAgentProfilesDialog()
        }

        section("AI agents", "Choose which terminal session opens by default.")
        row("Default agent: ${runCatching { SessionKind.valueOf(env.defaultSessionKind).label }.getOrDefault("OpenCode")}", "OpenCode is recommended; Codex, Claude Code and Shell remain available.") {
            val choices = arrayOf("OpenCode", "Codex", "Claude Code", "Shell")
            val kinds = arrayOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.SHELL)
            val selected = kinds.indexOfFirst { it.name == env.defaultSessionKind }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Default session")
                .setSingleChoiceItems(choices, selected) { dialog, which ->
                    env.defaultSessionKind = kinds[which].name
                    dialog.dismiss()
                    showSettingsDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        toggle("Automatic updates", "Check for ClydeVibe and Linux agent updates automatically.", env.autoUpdate) {
            env.autoUpdate = it
        }
        row("Update everything now", "Update Ubuntu packages, OpenCode, Codex and Claude Code when newer versions are available, and check for a ClydeVibe update.") { updateEverything() }

        section("Devices", "Connect external serial hardware and manage Android device settings.")
        row("USB / Bluetooth external devices", "Connect USB serial, Bluetooth SPP or BLE UART adapters.") { showExternalDevices() }
        row("Bluetooth & keyboard settings", "Open Android's Bluetooth and wireless settings.") { openDeviceSettings() }
        row("Android developer settings", "Open the system developer options page.") { openAdbSettings() }

        section("App & support")
        row("Session information", "Inspect the active session and terminal dimensions.") { showSessionInfo() }
        row("Copy diagnostics", "Copy device and runtime details without terminal output or project files.") { copyDiagnostics() }
        row("About ClydeVibe", "Version and open-source runtime information.") { showAbout() }
        val settingsShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categoryRail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt())
            setBackgroundColor(0xFF101923.toInt())
        }
        val categoryTabs = linkedMapOf<String, TextView>()
        var selectedCategory = "Getting started"
        fun selectCategory(category: String) {
            selectedCategory = category
            categories.forEach { name ->
                categoryPages.getValue(name).first.visibility = if (name == category) View.VISIBLE else View.GONE
                categoryTabs[name]?.apply {
                    setTextColor(if (name == category) 0xFF83CFFF.toInt() else 0xFF91A1B3.toInt())
                    setBackgroundColor(if (name == category) 0xFF1B2A38.toInt() else android.graphics.Color.TRANSPARENT)
                }
            }
        }
        categories.forEach { category ->
            val tab = TextView(this).apply {
                text = category
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFF91A1B3.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * dp).toInt(), 0, (5 * dp).toInt(), 0)
                minHeight = (39 * dp).toInt()
                isClickable = true
                isFocusable = true
                tooltipText = category
                setOnClickListener { selectCategory(category) }
            }
            categoryTabs[category] = tab
            categoryRail.addView(tab, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (2 * dp).toInt() })
        }
        settingsShell.addView(categoryRail, LinearLayout.LayoutParams(
            (154 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT
        ))
        settingsShell.addView(View(this).apply {
            setBackgroundColor(0xFF263442.toInt())
        }, LinearLayout.LayoutParams((1 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        settingsShell.addView(settingsHost, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
        ))
        selectCategory(selectedCategory)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(settingsShell)
            .setNegativeButton("Done", null)
            .create()
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.96f).toInt(),
            (resources.displayMetrics.heightPixels * 0.92f).toInt(),
        )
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

    private fun showVibeCodingCommandCenter() {
        val session = current?.takeIf(::isAgentSession)
            ?: service?.sessions?.lastOrNull(::isAgentSession)
        if (session == null) {
            AlertDialog.Builder(this)
                .setTitle("Vibe coding")
                .setMessage("Start an AI session to send it a project prompt.")
                .setPositiveButton("Open OpenCode") { _, _ -> openSession(SessionKind.OPENCODE) }
                .setNeutralButton("Open Codex") { _, _ -> openSession(SessionKind.CODEX) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (session !== current) {
            current = session
            attachCurrent()
        }
        val templates = listOf(
            "Plan a feature" to "Act as my senior software engineer. Inspect the current project and understand its architecture before proposing anything. Do not edit files yet. Give me a concise implementation plan, files likely to change, risks, and tests to run. Ask only essential clarifying questions.\n\nFeature request: ",
            "Implement a feature" to "Implement the following request in the current project. First inspect the existing code and conventions, then make the smallest coherent change. Add or update regression tests, run relevant checks, fix failures, and summarize changed files and results. Preserve existing behavior unless the request requires changing it. Do not delete user data or perform destructive Git operations.\n\nRequest: ",
            "Debug a problem" to "Debug the following problem in the current project. Inspect the relevant code and reproduce the failure where possible. Identify the root cause before changing code, implement a focused fix, add a regression test, run relevant checks, and explain the result. Do not hide errors or replace a real fix with a workaround.\n\nProblem and reproduction: ",
            "Review code changes" to "Review the current project's uncommitted changes and recent diff as a senior engineer. Do not modify files. Prioritize concrete correctness bugs, regressions, security issues, data loss risks, and missing tests. Report findings first with file and line references; if there are no findings, say so and list remaining test gaps.",
            "Add regression tests" to "Inspect the project's test framework and existing coverage. Identify the most important untested behavior related to the current work, add focused regression tests, run them, and fix any failures. Avoid unrelated refactoring.",
            "Explain this project" to "Explore this repository and explain how the application is structured, its important execution paths, key modules, build and test commands, and where a developer should make common changes. Keep it concise and cite actual file paths."
        )
        AlertDialog.Builder(this)
            .setTitle("Vibe coding")
            .setItems(templates.map { it.first }.toTypedArray()) { _, which ->
                showVibePromptEditor(templates[which].first, templates[which].second)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVibePromptEditor(title: String, template: String) {
        val target = current?.takeIf(::isAgentSession)
        val prompt = EditText(this).apply {
            setText(template)
            setSelection(text.length)
            hint = "Describe what you want the agent to do"
            minLines = 6
            maxLines = 14
            gravity = Gravity.TOP
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
            addView(TextView(this@MainActivity).apply {
                text = "Review the prompt, add your details, then send it to the active AI agent session."
                textSize = 12f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, 0, 0, (8 * dp).toInt())
            })
            addView(prompt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send to agent") { _, _ ->
                val text = prompt.text.toString().trim()
                if (text.isBlank() || target == null || !target.isRunning) {
                    Toast.makeText(this, "The agent session is no longer available. Open the command center again.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (current !== target) {
                    current = target
                    attachCurrent()
                }
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe AI task", text))
                termView.pasteFromClipboard()
                termView.sendRaw("\r")
                Toast.makeText(this, "Prompt sent to ${target.kind.label}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun isAgentSession(session: TerminalSession): Boolean =
        session.isRunning && (session.kind == SessionKind.OPENCODE || session.kind == SessionKind.CODEX || session.kind == SessionKind.CLAUDE)

    private fun showSendTextDialog() {
        val input = EditText(this).apply {
            hint = "Text to send"
            isSingleLine = false
            minLines = 2
        }
        val padding = (16 * dp).toInt()
        input.setPadding(padding, padding / 2, padding, padding / 2)
        AlertDialog.Builder(this)
            .setTitle("Send text to terminal")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setPositiveButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text)
            }
            .setNeutralButton("Send + Enter") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setNeutralButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text + "\r")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun findInTerminal(query: String, forward: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (!termView.findInTerminal(q, forward)) {
            Toast.makeText(this, "No match found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun changeFont(delta: Float) {
        termView.fontSizeSp = termView.fontSizeSp + delta
        env.fontSizeSp = termView.fontSizeSp
    }

    private fun applyKeepScreenOn() {
        termView.keepScreenOn = env.keepScreenOn
        if (env.keepScreenOn) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateEverything() {
        if (env.isInstalled()) {
            openSession(SessionKind.SHELL, makeCurrent = true, initCommand = "clydevibe-update\r")
            env.lastEnvironmentUpdateMs = System.currentTimeMillis()
            Toast.makeText(this, "Updating Ubuntu packages and newer coding-agent versions…", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Linux update skipped; checking ClydeVibe for an app update.", Toast.LENGTH_LONG).show()
        }
        checkAppUpdate(manual = true)
    }

    private fun maybeCheckAppUpdate() {
        // Run a lightweight background check on every fresh app launch.
        // AppUpdateManager performs network work off the UI thread and only
        // prompts when a newer public GitHub release with an APK is available.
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
                    if (manual) Toast.makeText(this, "ClydeVibe is already up to date", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val parts = result.split("|", limit = 2)
                val apkUrl = parts.getOrNull(1)
                AlertDialog.Builder(this)
                    .setTitle("ClydeVibe ${parts[0]} is available")
                    .setMessage(if (apkUrl == null || apkUrl == "no-apk") "An update is available, but no APK asset was published." else "Download and install the latest ClydeVibe APK?")
                    .setPositiveButton(if (apkUrl == null || apkUrl == "no-apk") "OK" else "Download") { _, _ ->
                        if (apkUrl != null && apkUrl != "no-apk") {
                            val permissionIntent = AppUpdateManager.installPermissionIntent(this)
                            if (permissionIntent != null) {
                                pendingAppUpdateUrl = apkUrl
                                try {
                                    startActivityForResult(permissionIntent, REQUEST_APP_INSTALL_PERMISSION)
                                } catch (e: Exception) {
                                    pendingAppUpdateUrl = null
                                    Toast.makeText(this, "Could not open install permission: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            } else downloadAppUpdate(apkUrl)
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    private fun downloadAppUpdate(apkUrl: String) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
        }
        val message = TextView(this).apply { text = "Downloading the ClydeVibe APK…" }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1000
        }
        content.addView(message)
        content.addView(progress)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Updating ClydeVibe")
            .setView(content)
            .setCancelable(false)
            .create()
        dialog.show()
        AppUpdateManager.downloadAndInstall(this, apkUrl, { stage, fraction ->
            runOnUiThread {
                if (fraction < 0f) {
                    progress.isIndeterminate = true
                    message.text = stage
                } else {
                    progress.isIndeterminate = false
                    progress.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                    message.text = if (fraction >= 1f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                }
            }
        }) { error ->
            runOnUiThread {
                dialog.dismiss()
                if (error != null) Toast.makeText(this, "ClydeVibe download failed: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun showAgentProfilesDialog() {
        val profiles = agentProfiles.all()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        if (profiles.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "No saved agent profiles yet. Create one to remember your agent, project folder, model and project instructions."
                textSize = 13f
                setTextColor(0xFFB8C6D6.toInt())
                setPadding(0, 0, 0, (12 * dp).toInt())
            })
        }
        profiles.forEach { profile ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 12f)
            }
            item.addView(TextView(this).apply {
                text = profile.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFE7EEF6.toInt())
            })
            item.addView(TextView(this).apply {
                text = "${profile.agent}  ·  ${profile.projectPath}" + if (profile.model.isBlank()) "" else "  ·  ${profile.model}"
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, (5 * dp).toInt())
            })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun action(label: String, callback: () -> Unit) {
                actions.addView(Button(this@MainActivity).apply {
                    text = label
                    setOnClickListener { callback() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            action("Launch") {
                agentProfiles.activeId = profile.id
                val kind = runCatching { SessionKind.valueOf(profile.agent) }.getOrDefault(SessionKind.OPENCODE)
                openSession(kind, initCommand = profileLaunchCommand(profile))
                gitSidebar.refreshStatus()
                Toast.makeText(this, "Launching ${profile.name}", Toast.LENGTH_SHORT).show()
            }
            action("Edit") { showAgentProfileEditor(profile) }
            action("Delete") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete ${profile.name}?")
                    .setMessage("This removes the saved profile from ClydeVibe. It does not delete the project or its AGENTS.md file.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        agentProfiles.delete(profile.id)
                        showAgentProfilesDialog()
                    }.show()
            }
            item.addView(actions)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (8 * dp).toInt()
            panel.addView(item, lp)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this)
            .setTitle("Agent profiles")
            .setView(scroll)
            .setNeutralButton("New profile") { _, _ -> showAgentProfileEditor(null) }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showAgentProfileEditor(existing: AgentProfile?) {
        val pad = (12 * dp).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun field(hintText: String, value: String, multiline: Boolean = false): EditText {
            val edit = EditText(this).apply {
                hint = hintText
                setText(value)
                textSize = 14f
                if (multiline) {
                    minLines = 4
                    maxLines = 10
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                } else {
                    setSingleLine(true)
            }
            }
            form.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return edit
        }
        val name = field("Profile name", existing?.name.orEmpty())
        val agent = field("Agent: OPENCODE, CODEX, CLAUDE or SHELL", existing?.agent ?: "OPENCODE")
        val project = field("Absolute project folder (e.g. /root/projects/app)", existing?.projectPath ?: "/root")
        val model = field("Model (optional)", existing?.model.orEmpty())
        val instructions = field("Persistent project instructions", existing?.instructions.orEmpty(), true)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create agent profile" else "Edit agent profile")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val profileName = name.text.toString().trim()
                val agentName = agent.text.toString().trim().uppercase()
                val projectPath = project.text.toString().trim()
                if (profileName.isBlank() || agentName !in setOf("OPENCODE", "CODEX", "CLAUDE", "SHELL") ||
                    !projectPath.startsWith("/") || projectPath.contains("\n") || projectPath.contains("\r")) {
                    Toast.makeText(this, "Enter a name, a supported agent and an absolute project path.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val profile = AgentProfile(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = profileName,
                    agent = agentName,
                    projectPath = projectPath,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                Toast.makeText(this, "Profile saved on this device", Toast.LENGTH_SHORT).show()
                showAgentProfilesDialog()
            }
            .show()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Applies a profile's instruction block without deleting user-authored AGENTS.md content. */
    private fun profileLaunchCommand(profile: AgentProfile): String {
        val begin = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->"
        val end = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->"
        val commands = ArrayList<String>()
        commands += "cd ${shellQuote(profile.projectPath)} || { echo 'Project folder is unavailable'; exec bash -l; }"
        commands += "mkdir -p .clydevibe"
        commands += "printf %s ${shellQuote(profile.instructions)} > .clydevibe/AGENT_INSTRUCTIONS.md"
        commands += "if [ -f AGENTS.md ]; then sed '/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->$/,/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->$/d' AGENTS.md > .clydevibe/AGENTS.md.tmp && mv .clydevibe/AGENTS.md.tmp AGENTS.md; else : > AGENTS.md; fi"
        if (profile.instructions.isNotBlank()) {
            commands += "printf '\\n$begin\\n' >> AGENTS.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> AGENTS.md"
            commands += "printf '\\n$end\\n' >> AGENTS.md"
        }
        // Claude Code reads CLAUDE.md; keep its generated block separate from user-authored text.
        val claudeBegin = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_BEGIN -->"
        val claudeEnd = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_END -->"
        commands += "if [ -f CLAUDE.md ]; then sed '/^$claudeBegin$/,/^$claudeEnd$/d' CLAUDE.md > .clydevibe/CLAUDE.md.tmp && mv .clydevibe/CLAUDE.md.tmp CLAUDE.md; else : > CLAUDE.md; fi"
        if (profile.agent == "CLAUDE" && profile.instructions.isNotBlank()) {
            commands += "printf '\\n$claudeBegin\\n' >> CLAUDE.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> CLAUDE.md"
            commands += "printf '\\n$claudeEnd\\n' >> CLAUDE.md"
        }
        val agentCommand = when (profile.agent) {
            "CODEX" -> "codex"
            "CLAUDE" -> "claude"
            "SHELL" -> "bash -l"
            else -> "opencode"
        }
        val args = if (profile.model.isBlank() || profile.agent == "SHELL") "" else " --model ${shellQuote(profile.model)}"
        commands += "exec $agentCommand$args"
        return commands.joinToString("; ") + "\r"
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
            .setMessage("${manager.status()}\n\nBluetooth supports paired SPP plus BLE UART adapters. USB serial support uses chipset drivers for FTDI, CP210x, CH34x, PL2303, CDC-ACM, and others. After connecting, use `clydevibe-device` in OpenCode or a shell.")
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
            val settingsIntents = listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
            var opened = false
            for (settingsIntent in settingsIntents) {
                try {
                    startActivity(settingsIntent)
                    opened = true
                    break
                } catch (_: Exception) {
                    // OEM builds may omit either settings screen; try the next supported action.
                }
            }
            if (!opened) {
                Toast.makeText(this, "This device does not provide the storage-permission settings screen.", Toast.LENGTH_LONG).show()
                return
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
                    "Runs Ubuntu Linux in an unprivileged proot container inside this app, with Node.js, " +
                    "Codex CLI, Claude Code and OpenCode installed on first launch.\n\n" +
                    "proot is GPL-2.0-or-later; see NOTICE in the source.",
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareTerminalText() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            emu.getText(0, 0, (emu.totalLines() - 1).coerceAtLeast(0), (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Nothing to share", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { startActivity(Intent.createChooser(intent, "Share terminal text")) }
        catch (_: Exception) { Toast.makeText(this, "No app can share text", Toast.LENGTH_SHORT).show() }
    }

    private fun copyVisibleScreen() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            val start = (emu.totalLines() - emu.rows).coerceAtLeast(0)
            val end = (emu.totalLines() - 1).coerceAtLeast(start)
            emu.getText(start, 0, end, (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isNotEmpty()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("terminal-screen", text))
        }
    }

    private fun confirmCloseAllTabs() {
        val svc = service ?: return
        if (svc.sessions.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Close all tabs?")
            .setMessage("This will stop all running sessions.")
            .setPositiveButton("Close all") { _, _ ->
                suppressAutoOpen = true
                svc.sessions.toList().forEach { svc.closeSession(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Copies a privacy-safe support report. It deliberately excludes terminal output,
     * commands, environment variables, and Linux-home contents.
     */
    private fun copyDiagnostics() {
        val sessions = service?.sessions.orEmpty()
        val active = sessions.count { it.isRunning }
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val abi = try { env.arch } catch (_: Exception) { Build.SUPPORTED_ABIS.joinToString() }
        val terminalSize = current?.let { session ->
            synchronized(session.emulator.lock) { "${session.emulator.cols}x${session.emulator.rows}" }
        } ?: "none"
        val report = buildString {
            appendLine("ClydeVibe diagnostics")
            appendLine("App version: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI: $abi")
            appendLine("Sessions: ${sessions.size} total, $active running")
            appendLine("Current terminal size: $terminalSize")
            appendLine("Current session kind: ${current?.kind?.name ?: "none"}")
            appendLine("External devices: ${service?.externalDevices?.status() ?: "unavailable"}")
            appendLine("Keep CPU awake: ${env.keepAwake}")
            appendLine("Keep screen on: ${env.keepScreenOn}")
            appendLine()
            appendLine("Privacy: this report contains device/app state only; no terminal text, commands, tokens, or credentials.")
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe diagnostics", report))
        Toast.makeText(this, "Privacy-safe diagnostics copied", Toast.LENGTH_SHORT).show()
    }

    private fun showSessionInfo() {
        val s = current
        val svc = service
        val msg = if (s == null || svc == null) {
            "No active session."
        } else {
            val details = synchronized(s.emulator.lock) {
                val emu = s.emulator
                "Size: ${emu.cols}x${emu.rows}\nHistory lines: ${emu.historySize()}\nMouse mode: ${emu.mouseMode}\nAlt screen: ${emu.altScreen}"
            }
            "Tab: ${s.title}\nKind: ${s.kind.label}\nRunning: ${s.isRunning}\nExit code: ${s.exitCode ?: "-"}\n$details\nFont size: ${"%.1f".format(env.fontSizeSp)}sp\n${svc.externalDevices?.status() ?: "Device bridge unavailable"}"
        }
        AlertDialog.Builder(this)
            .setTitle("Session info")
            .setMessage(msg)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("session-info", msg))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // =========================================================================================
    // TerminalSession.Listener
    // =========================================================================================

    override fun onSessionChanged(s: TerminalSession) {
        if (s === current) {
            termView.onSessionChanged()
            updateStatusBar()
        }
    }

    override fun onSessionTitle(s: TerminalSession) = refreshTabs()

    override fun onSessionBell(s: TerminalSession) {
        if (s === current && env.vibrateOnBell) termView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    override fun onSessionClipboard(s: TerminalSession, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    override fun onSessionOpenUrl(s: TerminalSession, url: String) = confirmOpenUrl(url)

    override fun onSessionFinished(s: TerminalSession, exitCode: Int) {
        finishGitOperation(s, exitCode)
        val svc = service
        if (s === current) Toast.makeText(this, "${s.title} exited ($exitCode)", Toast.LENGTH_SHORT).show()
        if (s === current) {
            current = svc?.sessions?.lastOrNull { !it.userClosed }
            if (current != null) attachCurrent()
            // Do not automatically respawn a session that exited. In particular, a PRoot
            // startup error can exit immediately; retrying here creates a rapid restart loop
            // that can make the app appear to crash. Keep the terminal visible for inspection
            // and let the user explicitly open a new session.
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
}}tool" "${'
        if (!::statusDot.isInitialized) return
        val session = current
        val running = session?.isRunning == true
        statusDot.setTextColor(when {
            session == null -> 0xFF64748B.toInt()
            running -> 0xFF55D6A7.toInt()
            else -> 0xFFE3B45B.toInt()
        })
        statusLabel.text = when {
            session == null -> "NO SESSION"
            else -> "${session.kind.label.uppercase()}  ·  ${session.title.uppercase()}"
        }
        statusLabel.setTextColor(if (running) 0xFFB8C6D6.toInt() else 0xFFE3B45B.toInt())
        statusGrid.text = session?.let { "${it.emulator.cols} × ${it.emulator.rows}" } ?: "— × —"
    }

    private fun roundedSurface(color: Int, radiusDp: Float, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * dp
            if (stroke != null) setStroke((1 * dp).toInt(), stroke)
        }

    private fun barButton(label: String, onClick: (View) -> Unit) = TextView(this).apply {
        text = label
        textSize = 21f
        typeface = Typeface.DEFAULT
        setTextColor(0xFFB8C4D2.toInt())
        gravity = Gravity.CENTER
        minWidth = (38 * dp).toInt()
        minHeight = (40 * dp).toInt()
        background = roundedSurface(0xFF1A222D.toInt(), 11f)
        tooltipText = when (label) {
            "‹" -> "Switch to the previous session tab."
            "›" -> "Switch to the next session tab."
            "✦" -> "Open the AI coding command center."
            "+" -> "Create a shell, OpenCode, Codex, or Claude Code session."
            "⋮" -> "Open ClydeVibe menu and settings."
            else -> label
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (40 * dp).toInt())
        lp.setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0)
        layoutParams = lp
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
                        overlayStage.text = if (fraction < 0f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                        if (fraction < 0f) overlayBar.isIndeterminate = true
                        else {
                            overlayBar.isIndeterminate = false
                            overlayBar.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                        }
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

    private fun runGitOperation(action: String, commitMessage: String? = null) {
        if (!env.isInstalled()) {
            gitSidebar.showStatusMessage("Linux environment is not installed")
            return
        }
        val svc = service ?: run {
            gitSidebar.showStatusMessage("Terminal service is unavailable")
            return
        }
        if (pendingGitOperation?.session?.isRunning == true) {
            Toast.makeText(this, "A Git operation is already running", Toast.LENGTH_SHORT).show()
            return
        }

        val projectPath = agentProfiles.active()?.projectPath?.takeIf { it.isNotBlank() } ?: "/root"
        val outputFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.out")
        val exitFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.exit")
        outputFile.parentFile?.mkdirs()
        outputFile.delete()
        exitFile.delete()

        val target = when (action) {
            "commit" -> {
                val message = commitMessage?.trim().orEmpty()
                if (message.isBlank()) {
                    gitSidebar.showStatusMessage("Enter a commit message first")
                    return
                }
                "git -C ${shellQuote(projectPath)} add -A && git -C ${shellQuote(projectPath)} commit -m ${shellQuote(message)}"
            }
            "push" -> "git -C ${shellQuote(projectPath)} push"
            "pull" -> "git -C ${shellQuote(projectPath)} pull --ff-only"
            "repos" -> "gh auth status >/dev/null 2>&1 && gh repo list --limit 100 --json nameWithOwner --jq '.[].nameWithOwner'"
            "clone" -> {
                val repository = commitMessage?.trim().orEmpty()
                if (!repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
                    gitSidebar.showStatusMessage("Select a valid owner/repository")
                    return
                }
                val projectsRoot = if (projectPath.endsWith("/projects")) projectPath else "/root/projects"
                val destination = "$projectsRoot/${repository.substringAfter('/')}"
                "mkdir -p ${shellQuote(projectsRoot)} && test ! -e ${shellQuote(destination)} && gh repo clone ${shellQuote(repository)} ${shellQuote(destination)} && echo CLYDEVIBE_CLONED_PATH=${shellQuote(destination)}"
            }
            else -> "mkdir -p ${shellQuote(projectPath)} && git -C ${shellQuote(projectPath)} status --short --branch"
        }
        val guestOutput = "/root/.clydevibe/git-operation.out"
        val guestExit = "/root/.clydevibe/git-operation.exit"
        val script = "mkdir -p /root/.clydevibe; ( $target ) > ${shellQuote(guestOutput)} 2>&1; result=\$?; printf '%s' \"\$result\" > ${shellQuote(guestExit)}; exit"

        val session = svc.createSession(SessionKind.SHELL, termView.gridCols, termView.gridRows)
        if (session == null) {
            gitSidebar.showStatusMessage("Could not start Git operation")
            return
        }
        session.userClosed = true
        pendingGitOperation = GitOperation(session, action, outputFile, exitFile)
        gitSidebar.showStatusMessage(when (action) {
            "commit" -> "Creating commit…"
            "push" -> "Pushing to remote…"
            "pull" -> "Pulling latest changes…"
            "repos" -> "Loading GitHub repositories…"
            "clone" -> "Cloning repository…"
            else -> "Refreshing Git status…"
        })
        refreshTabs()
        termView.postDelayed({
            if (session.isRunning) session.write(script + "\r")
        }, 750)
    }

    private fun finishGitOperation(session: TerminalSession, exitCode: Int) {
        val operation = pendingGitOperation?.takeIf { it.session === session } ?: return
        pendingGitOperation = null
        val output = runCatching { operation.outputFile.takeIf { it.isFile }?.readText()?.trim().orEmpty() }
            .getOrDefault("")
        val commandExit = runCatching { operation.exitFile.readText().trim().toInt() }.getOrDefault(exitCode)

        if (operation.action == "repos") {
            if (commandExit == 0) {
                gitSidebar.showRepositories(output.lines().map { it.trim() }.filter { it.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) })
            } else {
                gitSidebar.showStatusMessage("GitHub is not connected. Choose Connect GitHub, finish gh auth login, then refresh.")
            }
            return
        }

        if (operation.action == "status") {
            if (commandExit == 0) {
                val lines = output.lines()
                val branch = lines.firstOrNull()?.removePrefix("## ")?.substringBefore("...")?.ifBlank { "detached HEAD" }
                    ?: "no branch"
                val changes = lines.drop(1).filter { it.length >= 2 }
                val staged = changes.count { it[0] != ' ' && it[0] != '?' }
                val modified = changes.count { it[1] != ' ' || it.startsWith("??") }
                gitSidebar.updateStatus(branch, modified, staged)
            } else {
                gitSidebar.showStatusMessage(output.ifBlank { "Not a Git repository" }.take(180))
            }
            return
        }

        if (commandExit == 0) {
            Toast.makeText(this, when (operation.action) {
                "commit" -> "Git commit created"
                "clone" -> "Repository cloned; opening project"
                "pull" -> "Git pull completed"
                else -> "Git push completed"
            }, Toast.LENGTH_SHORT).show()
            if (operation.action == "commit") gitSidebar.setCommitText("")
            if (operation.action == "clone") {
                val clonedPath = Regex("CLYDEVIBE_CLONED_PATH=([^\\r\\n]+)").find(output)?.groupValues?.get(1)?.trim()
                if (!clonedPath.isNullOrBlank()) {
                    val currentProfile = agentProfiles.active()
                    val updatedProfile = if (currentProfile != null) currentProfile.copy(projectPath = clonedPath)
                        else AgentProfile(name = clonedPath.substringAfterLast('/'), projectPath = clonedPath)
                    agentProfiles.save(updatedProfile)
                    agentProfiles.activeId = updatedProfile.id
                    openProjectIde()
                }
            }
        } else {
            Toast.makeText(this, "Git ${operation.action} failed: ${output.take(160)}", Toast.LENGTH_LONG).show()
        }
        runGitOperation("status")
    }

    private var firstRunWizardShowing = false

    private fun maybeStartFirstSession() {
        val svc = service ?: return
        if (!env.isInstalled() || installing) return
        // Show onboarding after Ubuntu provisioning on the first app launch.
        // setupDone() is already true by this point for a fresh install, so it must
        // not be used to suppress the first-run workspace wizard.
        if (!env.firstRunComplete) {
            showFirstRunSetup()
            return
        }
        val defaultKind = runCatching { SessionKind.valueOf(env.defaultSessionKind) }.getOrDefault(SessionKind.OPENCODE)
        if (svc.sessions.isEmpty()) {
            val savedProfile = if (pendingKind == null) agentProfiles.active() else null
            if (savedProfile != null) {
                val profileKind = runCatching { SessionKind.valueOf(savedProfile.agent) }.getOrDefault(defaultKind)
                openSession(profileKind, initCommand = profileLaunchCommand(savedProfile))
            } else {
                openSession(pendingKind ?: defaultKind)
            }
            pendingKind = null
        } else {
            pendingKind?.let { openSession(it); pendingKind = null }
        }
        maybeStartAutomaticEnvironmentUpdate()
        gitSidebar.refreshStatus()
    }

    /** First-launch configuration is completed before the first agent session is launched. */
    private fun showFirstRunSetup() {
        if (firstRunWizardShowing || isFinishing) return
        firstRunWizardShowing = true
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        fun field(label: String, value: String, hint: String, multiline: Boolean = false): EditText {
            panel.addView(TextView(this).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF9BCFF0.toInt())
                setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            })
            return EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 14f
                setSingleLine(!multiline)
                if (multiline) {
                    minLines = 3
                    maxLines = 5
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 9f)
                setTextColor(0xFFE7EEF6.toInt())
            }.also { panel.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        }

        panel.addView(TextView(this).apply {
            text = "Configure your development workspace before opening the terminal. You can change these choices later in Settings."
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
        })
        val profileName = field("PROFILE NAME", "My workspace", "e.g. Android projects")
        val projectPath = field("PROJECT DIRECTORY", "/root/projects", "Absolute Linux path")
        panel.addView(TextView(this).apply {
            text = "DEFAULT CODING AGENT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val agent = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("OpenCode 2 (recommended)", "Codex CLI", "Claude Code CLI", "Shell only"))
            setSelection(0)
        }
        panel.addView(agent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val model = field("MODEL (OPTIONAL)", "", "Leave blank to use the agent default")
        val instructions = field("PROJECT INSTRUCTIONS (OPTIONAL)", "", "Shared instructions for this profile", multiline = true)
        val autoUpdates = android.widget.CheckBox(this).apply {
            text = "Automatically check for app and Linux tool updates"
            isChecked = env.autoUpdate
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
            setPadding(0, (10 * dp).toInt(), 0, 0)
        }
        panel.addView(autoUpdates)

        panel.addView(TextView(this).apply {
            text = "GITHUB ACCOUNT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val connectGitHub = CheckBox(this).apply {
            text = "Sign in to GitHub during setup"
            isChecked = true
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
        }
        panel.addView(connectGitHub)
        panel.addView(TextView(this).apply {
            text = "GitHub sign-in lets you browse your repositories, clone projects and pull changes. The secure GitHub CLI browser/device login opens after you save this setup. You can skip this and connect later from the Git section."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
        })

        panel.addView(TextView(this).apply {
            text = "Cloud storage and provider sign-in are optional and can be connected later from Settings → Cloud connections & storage. Your projects and agent profiles remain on this device."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (8 * dp).toInt(), 0, (6 * dp).toInt())
        })
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(panel)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Welcome to ClydeVibe")
            .setView(scroll)
            .setCancelable(false)
            .setNegativeButton("Configure later") { _, _ ->
                Toast.makeText(this, "Workspace setup will appear again next time you open ClydeVibe.", Toast.LENGTH_LONG).show()
            }
            .setPositiveButton("Save and launch", null)
            .create()
        dialog.setOnDismissListener { firstRunWizardShowing = false }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = profileName.text.toString().trim().ifBlank { "My workspace" }
                val pathValue = projectPath.text.toString().trim()
                if (!pathValue.startsWith("/") || pathValue.contains("\n") || pathValue.contains("\r")) {
                    projectPath.error = "Enter an absolute Linux path, such as /root/projects"
                    return@setOnClickListener
                }
                val kind = when (agent.selectedItemPosition) {
                    1 -> SessionKind.CODEX
                    2 -> SessionKind.CLAUDE
                    3 -> SessionKind.SHELL
                    else -> SessionKind.OPENCODE
                }
                env.defaultSessionKind = kind.name
                env.autoUpdate = autoUpdates.isChecked
                val profile = AgentProfile(
                    name = name,
                    agent = kind.name,
                    projectPath = pathValue,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString().trim(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                env.firstRunComplete = true
                val shouldConnectGitHub = connectGitHub.isChecked
                dialog.dismiss()
                Toast.makeText(this, "Workspace configuration saved", Toast.LENGTH_SHORT).show()
                if (shouldConnectGitHub) {
                    // GitHub CLI stores credentials in the Ubuntu user environment;
                    // interactive browser/device login avoids collecting a token in the app.
                    openSession(SessionKind.SHELL, initCommand = "gh auth login --hostname github.com --git-protocol https\r")
                } else {
                    maybeStartFirstSession()
                }
            }
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt(),
        )
    }

    private fun maybeStartAutomaticEnvironmentUpdate() {
        if (!env.autoUpdate || !env.isInstalled() || !env.setupDone()) return
        val day = 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - env.lastEnvironmentUpdateMs < day) return
        // Only run when an agent session is active (not during setup-only shell use).
        val svc = service ?: return
        if (svc.sessions.none { it.kind != SessionKind.SHELL && !it.userClosed }) return
        env.lastEnvironmentUpdateMs = System.currentTimeMillis()
        // Run quietly in a background shell tab without stealing focus.
        openSession(SessionKind.SHELL, makeCurrent = false, initCommand = "clydevibe-update; exit\r")
        Toast.makeText(this, "Updating packages in background…", Toast.LENGTH_SHORT).show()
    }

    // =========================================================================================
    // Sessions & tabs
    // =========================================================================================

    private fun openSession(kind: SessionKind, makeCurrent: Boolean = true, initCommand: String? = null) {
        val svc = service ?: run { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (!env.isInstalled()) { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (makeCurrent) suppressAutoOpen = false
        val s = svc.createSession(kind, termView.gridCols, termView.gridRows)
        if (s == null) {
            Toast.makeText(this, "Could not start a session", Toast.LENGTH_LONG).show()
            return
        }
        if (initCommand != null) {
            // Background/one-shot commands should not leave an empty tab behind on exit.
            s.userClosed = true
            termView.postDelayed({
                if (s.isRunning) s.write(initCommand)
            }, 750)
        }
        if (makeCurrent || current == null || current?.isRunning != true) {
            current = s
            attachCurrent()
        } else {
            refreshTabs()
        }
    }

    private fun attachCurrent() {
        termView.session = current
        updateStatusBar()
        refreshTabs()
        termView.requestFocus()
        val physicalKeyboard = resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS
        if (physicalKeyboard) termView.hideKeyboard()
    }

    private fun switchAdjacentTab(delta: Int) {
        val list = service?.sessions?.filterNot { it.userClosed } ?: return
        if (list.isEmpty()) return
        val idx = list.indexOf(current).let { if (it < 0) 0 else it }
        val size = list.size
        val next = ((idx + delta) % size + size) % size
        current = list[next]
        attachCurrent()
    }

    private fun refreshTabs() {
        updateStatusBar()
        val svc = service
        tabsRow.removeAllViews()
        val list = svc?.sessions?.filterNot { it.userClosed } ?: return
        for ((i, s) in list.withIndex()) {
            val tab = TextView(this).apply {
                val prefix = when (s.kind) {
                    SessionKind.OPENCODE -> "OC"
                    SessionKind.CODEX -> "CX"
                    SessionKind.CLAUDE -> "CL"
                    SessionKind.SHELL -> "SH"
                }
                val active = s === current
                val dot = if (s.isRunning) "●" else "○"
                val suffix = if (s.isRunning) "" else " · exited"
                text = "$dot  ${i + 1} $prefix  ${s.title}$suffix"
                maxEms = 18
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 12.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(
                    when {
                        !s.isRunning -> 0xFFD5A64A.toInt()
                        active -> 0xFFEAF6FF.toInt()
                        else -> 0xFF9EADBD.toInt()
                    },
                )
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                contentDescription = "Tab ${i + 1} ${s.title}, ${if (s.isRunning) "running" else "exited"}"
                tooltipText = "${s.kind.label}: ${s.title}${if (s.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    if (current === s) showTabMenu(s, this) else { current = s; attachCurrent() }
                }
                setOnLongClickListener { showTabMenu(s, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (38 * dp).toInt())
            params.setMargins((3 * dp).toInt(), 0, (3 * dp).toInt(), 0)
            tabsRow.addView(tab, params)
        }
        refreshSessionRail()
    }

    private fun refreshSessionRail() {
        if (!isDesktopLayout || !::sessionRail.isInitialized) return
        sessionRail.removeAllViews()
        val sessions = service?.sessions?.filterNot { it.userClosed } ?: return
        sessions.forEachIndexed { index, session ->
            val active = session === current
            val kind = when (session.kind) {
                SessionKind.OPENCODE -> "OPENCODE"
                SessionKind.CODEX -> "CODEX"
                SessionKind.CLAUDE -> "CLAUDE"
                SessionKind.SHELL -> "SHELL"
            }
            val item = TextView(this).apply {
                text = (if (session.isRunning) "●  " else "○  ") +
                    (index + 1).toString() + "  " + kind + "\n" + session.title +
                    (if (session.isRunning) "" else "  · exited")
                textSize = 11.5f
                maxLines = 3
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(when {
                    !session.isRunning -> 0xFFD5A64A.toInt()
                    active -> 0xFFEAF6FF.toInt()
                    else -> 0xFF9EADBD.toInt()
                })
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt())
                isClickable = true
                isFocusable = true
                tooltipText = "$kind session: ${session.title}${if (session.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    current = session
                    attachCurrent()
                }
                setOnLongClickListener { showTabMenu(session, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.setMargins(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
            sessionRail.addView(item, params)
        }
    }

    private fun showTabMenu(s: TerminalSession, anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Rename tab")
        m.menu.add(0, 2, 1, "Duplicate tab")
        m.menu.add(0, 4, 2, "Restart tab")
        m.menu.add(0, 5, 3, "Close other tabs")
        m.menu.add(0, 3, 4, "Close tab")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> renameTab(s)
                2 -> openSession(s.kind)
                4 -> {
                    val kind = s.kind
                    service?.closeSession(s)
                    termView.postDelayed({ openSession(kind) }, 150)
                }
                5 -> {
                    val svc = service ?: return@setOnMenuItemClickListener true
                    svc.sessions.filter { it !== s }.forEach { svc.closeSession(it) }
                    current = s
                    attachCurrent()
                }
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
        m.menu.add(0, 7, 2, "New Claude Code tab")
        m.menu.add(0, 1, 3, "New shell")
        m.menu.add(0, 4, 4, "Set OpenCode as default")
        m.menu.add(0, 5, 5, "Set Codex as default")
        m.menu.add(0, 8, 6, "Set Claude Code as default")
        m.menu.add(0, 6, 7, "Set Shell as default")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> openSession(SessionKind.SHELL)
                2 -> openSession(SessionKind.CODEX)
                3 -> openSession(SessionKind.OPENCODE)
                7 -> openSession(SessionKind.CLAUDE)
                4 -> { env.defaultSessionKind = SessionKind.OPENCODE.name; Toast.makeText(this, "Default: OpenCode", Toast.LENGTH_SHORT).show() }
                5 -> { env.defaultSessionKind = SessionKind.CODEX.name; Toast.makeText(this, "Default: Codex", Toast.LENGTH_SHORT).show() }
                8 -> { env.defaultSessionKind = SessionKind.CLAUDE.name; Toast.makeText(this, "Default: Claude Code", Toast.LENGTH_SHORT).show() }
                6 -> { env.defaultSessionKind = SessionKind.SHELL.name; Toast.makeText(this, "Default: Shell", Toast.LENGTH_SHORT).show() }
            }
            true
        }
        m.show()
    }

    private fun showMainMenu(anchor: View) {
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }
        val dialog = AlertDialog.Builder(this).setTitle("ClydeVibe menu").setView(scroll)
            .setNegativeButton("Done", null).create()

        fun section(title: String, subtitle: String? = null) {
            content.addView(TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.1f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((3 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            })
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 11f
                setTextColor(0xFF8293A6.toInt())
                setPadding((3 * dp).toInt(), 0, 0, (5 * dp).toInt())
            })
        }
        fun action(label: String, description: String, id: Int) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 10f)
                isClickable = true
                isFocusable = true
                tooltipText = description
                setOnClickListener {
                    dialog.dismiss()
                    when (id) {
                38 -> openProjectIde()
                39 -> openLinuxDesktop()
                40 -> showSshConnectionDialog()
                41 -> showRdpConnectionDialog()
                37 -> showKeyboardShortcuts()
                36 -> showSettingsDialog()
                1 -> termView.pasteFromClipboard()
                2 -> changeFont(+1f)
                3 -> changeFont(-1f)
                22 -> { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                19 -> termView.sendRaw("\u0003")
                20 -> termView.sendRaw("\u000c")
                23 -> termView.selectAll()
                24 -> shareTerminalText()
                31 -> termView.showKeyboard()
                18 -> updateEverything()
                6 -> requestStorage()
                29 -> { current?.emulator?.clearScrollback(); Toast.makeText(this@MainActivity, "Scrollback cleared", Toast.LENGTH_SHORT).show() }
                33 -> { current?.emulator?.let { it.clearScreen(); it.clearScrollback() }; Toast.makeText(this@MainActivity, "Screen and scrollback cleared", Toast.LENGTH_SHORT).show() }
                25 -> confirmCloseAllTabs()
                9 -> showAbout()
                12 -> showExternalDevices()
                21 -> showSessionInfo()
                35 -> copyDiagnostics()
                13 -> showFindDialog()
                32 -> showSendTextDialog()
                14 -> { termView.copyAll(); Toast.makeText(this@MainActivity, "Terminal text copied", Toast.LENGTH_SHORT).show() }
                34 -> { copyVisibleScreen(); Toast.makeText(this@MainActivity, "Visible screen copied", Toast.LENGTH_SHORT).show() }
                15 -> termView.scrollToTop()
                16 -> termView.scrollToBottom()
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            row.addView(TextView(this).apply {
                text = description
                textSize = 10.5f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (5 * dp).toInt()
            content.addView(row, lp)
        }

        section("Workspace", "Projects, desktop and remote connections")
        action("Project IDE", "Browse projects and preview files.", 38)
        action("LXQt desktop", "Open the optional desktop in its own window.", 39)
        action("Connect via SSH", "Open a remote shell connection.", 40)
        action("Connect via RDP", "Open a remote desktop connection.", 41)
        section("Terminal", "Input, selection and screen controls")
        action("Paste", "Paste clipboard text into the terminal.", 1)
        action("Find in terminal", "Search the current terminal buffer.", 13)
        action("Send text…", "Send a block of text to the active session.", 32)
        action("Show keyboard", "Open the Android on-screen keyboard.", 31)
        action("Select all", "Select terminal text for copying.", 23)
        action("Copy visible screen", "Copy the current visible terminal screen.", 34)
        action("Copy all terminal text", "Copy the terminal buffer.", 14)
        action("Share terminal text", "Share terminal output with another app.", 24)
        action("Send Ctrl+C", "Send an interrupt to the active process.", 19)
        action("Clear screen", "Clear the visible terminal screen.", 20)
        action("Scroll to top", "Move to the start of terminal history.", 15)
        action("Scroll to bottom", "Return to the newest terminal output.", 16)
        section("Sessions & app", "Session controls, settings and support")
        action("Hardware keyboard shortcuts", "View available keyboard shortcuts.", 37)
        action("Close all tabs", "Close every terminal session.", 25)
        action("Session info", "Inspect the active session and terminal dimensions.", 21)
        action("Update everything now", "Update installed tools and check for app updates.", 18)
        action("Grant storage access", "Allow access to shared Android storage.", 6)
        action("External devices", "Manage USB and Bluetooth serial devices.", 12)
        action("Copy diagnostics", "Copy device and runtime details.", 35)
        action("Settings", "Open appearance, Linux, agent and device settings.", 36)
        action("About ClydeVibe", "View version and open-source runtime information.", 9)
        scroll.addView(content)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.9f).toInt(),
            (resources.displayMetrics.heightPixels * 0.84f).toInt(),
        )
    }

    /**
     * Dedicated settings hub. Quick terminal actions remain in the overflow menu;
     * persistent preferences and environment/device management live here.
     */
    private fun showSettingsDialog() {
        val settingsHost = FrameLayout(this).apply {
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categories = listOf(
            "Getting started", "Appearance", "Terminal & input", "Linux environment",
            "Developer workspace", "AI context", "AI agents", "Devices", "App & support"
        )
        val categoryPages = linkedMapOf<String, Pair<android.widget.ScrollView, LinearLayout>>()
        categories.forEach { category ->
            val pageContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt())
            }
            val pageScroll = android.widget.ScrollView(this).apply {
                isFillViewport = true
                visibility = if (category == "Getting started") View.VISIBLE else View.GONE
                setBackgroundColor(0xFF0D141D.toInt())
                addView(pageContent)
            }
            categoryPages[category] = pageScroll to pageContent
            settingsHost.addView(pageScroll, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        var content = categoryPages.getValue("Getting started").second
        fun categoryFor(title: String) = when (title) {
            "Getting started" -> "Getting started"
            "Appearance" -> "Appearance"
            "Terminal & input" -> "Terminal & input"
            "Linux environment" -> "Linux environment"
            "Developer workspace" -> "Developer workspace"
            "AI context" -> "AI context"
            "AI agents" -> "AI agents"
            "Devices" -> "Devices"
            "App & support" -> "App & support"
            else -> "App & support"
        }
        fun section(title: String, subtitle: String? = null) {
            content = categoryPages.getValue(categoryFor(title)).second
            val heading = TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((2 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            }
            content.addView(heading)
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(0xFF8293A6.toInt())
                setPadding((2 * dp).toInt(), 0, 0, (7 * dp).toInt())
            })
        }

        fun row(title: String, description: String? = null, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
                tooltipText = description ?: title
                setOnClickListener { action() }
            }
            item.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            if (description != null) item.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        fun toggle(title: String, description: String, checked: Boolean, enabled: Boolean = true, changed: (Boolean) -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isEnabled = enabled
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (enabled) 0xFFE7EEF6.toInt() else 0xFF7A8A9B.toInt())
            })
            labels.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(if (enabled) 0xFF91A1B3.toInt() else 0xFF667789.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            item.addView(Switch(this).apply {
                isChecked = checked
                isEnabled = enabled
                contentDescription = title
                tooltipText = description
                setOnCheckedChangeListener { _, value -> changed(value) }
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        section("Getting started", "Reopen the guided workspace configuration at any time.")
        row("Workspace setup", "Configure your default agent, project directory, model, reusable instructions and update preferences.") {
            showFirstRunSetup()
        }

        section("Appearance", "Tune the terminal display.")
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        }
        val fontInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fontInfo.addView(TextView(this).apply {
            text = "Terminal font size"
            textSize = 14f
            setTextColor(0xFFE7EEF6.toInt())
        })
        val fontValue = TextView(this).apply {
            text = "${termView.fontSizeSp.toInt()} sp"
            textSize = 12f
            setTextColor(0xFF91A1B3.toInt())
        }
        fontInfo.addView(fontValue)
        fontRow.addView(fontInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun fontButton(label: String, delta: Float) = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            minWidth = (36 * dp).toInt()
            minHeight = (34 * dp).toInt()
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            tooltipText = when (label) {
                "−" -> "Decrease terminal font size."
                "+" -> "Increase terminal font size."
                else -> "Reset terminal font size."
            }
            setOnClickListener {
                if (delta == 0f) { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                else changeFont(delta)
                fontValue.text = "${termView.fontSizeSp.toInt()} sp"
            }
        }
        fontRow.addView(fontButton("−", -1f))
        fontRow.addView(fontButton("+", 1f))
        fontRow.addView(fontButton("Reset", 0f))
        val fontLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fontLp.bottomMargin = (7 * dp).toInt()
        content.addView(fontRow, fontLp)

        section("Terminal & input")
        toggle(
            "Show extra keys row",
            if (shouldShowPhoneExtraKeys()) "Keep the on-screen Esc, Ctrl, Alt and navigation keys visible."
            else "Available on phone layouts; tablets and DeX use hardware keys.",
            env.showExtraKeys,
            enabled = shouldShowPhoneExtraKeys(),
        ) {
            env.showExtraKeys = it
            refreshExtraKeys()
        }
        toggle("Vibrate on terminal bell", "Haptic feedback when a terminal bell is received.", env.vibrateOnBell) {
            env.vibrateOnBell = it
        }
        toggle("Keep screen awake", "Prevent the display from sleeping while ClydeVibe is open.", env.keepScreenOn) {
            env.keepScreenOn = it
            applyKeepScreenOn()
        }
        toggle("Keep CPU awake", "Hold a wake lock while terminal sessions are running.", env.keepAwake) {
            env.keepAwake = it
            service?.refreshWakeLock()
        }
        row("Show on-screen keyboard", "Open the Android keyboard for text entry.") { termView.showKeyboard() }
        row("Clear terminal scrollback", "Remove scrollback history for the current session.") {
            current?.emulator?.clearScrollback()
            Toast.makeText(this, "Scrollback cleared", Toast.LENGTH_SHORT).show()
        }
        row("Reset terminal state", "Reset the current terminal screen and modes.") {
            current?.emulator?.reset()
            Toast.makeText(this, "Terminal reset", Toast.LENGTH_SHORT).show()
        }

        section("Linux environment", "Runtime options apply to newly opened sessions.")
        toggle("PRoot seccomp acceleration", "Experimental performance option; applies to new tabs.", env.useSeccomp) {
            env.useSeccomp = it
        }
        row("Grant shared storage access", "Allow the Linux environment to access /sdcard.") { requestStorage() }
        row("Run environment setup again", "Repair or refresh installed Linux tools without deleting your home folder.") {
            termView.sendRaw("clydevibe-setup\r")
            Toast.makeText(this, "Environment setup started in the current terminal", Toast.LENGTH_SHORT).show()
        }
        row("Reset Linux environment…", "Delete the Linux environment, projects and agent sign-ins, then reinstall.") { confirmReset() }

        section("Developer workspace", "Build software, manage source code, and connect AI tooling.")
        row("On-device project testing", "Detect the current project's toolchain, check available build tools, and run its tests or build inside Ubuntu/PRoot.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-test detect; clydevibe-test doctor\r")
        }
        row("Project extensions & plugins", "Create, install, enable, disable and explicitly run local extensions. Review code before enabling.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-plugin list\r")
        }
        row("Open developer tool manager", "Browse and install optional language, editor, database and DevOps tool packs.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-tools list\r")
        }
        row("Project profiles", "Save and apply reusable tool-pack profiles per project without storing credentials.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-profile help\r")
        }
        row("Local and remote LLM setup", "Connect LM Studio or run a local llama.cpp model.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-llm help\r")
        }
        row("MCP servers and agent skills", "Configure MCP tools and create reusable project skills.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-mcp list; clydevibe-skill list\r")
        }
        row("Git and GitHub", "Open a shell with Git and GitHub CLI status.") {
            openSession(SessionKind.SHELL, initCommand = "git --version; gh auth status\r")
        }
        val activeProjectPath = agentProfiles.active()?.projectPath
        row("Git checkpoints & recovery", "Save a reversible snapshot before agent edits, inspect diffs and restore a checkpoint.") {
            val cd = activeProjectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = cd + "clydevibe-git status\r")
        }
        row("Cloud connections & storage", "Guided provider setup, connection checks, project backup and restore.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-cloud wizard\r")
        }

        section("AI context", "Reduce prompt usage by summarizing older conversation history.")
        row("Compact active agent chat", "Send /compact to the current OpenCode, Codex or Claude Code session. This asks the agent to summarize older context and continue with a smaller history.") {
            when (current?.kind) {
                SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE -> {
                    termView.sendRaw("/compact\r")
                    Toast.makeText(this, "Context compaction requested", Toast.LENGTH_SHORT).show()
                }
                else -> Toast.makeText(this, "Open an OpenCode, Codex or Claude Code chat first.", Toast.LENGTH_LONG).show()
            }
        }

        section("AI agents", "Profiles and instructions are saved on this device and survive app and Linux environment updates.")
        row("Agent profiles & instructions", "Create named OpenCode, Codex, Claude Code or shell profiles with a project folder, model and reusable AGENTS.md instructions.") {
            showAgentProfilesDialog()
        }

        section("AI agents", "Choose which terminal session opens by default.")
        row("Default agent: ${runCatching { SessionKind.valueOf(env.defaultSessionKind).label }.getOrDefault("OpenCode")}", "OpenCode is recommended; Codex, Claude Code and Shell remain available.") {
            val choices = arrayOf("OpenCode", "Codex", "Claude Code", "Shell")
            val kinds = arrayOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.SHELL)
            val selected = kinds.indexOfFirst { it.name == env.defaultSessionKind }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Default session")
                .setSingleChoiceItems(choices, selected) { dialog, which ->
                    env.defaultSessionKind = kinds[which].name
                    dialog.dismiss()
                    showSettingsDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        toggle("Automatic updates", "Check for ClydeVibe and Linux agent updates automatically.", env.autoUpdate) {
            env.autoUpdate = it
        }
        row("Update everything now", "Update Ubuntu packages, OpenCode, Codex and Claude Code when newer versions are available, and check for a ClydeVibe update.") { updateEverything() }

        section("Devices", "Connect external serial hardware and manage Android device settings.")
        row("USB / Bluetooth external devices", "Connect USB serial, Bluetooth SPP or BLE UART adapters.") { showExternalDevices() }
        row("Bluetooth & keyboard settings", "Open Android's Bluetooth and wireless settings.") { openDeviceSettings() }
        row("Android developer settings", "Open the system developer options page.") { openAdbSettings() }

        section("App & support")
        row("Session information", "Inspect the active session and terminal dimensions.") { showSessionInfo() }
        row("Copy diagnostics", "Copy device and runtime details without terminal output or project files.") { copyDiagnostics() }
        row("About ClydeVibe", "Version and open-source runtime information.") { showAbout() }
        val settingsShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categoryRail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt())
            setBackgroundColor(0xFF101923.toInt())
        }
        val categoryTabs = linkedMapOf<String, TextView>()
        var selectedCategory = "Getting started"
        fun selectCategory(category: String) {
            selectedCategory = category
            categories.forEach { name ->
                categoryPages.getValue(name).first.visibility = if (name == category) View.VISIBLE else View.GONE
                categoryTabs[name]?.apply {
                    setTextColor(if (name == category) 0xFF83CFFF.toInt() else 0xFF91A1B3.toInt())
                    setBackgroundColor(if (name == category) 0xFF1B2A38.toInt() else android.graphics.Color.TRANSPARENT)
                }
            }
        }
        categories.forEach { category ->
            val tab = TextView(this).apply {
                text = category
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFF91A1B3.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * dp).toInt(), 0, (5 * dp).toInt(), 0)
                minHeight = (39 * dp).toInt()
                isClickable = true
                isFocusable = true
                tooltipText = category
                setOnClickListener { selectCategory(category) }
            }
            categoryTabs[category] = tab
            categoryRail.addView(tab, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (2 * dp).toInt() })
        }
        settingsShell.addView(categoryRail, LinearLayout.LayoutParams(
            (154 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT
        ))
        settingsShell.addView(View(this).apply {
            setBackgroundColor(0xFF263442.toInt())
        }, LinearLayout.LayoutParams((1 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        settingsShell.addView(settingsHost, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
        ))
        selectCategory(selectedCategory)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(settingsShell)
            .setNegativeButton("Done", null)
            .create()
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.96f).toInt(),
            (resources.displayMetrics.heightPixels * 0.92f).toInt(),
        )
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

    private fun showVibeCodingCommandCenter() {
        val session = current?.takeIf(::isAgentSession)
            ?: service?.sessions?.lastOrNull(::isAgentSession)
        if (session == null) {
            AlertDialog.Builder(this)
                .setTitle("Vibe coding")
                .setMessage("Start an AI session to send it a project prompt.")
                .setPositiveButton("Open OpenCode") { _, _ -> openSession(SessionKind.OPENCODE) }
                .setNeutralButton("Open Codex") { _, _ -> openSession(SessionKind.CODEX) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (session !== current) {
            current = session
            attachCurrent()
        }
        val templates = listOf(
            "Plan a feature" to "Act as my senior software engineer. Inspect the current project and understand its architecture before proposing anything. Do not edit files yet. Give me a concise implementation plan, files likely to change, risks, and tests to run. Ask only essential clarifying questions.\n\nFeature request: ",
            "Implement a feature" to "Implement the following request in the current project. First inspect the existing code and conventions, then make the smallest coherent change. Add or update regression tests, run relevant checks, fix failures, and summarize changed files and results. Preserve existing behavior unless the request requires changing it. Do not delete user data or perform destructive Git operations.\n\nRequest: ",
            "Debug a problem" to "Debug the following problem in the current project. Inspect the relevant code and reproduce the failure where possible. Identify the root cause before changing code, implement a focused fix, add a regression test, run relevant checks, and explain the result. Do not hide errors or replace a real fix with a workaround.\n\nProblem and reproduction: ",
            "Review code changes" to "Review the current project's uncommitted changes and recent diff as a senior engineer. Do not modify files. Prioritize concrete correctness bugs, regressions, security issues, data loss risks, and missing tests. Report findings first with file and line references; if there are no findings, say so and list remaining test gaps.",
            "Add regression tests" to "Inspect the project's test framework and existing coverage. Identify the most important untested behavior related to the current work, add focused regression tests, run them, and fix any failures. Avoid unrelated refactoring.",
            "Explain this project" to "Explore this repository and explain how the application is structured, its important execution paths, key modules, build and test commands, and where a developer should make common changes. Keep it concise and cite actual file paths."
        )
        AlertDialog.Builder(this)
            .setTitle("Vibe coding")
            .setItems(templates.map { it.first }.toTypedArray()) { _, which ->
                showVibePromptEditor(templates[which].first, templates[which].second)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVibePromptEditor(title: String, template: String) {
        val target = current?.takeIf(::isAgentSession)
        val prompt = EditText(this).apply {
            setText(template)
            setSelection(text.length)
            hint = "Describe what you want the agent to do"
            minLines = 6
            maxLines = 14
            gravity = Gravity.TOP
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
            addView(TextView(this@MainActivity).apply {
                text = "Review the prompt, add your details, then send it to the active AI agent session."
                textSize = 12f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, 0, 0, (8 * dp).toInt())
            })
            addView(prompt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send to agent") { _, _ ->
                val text = prompt.text.toString().trim()
                if (text.isBlank() || target == null || !target.isRunning) {
                    Toast.makeText(this, "The agent session is no longer available. Open the command center again.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (current !== target) {
                    current = target
                    attachCurrent()
                }
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe AI task", text))
                termView.pasteFromClipboard()
                termView.sendRaw("\r")
                Toast.makeText(this, "Prompt sent to ${target.kind.label}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun isAgentSession(session: TerminalSession): Boolean =
        session.isRunning && (session.kind == SessionKind.OPENCODE || session.kind == SessionKind.CODEX || session.kind == SessionKind.CLAUDE)

    private fun showSendTextDialog() {
        val input = EditText(this).apply {
            hint = "Text to send"
            isSingleLine = false
            minLines = 2
        }
        val padding = (16 * dp).toInt()
        input.setPadding(padding, padding / 2, padding, padding / 2)
        AlertDialog.Builder(this)
            .setTitle("Send text to terminal")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setPositiveButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text)
            }
            .setNeutralButton("Send + Enter") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setNeutralButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text + "\r")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun findInTerminal(query: String, forward: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (!termView.findInTerminal(q, forward)) {
            Toast.makeText(this, "No match found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun changeFont(delta: Float) {
        termView.fontSizeSp = termView.fontSizeSp + delta
        env.fontSizeSp = termView.fontSizeSp
    }

    private fun applyKeepScreenOn() {
        termView.keepScreenOn = env.keepScreenOn
        if (env.keepScreenOn) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateEverything() {
        if (env.isInstalled()) {
            openSession(SessionKind.SHELL, makeCurrent = true, initCommand = "clydevibe-update\r")
            env.lastEnvironmentUpdateMs = System.currentTimeMillis()
            Toast.makeText(this, "Updating Ubuntu packages and newer coding-agent versions…", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Linux update skipped; checking ClydeVibe for an app update.", Toast.LENGTH_LONG).show()
        }
        checkAppUpdate(manual = true)
    }

    private fun maybeCheckAppUpdate() {
        // Run a lightweight background check on every fresh app launch.
        // AppUpdateManager performs network work off the UI thread and only
        // prompts when a newer public GitHub release with an APK is available.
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
                    if (manual) Toast.makeText(this, "ClydeVibe is already up to date", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val parts = result.split("|", limit = 2)
                val apkUrl = parts.getOrNull(1)
                AlertDialog.Builder(this)
                    .setTitle("ClydeVibe ${parts[0]} is available")
                    .setMessage(if (apkUrl == null || apkUrl == "no-apk") "An update is available, but no APK asset was published." else "Download and install the latest ClydeVibe APK?")
                    .setPositiveButton(if (apkUrl == null || apkUrl == "no-apk") "OK" else "Download") { _, _ ->
                        if (apkUrl != null && apkUrl != "no-apk") {
                            val permissionIntent = AppUpdateManager.installPermissionIntent(this)
                            if (permissionIntent != null) {
                                pendingAppUpdateUrl = apkUrl
                                try {
                                    startActivityForResult(permissionIntent, REQUEST_APP_INSTALL_PERMISSION)
                                } catch (e: Exception) {
                                    pendingAppUpdateUrl = null
                                    Toast.makeText(this, "Could not open install permission: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            } else downloadAppUpdate(apkUrl)
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    private fun downloadAppUpdate(apkUrl: String) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
        }
        val message = TextView(this).apply { text = "Downloading the ClydeVibe APK…" }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1000
        }
        content.addView(message)
        content.addView(progress)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Updating ClydeVibe")
            .setView(content)
            .setCancelable(false)
            .create()
        dialog.show()
        AppUpdateManager.downloadAndInstall(this, apkUrl, { stage, fraction ->
            runOnUiThread {
                if (fraction < 0f) {
                    progress.isIndeterminate = true
                    message.text = stage
                } else {
                    progress.isIndeterminate = false
                    progress.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                    message.text = if (fraction >= 1f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                }
            }
        }) { error ->
            runOnUiThread {
                dialog.dismiss()
                if (error != null) Toast.makeText(this, "ClydeVibe download failed: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun showAgentProfilesDialog() {
        val profiles = agentProfiles.all()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        if (profiles.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "No saved agent profiles yet. Create one to remember your agent, project folder, model and project instructions."
                textSize = 13f
                setTextColor(0xFFB8C6D6.toInt())
                setPadding(0, 0, 0, (12 * dp).toInt())
            })
        }
        profiles.forEach { profile ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 12f)
            }
            item.addView(TextView(this).apply {
                text = profile.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFE7EEF6.toInt())
            })
            item.addView(TextView(this).apply {
                text = "${profile.agent}  ·  ${profile.projectPath}" + if (profile.model.isBlank()) "" else "  ·  ${profile.model}"
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, (5 * dp).toInt())
            })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun action(label: String, callback: () -> Unit) {
                actions.addView(Button(this@MainActivity).apply {
                    text = label
                    setOnClickListener { callback() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            action("Launch") {
                agentProfiles.activeId = profile.id
                val kind = runCatching { SessionKind.valueOf(profile.agent) }.getOrDefault(SessionKind.OPENCODE)
                openSession(kind, initCommand = profileLaunchCommand(profile))
                gitSidebar.refreshStatus()
                Toast.makeText(this, "Launching ${profile.name}", Toast.LENGTH_SHORT).show()
            }
            action("Edit") { showAgentProfileEditor(profile) }
            action("Delete") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete ${profile.name}?")
                    .setMessage("This removes the saved profile from ClydeVibe. It does not delete the project or its AGENTS.md file.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        agentProfiles.delete(profile.id)
                        showAgentProfilesDialog()
                    }.show()
            }
            item.addView(actions)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (8 * dp).toInt()
            panel.addView(item, lp)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this)
            .setTitle("Agent profiles")
            .setView(scroll)
            .setNeutralButton("New profile") { _, _ -> showAgentProfileEditor(null) }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showAgentProfileEditor(existing: AgentProfile?) {
        val pad = (12 * dp).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun field(hintText: String, value: String, multiline: Boolean = false): EditText {
            val edit = EditText(this).apply {
                hint = hintText
                setText(value)
                textSize = 14f
                if (multiline) {
                    minLines = 4
                    maxLines = 10
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                } else {
                    setSingleLine(true)
            }
            }
            form.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return edit
        }
        val name = field("Profile name", existing?.name.orEmpty())
        val agent = field("Agent: OPENCODE, CODEX, CLAUDE or SHELL", existing?.agent ?: "OPENCODE")
        val project = field("Absolute project folder (e.g. /root/projects/app)", existing?.projectPath ?: "/root")
        val model = field("Model (optional)", existing?.model.orEmpty())
        val instructions = field("Persistent project instructions", existing?.instructions.orEmpty(), true)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create agent profile" else "Edit agent profile")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val profileName = name.text.toString().trim()
                val agentName = agent.text.toString().trim().uppercase()
                val projectPath = project.text.toString().trim()
                if (profileName.isBlank() || agentName !in setOf("OPENCODE", "CODEX", "CLAUDE", "SHELL") ||
                    !projectPath.startsWith("/") || projectPath.contains("\n") || projectPath.contains("\r")) {
                    Toast.makeText(this, "Enter a name, a supported agent and an absolute project path.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val profile = AgentProfile(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = profileName,
                    agent = agentName,
                    projectPath = projectPath,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                Toast.makeText(this, "Profile saved on this device", Toast.LENGTH_SHORT).show()
                showAgentProfilesDialog()
            }
            .show()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Applies a profile's instruction block without deleting user-authored AGENTS.md content. */
    private fun profileLaunchCommand(profile: AgentProfile): String {
        val begin = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->"
        val end = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->"
        val commands = ArrayList<String>()
        commands += "cd ${shellQuote(profile.projectPath)} || { echo 'Project folder is unavailable'; exec bash -l; }"
        commands += "mkdir -p .clydevibe"
        commands += "printf %s ${shellQuote(profile.instructions)} > .clydevibe/AGENT_INSTRUCTIONS.md"
        commands += "if [ -f AGENTS.md ]; then sed '/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->$/,/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->$/d' AGENTS.md > .clydevibe/AGENTS.md.tmp && mv .clydevibe/AGENTS.md.tmp AGENTS.md; else : > AGENTS.md; fi"
        if (profile.instructions.isNotBlank()) {
            commands += "printf '\\n$begin\\n' >> AGENTS.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> AGENTS.md"
            commands += "printf '\\n$end\\n' >> AGENTS.md"
        }
        // Claude Code reads CLAUDE.md; keep its generated block separate from user-authored text.
        val claudeBegin = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_BEGIN -->"
        val claudeEnd = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_END -->"
        commands += "if [ -f CLAUDE.md ]; then sed '/^$claudeBegin$/,/^$claudeEnd$/d' CLAUDE.md > .clydevibe/CLAUDE.md.tmp && mv .clydevibe/CLAUDE.md.tmp CLAUDE.md; else : > CLAUDE.md; fi"
        if (profile.agent == "CLAUDE" && profile.instructions.isNotBlank()) {
            commands += "printf '\\n$claudeBegin\\n' >> CLAUDE.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> CLAUDE.md"
            commands += "printf '\\n$claudeEnd\\n' >> CLAUDE.md"
        }
        val agentCommand = when (profile.agent) {
            "CODEX" -> "codex"
            "CLAUDE" -> "claude"
            "SHELL" -> "bash -l"
            else -> "opencode"
        }
        val args = if (profile.model.isBlank() || profile.agent == "SHELL") "" else " --model ${shellQuote(profile.model)}"
        commands += "exec $agentCommand$args"
        return commands.joinToString("; ") + "\r"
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
            .setMessage("${manager.status()}\n\nBluetooth supports paired SPP plus BLE UART adapters. USB serial support uses chipset drivers for FTDI, CP210x, CH34x, PL2303, CDC-ACM, and others. After connecting, use `clydevibe-device` in OpenCode or a shell.")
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
            val settingsIntents = listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
            var opened = false
            for (settingsIntent in settingsIntents) {
                try {
                    startActivity(settingsIntent)
                    opened = true
                    break
                } catch (_: Exception) {
                    // OEM builds may omit either settings screen; try the next supported action.
                }
            }
            if (!opened) {
                Toast.makeText(this, "This device does not provide the storage-permission settings screen.", Toast.LENGTH_LONG).show()
                return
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
                    "Runs Ubuntu Linux in an unprivileged proot container inside this app, with Node.js, " +
                    "Codex CLI, Claude Code and OpenCode installed on first launch.\n\n" +
                    "proot is GPL-2.0-or-later; see NOTICE in the source.",
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareTerminalText() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            emu.getText(0, 0, (emu.totalLines() - 1).coerceAtLeast(0), (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Nothing to share", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { startActivity(Intent.createChooser(intent, "Share terminal text")) }
        catch (_: Exception) { Toast.makeText(this, "No app can share text", Toast.LENGTH_SHORT).show() }
    }

    private fun copyVisibleScreen() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            val start = (emu.totalLines() - emu.rows).coerceAtLeast(0)
            val end = (emu.totalLines() - 1).coerceAtLeast(start)
            emu.getText(start, 0, end, (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isNotEmpty()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("terminal-screen", text))
        }
    }

    private fun confirmCloseAllTabs() {
        val svc = service ?: return
        if (svc.sessions.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Close all tabs?")
            .setMessage("This will stop all running sessions.")
            .setPositiveButton("Close all") { _, _ ->
                suppressAutoOpen = true
                svc.sessions.toList().forEach { svc.closeSession(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Copies a privacy-safe support report. It deliberately excludes terminal output,
     * commands, environment variables, and Linux-home contents.
     */
    private fun copyDiagnostics() {
        val sessions = service?.sessions.orEmpty()
        val active = sessions.count { it.isRunning }
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val abi = try { env.arch } catch (_: Exception) { Build.SUPPORTED_ABIS.joinToString() }
        val terminalSize = current?.let { session ->
            synchronized(session.emulator.lock) { "${session.emulator.cols}x${session.emulator.rows}" }
        } ?: "none"
        val report = buildString {
            appendLine("ClydeVibe diagnostics")
            appendLine("App version: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI: $abi")
            appendLine("Sessions: ${sessions.size} total, $active running")
            appendLine("Current terminal size: $terminalSize")
            appendLine("Current session kind: ${current?.kind?.name ?: "none"}")
            appendLine("External devices: ${service?.externalDevices?.status() ?: "unavailable"}")
            appendLine("Keep CPU awake: ${env.keepAwake}")
            appendLine("Keep screen on: ${env.keepScreenOn}")
            appendLine()
            appendLine("Privacy: this report contains device/app state only; no terminal text, commands, tokens, or credentials.")
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe diagnostics", report))
        Toast.makeText(this, "Privacy-safe diagnostics copied", Toast.LENGTH_SHORT).show()
    }

    private fun showSessionInfo() {
        val s = current
        val svc = service
        val msg = if (s == null || svc == null) {
            "No active session."
        } else {
            val details = synchronized(s.emulator.lock) {
                val emu = s.emulator
                "Size: ${emu.cols}x${emu.rows}\nHistory lines: ${emu.historySize()}\nMouse mode: ${emu.mouseMode}\nAlt screen: ${emu.altScreen}"
            }
            "Tab: ${s.title}\nKind: ${s.kind.label}\nRunning: ${s.isRunning}\nExit code: ${s.exitCode ?: "-"}\n$details\nFont size: ${"%.1f".format(env.fontSizeSp)}sp\n${svc.externalDevices?.status() ?: "Device bridge unavailable"}"
        }
        AlertDialog.Builder(this)
            .setTitle("Session info")
            .setMessage(msg)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("session-info", msg))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // =========================================================================================
    // TerminalSession.Listener
    // =========================================================================================

    override fun onSessionChanged(s: TerminalSession) {
        if (s === current) {
            termView.onSessionChanged()
            updateStatusBar()
        }
    }

    override fun onSessionTitle(s: TerminalSession) = refreshTabs()

    override fun onSessionBell(s: TerminalSession) {
        if (s === current && env.vibrateOnBell) termView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    override fun onSessionClipboard(s: TerminalSession, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    override fun onSessionOpenUrl(s: TerminalSession, url: String) = confirmOpenUrl(url)

    override fun onSessionFinished(s: TerminalSession, exitCode: Int) {
        finishGitOperation(s, exitCode)
        val svc = service
        if (s === current) Toast.makeText(this, "${s.title} exited ($exitCode)", Toast.LENGTH_SHORT).show()
        if (s === current) {
            current = svc?.sessions?.lastOrNull { !it.userClosed }
            if (current != null) attachCurrent()
            // Do not automatically respawn a session that exited. In particular, a PRoot
            // startup error can exit immediately; retrying here creates a rapid restart loop
            // that can make the app appear to crash. Keep the terminal visible for inspection
            // and let the user explicitly open a new session.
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
}}(command -v "${'
        if (!::statusDot.isInitialized) return
        val session = current
        val running = session?.isRunning == true
        statusDot.setTextColor(when {
            session == null -> 0xFF64748B.toInt()
            running -> 0xFF55D6A7.toInt()
            else -> 0xFFE3B45B.toInt()
        })
        statusLabel.text = when {
            session == null -> "NO SESSION"
            else -> "${session.kind.label.uppercase()}  ·  ${session.title.uppercase()}"
        }
        statusLabel.setTextColor(if (running) 0xFFB8C6D6.toInt() else 0xFFE3B45B.toInt())
        statusGrid.text = session?.let { "${it.emulator.cols} × ${it.emulator.rows}" } ?: "— × —"
    }

    private fun roundedSurface(color: Int, radiusDp: Float, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * dp
            if (stroke != null) setStroke((1 * dp).toInt(), stroke)
        }

    private fun barButton(label: String, onClick: (View) -> Unit) = TextView(this).apply {
        text = label
        textSize = 21f
        typeface = Typeface.DEFAULT
        setTextColor(0xFFB8C4D2.toInt())
        gravity = Gravity.CENTER
        minWidth = (38 * dp).toInt()
        minHeight = (40 * dp).toInt()
        background = roundedSurface(0xFF1A222D.toInt(), 11f)
        tooltipText = when (label) {
            "‹" -> "Switch to the previous session tab."
            "›" -> "Switch to the next session tab."
            "✦" -> "Open the AI coding command center."
            "+" -> "Create a shell, OpenCode, Codex, or Claude Code session."
            "⋮" -> "Open ClydeVibe menu and settings."
            else -> label
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (40 * dp).toInt())
        lp.setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0)
        layoutParams = lp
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
                        overlayStage.text = if (fraction < 0f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                        if (fraction < 0f) overlayBar.isIndeterminate = true
                        else {
                            overlayBar.isIndeterminate = false
                            overlayBar.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                        }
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

    private fun runGitOperation(action: String, commitMessage: String? = null) {
        if (!env.isInstalled()) {
            gitSidebar.showStatusMessage("Linux environment is not installed")
            return
        }
        val svc = service ?: run {
            gitSidebar.showStatusMessage("Terminal service is unavailable")
            return
        }
        if (pendingGitOperation?.session?.isRunning == true) {
            Toast.makeText(this, "A Git operation is already running", Toast.LENGTH_SHORT).show()
            return
        }

        val projectPath = agentProfiles.active()?.projectPath?.takeIf { it.isNotBlank() } ?: "/root"
        val outputFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.out")
        val exitFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.exit")
        outputFile.parentFile?.mkdirs()
        outputFile.delete()
        exitFile.delete()

        val target = when (action) {
            "commit" -> {
                val message = commitMessage?.trim().orEmpty()
                if (message.isBlank()) {
                    gitSidebar.showStatusMessage("Enter a commit message first")
                    return
                }
                "git -C ${shellQuote(projectPath)} add -A && git -C ${shellQuote(projectPath)} commit -m ${shellQuote(message)}"
            }
            "push" -> "git -C ${shellQuote(projectPath)} push"
            "pull" -> "git -C ${shellQuote(projectPath)} pull --ff-only"
            "repos" -> "gh auth status >/dev/null 2>&1 && gh repo list --limit 100 --json nameWithOwner --jq '.[].nameWithOwner'"
            "clone" -> {
                val repository = commitMessage?.trim().orEmpty()
                if (!repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
                    gitSidebar.showStatusMessage("Select a valid owner/repository")
                    return
                }
                val projectsRoot = if (projectPath.endsWith("/projects")) projectPath else "/root/projects"
                val destination = "$projectsRoot/${repository.substringAfter('/')}"
                "mkdir -p ${shellQuote(projectsRoot)} && test ! -e ${shellQuote(destination)} && gh repo clone ${shellQuote(repository)} ${shellQuote(destination)} && echo CLYDEVIBE_CLONED_PATH=${shellQuote(destination)}"
            }
            else -> "mkdir -p ${shellQuote(projectPath)} && git -C ${shellQuote(projectPath)} status --short --branch"
        }
        val guestOutput = "/root/.clydevibe/git-operation.out"
        val guestExit = "/root/.clydevibe/git-operation.exit"
        val script = "mkdir -p /root/.clydevibe; ( $target ) > ${shellQuote(guestOutput)} 2>&1; result=\$?; printf '%s' \"\$result\" > ${shellQuote(guestExit)}; exit"

        val session = svc.createSession(SessionKind.SHELL, termView.gridCols, termView.gridRows)
        if (session == null) {
            gitSidebar.showStatusMessage("Could not start Git operation")
            return
        }
        session.userClosed = true
        pendingGitOperation = GitOperation(session, action, outputFile, exitFile)
        gitSidebar.showStatusMessage(when (action) {
            "commit" -> "Creating commit…"
            "push" -> "Pushing to remote…"
            "pull" -> "Pulling latest changes…"
            "repos" -> "Loading GitHub repositories…"
            "clone" -> "Cloning repository…"
            else -> "Refreshing Git status…"
        })
        refreshTabs()
        termView.postDelayed({
            if (session.isRunning) session.write(script + "\r")
        }, 750)
    }

    private fun finishGitOperation(session: TerminalSession, exitCode: Int) {
        val operation = pendingGitOperation?.takeIf { it.session === session } ?: return
        pendingGitOperation = null
        val output = runCatching { operation.outputFile.takeIf { it.isFile }?.readText()?.trim().orEmpty() }
            .getOrDefault("")
        val commandExit = runCatching { operation.exitFile.readText().trim().toInt() }.getOrDefault(exitCode)

        if (operation.action == "repos") {
            if (commandExit == 0) {
                gitSidebar.showRepositories(output.lines().map { it.trim() }.filter { it.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) })
            } else {
                gitSidebar.showStatusMessage("GitHub is not connected. Choose Connect GitHub, finish gh auth login, then refresh.")
            }
            return
        }

        if (operation.action == "status") {
            if (commandExit == 0) {
                val lines = output.lines()
                val branch = lines.firstOrNull()?.removePrefix("## ")?.substringBefore("...")?.ifBlank { "detached HEAD" }
                    ?: "no branch"
                val changes = lines.drop(1).filter { it.length >= 2 }
                val staged = changes.count { it[0] != ' ' && it[0] != '?' }
                val modified = changes.count { it[1] != ' ' || it.startsWith("??") }
                gitSidebar.updateStatus(branch, modified, staged)
            } else {
                gitSidebar.showStatusMessage(output.ifBlank { "Not a Git repository" }.take(180))
            }
            return
        }

        if (commandExit == 0) {
            Toast.makeText(this, when (operation.action) {
                "commit" -> "Git commit created"
                "clone" -> "Repository cloned; opening project"
                "pull" -> "Git pull completed"
                else -> "Git push completed"
            }, Toast.LENGTH_SHORT).show()
            if (operation.action == "commit") gitSidebar.setCommitText("")
            if (operation.action == "clone") {
                val clonedPath = Regex("CLYDEVIBE_CLONED_PATH=([^\\r\\n]+)").find(output)?.groupValues?.get(1)?.trim()
                if (!clonedPath.isNullOrBlank()) {
                    val currentProfile = agentProfiles.active()
                    val updatedProfile = if (currentProfile != null) currentProfile.copy(projectPath = clonedPath)
                        else AgentProfile(name = clonedPath.substringAfterLast('/'), projectPath = clonedPath)
                    agentProfiles.save(updatedProfile)
                    agentProfiles.activeId = updatedProfile.id
                    openProjectIde()
                }
            }
        } else {
            Toast.makeText(this, "Git ${operation.action} failed: ${output.take(160)}", Toast.LENGTH_LONG).show()
        }
        runGitOperation("status")
    }

    private var firstRunWizardShowing = false

    private fun maybeStartFirstSession() {
        val svc = service ?: return
        if (!env.isInstalled() || installing) return
        // Show onboarding after Ubuntu provisioning on the first app launch.
        // setupDone() is already true by this point for a fresh install, so it must
        // not be used to suppress the first-run workspace wizard.
        if (!env.firstRunComplete) {
            showFirstRunSetup()
            return
        }
        val defaultKind = runCatching { SessionKind.valueOf(env.defaultSessionKind) }.getOrDefault(SessionKind.OPENCODE)
        if (svc.sessions.isEmpty()) {
            val savedProfile = if (pendingKind == null) agentProfiles.active() else null
            if (savedProfile != null) {
                val profileKind = runCatching { SessionKind.valueOf(savedProfile.agent) }.getOrDefault(defaultKind)
                openSession(profileKind, initCommand = profileLaunchCommand(savedProfile))
            } else {
                openSession(pendingKind ?: defaultKind)
            }
            pendingKind = null
        } else {
            pendingKind?.let { openSession(it); pendingKind = null }
        }
        maybeStartAutomaticEnvironmentUpdate()
        gitSidebar.refreshStatus()
    }

    /** First-launch configuration is completed before the first agent session is launched. */
    private fun showFirstRunSetup() {
        if (firstRunWizardShowing || isFinishing) return
        firstRunWizardShowing = true
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        fun field(label: String, value: String, hint: String, multiline: Boolean = false): EditText {
            panel.addView(TextView(this).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF9BCFF0.toInt())
                setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            })
            return EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 14f
                setSingleLine(!multiline)
                if (multiline) {
                    minLines = 3
                    maxLines = 5
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 9f)
                setTextColor(0xFFE7EEF6.toInt())
            }.also { panel.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        }

        panel.addView(TextView(this).apply {
            text = "Configure your development workspace before opening the terminal. You can change these choices later in Settings."
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
        })
        val profileName = field("PROFILE NAME", "My workspace", "e.g. Android projects")
        val projectPath = field("PROJECT DIRECTORY", "/root/projects", "Absolute Linux path")
        panel.addView(TextView(this).apply {
            text = "DEFAULT CODING AGENT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val agent = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("OpenCode 2 (recommended)", "Codex CLI", "Claude Code CLI", "Shell only"))
            setSelection(0)
        }
        panel.addView(agent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val model = field("MODEL (OPTIONAL)", "", "Leave blank to use the agent default")
        val instructions = field("PROJECT INSTRUCTIONS (OPTIONAL)", "", "Shared instructions for this profile", multiline = true)
        val autoUpdates = android.widget.CheckBox(this).apply {
            text = "Automatically check for app and Linux tool updates"
            isChecked = env.autoUpdate
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
            setPadding(0, (10 * dp).toInt(), 0, 0)
        }
        panel.addView(autoUpdates)

        panel.addView(TextView(this).apply {
            text = "GITHUB ACCOUNT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val connectGitHub = CheckBox(this).apply {
            text = "Sign in to GitHub during setup"
            isChecked = true
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
        }
        panel.addView(connectGitHub)
        panel.addView(TextView(this).apply {
            text = "GitHub sign-in lets you browse your repositories, clone projects and pull changes. The secure GitHub CLI browser/device login opens after you save this setup. You can skip this and connect later from the Git section."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
        })

        panel.addView(TextView(this).apply {
            text = "Cloud storage and provider sign-in are optional and can be connected later from Settings → Cloud connections & storage. Your projects and agent profiles remain on this device."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (8 * dp).toInt(), 0, (6 * dp).toInt())
        })
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(panel)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Welcome to ClydeVibe")
            .setView(scroll)
            .setCancelable(false)
            .setNegativeButton("Configure later") { _, _ ->
                Toast.makeText(this, "Workspace setup will appear again next time you open ClydeVibe.", Toast.LENGTH_LONG).show()
            }
            .setPositiveButton("Save and launch", null)
            .create()
        dialog.setOnDismissListener { firstRunWizardShowing = false }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = profileName.text.toString().trim().ifBlank { "My workspace" }
                val pathValue = projectPath.text.toString().trim()
                if (!pathValue.startsWith("/") || pathValue.contains("\n") || pathValue.contains("\r")) {
                    projectPath.error = "Enter an absolute Linux path, such as /root/projects"
                    return@setOnClickListener
                }
                val kind = when (agent.selectedItemPosition) {
                    1 -> SessionKind.CODEX
                    2 -> SessionKind.CLAUDE
                    3 -> SessionKind.SHELL
                    else -> SessionKind.OPENCODE
                }
                env.defaultSessionKind = kind.name
                env.autoUpdate = autoUpdates.isChecked
                val profile = AgentProfile(
                    name = name,
                    agent = kind.name,
                    projectPath = pathValue,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString().trim(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                env.firstRunComplete = true
                val shouldConnectGitHub = connectGitHub.isChecked
                dialog.dismiss()
                Toast.makeText(this, "Workspace configuration saved", Toast.LENGTH_SHORT).show()
                if (shouldConnectGitHub) {
                    // GitHub CLI stores credentials in the Ubuntu user environment;
                    // interactive browser/device login avoids collecting a token in the app.
                    openSession(SessionKind.SHELL, initCommand = "gh auth login --hostname github.com --git-protocol https\r")
                } else {
                    maybeStartFirstSession()
                }
            }
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt(),
        )
    }

    private fun maybeStartAutomaticEnvironmentUpdate() {
        if (!env.autoUpdate || !env.isInstalled() || !env.setupDone()) return
        val day = 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - env.lastEnvironmentUpdateMs < day) return
        // Only run when an agent session is active (not during setup-only shell use).
        val svc = service ?: return
        if (svc.sessions.none { it.kind != SessionKind.SHELL && !it.userClosed }) return
        env.lastEnvironmentUpdateMs = System.currentTimeMillis()
        // Run quietly in a background shell tab without stealing focus.
        openSession(SessionKind.SHELL, makeCurrent = false, initCommand = "clydevibe-update; exit\r")
        Toast.makeText(this, "Updating packages in background…", Toast.LENGTH_SHORT).show()
    }

    // =========================================================================================
    // Sessions & tabs
    // =========================================================================================

    private fun openSession(kind: SessionKind, makeCurrent: Boolean = true, initCommand: String? = null) {
        val svc = service ?: run { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (!env.isInstalled()) { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (makeCurrent) suppressAutoOpen = false
        val s = svc.createSession(kind, termView.gridCols, termView.gridRows)
        if (s == null) {
            Toast.makeText(this, "Could not start a session", Toast.LENGTH_LONG).show()
            return
        }
        if (initCommand != null) {
            // Background/one-shot commands should not leave an empty tab behind on exit.
            s.userClosed = true
            termView.postDelayed({
                if (s.isRunning) s.write(initCommand)
            }, 750)
        }
        if (makeCurrent || current == null || current?.isRunning != true) {
            current = s
            attachCurrent()
        } else {
            refreshTabs()
        }
    }

    private fun attachCurrent() {
        termView.session = current
        updateStatusBar()
        refreshTabs()
        termView.requestFocus()
        val physicalKeyboard = resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS
        if (physicalKeyboard) termView.hideKeyboard()
    }

    private fun switchAdjacentTab(delta: Int) {
        val list = service?.sessions?.filterNot { it.userClosed } ?: return
        if (list.isEmpty()) return
        val idx = list.indexOf(current).let { if (it < 0) 0 else it }
        val size = list.size
        val next = ((idx + delta) % size + size) % size
        current = list[next]
        attachCurrent()
    }

    private fun refreshTabs() {
        updateStatusBar()
        val svc = service
        tabsRow.removeAllViews()
        val list = svc?.sessions?.filterNot { it.userClosed } ?: return
        for ((i, s) in list.withIndex()) {
            val tab = TextView(this).apply {
                val prefix = when (s.kind) {
                    SessionKind.OPENCODE -> "OC"
                    SessionKind.CODEX -> "CX"
                    SessionKind.CLAUDE -> "CL"
                    SessionKind.SHELL -> "SH"
                }
                val active = s === current
                val dot = if (s.isRunning) "●" else "○"
                val suffix = if (s.isRunning) "" else " · exited"
                text = "$dot  ${i + 1} $prefix  ${s.title}$suffix"
                maxEms = 18
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 12.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(
                    when {
                        !s.isRunning -> 0xFFD5A64A.toInt()
                        active -> 0xFFEAF6FF.toInt()
                        else -> 0xFF9EADBD.toInt()
                    },
                )
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                contentDescription = "Tab ${i + 1} ${s.title}, ${if (s.isRunning) "running" else "exited"}"
                tooltipText = "${s.kind.label}: ${s.title}${if (s.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    if (current === s) showTabMenu(s, this) else { current = s; attachCurrent() }
                }
                setOnLongClickListener { showTabMenu(s, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (38 * dp).toInt())
            params.setMargins((3 * dp).toInt(), 0, (3 * dp).toInt(), 0)
            tabsRow.addView(tab, params)
        }
        refreshSessionRail()
    }

    private fun refreshSessionRail() {
        if (!isDesktopLayout || !::sessionRail.isInitialized) return
        sessionRail.removeAllViews()
        val sessions = service?.sessions?.filterNot { it.userClosed } ?: return
        sessions.forEachIndexed { index, session ->
            val active = session === current
            val kind = when (session.kind) {
                SessionKind.OPENCODE -> "OPENCODE"
                SessionKind.CODEX -> "CODEX"
                SessionKind.CLAUDE -> "CLAUDE"
                SessionKind.SHELL -> "SHELL"
            }
            val item = TextView(this).apply {
                text = (if (session.isRunning) "●  " else "○  ") +
                    (index + 1).toString() + "  " + kind + "\n" + session.title +
                    (if (session.isRunning) "" else "  · exited")
                textSize = 11.5f
                maxLines = 3
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(when {
                    !session.isRunning -> 0xFFD5A64A.toInt()
                    active -> 0xFFEAF6FF.toInt()
                    else -> 0xFF9EADBD.toInt()
                })
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt())
                isClickable = true
                isFocusable = true
                tooltipText = "$kind session: ${session.title}${if (session.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    current = session
                    attachCurrent()
                }
                setOnLongClickListener { showTabMenu(session, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.setMargins(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
            sessionRail.addView(item, params)
        }
    }

    private fun showTabMenu(s: TerminalSession, anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Rename tab")
        m.menu.add(0, 2, 1, "Duplicate tab")
        m.menu.add(0, 4, 2, "Restart tab")
        m.menu.add(0, 5, 3, "Close other tabs")
        m.menu.add(0, 3, 4, "Close tab")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> renameTab(s)
                2 -> openSession(s.kind)
                4 -> {
                    val kind = s.kind
                    service?.closeSession(s)
                    termView.postDelayed({ openSession(kind) }, 150)
                }
                5 -> {
                    val svc = service ?: return@setOnMenuItemClickListener true
                    svc.sessions.filter { it !== s }.forEach { svc.closeSession(it) }
                    current = s
                    attachCurrent()
                }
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
        m.menu.add(0, 7, 2, "New Claude Code tab")
        m.menu.add(0, 1, 3, "New shell")
        m.menu.add(0, 4, 4, "Set OpenCode as default")
        m.menu.add(0, 5, 5, "Set Codex as default")
        m.menu.add(0, 8, 6, "Set Claude Code as default")
        m.menu.add(0, 6, 7, "Set Shell as default")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> openSession(SessionKind.SHELL)
                2 -> openSession(SessionKind.CODEX)
                3 -> openSession(SessionKind.OPENCODE)
                7 -> openSession(SessionKind.CLAUDE)
                4 -> { env.defaultSessionKind = SessionKind.OPENCODE.name; Toast.makeText(this, "Default: OpenCode", Toast.LENGTH_SHORT).show() }
                5 -> { env.defaultSessionKind = SessionKind.CODEX.name; Toast.makeText(this, "Default: Codex", Toast.LENGTH_SHORT).show() }
                8 -> { env.defaultSessionKind = SessionKind.CLAUDE.name; Toast.makeText(this, "Default: Claude Code", Toast.LENGTH_SHORT).show() }
                6 -> { env.defaultSessionKind = SessionKind.SHELL.name; Toast.makeText(this, "Default: Shell", Toast.LENGTH_SHORT).show() }
            }
            true
        }
        m.show()
    }

    private fun showMainMenu(anchor: View) {
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }
        val dialog = AlertDialog.Builder(this).setTitle("ClydeVibe menu").setView(scroll)
            .setNegativeButton("Done", null).create()

        fun section(title: String, subtitle: String? = null) {
            content.addView(TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.1f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((3 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            })
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 11f
                setTextColor(0xFF8293A6.toInt())
                setPadding((3 * dp).toInt(), 0, 0, (5 * dp).toInt())
            })
        }
        fun action(label: String, description: String, id: Int) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 10f)
                isClickable = true
                isFocusable = true
                tooltipText = description
                setOnClickListener {
                    dialog.dismiss()
                    when (id) {
                38 -> openProjectIde()
                39 -> openLinuxDesktop()
                40 -> showSshConnectionDialog()
                41 -> showRdpConnectionDialog()
                37 -> showKeyboardShortcuts()
                36 -> showSettingsDialog()
                1 -> termView.pasteFromClipboard()
                2 -> changeFont(+1f)
                3 -> changeFont(-1f)
                22 -> { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                19 -> termView.sendRaw("\u0003")
                20 -> termView.sendRaw("\u000c")
                23 -> termView.selectAll()
                24 -> shareTerminalText()
                31 -> termView.showKeyboard()
                18 -> updateEverything()
                6 -> requestStorage()
                29 -> { current?.emulator?.clearScrollback(); Toast.makeText(this@MainActivity, "Scrollback cleared", Toast.LENGTH_SHORT).show() }
                33 -> { current?.emulator?.let { it.clearScreen(); it.clearScrollback() }; Toast.makeText(this@MainActivity, "Screen and scrollback cleared", Toast.LENGTH_SHORT).show() }
                25 -> confirmCloseAllTabs()
                9 -> showAbout()
                12 -> showExternalDevices()
                21 -> showSessionInfo()
                35 -> copyDiagnostics()
                13 -> showFindDialog()
                32 -> showSendTextDialog()
                14 -> { termView.copyAll(); Toast.makeText(this@MainActivity, "Terminal text copied", Toast.LENGTH_SHORT).show() }
                34 -> { copyVisibleScreen(); Toast.makeText(this@MainActivity, "Visible screen copied", Toast.LENGTH_SHORT).show() }
                15 -> termView.scrollToTop()
                16 -> termView.scrollToBottom()
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            row.addView(TextView(this).apply {
                text = description
                textSize = 10.5f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (5 * dp).toInt()
            content.addView(row, lp)
        }

        section("Workspace", "Projects, desktop and remote connections")
        action("Project IDE", "Browse projects and preview files.", 38)
        action("LXQt desktop", "Open the optional desktop in its own window.", 39)
        action("Connect via SSH", "Open a remote shell connection.", 40)
        action("Connect via RDP", "Open a remote desktop connection.", 41)
        section("Terminal", "Input, selection and screen controls")
        action("Paste", "Paste clipboard text into the terminal.", 1)
        action("Find in terminal", "Search the current terminal buffer.", 13)
        action("Send text…", "Send a block of text to the active session.", 32)
        action("Show keyboard", "Open the Android on-screen keyboard.", 31)
        action("Select all", "Select terminal text for copying.", 23)
        action("Copy visible screen", "Copy the current visible terminal screen.", 34)
        action("Copy all terminal text", "Copy the terminal buffer.", 14)
        action("Share terminal text", "Share terminal output with another app.", 24)
        action("Send Ctrl+C", "Send an interrupt to the active process.", 19)
        action("Clear screen", "Clear the visible terminal screen.", 20)
        action("Scroll to top", "Move to the start of terminal history.", 15)
        action("Scroll to bottom", "Return to the newest terminal output.", 16)
        section("Sessions & app", "Session controls, settings and support")
        action("Hardware keyboard shortcuts", "View available keyboard shortcuts.", 37)
        action("Close all tabs", "Close every terminal session.", 25)
        action("Session info", "Inspect the active session and terminal dimensions.", 21)
        action("Update everything now", "Update installed tools and check for app updates.", 18)
        action("Grant storage access", "Allow access to shared Android storage.", 6)
        action("External devices", "Manage USB and Bluetooth serial devices.", 12)
        action("Copy diagnostics", "Copy device and runtime details.", 35)
        action("Settings", "Open appearance, Linux, agent and device settings.", 36)
        action("About ClydeVibe", "View version and open-source runtime information.", 9)
        scroll.addView(content)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.9f).toInt(),
            (resources.displayMetrics.heightPixels * 0.84f).toInt(),
        )
    }

    /**
     * Dedicated settings hub. Quick terminal actions remain in the overflow menu;
     * persistent preferences and environment/device management live here.
     */
    private fun showSettingsDialog() {
        val settingsHost = FrameLayout(this).apply {
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categories = listOf(
            "Getting started", "Appearance", "Terminal & input", "Linux environment",
            "Developer workspace", "AI context", "AI agents", "Devices", "App & support"
        )
        val categoryPages = linkedMapOf<String, Pair<android.widget.ScrollView, LinearLayout>>()
        categories.forEach { category ->
            val pageContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt())
            }
            val pageScroll = android.widget.ScrollView(this).apply {
                isFillViewport = true
                visibility = if (category == "Getting started") View.VISIBLE else View.GONE
                setBackgroundColor(0xFF0D141D.toInt())
                addView(pageContent)
            }
            categoryPages[category] = pageScroll to pageContent
            settingsHost.addView(pageScroll, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        var content = categoryPages.getValue("Getting started").second
        fun categoryFor(title: String) = when (title) {
            "Getting started" -> "Getting started"
            "Appearance" -> "Appearance"
            "Terminal & input" -> "Terminal & input"
            "Linux environment" -> "Linux environment"
            "Developer workspace" -> "Developer workspace"
            "AI context" -> "AI context"
            "AI agents" -> "AI agents"
            "Devices" -> "Devices"
            "App & support" -> "App & support"
            else -> "App & support"
        }
        fun section(title: String, subtitle: String? = null) {
            content = categoryPages.getValue(categoryFor(title)).second
            val heading = TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((2 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            }
            content.addView(heading)
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(0xFF8293A6.toInt())
                setPadding((2 * dp).toInt(), 0, 0, (7 * dp).toInt())
            })
        }

        fun row(title: String, description: String? = null, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
                tooltipText = description ?: title
                setOnClickListener { action() }
            }
            item.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            if (description != null) item.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        fun toggle(title: String, description: String, checked: Boolean, enabled: Boolean = true, changed: (Boolean) -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isEnabled = enabled
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (enabled) 0xFFE7EEF6.toInt() else 0xFF7A8A9B.toInt())
            })
            labels.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(if (enabled) 0xFF91A1B3.toInt() else 0xFF667789.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            item.addView(Switch(this).apply {
                isChecked = checked
                isEnabled = enabled
                contentDescription = title
                tooltipText = description
                setOnCheckedChangeListener { _, value -> changed(value) }
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        section("Getting started", "Reopen the guided workspace configuration at any time.")
        row("Workspace setup", "Configure your default agent, project directory, model, reusable instructions and update preferences.") {
            showFirstRunSetup()
        }

        section("Appearance", "Tune the terminal display.")
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        }
        val fontInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fontInfo.addView(TextView(this).apply {
            text = "Terminal font size"
            textSize = 14f
            setTextColor(0xFFE7EEF6.toInt())
        })
        val fontValue = TextView(this).apply {
            text = "${termView.fontSizeSp.toInt()} sp"
            textSize = 12f
            setTextColor(0xFF91A1B3.toInt())
        }
        fontInfo.addView(fontValue)
        fontRow.addView(fontInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun fontButton(label: String, delta: Float) = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            minWidth = (36 * dp).toInt()
            minHeight = (34 * dp).toInt()
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            tooltipText = when (label) {
                "−" -> "Decrease terminal font size."
                "+" -> "Increase terminal font size."
                else -> "Reset terminal font size."
            }
            setOnClickListener {
                if (delta == 0f) { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                else changeFont(delta)
                fontValue.text = "${termView.fontSizeSp.toInt()} sp"
            }
        }
        fontRow.addView(fontButton("−", -1f))
        fontRow.addView(fontButton("+", 1f))
        fontRow.addView(fontButton("Reset", 0f))
        val fontLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fontLp.bottomMargin = (7 * dp).toInt()
        content.addView(fontRow, fontLp)

        section("Terminal & input")
        toggle(
            "Show extra keys row",
            if (shouldShowPhoneExtraKeys()) "Keep the on-screen Esc, Ctrl, Alt and navigation keys visible."
            else "Available on phone layouts; tablets and DeX use hardware keys.",
            env.showExtraKeys,
            enabled = shouldShowPhoneExtraKeys(),
        ) {
            env.showExtraKeys = it
            refreshExtraKeys()
        }
        toggle("Vibrate on terminal bell", "Haptic feedback when a terminal bell is received.", env.vibrateOnBell) {
            env.vibrateOnBell = it
        }
        toggle("Keep screen awake", "Prevent the display from sleeping while ClydeVibe is open.", env.keepScreenOn) {
            env.keepScreenOn = it
            applyKeepScreenOn()
        }
        toggle("Keep CPU awake", "Hold a wake lock while terminal sessions are running.", env.keepAwake) {
            env.keepAwake = it
            service?.refreshWakeLock()
        }
        row("Show on-screen keyboard", "Open the Android keyboard for text entry.") { termView.showKeyboard() }
        row("Clear terminal scrollback", "Remove scrollback history for the current session.") {
            current?.emulator?.clearScrollback()
            Toast.makeText(this, "Scrollback cleared", Toast.LENGTH_SHORT).show()
        }
        row("Reset terminal state", "Reset the current terminal screen and modes.") {
            current?.emulator?.reset()
            Toast.makeText(this, "Terminal reset", Toast.LENGTH_SHORT).show()
        }

        section("Linux environment", "Runtime options apply to newly opened sessions.")
        toggle("PRoot seccomp acceleration", "Experimental performance option; applies to new tabs.", env.useSeccomp) {
            env.useSeccomp = it
        }
        row("Grant shared storage access", "Allow the Linux environment to access /sdcard.") { requestStorage() }
        row("Run environment setup again", "Repair or refresh installed Linux tools without deleting your home folder.") {
            termView.sendRaw("clydevibe-setup\r")
            Toast.makeText(this, "Environment setup started in the current terminal", Toast.LENGTH_SHORT).show()
        }
        row("Reset Linux environment…", "Delete the Linux environment, projects and agent sign-ins, then reinstall.") { confirmReset() }

        section("Developer workspace", "Build software, manage source code, and connect AI tooling.")
        row("On-device project testing", "Detect the current project's toolchain, check available build tools, and run its tests or build inside Ubuntu/PRoot.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-test detect; clydevibe-test doctor\r")
        }
        row("Project extensions & plugins", "Create, install, enable, disable and explicitly run local extensions. Review code before enabling.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-plugin list\r")
        }
        row("Open developer tool manager", "Browse and install optional language, editor, database and DevOps tool packs.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-tools list\r")
        }
        row("Project profiles", "Save and apply reusable tool-pack profiles per project without storing credentials.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-profile help\r")
        }
        row("Local and remote LLM setup", "Connect LM Studio or run a local llama.cpp model.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-llm help\r")
        }
        row("MCP servers and agent skills", "Configure MCP tools and create reusable project skills.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-mcp list; clydevibe-skill list\r")
        }
        row("Git and GitHub", "Open a shell with Git and GitHub CLI status.") {
            openSession(SessionKind.SHELL, initCommand = "git --version; gh auth status\r")
        }
        val activeProjectPath = agentProfiles.active()?.projectPath
        row("Git checkpoints & recovery", "Save a reversible snapshot before agent edits, inspect diffs and restore a checkpoint.") {
            val cd = activeProjectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = cd + "clydevibe-git status\r")
        }
        row("Cloud connections & storage", "Guided provider setup, connection checks, project backup and restore.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-cloud wizard\r")
        }

        section("AI context", "Reduce prompt usage by summarizing older conversation history.")
        row("Compact active agent chat", "Send /compact to the current OpenCode, Codex or Claude Code session. This asks the agent to summarize older context and continue with a smaller history.") {
            when (current?.kind) {
                SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE -> {
                    termView.sendRaw("/compact\r")
                    Toast.makeText(this, "Context compaction requested", Toast.LENGTH_SHORT).show()
                }
                else -> Toast.makeText(this, "Open an OpenCode, Codex or Claude Code chat first.", Toast.LENGTH_LONG).show()
            }
        }

        section("AI agents", "Profiles and instructions are saved on this device and survive app and Linux environment updates.")
        row("Agent profiles & instructions", "Create named OpenCode, Codex, Claude Code or shell profiles with a project folder, model and reusable AGENTS.md instructions.") {
            showAgentProfilesDialog()
        }

        section("AI agents", "Choose which terminal session opens by default.")
        row("Default agent: ${runCatching { SessionKind.valueOf(env.defaultSessionKind).label }.getOrDefault("OpenCode")}", "OpenCode is recommended; Codex, Claude Code and Shell remain available.") {
            val choices = arrayOf("OpenCode", "Codex", "Claude Code", "Shell")
            val kinds = arrayOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.SHELL)
            val selected = kinds.indexOfFirst { it.name == env.defaultSessionKind }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Default session")
                .setSingleChoiceItems(choices, selected) { dialog, which ->
                    env.defaultSessionKind = kinds[which].name
                    dialog.dismiss()
                    showSettingsDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        toggle("Automatic updates", "Check for ClydeVibe and Linux agent updates automatically.", env.autoUpdate) {
            env.autoUpdate = it
        }
        row("Update everything now", "Update Ubuntu packages, OpenCode, Codex and Claude Code when newer versions are available, and check for a ClydeVibe update.") { updateEverything() }

        section("Devices", "Connect external serial hardware and manage Android device settings.")
        row("USB / Bluetooth external devices", "Connect USB serial, Bluetooth SPP or BLE UART adapters.") { showExternalDevices() }
        row("Bluetooth & keyboard settings", "Open Android's Bluetooth and wireless settings.") { openDeviceSettings() }
        row("Android developer settings", "Open the system developer options page.") { openAdbSettings() }

        section("App & support")
        row("Session information", "Inspect the active session and terminal dimensions.") { showSessionInfo() }
        row("Copy diagnostics", "Copy device and runtime details without terminal output or project files.") { copyDiagnostics() }
        row("About ClydeVibe", "Version and open-source runtime information.") { showAbout() }
        val settingsShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categoryRail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt())
            setBackgroundColor(0xFF101923.toInt())
        }
        val categoryTabs = linkedMapOf<String, TextView>()
        var selectedCategory = "Getting started"
        fun selectCategory(category: String) {
            selectedCategory = category
            categories.forEach { name ->
                categoryPages.getValue(name).first.visibility = if (name == category) View.VISIBLE else View.GONE
                categoryTabs[name]?.apply {
                    setTextColor(if (name == category) 0xFF83CFFF.toInt() else 0xFF91A1B3.toInt())
                    setBackgroundColor(if (name == category) 0xFF1B2A38.toInt() else android.graphics.Color.TRANSPARENT)
                }
            }
        }
        categories.forEach { category ->
            val tab = TextView(this).apply {
                text = category
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFF91A1B3.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * dp).toInt(), 0, (5 * dp).toInt(), 0)
                minHeight = (39 * dp).toInt()
                isClickable = true
                isFocusable = true
                tooltipText = category
                setOnClickListener { selectCategory(category) }
            }
            categoryTabs[category] = tab
            categoryRail.addView(tab, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (2 * dp).toInt() })
        }
        settingsShell.addView(categoryRail, LinearLayout.LayoutParams(
            (154 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT
        ))
        settingsShell.addView(View(this).apply {
            setBackgroundColor(0xFF263442.toInt())
        }, LinearLayout.LayoutParams((1 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        settingsShell.addView(settingsHost, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
        ))
        selectCategory(selectedCategory)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(settingsShell)
            .setNegativeButton("Done", null)
            .create()
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.96f).toInt(),
            (resources.displayMetrics.heightPixels * 0.92f).toInt(),
        )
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

    private fun showVibeCodingCommandCenter() {
        val session = current?.takeIf(::isAgentSession)
            ?: service?.sessions?.lastOrNull(::isAgentSession)
        if (session == null) {
            AlertDialog.Builder(this)
                .setTitle("Vibe coding")
                .setMessage("Start an AI session to send it a project prompt.")
                .setPositiveButton("Open OpenCode") { _, _ -> openSession(SessionKind.OPENCODE) }
                .setNeutralButton("Open Codex") { _, _ -> openSession(SessionKind.CODEX) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (session !== current) {
            current = session
            attachCurrent()
        }
        val templates = listOf(
            "Plan a feature" to "Act as my senior software engineer. Inspect the current project and understand its architecture before proposing anything. Do not edit files yet. Give me a concise implementation plan, files likely to change, risks, and tests to run. Ask only essential clarifying questions.\n\nFeature request: ",
            "Implement a feature" to "Implement the following request in the current project. First inspect the existing code and conventions, then make the smallest coherent change. Add or update regression tests, run relevant checks, fix failures, and summarize changed files and results. Preserve existing behavior unless the request requires changing it. Do not delete user data or perform destructive Git operations.\n\nRequest: ",
            "Debug a problem" to "Debug the following problem in the current project. Inspect the relevant code and reproduce the failure where possible. Identify the root cause before changing code, implement a focused fix, add a regression test, run relevant checks, and explain the result. Do not hide errors or replace a real fix with a workaround.\n\nProblem and reproduction: ",
            "Review code changes" to "Review the current project's uncommitted changes and recent diff as a senior engineer. Do not modify files. Prioritize concrete correctness bugs, regressions, security issues, data loss risks, and missing tests. Report findings first with file and line references; if there are no findings, say so and list remaining test gaps.",
            "Add regression tests" to "Inspect the project's test framework and existing coverage. Identify the most important untested behavior related to the current work, add focused regression tests, run them, and fix any failures. Avoid unrelated refactoring.",
            "Explain this project" to "Explore this repository and explain how the application is structured, its important execution paths, key modules, build and test commands, and where a developer should make common changes. Keep it concise and cite actual file paths."
        )
        AlertDialog.Builder(this)
            .setTitle("Vibe coding")
            .setItems(templates.map { it.first }.toTypedArray()) { _, which ->
                showVibePromptEditor(templates[which].first, templates[which].second)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVibePromptEditor(title: String, template: String) {
        val target = current?.takeIf(::isAgentSession)
        val prompt = EditText(this).apply {
            setText(template)
            setSelection(text.length)
            hint = "Describe what you want the agent to do"
            minLines = 6
            maxLines = 14
            gravity = Gravity.TOP
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
            addView(TextView(this@MainActivity).apply {
                text = "Review the prompt, add your details, then send it to the active AI agent session."
                textSize = 12f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, 0, 0, (8 * dp).toInt())
            })
            addView(prompt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send to agent") { _, _ ->
                val text = prompt.text.toString().trim()
                if (text.isBlank() || target == null || !target.isRunning) {
                    Toast.makeText(this, "The agent session is no longer available. Open the command center again.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (current !== target) {
                    current = target
                    attachCurrent()
                }
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe AI task", text))
                termView.pasteFromClipboard()
                termView.sendRaw("\r")
                Toast.makeText(this, "Prompt sent to ${target.kind.label}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun isAgentSession(session: TerminalSession): Boolean =
        session.isRunning && (session.kind == SessionKind.OPENCODE || session.kind == SessionKind.CODEX || session.kind == SessionKind.CLAUDE)

    private fun showSendTextDialog() {
        val input = EditText(this).apply {
            hint = "Text to send"
            isSingleLine = false
            minLines = 2
        }
        val padding = (16 * dp).toInt()
        input.setPadding(padding, padding / 2, padding, padding / 2)
        AlertDialog.Builder(this)
            .setTitle("Send text to terminal")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setPositiveButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text)
            }
            .setNeutralButton("Send + Enter") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setNeutralButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text + "\r")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun findInTerminal(query: String, forward: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (!termView.findInTerminal(q, forward)) {
            Toast.makeText(this, "No match found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun changeFont(delta: Float) {
        termView.fontSizeSp = termView.fontSizeSp + delta
        env.fontSizeSp = termView.fontSizeSp
    }

    private fun applyKeepScreenOn() {
        termView.keepScreenOn = env.keepScreenOn
        if (env.keepScreenOn) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateEverything() {
        if (env.isInstalled()) {
            openSession(SessionKind.SHELL, makeCurrent = true, initCommand = "clydevibe-update\r")
            env.lastEnvironmentUpdateMs = System.currentTimeMillis()
            Toast.makeText(this, "Updating Ubuntu packages and newer coding-agent versions…", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Linux update skipped; checking ClydeVibe for an app update.", Toast.LENGTH_LONG).show()
        }
        checkAppUpdate(manual = true)
    }

    private fun maybeCheckAppUpdate() {
        // Run a lightweight background check on every fresh app launch.
        // AppUpdateManager performs network work off the UI thread and only
        // prompts when a newer public GitHub release with an APK is available.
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
                    if (manual) Toast.makeText(this, "ClydeVibe is already up to date", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val parts = result.split("|", limit = 2)
                val apkUrl = parts.getOrNull(1)
                AlertDialog.Builder(this)
                    .setTitle("ClydeVibe ${parts[0]} is available")
                    .setMessage(if (apkUrl == null || apkUrl == "no-apk") "An update is available, but no APK asset was published." else "Download and install the latest ClydeVibe APK?")
                    .setPositiveButton(if (apkUrl == null || apkUrl == "no-apk") "OK" else "Download") { _, _ ->
                        if (apkUrl != null && apkUrl != "no-apk") {
                            val permissionIntent = AppUpdateManager.installPermissionIntent(this)
                            if (permissionIntent != null) {
                                pendingAppUpdateUrl = apkUrl
                                try {
                                    startActivityForResult(permissionIntent, REQUEST_APP_INSTALL_PERMISSION)
                                } catch (e: Exception) {
                                    pendingAppUpdateUrl = null
                                    Toast.makeText(this, "Could not open install permission: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            } else downloadAppUpdate(apkUrl)
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    private fun downloadAppUpdate(apkUrl: String) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
        }
        val message = TextView(this).apply { text = "Downloading the ClydeVibe APK…" }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1000
        }
        content.addView(message)
        content.addView(progress)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Updating ClydeVibe")
            .setView(content)
            .setCancelable(false)
            .create()
        dialog.show()
        AppUpdateManager.downloadAndInstall(this, apkUrl, { stage, fraction ->
            runOnUiThread {
                if (fraction < 0f) {
                    progress.isIndeterminate = true
                    message.text = stage
                } else {
                    progress.isIndeterminate = false
                    progress.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                    message.text = if (fraction >= 1f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                }
            }
        }) { error ->
            runOnUiThread {
                dialog.dismiss()
                if (error != null) Toast.makeText(this, "ClydeVibe download failed: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun showAgentProfilesDialog() {
        val profiles = agentProfiles.all()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        if (profiles.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "No saved agent profiles yet. Create one to remember your agent, project folder, model and project instructions."
                textSize = 13f
                setTextColor(0xFFB8C6D6.toInt())
                setPadding(0, 0, 0, (12 * dp).toInt())
            })
        }
        profiles.forEach { profile ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 12f)
            }
            item.addView(TextView(this).apply {
                text = profile.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFE7EEF6.toInt())
            })
            item.addView(TextView(this).apply {
                text = "${profile.agent}  ·  ${profile.projectPath}" + if (profile.model.isBlank()) "" else "  ·  ${profile.model}"
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, (5 * dp).toInt())
            })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun action(label: String, callback: () -> Unit) {
                actions.addView(Button(this@MainActivity).apply {
                    text = label
                    setOnClickListener { callback() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            action("Launch") {
                agentProfiles.activeId = profile.id
                val kind = runCatching { SessionKind.valueOf(profile.agent) }.getOrDefault(SessionKind.OPENCODE)
                openSession(kind, initCommand = profileLaunchCommand(profile))
                gitSidebar.refreshStatus()
                Toast.makeText(this, "Launching ${profile.name}", Toast.LENGTH_SHORT).show()
            }
            action("Edit") { showAgentProfileEditor(profile) }
            action("Delete") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete ${profile.name}?")
                    .setMessage("This removes the saved profile from ClydeVibe. It does not delete the project or its AGENTS.md file.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        agentProfiles.delete(profile.id)
                        showAgentProfilesDialog()
                    }.show()
            }
            item.addView(actions)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (8 * dp).toInt()
            panel.addView(item, lp)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this)
            .setTitle("Agent profiles")
            .setView(scroll)
            .setNeutralButton("New profile") { _, _ -> showAgentProfileEditor(null) }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showAgentProfileEditor(existing: AgentProfile?) {
        val pad = (12 * dp).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun field(hintText: String, value: String, multiline: Boolean = false): EditText {
            val edit = EditText(this).apply {
                hint = hintText
                setText(value)
                textSize = 14f
                if (multiline) {
                    minLines = 4
                    maxLines = 10
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                } else {
                    setSingleLine(true)
            }
            }
            form.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return edit
        }
        val name = field("Profile name", existing?.name.orEmpty())
        val agent = field("Agent: OPENCODE, CODEX, CLAUDE or SHELL", existing?.agent ?: "OPENCODE")
        val project = field("Absolute project folder (e.g. /root/projects/app)", existing?.projectPath ?: "/root")
        val model = field("Model (optional)", existing?.model.orEmpty())
        val instructions = field("Persistent project instructions", existing?.instructions.orEmpty(), true)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create agent profile" else "Edit agent profile")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val profileName = name.text.toString().trim()
                val agentName = agent.text.toString().trim().uppercase()
                val projectPath = project.text.toString().trim()
                if (profileName.isBlank() || agentName !in setOf("OPENCODE", "CODEX", "CLAUDE", "SHELL") ||
                    !projectPath.startsWith("/") || projectPath.contains("\n") || projectPath.contains("\r")) {
                    Toast.makeText(this, "Enter a name, a supported agent and an absolute project path.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val profile = AgentProfile(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = profileName,
                    agent = agentName,
                    projectPath = projectPath,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                Toast.makeText(this, "Profile saved on this device", Toast.LENGTH_SHORT).show()
                showAgentProfilesDialog()
            }
            .show()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Applies a profile's instruction block without deleting user-authored AGENTS.md content. */
    private fun profileLaunchCommand(profile: AgentProfile): String {
        val begin = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->"
        val end = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->"
        val commands = ArrayList<String>()
        commands += "cd ${shellQuote(profile.projectPath)} || { echo 'Project folder is unavailable'; exec bash -l; }"
        commands += "mkdir -p .clydevibe"
        commands += "printf %s ${shellQuote(profile.instructions)} > .clydevibe/AGENT_INSTRUCTIONS.md"
        commands += "if [ -f AGENTS.md ]; then sed '/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->$/,/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->$/d' AGENTS.md > .clydevibe/AGENTS.md.tmp && mv .clydevibe/AGENTS.md.tmp AGENTS.md; else : > AGENTS.md; fi"
        if (profile.instructions.isNotBlank()) {
            commands += "printf '\\n$begin\\n' >> AGENTS.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> AGENTS.md"
            commands += "printf '\\n$end\\n' >> AGENTS.md"
        }
        // Claude Code reads CLAUDE.md; keep its generated block separate from user-authored text.
        val claudeBegin = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_BEGIN -->"
        val claudeEnd = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_END -->"
        commands += "if [ -f CLAUDE.md ]; then sed '/^$claudeBegin$/,/^$claudeEnd$/d' CLAUDE.md > .clydevibe/CLAUDE.md.tmp && mv .clydevibe/CLAUDE.md.tmp CLAUDE.md; else : > CLAUDE.md; fi"
        if (profile.agent == "CLAUDE" && profile.instructions.isNotBlank()) {
            commands += "printf '\\n$claudeBegin\\n' >> CLAUDE.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> CLAUDE.md"
            commands += "printf '\\n$claudeEnd\\n' >> CLAUDE.md"
        }
        val agentCommand = when (profile.agent) {
            "CODEX" -> "codex"
            "CLAUDE" -> "claude"
            "SHELL" -> "bash -l"
            else -> "opencode"
        }
        val args = if (profile.model.isBlank() || profile.agent == "SHELL") "" else " --model ${shellQuote(profile.model)}"
        commands += "exec $agentCommand$args"
        return commands.joinToString("; ") + "\r"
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
            .setMessage("${manager.status()}\n\nBluetooth supports paired SPP plus BLE UART adapters. USB serial support uses chipset drivers for FTDI, CP210x, CH34x, PL2303, CDC-ACM, and others. After connecting, use `clydevibe-device` in OpenCode or a shell.")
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
            val settingsIntents = listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
            var opened = false
            for (settingsIntent in settingsIntents) {
                try {
                    startActivity(settingsIntent)
                    opened = true
                    break
                } catch (_: Exception) {
                    // OEM builds may omit either settings screen; try the next supported action.
                }
            }
            if (!opened) {
                Toast.makeText(this, "This device does not provide the storage-permission settings screen.", Toast.LENGTH_LONG).show()
                return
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
                    "Runs Ubuntu Linux in an unprivileged proot container inside this app, with Node.js, " +
                    "Codex CLI, Claude Code and OpenCode installed on first launch.\n\n" +
                    "proot is GPL-2.0-or-later; see NOTICE in the source.",
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareTerminalText() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            emu.getText(0, 0, (emu.totalLines() - 1).coerceAtLeast(0), (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Nothing to share", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { startActivity(Intent.createChooser(intent, "Share terminal text")) }
        catch (_: Exception) { Toast.makeText(this, "No app can share text", Toast.LENGTH_SHORT).show() }
    }

    private fun copyVisibleScreen() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            val start = (emu.totalLines() - emu.rows).coerceAtLeast(0)
            val end = (emu.totalLines() - 1).coerceAtLeast(start)
            emu.getText(start, 0, end, (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isNotEmpty()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("terminal-screen", text))
        }
    }

    private fun confirmCloseAllTabs() {
        val svc = service ?: return
        if (svc.sessions.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Close all tabs?")
            .setMessage("This will stop all running sessions.")
            .setPositiveButton("Close all") { _, _ ->
                suppressAutoOpen = true
                svc.sessions.toList().forEach { svc.closeSession(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Copies a privacy-safe support report. It deliberately excludes terminal output,
     * commands, environment variables, and Linux-home contents.
     */
    private fun copyDiagnostics() {
        val sessions = service?.sessions.orEmpty()
        val active = sessions.count { it.isRunning }
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val abi = try { env.arch } catch (_: Exception) { Build.SUPPORTED_ABIS.joinToString() }
        val terminalSize = current?.let { session ->
            synchronized(session.emulator.lock) { "${session.emulator.cols}x${session.emulator.rows}" }
        } ?: "none"
        val report = buildString {
            appendLine("ClydeVibe diagnostics")
            appendLine("App version: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI: $abi")
            appendLine("Sessions: ${sessions.size} total, $active running")
            appendLine("Current terminal size: $terminalSize")
            appendLine("Current session kind: ${current?.kind?.name ?: "none"}")
            appendLine("External devices: ${service?.externalDevices?.status() ?: "unavailable"}")
            appendLine("Keep CPU awake: ${env.keepAwake}")
            appendLine("Keep screen on: ${env.keepScreenOn}")
            appendLine()
            appendLine("Privacy: this report contains device/app state only; no terminal text, commands, tokens, or credentials.")
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe diagnostics", report))
        Toast.makeText(this, "Privacy-safe diagnostics copied", Toast.LENGTH_SHORT).show()
    }

    private fun showSessionInfo() {
        val s = current
        val svc = service
        val msg = if (s == null || svc == null) {
            "No active session."
        } else {
            val details = synchronized(s.emulator.lock) {
                val emu = s.emulator
                "Size: ${emu.cols}x${emu.rows}\nHistory lines: ${emu.historySize()}\nMouse mode: ${emu.mouseMode}\nAlt screen: ${emu.altScreen}"
            }
            "Tab: ${s.title}\nKind: ${s.kind.label}\nRunning: ${s.isRunning}\nExit code: ${s.exitCode ?: "-"}\n$details\nFont size: ${"%.1f".format(env.fontSizeSp)}sp\n${svc.externalDevices?.status() ?: "Device bridge unavailable"}"
        }
        AlertDialog.Builder(this)
            .setTitle("Session info")
            .setMessage(msg)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("session-info", msg))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // =========================================================================================
    // TerminalSession.Listener
    // =========================================================================================

    override fun onSessionChanged(s: TerminalSession) {
        if (s === current) {
            termView.onSessionChanged()
            updateStatusBar()
        }
    }

    override fun onSessionTitle(s: TerminalSession) = refreshTabs()

    override fun onSessionBell(s: TerminalSession) {
        if (s === current && env.vibrateOnBell) termView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    override fun onSessionClipboard(s: TerminalSession, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    override fun onSessionOpenUrl(s: TerminalSession, url: String) = confirmOpenUrl(url)

    override fun onSessionFinished(s: TerminalSession, exitCode: Int) {
        finishGitOperation(s, exitCode)
        val svc = service
        if (s === current) Toast.makeText(this, "${s.title} exited ($exitCode)", Toast.LENGTH_SHORT).show()
        if (s === current) {
            current = svc?.sessions?.lastOrNull { !it.userClosed }
            if (current != null) attachCurrent()
            // Do not automatically respawn a session that exited. In particular, a PRoot
            // startup error can exit immediately; retrying here creates a rapid restart loop
            // that can make the app appear to crash. Keep the terminal visible for inspection
            // and let the user explicitly open a new session.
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
}}tool")"
              else
                printf 'MISSING\t%s\n' "${'
        if (!::statusDot.isInitialized) return
        val session = current
        val running = session?.isRunning == true
        statusDot.setTextColor(when {
            session == null -> 0xFF64748B.toInt()
            running -> 0xFF55D6A7.toInt()
            else -> 0xFFE3B45B.toInt()
        })
        statusLabel.text = when {
            session == null -> "NO SESSION"
            else -> "${session.kind.label.uppercase()}  ·  ${session.title.uppercase()}"
        }
        statusLabel.setTextColor(if (running) 0xFFB8C6D6.toInt() else 0xFFE3B45B.toInt())
        statusGrid.text = session?.let { "${it.emulator.cols} × ${it.emulator.rows}" } ?: "— × —"
    }

    private fun roundedSurface(color: Int, radiusDp: Float, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * dp
            if (stroke != null) setStroke((1 * dp).toInt(), stroke)
        }

    private fun barButton(label: String, onClick: (View) -> Unit) = TextView(this).apply {
        text = label
        textSize = 21f
        typeface = Typeface.DEFAULT
        setTextColor(0xFFB8C4D2.toInt())
        gravity = Gravity.CENTER
        minWidth = (38 * dp).toInt()
        minHeight = (40 * dp).toInt()
        background = roundedSurface(0xFF1A222D.toInt(), 11f)
        tooltipText = when (label) {
            "‹" -> "Switch to the previous session tab."
            "›" -> "Switch to the next session tab."
            "✦" -> "Open the AI coding command center."
            "+" -> "Create a shell, OpenCode, Codex, or Claude Code session."
            "⋮" -> "Open ClydeVibe menu and settings."
            else -> label
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (40 * dp).toInt())
        lp.setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0)
        layoutParams = lp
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
                        overlayStage.text = if (fraction < 0f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                        if (fraction < 0f) overlayBar.isIndeterminate = true
                        else {
                            overlayBar.isIndeterminate = false
                            overlayBar.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                        }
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

    private fun runGitOperation(action: String, commitMessage: String? = null) {
        if (!env.isInstalled()) {
            gitSidebar.showStatusMessage("Linux environment is not installed")
            return
        }
        val svc = service ?: run {
            gitSidebar.showStatusMessage("Terminal service is unavailable")
            return
        }
        if (pendingGitOperation?.session?.isRunning == true) {
            Toast.makeText(this, "A Git operation is already running", Toast.LENGTH_SHORT).show()
            return
        }

        val projectPath = agentProfiles.active()?.projectPath?.takeIf { it.isNotBlank() } ?: "/root"
        val outputFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.out")
        val exitFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.exit")
        outputFile.parentFile?.mkdirs()
        outputFile.delete()
        exitFile.delete()

        val target = when (action) {
            "commit" -> {
                val message = commitMessage?.trim().orEmpty()
                if (message.isBlank()) {
                    gitSidebar.showStatusMessage("Enter a commit message first")
                    return
                }
                "git -C ${shellQuote(projectPath)} add -A && git -C ${shellQuote(projectPath)} commit -m ${shellQuote(message)}"
            }
            "push" -> "git -C ${shellQuote(projectPath)} push"
            "pull" -> "git -C ${shellQuote(projectPath)} pull --ff-only"
            "repos" -> "gh auth status >/dev/null 2>&1 && gh repo list --limit 100 --json nameWithOwner --jq '.[].nameWithOwner'"
            "clone" -> {
                val repository = commitMessage?.trim().orEmpty()
                if (!repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
                    gitSidebar.showStatusMessage("Select a valid owner/repository")
                    return
                }
                val projectsRoot = if (projectPath.endsWith("/projects")) projectPath else "/root/projects"
                val destination = "$projectsRoot/${repository.substringAfter('/')}"
                "mkdir -p ${shellQuote(projectsRoot)} && test ! -e ${shellQuote(destination)} && gh repo clone ${shellQuote(repository)} ${shellQuote(destination)} && echo CLYDEVIBE_CLONED_PATH=${shellQuote(destination)}"
            }
            else -> "mkdir -p ${shellQuote(projectPath)} && git -C ${shellQuote(projectPath)} status --short --branch"
        }
        val guestOutput = "/root/.clydevibe/git-operation.out"
        val guestExit = "/root/.clydevibe/git-operation.exit"
        val script = "mkdir -p /root/.clydevibe; ( $target ) > ${shellQuote(guestOutput)} 2>&1; result=\$?; printf '%s' \"\$result\" > ${shellQuote(guestExit)}; exit"

        val session = svc.createSession(SessionKind.SHELL, termView.gridCols, termView.gridRows)
        if (session == null) {
            gitSidebar.showStatusMessage("Could not start Git operation")
            return
        }
        session.userClosed = true
        pendingGitOperation = GitOperation(session, action, outputFile, exitFile)
        gitSidebar.showStatusMessage(when (action) {
            "commit" -> "Creating commit…"
            "push" -> "Pushing to remote…"
            "pull" -> "Pulling latest changes…"
            "repos" -> "Loading GitHub repositories…"
            "clone" -> "Cloning repository…"
            else -> "Refreshing Git status…"
        })
        refreshTabs()
        termView.postDelayed({
            if (session.isRunning) session.write(script + "\r")
        }, 750)
    }

    private fun finishGitOperation(session: TerminalSession, exitCode: Int) {
        val operation = pendingGitOperation?.takeIf { it.session === session } ?: return
        pendingGitOperation = null
        val output = runCatching { operation.outputFile.takeIf { it.isFile }?.readText()?.trim().orEmpty() }
            .getOrDefault("")
        val commandExit = runCatching { operation.exitFile.readText().trim().toInt() }.getOrDefault(exitCode)

        if (operation.action == "repos") {
            if (commandExit == 0) {
                gitSidebar.showRepositories(output.lines().map { it.trim() }.filter { it.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) })
            } else {
                gitSidebar.showStatusMessage("GitHub is not connected. Choose Connect GitHub, finish gh auth login, then refresh.")
            }
            return
        }

        if (operation.action == "status") {
            if (commandExit == 0) {
                val lines = output.lines()
                val branch = lines.firstOrNull()?.removePrefix("## ")?.substringBefore("...")?.ifBlank { "detached HEAD" }
                    ?: "no branch"
                val changes = lines.drop(1).filter { it.length >= 2 }
                val staged = changes.count { it[0] != ' ' && it[0] != '?' }
                val modified = changes.count { it[1] != ' ' || it.startsWith("??") }
                gitSidebar.updateStatus(branch, modified, staged)
            } else {
                gitSidebar.showStatusMessage(output.ifBlank { "Not a Git repository" }.take(180))
            }
            return
        }

        if (commandExit == 0) {
            Toast.makeText(this, when (operation.action) {
                "commit" -> "Git commit created"
                "clone" -> "Repository cloned; opening project"
                "pull" -> "Git pull completed"
                else -> "Git push completed"
            }, Toast.LENGTH_SHORT).show()
            if (operation.action == "commit") gitSidebar.setCommitText("")
            if (operation.action == "clone") {
                val clonedPath = Regex("CLYDEVIBE_CLONED_PATH=([^\\r\\n]+)").find(output)?.groupValues?.get(1)?.trim()
                if (!clonedPath.isNullOrBlank()) {
                    val currentProfile = agentProfiles.active()
                    val updatedProfile = if (currentProfile != null) currentProfile.copy(projectPath = clonedPath)
                        else AgentProfile(name = clonedPath.substringAfterLast('/'), projectPath = clonedPath)
                    agentProfiles.save(updatedProfile)
                    agentProfiles.activeId = updatedProfile.id
                    openProjectIde()
                }
            }
        } else {
            Toast.makeText(this, "Git ${operation.action} failed: ${output.take(160)}", Toast.LENGTH_LONG).show()
        }
        runGitOperation("status")
    }

    private var firstRunWizardShowing = false

    private fun maybeStartFirstSession() {
        val svc = service ?: return
        if (!env.isInstalled() || installing) return
        // Show onboarding after Ubuntu provisioning on the first app launch.
        // setupDone() is already true by this point for a fresh install, so it must
        // not be used to suppress the first-run workspace wizard.
        if (!env.firstRunComplete) {
            showFirstRunSetup()
            return
        }
        val defaultKind = runCatching { SessionKind.valueOf(env.defaultSessionKind) }.getOrDefault(SessionKind.OPENCODE)
        if (svc.sessions.isEmpty()) {
            val savedProfile = if (pendingKind == null) agentProfiles.active() else null
            if (savedProfile != null) {
                val profileKind = runCatching { SessionKind.valueOf(savedProfile.agent) }.getOrDefault(defaultKind)
                openSession(profileKind, initCommand = profileLaunchCommand(savedProfile))
            } else {
                openSession(pendingKind ?: defaultKind)
            }
            pendingKind = null
        } else {
            pendingKind?.let { openSession(it); pendingKind = null }
        }
        maybeStartAutomaticEnvironmentUpdate()
        gitSidebar.refreshStatus()
    }

    /** First-launch configuration is completed before the first agent session is launched. */
    private fun showFirstRunSetup() {
        if (firstRunWizardShowing || isFinishing) return
        firstRunWizardShowing = true
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        fun field(label: String, value: String, hint: String, multiline: Boolean = false): EditText {
            panel.addView(TextView(this).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF9BCFF0.toInt())
                setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            })
            return EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 14f
                setSingleLine(!multiline)
                if (multiline) {
                    minLines = 3
                    maxLines = 5
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 9f)
                setTextColor(0xFFE7EEF6.toInt())
            }.also { panel.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        }

        panel.addView(TextView(this).apply {
            text = "Configure your development workspace before opening the terminal. You can change these choices later in Settings."
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
        })
        val profileName = field("PROFILE NAME", "My workspace", "e.g. Android projects")
        val projectPath = field("PROJECT DIRECTORY", "/root/projects", "Absolute Linux path")
        panel.addView(TextView(this).apply {
            text = "DEFAULT CODING AGENT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val agent = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("OpenCode 2 (recommended)", "Codex CLI", "Claude Code CLI", "Shell only"))
            setSelection(0)
        }
        panel.addView(agent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val model = field("MODEL (OPTIONAL)", "", "Leave blank to use the agent default")
        val instructions = field("PROJECT INSTRUCTIONS (OPTIONAL)", "", "Shared instructions for this profile", multiline = true)
        val autoUpdates = android.widget.CheckBox(this).apply {
            text = "Automatically check for app and Linux tool updates"
            isChecked = env.autoUpdate
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
            setPadding(0, (10 * dp).toInt(), 0, 0)
        }
        panel.addView(autoUpdates)

        panel.addView(TextView(this).apply {
            text = "GITHUB ACCOUNT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val connectGitHub = CheckBox(this).apply {
            text = "Sign in to GitHub during setup"
            isChecked = true
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
        }
        panel.addView(connectGitHub)
        panel.addView(TextView(this).apply {
            text = "GitHub sign-in lets you browse your repositories, clone projects and pull changes. The secure GitHub CLI browser/device login opens after you save this setup. You can skip this and connect later from the Git section."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
        })

        panel.addView(TextView(this).apply {
            text = "Cloud storage and provider sign-in are optional and can be connected later from Settings → Cloud connections & storage. Your projects and agent profiles remain on this device."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (8 * dp).toInt(), 0, (6 * dp).toInt())
        })
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(panel)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Welcome to ClydeVibe")
            .setView(scroll)
            .setCancelable(false)
            .setNegativeButton("Configure later") { _, _ ->
                Toast.makeText(this, "Workspace setup will appear again next time you open ClydeVibe.", Toast.LENGTH_LONG).show()
            }
            .setPositiveButton("Save and launch", null)
            .create()
        dialog.setOnDismissListener { firstRunWizardShowing = false }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = profileName.text.toString().trim().ifBlank { "My workspace" }
                val pathValue = projectPath.text.toString().trim()
                if (!pathValue.startsWith("/") || pathValue.contains("\n") || pathValue.contains("\r")) {
                    projectPath.error = "Enter an absolute Linux path, such as /root/projects"
                    return@setOnClickListener
                }
                val kind = when (agent.selectedItemPosition) {
                    1 -> SessionKind.CODEX
                    2 -> SessionKind.CLAUDE
                    3 -> SessionKind.SHELL
                    else -> SessionKind.OPENCODE
                }
                env.defaultSessionKind = kind.name
                env.autoUpdate = autoUpdates.isChecked
                val profile = AgentProfile(
                    name = name,
                    agent = kind.name,
                    projectPath = pathValue,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString().trim(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                env.firstRunComplete = true
                val shouldConnectGitHub = connectGitHub.isChecked
                dialog.dismiss()
                Toast.makeText(this, "Workspace configuration saved", Toast.LENGTH_SHORT).show()
                if (shouldConnectGitHub) {
                    // GitHub CLI stores credentials in the Ubuntu user environment;
                    // interactive browser/device login avoids collecting a token in the app.
                    openSession(SessionKind.SHELL, initCommand = "gh auth login --hostname github.com --git-protocol https\r")
                } else {
                    maybeStartFirstSession()
                }
            }
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt(),
        )
    }

    private fun maybeStartAutomaticEnvironmentUpdate() {
        if (!env.autoUpdate || !env.isInstalled() || !env.setupDone()) return
        val day = 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - env.lastEnvironmentUpdateMs < day) return
        // Only run when an agent session is active (not during setup-only shell use).
        val svc = service ?: return
        if (svc.sessions.none { it.kind != SessionKind.SHELL && !it.userClosed }) return
        env.lastEnvironmentUpdateMs = System.currentTimeMillis()
        // Run quietly in a background shell tab without stealing focus.
        openSession(SessionKind.SHELL, makeCurrent = false, initCommand = "clydevibe-update; exit\r")
        Toast.makeText(this, "Updating packages in background…", Toast.LENGTH_SHORT).show()
    }

    // =========================================================================================
    // Sessions & tabs
    // =========================================================================================

    private fun openSession(kind: SessionKind, makeCurrent: Boolean = true, initCommand: String? = null) {
        val svc = service ?: run { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (!env.isInstalled()) { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (makeCurrent) suppressAutoOpen = false
        val s = svc.createSession(kind, termView.gridCols, termView.gridRows)
        if (s == null) {
            Toast.makeText(this, "Could not start a session", Toast.LENGTH_LONG).show()
            return
        }
        if (initCommand != null) {
            // Background/one-shot commands should not leave an empty tab behind on exit.
            s.userClosed = true
            termView.postDelayed({
                if (s.isRunning) s.write(initCommand)
            }, 750)
        }
        if (makeCurrent || current == null || current?.isRunning != true) {
            current = s
            attachCurrent()
        } else {
            refreshTabs()
        }
    }

    private fun attachCurrent() {
        termView.session = current
        updateStatusBar()
        refreshTabs()
        termView.requestFocus()
        val physicalKeyboard = resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS
        if (physicalKeyboard) termView.hideKeyboard()
    }

    private fun switchAdjacentTab(delta: Int) {
        val list = service?.sessions?.filterNot { it.userClosed } ?: return
        if (list.isEmpty()) return
        val idx = list.indexOf(current).let { if (it < 0) 0 else it }
        val size = list.size
        val next = ((idx + delta) % size + size) % size
        current = list[next]
        attachCurrent()
    }

    private fun refreshTabs() {
        updateStatusBar()
        val svc = service
        tabsRow.removeAllViews()
        val list = svc?.sessions?.filterNot { it.userClosed } ?: return
        for ((i, s) in list.withIndex()) {
            val tab = TextView(this).apply {
                val prefix = when (s.kind) {
                    SessionKind.OPENCODE -> "OC"
                    SessionKind.CODEX -> "CX"
                    SessionKind.CLAUDE -> "CL"
                    SessionKind.SHELL -> "SH"
                }
                val active = s === current
                val dot = if (s.isRunning) "●" else "○"
                val suffix = if (s.isRunning) "" else " · exited"
                text = "$dot  ${i + 1} $prefix  ${s.title}$suffix"
                maxEms = 18
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 12.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(
                    when {
                        !s.isRunning -> 0xFFD5A64A.toInt()
                        active -> 0xFFEAF6FF.toInt()
                        else -> 0xFF9EADBD.toInt()
                    },
                )
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                contentDescription = "Tab ${i + 1} ${s.title}, ${if (s.isRunning) "running" else "exited"}"
                tooltipText = "${s.kind.label}: ${s.title}${if (s.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    if (current === s) showTabMenu(s, this) else { current = s; attachCurrent() }
                }
                setOnLongClickListener { showTabMenu(s, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (38 * dp).toInt())
            params.setMargins((3 * dp).toInt(), 0, (3 * dp).toInt(), 0)
            tabsRow.addView(tab, params)
        }
        refreshSessionRail()
    }

    private fun refreshSessionRail() {
        if (!isDesktopLayout || !::sessionRail.isInitialized) return
        sessionRail.removeAllViews()
        val sessions = service?.sessions?.filterNot { it.userClosed } ?: return
        sessions.forEachIndexed { index, session ->
            val active = session === current
            val kind = when (session.kind) {
                SessionKind.OPENCODE -> "OPENCODE"
                SessionKind.CODEX -> "CODEX"
                SessionKind.CLAUDE -> "CLAUDE"
                SessionKind.SHELL -> "SHELL"
            }
            val item = TextView(this).apply {
                text = (if (session.isRunning) "●  " else "○  ") +
                    (index + 1).toString() + "  " + kind + "\n" + session.title +
                    (if (session.isRunning) "" else "  · exited")
                textSize = 11.5f
                maxLines = 3
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(when {
                    !session.isRunning -> 0xFFD5A64A.toInt()
                    active -> 0xFFEAF6FF.toInt()
                    else -> 0xFF9EADBD.toInt()
                })
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt())
                isClickable = true
                isFocusable = true
                tooltipText = "$kind session: ${session.title}${if (session.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    current = session
                    attachCurrent()
                }
                setOnLongClickListener { showTabMenu(session, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.setMargins(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
            sessionRail.addView(item, params)
        }
    }

    private fun showTabMenu(s: TerminalSession, anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Rename tab")
        m.menu.add(0, 2, 1, "Duplicate tab")
        m.menu.add(0, 4, 2, "Restart tab")
        m.menu.add(0, 5, 3, "Close other tabs")
        m.menu.add(0, 3, 4, "Close tab")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> renameTab(s)
                2 -> openSession(s.kind)
                4 -> {
                    val kind = s.kind
                    service?.closeSession(s)
                    termView.postDelayed({ openSession(kind) }, 150)
                }
                5 -> {
                    val svc = service ?: return@setOnMenuItemClickListener true
                    svc.sessions.filter { it !== s }.forEach { svc.closeSession(it) }
                    current = s
                    attachCurrent()
                }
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
        m.menu.add(0, 7, 2, "New Claude Code tab")
        m.menu.add(0, 1, 3, "New shell")
        m.menu.add(0, 4, 4, "Set OpenCode as default")
        m.menu.add(0, 5, 5, "Set Codex as default")
        m.menu.add(0, 8, 6, "Set Claude Code as default")
        m.menu.add(0, 6, 7, "Set Shell as default")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> openSession(SessionKind.SHELL)
                2 -> openSession(SessionKind.CODEX)
                3 -> openSession(SessionKind.OPENCODE)
                7 -> openSession(SessionKind.CLAUDE)
                4 -> { env.defaultSessionKind = SessionKind.OPENCODE.name; Toast.makeText(this, "Default: OpenCode", Toast.LENGTH_SHORT).show() }
                5 -> { env.defaultSessionKind = SessionKind.CODEX.name; Toast.makeText(this, "Default: Codex", Toast.LENGTH_SHORT).show() }
                8 -> { env.defaultSessionKind = SessionKind.CLAUDE.name; Toast.makeText(this, "Default: Claude Code", Toast.LENGTH_SHORT).show() }
                6 -> { env.defaultSessionKind = SessionKind.SHELL.name; Toast.makeText(this, "Default: Shell", Toast.LENGTH_SHORT).show() }
            }
            true
        }
        m.show()
    }

    private fun showMainMenu(anchor: View) {
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }
        val dialog = AlertDialog.Builder(this).setTitle("ClydeVibe menu").setView(scroll)
            .setNegativeButton("Done", null).create()

        fun section(title: String, subtitle: String? = null) {
            content.addView(TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.1f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((3 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            })
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 11f
                setTextColor(0xFF8293A6.toInt())
                setPadding((3 * dp).toInt(), 0, 0, (5 * dp).toInt())
            })
        }
        fun action(label: String, description: String, id: Int) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 10f)
                isClickable = true
                isFocusable = true
                tooltipText = description
                setOnClickListener {
                    dialog.dismiss()
                    when (id) {
                38 -> openProjectIde()
                39 -> openLinuxDesktop()
                40 -> showSshConnectionDialog()
                41 -> showRdpConnectionDialog()
                37 -> showKeyboardShortcuts()
                36 -> showSettingsDialog()
                1 -> termView.pasteFromClipboard()
                2 -> changeFont(+1f)
                3 -> changeFont(-1f)
                22 -> { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                19 -> termView.sendRaw("\u0003")
                20 -> termView.sendRaw("\u000c")
                23 -> termView.selectAll()
                24 -> shareTerminalText()
                31 -> termView.showKeyboard()
                18 -> updateEverything()
                6 -> requestStorage()
                29 -> { current?.emulator?.clearScrollback(); Toast.makeText(this@MainActivity, "Scrollback cleared", Toast.LENGTH_SHORT).show() }
                33 -> { current?.emulator?.let { it.clearScreen(); it.clearScrollback() }; Toast.makeText(this@MainActivity, "Screen and scrollback cleared", Toast.LENGTH_SHORT).show() }
                25 -> confirmCloseAllTabs()
                9 -> showAbout()
                12 -> showExternalDevices()
                21 -> showSessionInfo()
                35 -> copyDiagnostics()
                13 -> showFindDialog()
                32 -> showSendTextDialog()
                14 -> { termView.copyAll(); Toast.makeText(this@MainActivity, "Terminal text copied", Toast.LENGTH_SHORT).show() }
                34 -> { copyVisibleScreen(); Toast.makeText(this@MainActivity, "Visible screen copied", Toast.LENGTH_SHORT).show() }
                15 -> termView.scrollToTop()
                16 -> termView.scrollToBottom()
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            row.addView(TextView(this).apply {
                text = description
                textSize = 10.5f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (5 * dp).toInt()
            content.addView(row, lp)
        }

        section("Workspace", "Projects, desktop and remote connections")
        action("Project IDE", "Browse projects and preview files.", 38)
        action("LXQt desktop", "Open the optional desktop in its own window.", 39)
        action("Connect via SSH", "Open a remote shell connection.", 40)
        action("Connect via RDP", "Open a remote desktop connection.", 41)
        section("Terminal", "Input, selection and screen controls")
        action("Paste", "Paste clipboard text into the terminal.", 1)
        action("Find in terminal", "Search the current terminal buffer.", 13)
        action("Send text…", "Send a block of text to the active session.", 32)
        action("Show keyboard", "Open the Android on-screen keyboard.", 31)
        action("Select all", "Select terminal text for copying.", 23)
        action("Copy visible screen", "Copy the current visible terminal screen.", 34)
        action("Copy all terminal text", "Copy the terminal buffer.", 14)
        action("Share terminal text", "Share terminal output with another app.", 24)
        action("Send Ctrl+C", "Send an interrupt to the active process.", 19)
        action("Clear screen", "Clear the visible terminal screen.", 20)
        action("Scroll to top", "Move to the start of terminal history.", 15)
        action("Scroll to bottom", "Return to the newest terminal output.", 16)
        section("Sessions & app", "Session controls, settings and support")
        action("Hardware keyboard shortcuts", "View available keyboard shortcuts.", 37)
        action("Close all tabs", "Close every terminal session.", 25)
        action("Session info", "Inspect the active session and terminal dimensions.", 21)
        action("Update everything now", "Update installed tools and check for app updates.", 18)
        action("Grant storage access", "Allow access to shared Android storage.", 6)
        action("External devices", "Manage USB and Bluetooth serial devices.", 12)
        action("Copy diagnostics", "Copy device and runtime details.", 35)
        action("Settings", "Open appearance, Linux, agent and device settings.", 36)
        action("About ClydeVibe", "View version and open-source runtime information.", 9)
        scroll.addView(content)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.9f).toInt(),
            (resources.displayMetrics.heightPixels * 0.84f).toInt(),
        )
    }

    /**
     * Dedicated settings hub. Quick terminal actions remain in the overflow menu;
     * persistent preferences and environment/device management live here.
     */
    private fun showSettingsDialog() {
        val settingsHost = FrameLayout(this).apply {
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categories = listOf(
            "Getting started", "Appearance", "Terminal & input", "Linux environment",
            "Developer workspace", "AI context", "AI agents", "Devices", "App & support"
        )
        val categoryPages = linkedMapOf<String, Pair<android.widget.ScrollView, LinearLayout>>()
        categories.forEach { category ->
            val pageContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt())
            }
            val pageScroll = android.widget.ScrollView(this).apply {
                isFillViewport = true
                visibility = if (category == "Getting started") View.VISIBLE else View.GONE
                setBackgroundColor(0xFF0D141D.toInt())
                addView(pageContent)
            }
            categoryPages[category] = pageScroll to pageContent
            settingsHost.addView(pageScroll, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        var content = categoryPages.getValue("Getting started").second
        fun categoryFor(title: String) = when (title) {
            "Getting started" -> "Getting started"
            "Appearance" -> "Appearance"
            "Terminal & input" -> "Terminal & input"
            "Linux environment" -> "Linux environment"
            "Developer workspace" -> "Developer workspace"
            "AI context" -> "AI context"
            "AI agents" -> "AI agents"
            "Devices" -> "Devices"
            "App & support" -> "App & support"
            else -> "App & support"
        }
        fun section(title: String, subtitle: String? = null) {
            content = categoryPages.getValue(categoryFor(title)).second
            val heading = TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((2 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            }
            content.addView(heading)
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(0xFF8293A6.toInt())
                setPadding((2 * dp).toInt(), 0, 0, (7 * dp).toInt())
            })
        }

        fun row(title: String, description: String? = null, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
                tooltipText = description ?: title
                setOnClickListener { action() }
            }
            item.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            if (description != null) item.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        fun toggle(title: String, description: String, checked: Boolean, enabled: Boolean = true, changed: (Boolean) -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isEnabled = enabled
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (enabled) 0xFFE7EEF6.toInt() else 0xFF7A8A9B.toInt())
            })
            labels.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(if (enabled) 0xFF91A1B3.toInt() else 0xFF667789.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            item.addView(Switch(this).apply {
                isChecked = checked
                isEnabled = enabled
                contentDescription = title
                tooltipText = description
                setOnCheckedChangeListener { _, value -> changed(value) }
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        section("Getting started", "Reopen the guided workspace configuration at any time.")
        row("Workspace setup", "Configure your default agent, project directory, model, reusable instructions and update preferences.") {
            showFirstRunSetup()
        }

        section("Appearance", "Tune the terminal display.")
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        }
        val fontInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fontInfo.addView(TextView(this).apply {
            text = "Terminal font size"
            textSize = 14f
            setTextColor(0xFFE7EEF6.toInt())
        })
        val fontValue = TextView(this).apply {
            text = "${termView.fontSizeSp.toInt()} sp"
            textSize = 12f
            setTextColor(0xFF91A1B3.toInt())
        }
        fontInfo.addView(fontValue)
        fontRow.addView(fontInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun fontButton(label: String, delta: Float) = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            minWidth = (36 * dp).toInt()
            minHeight = (34 * dp).toInt()
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            tooltipText = when (label) {
                "−" -> "Decrease terminal font size."
                "+" -> "Increase terminal font size."
                else -> "Reset terminal font size."
            }
            setOnClickListener {
                if (delta == 0f) { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                else changeFont(delta)
                fontValue.text = "${termView.fontSizeSp.toInt()} sp"
            }
        }
        fontRow.addView(fontButton("−", -1f))
        fontRow.addView(fontButton("+", 1f))
        fontRow.addView(fontButton("Reset", 0f))
        val fontLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fontLp.bottomMargin = (7 * dp).toInt()
        content.addView(fontRow, fontLp)

        section("Terminal & input")
        toggle(
            "Show extra keys row",
            if (shouldShowPhoneExtraKeys()) "Keep the on-screen Esc, Ctrl, Alt and navigation keys visible."
            else "Available on phone layouts; tablets and DeX use hardware keys.",
            env.showExtraKeys,
            enabled = shouldShowPhoneExtraKeys(),
        ) {
            env.showExtraKeys = it
            refreshExtraKeys()
        }
        toggle("Vibrate on terminal bell", "Haptic feedback when a terminal bell is received.", env.vibrateOnBell) {
            env.vibrateOnBell = it
        }
        toggle("Keep screen awake", "Prevent the display from sleeping while ClydeVibe is open.", env.keepScreenOn) {
            env.keepScreenOn = it
            applyKeepScreenOn()
        }
        toggle("Keep CPU awake", "Hold a wake lock while terminal sessions are running.", env.keepAwake) {
            env.keepAwake = it
            service?.refreshWakeLock()
        }
        row("Show on-screen keyboard", "Open the Android keyboard for text entry.") { termView.showKeyboard() }
        row("Clear terminal scrollback", "Remove scrollback history for the current session.") {
            current?.emulator?.clearScrollback()
            Toast.makeText(this, "Scrollback cleared", Toast.LENGTH_SHORT).show()
        }
        row("Reset terminal state", "Reset the current terminal screen and modes.") {
            current?.emulator?.reset()
            Toast.makeText(this, "Terminal reset", Toast.LENGTH_SHORT).show()
        }

        section("Linux environment", "Runtime options apply to newly opened sessions.")
        toggle("PRoot seccomp acceleration", "Experimental performance option; applies to new tabs.", env.useSeccomp) {
            env.useSeccomp = it
        }
        row("Grant shared storage access", "Allow the Linux environment to access /sdcard.") { requestStorage() }
        row("Run environment setup again", "Repair or refresh installed Linux tools without deleting your home folder.") {
            termView.sendRaw("clydevibe-setup\r")
            Toast.makeText(this, "Environment setup started in the current terminal", Toast.LENGTH_SHORT).show()
        }
        row("Reset Linux environment…", "Delete the Linux environment, projects and agent sign-ins, then reinstall.") { confirmReset() }

        section("Developer workspace", "Build software, manage source code, and connect AI tooling.")
        row("On-device project testing", "Detect the current project's toolchain, check available build tools, and run its tests or build inside Ubuntu/PRoot.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-test detect; clydevibe-test doctor\r")
        }
        row("Project extensions & plugins", "Create, install, enable, disable and explicitly run local extensions. Review code before enabling.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-plugin list\r")
        }
        row("Open developer tool manager", "Browse and install optional language, editor, database and DevOps tool packs.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-tools list\r")
        }
        row("Project profiles", "Save and apply reusable tool-pack profiles per project without storing credentials.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-profile help\r")
        }
        row("Local and remote LLM setup", "Connect LM Studio or run a local llama.cpp model.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-llm help\r")
        }
        row("MCP servers and agent skills", "Configure MCP tools and create reusable project skills.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-mcp list; clydevibe-skill list\r")
        }
        row("Git and GitHub", "Open a shell with Git and GitHub CLI status.") {
            openSession(SessionKind.SHELL, initCommand = "git --version; gh auth status\r")
        }
        val activeProjectPath = agentProfiles.active()?.projectPath
        row("Git checkpoints & recovery", "Save a reversible snapshot before agent edits, inspect diffs and restore a checkpoint.") {
            val cd = activeProjectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = cd + "clydevibe-git status\r")
        }
        row("Cloud connections & storage", "Guided provider setup, connection checks, project backup and restore.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-cloud wizard\r")
        }

        section("AI context", "Reduce prompt usage by summarizing older conversation history.")
        row("Compact active agent chat", "Send /compact to the current OpenCode, Codex or Claude Code session. This asks the agent to summarize older context and continue with a smaller history.") {
            when (current?.kind) {
                SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE -> {
                    termView.sendRaw("/compact\r")
                    Toast.makeText(this, "Context compaction requested", Toast.LENGTH_SHORT).show()
                }
                else -> Toast.makeText(this, "Open an OpenCode, Codex or Claude Code chat first.", Toast.LENGTH_LONG).show()
            }
        }

        section("AI agents", "Profiles and instructions are saved on this device and survive app and Linux environment updates.")
        row("Agent profiles & instructions", "Create named OpenCode, Codex, Claude Code or shell profiles with a project folder, model and reusable AGENTS.md instructions.") {
            showAgentProfilesDialog()
        }

        section("AI agents", "Choose which terminal session opens by default.")
        row("Default agent: ${runCatching { SessionKind.valueOf(env.defaultSessionKind).label }.getOrDefault("OpenCode")}", "OpenCode is recommended; Codex, Claude Code and Shell remain available.") {
            val choices = arrayOf("OpenCode", "Codex", "Claude Code", "Shell")
            val kinds = arrayOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.SHELL)
            val selected = kinds.indexOfFirst { it.name == env.defaultSessionKind }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Default session")
                .setSingleChoiceItems(choices, selected) { dialog, which ->
                    env.defaultSessionKind = kinds[which].name
                    dialog.dismiss()
                    showSettingsDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        toggle("Automatic updates", "Check for ClydeVibe and Linux agent updates automatically.", env.autoUpdate) {
            env.autoUpdate = it
        }
        row("Update everything now", "Update Ubuntu packages, OpenCode, Codex and Claude Code when newer versions are available, and check for a ClydeVibe update.") { updateEverything() }

        section("Devices", "Connect external serial hardware and manage Android device settings.")
        row("USB / Bluetooth external devices", "Connect USB serial, Bluetooth SPP or BLE UART adapters.") { showExternalDevices() }
        row("Bluetooth & keyboard settings", "Open Android's Bluetooth and wireless settings.") { openDeviceSettings() }
        row("Android developer settings", "Open the system developer options page.") { openAdbSettings() }

        section("App & support")
        row("Session information", "Inspect the active session and terminal dimensions.") { showSessionInfo() }
        row("Copy diagnostics", "Copy device and runtime details without terminal output or project files.") { copyDiagnostics() }
        row("About ClydeVibe", "Version and open-source runtime information.") { showAbout() }
        val settingsShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categoryRail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt())
            setBackgroundColor(0xFF101923.toInt())
        }
        val categoryTabs = linkedMapOf<String, TextView>()
        var selectedCategory = "Getting started"
        fun selectCategory(category: String) {
            selectedCategory = category
            categories.forEach { name ->
                categoryPages.getValue(name).first.visibility = if (name == category) View.VISIBLE else View.GONE
                categoryTabs[name]?.apply {
                    setTextColor(if (name == category) 0xFF83CFFF.toInt() else 0xFF91A1B3.toInt())
                    setBackgroundColor(if (name == category) 0xFF1B2A38.toInt() else android.graphics.Color.TRANSPARENT)
                }
            }
        }
        categories.forEach { category ->
            val tab = TextView(this).apply {
                text = category
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFF91A1B3.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * dp).toInt(), 0, (5 * dp).toInt(), 0)
                minHeight = (39 * dp).toInt()
                isClickable = true
                isFocusable = true
                tooltipText = category
                setOnClickListener { selectCategory(category) }
            }
            categoryTabs[category] = tab
            categoryRail.addView(tab, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (2 * dp).toInt() })
        }
        settingsShell.addView(categoryRail, LinearLayout.LayoutParams(
            (154 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT
        ))
        settingsShell.addView(View(this).apply {
            setBackgroundColor(0xFF263442.toInt())
        }, LinearLayout.LayoutParams((1 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        settingsShell.addView(settingsHost, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
        ))
        selectCategory(selectedCategory)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(settingsShell)
            .setNegativeButton("Done", null)
            .create()
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.96f).toInt(),
            (resources.displayMetrics.heightPixels * 0.92f).toInt(),
        )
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

    private fun showVibeCodingCommandCenter() {
        val session = current?.takeIf(::isAgentSession)
            ?: service?.sessions?.lastOrNull(::isAgentSession)
        if (session == null) {
            AlertDialog.Builder(this)
                .setTitle("Vibe coding")
                .setMessage("Start an AI session to send it a project prompt.")
                .setPositiveButton("Open OpenCode") { _, _ -> openSession(SessionKind.OPENCODE) }
                .setNeutralButton("Open Codex") { _, _ -> openSession(SessionKind.CODEX) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (session !== current) {
            current = session
            attachCurrent()
        }
        val templates = listOf(
            "Plan a feature" to "Act as my senior software engineer. Inspect the current project and understand its architecture before proposing anything. Do not edit files yet. Give me a concise implementation plan, files likely to change, risks, and tests to run. Ask only essential clarifying questions.\n\nFeature request: ",
            "Implement a feature" to "Implement the following request in the current project. First inspect the existing code and conventions, then make the smallest coherent change. Add or update regression tests, run relevant checks, fix failures, and summarize changed files and results. Preserve existing behavior unless the request requires changing it. Do not delete user data or perform destructive Git operations.\n\nRequest: ",
            "Debug a problem" to "Debug the following problem in the current project. Inspect the relevant code and reproduce the failure where possible. Identify the root cause before changing code, implement a focused fix, add a regression test, run relevant checks, and explain the result. Do not hide errors or replace a real fix with a workaround.\n\nProblem and reproduction: ",
            "Review code changes" to "Review the current project's uncommitted changes and recent diff as a senior engineer. Do not modify files. Prioritize concrete correctness bugs, regressions, security issues, data loss risks, and missing tests. Report findings first with file and line references; if there are no findings, say so and list remaining test gaps.",
            "Add regression tests" to "Inspect the project's test framework and existing coverage. Identify the most important untested behavior related to the current work, add focused regression tests, run them, and fix any failures. Avoid unrelated refactoring.",
            "Explain this project" to "Explore this repository and explain how the application is structured, its important execution paths, key modules, build and test commands, and where a developer should make common changes. Keep it concise and cite actual file paths."
        )
        AlertDialog.Builder(this)
            .setTitle("Vibe coding")
            .setItems(templates.map { it.first }.toTypedArray()) { _, which ->
                showVibePromptEditor(templates[which].first, templates[which].second)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVibePromptEditor(title: String, template: String) {
        val target = current?.takeIf(::isAgentSession)
        val prompt = EditText(this).apply {
            setText(template)
            setSelection(text.length)
            hint = "Describe what you want the agent to do"
            minLines = 6
            maxLines = 14
            gravity = Gravity.TOP
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
            addView(TextView(this@MainActivity).apply {
                text = "Review the prompt, add your details, then send it to the active AI agent session."
                textSize = 12f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, 0, 0, (8 * dp).toInt())
            })
            addView(prompt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send to agent") { _, _ ->
                val text = prompt.text.toString().trim()
                if (text.isBlank() || target == null || !target.isRunning) {
                    Toast.makeText(this, "The agent session is no longer available. Open the command center again.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (current !== target) {
                    current = target
                    attachCurrent()
                }
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe AI task", text))
                termView.pasteFromClipboard()
                termView.sendRaw("\r")
                Toast.makeText(this, "Prompt sent to ${target.kind.label}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun isAgentSession(session: TerminalSession): Boolean =
        session.isRunning && (session.kind == SessionKind.OPENCODE || session.kind == SessionKind.CODEX || session.kind == SessionKind.CLAUDE)

    private fun showSendTextDialog() {
        val input = EditText(this).apply {
            hint = "Text to send"
            isSingleLine = false
            minLines = 2
        }
        val padding = (16 * dp).toInt()
        input.setPadding(padding, padding / 2, padding, padding / 2)
        AlertDialog.Builder(this)
            .setTitle("Send text to terminal")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setPositiveButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text)
            }
            .setNeutralButton("Send + Enter") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setNeutralButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text + "\r")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun findInTerminal(query: String, forward: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (!termView.findInTerminal(q, forward)) {
            Toast.makeText(this, "No match found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun changeFont(delta: Float) {
        termView.fontSizeSp = termView.fontSizeSp + delta
        env.fontSizeSp = termView.fontSizeSp
    }

    private fun applyKeepScreenOn() {
        termView.keepScreenOn = env.keepScreenOn
        if (env.keepScreenOn) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateEverything() {
        if (env.isInstalled()) {
            openSession(SessionKind.SHELL, makeCurrent = true, initCommand = "clydevibe-update\r")
            env.lastEnvironmentUpdateMs = System.currentTimeMillis()
            Toast.makeText(this, "Updating Ubuntu packages and newer coding-agent versions…", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Linux update skipped; checking ClydeVibe for an app update.", Toast.LENGTH_LONG).show()
        }
        checkAppUpdate(manual = true)
    }

    private fun maybeCheckAppUpdate() {
        // Run a lightweight background check on every fresh app launch.
        // AppUpdateManager performs network work off the UI thread and only
        // prompts when a newer public GitHub release with an APK is available.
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
                    if (manual) Toast.makeText(this, "ClydeVibe is already up to date", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val parts = result.split("|", limit = 2)
                val apkUrl = parts.getOrNull(1)
                AlertDialog.Builder(this)
                    .setTitle("ClydeVibe ${parts[0]} is available")
                    .setMessage(if (apkUrl == null || apkUrl == "no-apk") "An update is available, but no APK asset was published." else "Download and install the latest ClydeVibe APK?")
                    .setPositiveButton(if (apkUrl == null || apkUrl == "no-apk") "OK" else "Download") { _, _ ->
                        if (apkUrl != null && apkUrl != "no-apk") {
                            val permissionIntent = AppUpdateManager.installPermissionIntent(this)
                            if (permissionIntent != null) {
                                pendingAppUpdateUrl = apkUrl
                                try {
                                    startActivityForResult(permissionIntent, REQUEST_APP_INSTALL_PERMISSION)
                                } catch (e: Exception) {
                                    pendingAppUpdateUrl = null
                                    Toast.makeText(this, "Could not open install permission: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            } else downloadAppUpdate(apkUrl)
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    private fun downloadAppUpdate(apkUrl: String) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
        }
        val message = TextView(this).apply { text = "Downloading the ClydeVibe APK…" }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1000
        }
        content.addView(message)
        content.addView(progress)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Updating ClydeVibe")
            .setView(content)
            .setCancelable(false)
            .create()
        dialog.show()
        AppUpdateManager.downloadAndInstall(this, apkUrl, { stage, fraction ->
            runOnUiThread {
                if (fraction < 0f) {
                    progress.isIndeterminate = true
                    message.text = stage
                } else {
                    progress.isIndeterminate = false
                    progress.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                    message.text = if (fraction >= 1f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                }
            }
        }) { error ->
            runOnUiThread {
                dialog.dismiss()
                if (error != null) Toast.makeText(this, "ClydeVibe download failed: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun showAgentProfilesDialog() {
        val profiles = agentProfiles.all()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        if (profiles.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "No saved agent profiles yet. Create one to remember your agent, project folder, model and project instructions."
                textSize = 13f
                setTextColor(0xFFB8C6D6.toInt())
                setPadding(0, 0, 0, (12 * dp).toInt())
            })
        }
        profiles.forEach { profile ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 12f)
            }
            item.addView(TextView(this).apply {
                text = profile.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFE7EEF6.toInt())
            })
            item.addView(TextView(this).apply {
                text = "${profile.agent}  ·  ${profile.projectPath}" + if (profile.model.isBlank()) "" else "  ·  ${profile.model}"
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, (5 * dp).toInt())
            })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun action(label: String, callback: () -> Unit) {
                actions.addView(Button(this@MainActivity).apply {
                    text = label
                    setOnClickListener { callback() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            action("Launch") {
                agentProfiles.activeId = profile.id
                val kind = runCatching { SessionKind.valueOf(profile.agent) }.getOrDefault(SessionKind.OPENCODE)
                openSession(kind, initCommand = profileLaunchCommand(profile))
                gitSidebar.refreshStatus()
                Toast.makeText(this, "Launching ${profile.name}", Toast.LENGTH_SHORT).show()
            }
            action("Edit") { showAgentProfileEditor(profile) }
            action("Delete") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete ${profile.name}?")
                    .setMessage("This removes the saved profile from ClydeVibe. It does not delete the project or its AGENTS.md file.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        agentProfiles.delete(profile.id)
                        showAgentProfilesDialog()
                    }.show()
            }
            item.addView(actions)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (8 * dp).toInt()
            panel.addView(item, lp)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this)
            .setTitle("Agent profiles")
            .setView(scroll)
            .setNeutralButton("New profile") { _, _ -> showAgentProfileEditor(null) }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showAgentProfileEditor(existing: AgentProfile?) {
        val pad = (12 * dp).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun field(hintText: String, value: String, multiline: Boolean = false): EditText {
            val edit = EditText(this).apply {
                hint = hintText
                setText(value)
                textSize = 14f
                if (multiline) {
                    minLines = 4
                    maxLines = 10
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                } else {
                    setSingleLine(true)
            }
            }
            form.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return edit
        }
        val name = field("Profile name", existing?.name.orEmpty())
        val agent = field("Agent: OPENCODE, CODEX, CLAUDE or SHELL", existing?.agent ?: "OPENCODE")
        val project = field("Absolute project folder (e.g. /root/projects/app)", existing?.projectPath ?: "/root")
        val model = field("Model (optional)", existing?.model.orEmpty())
        val instructions = field("Persistent project instructions", existing?.instructions.orEmpty(), true)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create agent profile" else "Edit agent profile")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val profileName = name.text.toString().trim()
                val agentName = agent.text.toString().trim().uppercase()
                val projectPath = project.text.toString().trim()
                if (profileName.isBlank() || agentName !in setOf("OPENCODE", "CODEX", "CLAUDE", "SHELL") ||
                    !projectPath.startsWith("/") || projectPath.contains("\n") || projectPath.contains("\r")) {
                    Toast.makeText(this, "Enter a name, a supported agent and an absolute project path.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val profile = AgentProfile(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = profileName,
                    agent = agentName,
                    projectPath = projectPath,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                Toast.makeText(this, "Profile saved on this device", Toast.LENGTH_SHORT).show()
                showAgentProfilesDialog()
            }
            .show()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Applies a profile's instruction block without deleting user-authored AGENTS.md content. */
    private fun profileLaunchCommand(profile: AgentProfile): String {
        val begin = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->"
        val end = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->"
        val commands = ArrayList<String>()
        commands += "cd ${shellQuote(profile.projectPath)} || { echo 'Project folder is unavailable'; exec bash -l; }"
        commands += "mkdir -p .clydevibe"
        commands += "printf %s ${shellQuote(profile.instructions)} > .clydevibe/AGENT_INSTRUCTIONS.md"
        commands += "if [ -f AGENTS.md ]; then sed '/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->$/,/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->$/d' AGENTS.md > .clydevibe/AGENTS.md.tmp && mv .clydevibe/AGENTS.md.tmp AGENTS.md; else : > AGENTS.md; fi"
        if (profile.instructions.isNotBlank()) {
            commands += "printf '\\n$begin\\n' >> AGENTS.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> AGENTS.md"
            commands += "printf '\\n$end\\n' >> AGENTS.md"
        }
        // Claude Code reads CLAUDE.md; keep its generated block separate from user-authored text.
        val claudeBegin = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_BEGIN -->"
        val claudeEnd = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_END -->"
        commands += "if [ -f CLAUDE.md ]; then sed '/^$claudeBegin$/,/^$claudeEnd$/d' CLAUDE.md > .clydevibe/CLAUDE.md.tmp && mv .clydevibe/CLAUDE.md.tmp CLAUDE.md; else : > CLAUDE.md; fi"
        if (profile.agent == "CLAUDE" && profile.instructions.isNotBlank()) {
            commands += "printf '\\n$claudeBegin\\n' >> CLAUDE.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> CLAUDE.md"
            commands += "printf '\\n$claudeEnd\\n' >> CLAUDE.md"
        }
        val agentCommand = when (profile.agent) {
            "CODEX" -> "codex"
            "CLAUDE" -> "claude"
            "SHELL" -> "bash -l"
            else -> "opencode"
        }
        val args = if (profile.model.isBlank() || profile.agent == "SHELL") "" else " --model ${shellQuote(profile.model)}"
        commands += "exec $agentCommand$args"
        return commands.joinToString("; ") + "\r"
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
            .setMessage("${manager.status()}\n\nBluetooth supports paired SPP plus BLE UART adapters. USB serial support uses chipset drivers for FTDI, CP210x, CH34x, PL2303, CDC-ACM, and others. After connecting, use `clydevibe-device` in OpenCode or a shell.")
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
            val settingsIntents = listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
            var opened = false
            for (settingsIntent in settingsIntents) {
                try {
                    startActivity(settingsIntent)
                    opened = true
                    break
                } catch (_: Exception) {
                    // OEM builds may omit either settings screen; try the next supported action.
                }
            }
            if (!opened) {
                Toast.makeText(this, "This device does not provide the storage-permission settings screen.", Toast.LENGTH_LONG).show()
                return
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
                    "Runs Ubuntu Linux in an unprivileged proot container inside this app, with Node.js, " +
                    "Codex CLI, Claude Code and OpenCode installed on first launch.\n\n" +
                    "proot is GPL-2.0-or-later; see NOTICE in the source.",
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareTerminalText() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            emu.getText(0, 0, (emu.totalLines() - 1).coerceAtLeast(0), (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Nothing to share", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { startActivity(Intent.createChooser(intent, "Share terminal text")) }
        catch (_: Exception) { Toast.makeText(this, "No app can share text", Toast.LENGTH_SHORT).show() }
    }

    private fun copyVisibleScreen() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            val start = (emu.totalLines() - emu.rows).coerceAtLeast(0)
            val end = (emu.totalLines() - 1).coerceAtLeast(start)
            emu.getText(start, 0, end, (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isNotEmpty()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("terminal-screen", text))
        }
    }

    private fun confirmCloseAllTabs() {
        val svc = service ?: return
        if (svc.sessions.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Close all tabs?")
            .setMessage("This will stop all running sessions.")
            .setPositiveButton("Close all") { _, _ ->
                suppressAutoOpen = true
                svc.sessions.toList().forEach { svc.closeSession(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Copies a privacy-safe support report. It deliberately excludes terminal output,
     * commands, environment variables, and Linux-home contents.
     */
    private fun copyDiagnostics() {
        val sessions = service?.sessions.orEmpty()
        val active = sessions.count { it.isRunning }
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val abi = try { env.arch } catch (_: Exception) { Build.SUPPORTED_ABIS.joinToString() }
        val terminalSize = current?.let { session ->
            synchronized(session.emulator.lock) { "${session.emulator.cols}x${session.emulator.rows}" }
        } ?: "none"
        val report = buildString {
            appendLine("ClydeVibe diagnostics")
            appendLine("App version: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI: $abi")
            appendLine("Sessions: ${sessions.size} total, $active running")
            appendLine("Current terminal size: $terminalSize")
            appendLine("Current session kind: ${current?.kind?.name ?: "none"}")
            appendLine("External devices: ${service?.externalDevices?.status() ?: "unavailable"}")
            appendLine("Keep CPU awake: ${env.keepAwake}")
            appendLine("Keep screen on: ${env.keepScreenOn}")
            appendLine()
            appendLine("Privacy: this report contains device/app state only; no terminal text, commands, tokens, or credentials.")
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe diagnostics", report))
        Toast.makeText(this, "Privacy-safe diagnostics copied", Toast.LENGTH_SHORT).show()
    }

    private fun showSessionInfo() {
        val s = current
        val svc = service
        val msg = if (s == null || svc == null) {
            "No active session."
        } else {
            val details = synchronized(s.emulator.lock) {
                val emu = s.emulator
                "Size: ${emu.cols}x${emu.rows}\nHistory lines: ${emu.historySize()}\nMouse mode: ${emu.mouseMode}\nAlt screen: ${emu.altScreen}"
            }
            "Tab: ${s.title}\nKind: ${s.kind.label}\nRunning: ${s.isRunning}\nExit code: ${s.exitCode ?: "-"}\n$details\nFont size: ${"%.1f".format(env.fontSizeSp)}sp\n${svc.externalDevices?.status() ?: "Device bridge unavailable"}"
        }
        AlertDialog.Builder(this)
            .setTitle("Session info")
            .setMessage(msg)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("session-info", msg))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // =========================================================================================
    // TerminalSession.Listener
    // =========================================================================================

    override fun onSessionChanged(s: TerminalSession) {
        if (s === current) {
            termView.onSessionChanged()
            updateStatusBar()
        }
    }

    override fun onSessionTitle(s: TerminalSession) = refreshTabs()

    override fun onSessionBell(s: TerminalSession) {
        if (s === current && env.vibrateOnBell) termView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    override fun onSessionClipboard(s: TerminalSession, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    override fun onSessionOpenUrl(s: TerminalSession, url: String) = confirmOpenUrl(url)

    override fun onSessionFinished(s: TerminalSession, exitCode: Int) {
        finishGitOperation(s, exitCode)
        val svc = service
        if (s === current) Toast.makeText(this, "${s.title} exited ($exitCode)", Toast.LENGTH_SHORT).show()
        if (s === current) {
            current = svc?.sessions?.lastOrNull { !it.userClosed }
            if (current != null) attachCurrent()
            // Do not automatically respawn a session that exited. In particular, a PRoot
            // startup error can exit immediately; retrying here creates a rapid restart loop
            // that can make the app appear to crash. Keep the terminal visible for inspection
            // and let the user explicitly open a new session.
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
}}tool"
              fi
            done
            df -h /root | tail -n 1 | sed 's/^/DISK\t/'
        """.trimIndent()
        runner.run(command, object : ProjectCommandRunner.Listener {
            override fun onOutput(text: String) { output.append(text) }
            override fun onFinished(exitCode: Int?, error: String?) {
                val lines = output.toString().lineSequence().filter { it.isNotBlank() }.toList()
                val os = lines.firstOrNull { it.startsWith("OS\t") }?.substringAfter('\t') ?: "Ubuntu status unavailable"
                val ready = lines.filter { it.startsWith("OK\t") }.map { it.split('\t').getOrNull(1).orEmpty() }
                val missing = lines.filter { it.startsWith("MISSING\t") }.map { it.substringAfter('\t') }
                val disk = lines.firstOrNull { it.startsWith("DISK\t") }?.substringAfter('\t')?.trim().orEmpty()
                val status = if (error != null) error else "$os\n${ready.size} tools available" +
                    (if (missing.isEmpty()) " · no missing tools" else "\nOptional tools missing: ${missing.joinToString()}")
                dashboardEnvironment?.text = status + if (disk.isNotBlank()) "\n$disk" else ""
                dashboardRunner = null
                runner.close()
            }
        })
    }

    private fun updateStatusBar() {
        if (!::statusDot.isInitialized) return
        val session = current
        val running = session?.isRunning == true
        statusDot.setTextColor(when {
            session == null -> 0xFF64748B.toInt()
            running -> 0xFF55D6A7.toInt()
            else -> 0xFFE3B45B.toInt()
        })
        statusLabel.text = when {
            session == null -> "NO SESSION"
            else -> "${session.kind.label.uppercase()}  ·  ${session.title.uppercase()}"
        }
        statusLabel.setTextColor(if (running) 0xFFB8C6D6.toInt() else 0xFFE3B45B.toInt())
        statusGrid.text = session?.let { "${it.emulator.cols} × ${it.emulator.rows}" } ?: "— × —"
    }

    private fun roundedSurface(color: Int, radiusDp: Float, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * dp
            if (stroke != null) setStroke((1 * dp).toInt(), stroke)
        }

    private fun barButton(label: String, onClick: (View) -> Unit) = TextView(this).apply {
        text = label
        textSize = 21f
        typeface = Typeface.DEFAULT
        setTextColor(0xFFB8C4D2.toInt())
        gravity = Gravity.CENTER
        minWidth = (38 * dp).toInt()
        minHeight = (40 * dp).toInt()
        background = roundedSurface(0xFF1A222D.toInt(), 11f)
        tooltipText = when (label) {
            "‹" -> "Switch to the previous session tab."
            "›" -> "Switch to the next session tab."
            "✦" -> "Open the AI coding command center."
            "+" -> "Create a shell, OpenCode, Codex, or Claude Code session."
            "⋮" -> "Open ClydeVibe menu and settings."
            else -> label
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (40 * dp).toInt())
        lp.setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0)
        layoutParams = lp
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
                        overlayStage.text = if (fraction < 0f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                        if (fraction < 0f) overlayBar.isIndeterminate = true
                        else {
                            overlayBar.isIndeterminate = false
                            overlayBar.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                        }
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

    private fun runGitOperation(action: String, commitMessage: String? = null) {
        if (!env.isInstalled()) {
            gitSidebar.showStatusMessage("Linux environment is not installed")
            return
        }
        val svc = service ?: run {
            gitSidebar.showStatusMessage("Terminal service is unavailable")
            return
        }
        if (pendingGitOperation?.session?.isRunning == true) {
            Toast.makeText(this, "A Git operation is already running", Toast.LENGTH_SHORT).show()
            return
        }

        val projectPath = agentProfiles.active()?.projectPath?.takeIf { it.isNotBlank() } ?: "/root"
        val outputFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.out")
        val exitFile = java.io.File(env.rootfs, "root/.clydevibe/git-operation.exit")
        outputFile.parentFile?.mkdirs()
        outputFile.delete()
        exitFile.delete()

        val target = when (action) {
            "commit" -> {
                val message = commitMessage?.trim().orEmpty()
                if (message.isBlank()) {
                    gitSidebar.showStatusMessage("Enter a commit message first")
                    return
                }
                "git -C ${shellQuote(projectPath)} add -A && git -C ${shellQuote(projectPath)} commit -m ${shellQuote(message)}"
            }
            "push" -> "git -C ${shellQuote(projectPath)} push"
            "pull" -> "git -C ${shellQuote(projectPath)} pull --ff-only"
            "repos" -> "gh auth status >/dev/null 2>&1 && gh repo list --limit 100 --json nameWithOwner --jq '.[].nameWithOwner'"
            "clone" -> {
                val repository = commitMessage?.trim().orEmpty()
                if (!repository.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
                    gitSidebar.showStatusMessage("Select a valid owner/repository")
                    return
                }
                val projectsRoot = if (projectPath.endsWith("/projects")) projectPath else "/root/projects"
                val destination = "$projectsRoot/${repository.substringAfter('/')}"
                "mkdir -p ${shellQuote(projectsRoot)} && test ! -e ${shellQuote(destination)} && gh repo clone ${shellQuote(repository)} ${shellQuote(destination)} && echo CLYDEVIBE_CLONED_PATH=${shellQuote(destination)}"
            }
            else -> "mkdir -p ${shellQuote(projectPath)} && git -C ${shellQuote(projectPath)} status --short --branch"
        }
        val guestOutput = "/root/.clydevibe/git-operation.out"
        val guestExit = "/root/.clydevibe/git-operation.exit"
        val script = "mkdir -p /root/.clydevibe; ( $target ) > ${shellQuote(guestOutput)} 2>&1; result=\$?; printf '%s' \"\$result\" > ${shellQuote(guestExit)}; exit"

        val session = svc.createSession(SessionKind.SHELL, termView.gridCols, termView.gridRows)
        if (session == null) {
            gitSidebar.showStatusMessage("Could not start Git operation")
            return
        }
        session.userClosed = true
        pendingGitOperation = GitOperation(session, action, outputFile, exitFile)
        gitSidebar.showStatusMessage(when (action) {
            "commit" -> "Creating commit…"
            "push" -> "Pushing to remote…"
            "pull" -> "Pulling latest changes…"
            "repos" -> "Loading GitHub repositories…"
            "clone" -> "Cloning repository…"
            else -> "Refreshing Git status…"
        })
        refreshTabs()
        termView.postDelayed({
            if (session.isRunning) session.write(script + "\r")
        }, 750)
    }

    private fun finishGitOperation(session: TerminalSession, exitCode: Int) {
        val operation = pendingGitOperation?.takeIf { it.session === session } ?: return
        pendingGitOperation = null
        val output = runCatching { operation.outputFile.takeIf { it.isFile }?.readText()?.trim().orEmpty() }
            .getOrDefault("")
        val commandExit = runCatching { operation.exitFile.readText().trim().toInt() }.getOrDefault(exitCode)

        if (operation.action == "repos") {
            if (commandExit == 0) {
                gitSidebar.showRepositories(output.lines().map { it.trim() }.filter { it.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) })
            } else {
                gitSidebar.showStatusMessage("GitHub is not connected. Choose Connect GitHub, finish gh auth login, then refresh.")
            }
            return
        }

        if (operation.action == "status") {
            if (commandExit == 0) {
                val lines = output.lines()
                val branch = lines.firstOrNull()?.removePrefix("## ")?.substringBefore("...")?.ifBlank { "detached HEAD" }
                    ?: "no branch"
                val changes = lines.drop(1).filter { it.length >= 2 }
                val staged = changes.count { it[0] != ' ' && it[0] != '?' }
                val modified = changes.count { it[1] != ' ' || it.startsWith("??") }
                gitSidebar.updateStatus(branch, modified, staged)
            } else {
                gitSidebar.showStatusMessage(output.ifBlank { "Not a Git repository" }.take(180))
            }
            return
        }

        if (commandExit == 0) {
            Toast.makeText(this, when (operation.action) {
                "commit" -> "Git commit created"
                "clone" -> "Repository cloned; opening project"
                "pull" -> "Git pull completed"
                else -> "Git push completed"
            }, Toast.LENGTH_SHORT).show()
            if (operation.action == "commit") gitSidebar.setCommitText("")
            if (operation.action == "clone") {
                val clonedPath = Regex("CLYDEVIBE_CLONED_PATH=([^\\r\\n]+)").find(output)?.groupValues?.get(1)?.trim()
                if (!clonedPath.isNullOrBlank()) {
                    val currentProfile = agentProfiles.active()
                    val updatedProfile = if (currentProfile != null) currentProfile.copy(projectPath = clonedPath)
                        else AgentProfile(name = clonedPath.substringAfterLast('/'), projectPath = clonedPath)
                    agentProfiles.save(updatedProfile)
                    agentProfiles.activeId = updatedProfile.id
                    openProjectIde()
                }
            }
        } else {
            Toast.makeText(this, "Git ${operation.action} failed: ${output.take(160)}", Toast.LENGTH_LONG).show()
        }
        runGitOperation("status")
    }

    private var firstRunWizardShowing = false

    private fun maybeStartFirstSession() {
        val svc = service ?: return
        if (!env.isInstalled() || installing) return
        // Show onboarding after Ubuntu provisioning on the first app launch.
        // setupDone() is already true by this point for a fresh install, so it must
        // not be used to suppress the first-run workspace wizard.
        if (!env.firstRunComplete) {
            showFirstRunSetup()
            return
        }
        val defaultKind = runCatching { SessionKind.valueOf(env.defaultSessionKind) }.getOrDefault(SessionKind.OPENCODE)
        if (svc.sessions.isEmpty()) {
            val savedProfile = if (pendingKind == null) agentProfiles.active() else null
            if (savedProfile != null) {
                val profileKind = runCatching { SessionKind.valueOf(savedProfile.agent) }.getOrDefault(defaultKind)
                openSession(profileKind, initCommand = profileLaunchCommand(savedProfile))
            } else {
                openSession(pendingKind ?: defaultKind)
            }
            pendingKind = null
        } else {
            pendingKind?.let { openSession(it); pendingKind = null }
        }
        maybeStartAutomaticEnvironmentUpdate()
        gitSidebar.refreshStatus()
    }

    /** First-launch configuration is completed before the first agent session is launched. */
    private fun showFirstRunSetup() {
        if (firstRunWizardShowing || isFinishing) return
        firstRunWizardShowing = true
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        fun field(label: String, value: String, hint: String, multiline: Boolean = false): EditText {
            panel.addView(TextView(this).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF9BCFF0.toInt())
                setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
            })
            return EditText(this).apply {
                setText(value)
                this.hint = hint
                textSize = 14f
                setSingleLine(!multiline)
                if (multiline) {
                    minLines = 3
                    maxLines = 5
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 9f)
                setTextColor(0xFFE7EEF6.toInt())
            }.also { panel.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        }

        panel.addView(TextView(this).apply {
            text = "Configure your development workspace before opening the terminal. You can change these choices later in Settings."
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
        })
        val profileName = field("PROFILE NAME", "My workspace", "e.g. Android projects")
        val projectPath = field("PROJECT DIRECTORY", "/root/projects", "Absolute Linux path")
        panel.addView(TextView(this).apply {
            text = "DEFAULT CODING AGENT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val agent = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("OpenCode 2 (recommended)", "Codex CLI", "Claude Code CLI", "Shell only"))
            setSelection(0)
        }
        panel.addView(agent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val model = field("MODEL (OPTIONAL)", "", "Leave blank to use the agent default")
        val instructions = field("PROJECT INSTRUCTIONS (OPTIONAL)", "", "Shared instructions for this profile", multiline = true)
        val autoUpdates = android.widget.CheckBox(this).apply {
            text = "Automatically check for app and Linux tool updates"
            isChecked = env.autoUpdate
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
            setPadding(0, (10 * dp).toInt(), 0, 0)
        }
        panel.addView(autoUpdates)

        panel.addView(TextView(this).apply {
            text = "GITHUB ACCOUNT"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF9BCFF0.toInt())
            setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
        })
        val connectGitHub = CheckBox(this).apply {
            text = "Sign in to GitHub during setup"
            isChecked = true
            setTextColor(0xFFD8E3EF.toInt())
            buttonTintList = android.content.res.ColorStateList.valueOf(0xFF69BFF0.toInt())
        }
        panel.addView(connectGitHub)
        panel.addView(TextView(this).apply {
            text = "GitHub sign-in lets you browse your repositories, clone projects and pull changes. The secure GitHub CLI browser/device login opens after you save this setup. You can skip this and connect later from the Git section."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
        })

        panel.addView(TextView(this).apply {
            text = "Cloud storage and provider sign-in are optional and can be connected later from Settings → Cloud connections & storage. Your projects and agent profiles remain on this device."
            textSize = 11f
            setTextColor(0xFF8293A6.toInt())
            setPadding(0, (8 * dp).toInt(), 0, (6 * dp).toInt())
        })
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(panel)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Welcome to ClydeVibe")
            .setView(scroll)
            .setCancelable(false)
            .setNegativeButton("Configure later") { _, _ ->
                Toast.makeText(this, "Workspace setup will appear again next time you open ClydeVibe.", Toast.LENGTH_LONG).show()
            }
            .setPositiveButton("Save and launch", null)
            .create()
        dialog.setOnDismissListener { firstRunWizardShowing = false }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = profileName.text.toString().trim().ifBlank { "My workspace" }
                val pathValue = projectPath.text.toString().trim()
                if (!pathValue.startsWith("/") || pathValue.contains("\n") || pathValue.contains("\r")) {
                    projectPath.error = "Enter an absolute Linux path, such as /root/projects"
                    return@setOnClickListener
                }
                val kind = when (agent.selectedItemPosition) {
                    1 -> SessionKind.CODEX
                    2 -> SessionKind.CLAUDE
                    3 -> SessionKind.SHELL
                    else -> SessionKind.OPENCODE
                }
                env.defaultSessionKind = kind.name
                env.autoUpdate = autoUpdates.isChecked
                val profile = AgentProfile(
                    name = name,
                    agent = kind.name,
                    projectPath = pathValue,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString().trim(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                env.firstRunComplete = true
                val shouldConnectGitHub = connectGitHub.isChecked
                dialog.dismiss()
                Toast.makeText(this, "Workspace configuration saved", Toast.LENGTH_SHORT).show()
                if (shouldConnectGitHub) {
                    // GitHub CLI stores credentials in the Ubuntu user environment;
                    // interactive browser/device login avoids collecting a token in the app.
                    openSession(SessionKind.SHELL, initCommand = "gh auth login --hostname github.com --git-protocol https\r")
                } else {
                    maybeStartFirstSession()
                }
            }
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.88f).toInt(),
        )
    }

    private fun maybeStartAutomaticEnvironmentUpdate() {
        if (!env.autoUpdate || !env.isInstalled() || !env.setupDone()) return
        val day = 24L * 60L * 60L * 1000L
        if (System.currentTimeMillis() - env.lastEnvironmentUpdateMs < day) return
        // Only run when an agent session is active (not during setup-only shell use).
        val svc = service ?: return
        if (svc.sessions.none { it.kind != SessionKind.SHELL && !it.userClosed }) return
        env.lastEnvironmentUpdateMs = System.currentTimeMillis()
        // Run quietly in a background shell tab without stealing focus.
        openSession(SessionKind.SHELL, makeCurrent = false, initCommand = "clydevibe-update; exit\r")
        Toast.makeText(this, "Updating packages in background…", Toast.LENGTH_SHORT).show()
    }

    // =========================================================================================
    // Sessions & tabs
    // =========================================================================================

    private fun openSession(kind: SessionKind, makeCurrent: Boolean = true, initCommand: String? = null) {
        val svc = service ?: run { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (!env.isInstalled()) { pendingKind = kind; pendingInitCommand = initCommand; return }
        if (makeCurrent) suppressAutoOpen = false
        val s = svc.createSession(kind, termView.gridCols, termView.gridRows)
        if (s == null) {
            Toast.makeText(this, "Could not start a session", Toast.LENGTH_LONG).show()
            return
        }
        if (initCommand != null) {
            // Background/one-shot commands should not leave an empty tab behind on exit.
            s.userClosed = true
            termView.postDelayed({
                if (s.isRunning) s.write(initCommand)
            }, 750)
        }
        if (makeCurrent || current == null || current?.isRunning != true) {
            current = s
            attachCurrent()
        } else {
            refreshTabs()
        }
    }

    private fun attachCurrent() {
        termView.session = current
        updateStatusBar()
        refreshTabs()
        termView.requestFocus()
        val physicalKeyboard = resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS
        if (physicalKeyboard) termView.hideKeyboard()
    }

    private fun switchAdjacentTab(delta: Int) {
        val list = service?.sessions?.filterNot { it.userClosed } ?: return
        if (list.isEmpty()) return
        val idx = list.indexOf(current).let { if (it < 0) 0 else it }
        val size = list.size
        val next = ((idx + delta) % size + size) % size
        current = list[next]
        attachCurrent()
    }

    private fun refreshTabs() {
        updateStatusBar()
        val svc = service
        tabsRow.removeAllViews()
        val list = svc?.sessions?.filterNot { it.userClosed } ?: return
        for ((i, s) in list.withIndex()) {
            val tab = TextView(this).apply {
                val prefix = when (s.kind) {
                    SessionKind.OPENCODE -> "OC"
                    SessionKind.CODEX -> "CX"
                    SessionKind.CLAUDE -> "CL"
                    SessionKind.SHELL -> "SH"
                }
                val active = s === current
                val dot = if (s.isRunning) "●" else "○"
                val suffix = if (s.isRunning) "" else " · exited"
                text = "$dot  ${i + 1} $prefix  ${s.title}$suffix"
                maxEms = 18
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = 12.5f
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(
                    when {
                        !s.isRunning -> 0xFFD5A64A.toInt()
                        active -> 0xFFEAF6FF.toInt()
                        else -> 0xFF9EADBD.toInt()
                    },
                )
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                contentDescription = "Tab ${i + 1} ${s.title}, ${if (s.isRunning) "running" else "exited"}"
                tooltipText = "${s.kind.label}: ${s.title}${if (s.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    if (current === s) showTabMenu(s, this) else { current = s; attachCurrent() }
                }
                setOnLongClickListener { showTabMenu(s, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (38 * dp).toInt())
            params.setMargins((3 * dp).toInt(), 0, (3 * dp).toInt(), 0)
            tabsRow.addView(tab, params)
        }
        refreshSessionRail()
    }

    private fun refreshSessionRail() {
        if (!isDesktopLayout || !::sessionRail.isInitialized) return
        sessionRail.removeAllViews()
        val sessions = service?.sessions?.filterNot { it.userClosed } ?: return
        sessions.forEachIndexed { index, session ->
            val active = session === current
            val kind = when (session.kind) {
                SessionKind.OPENCODE -> "OPENCODE"
                SessionKind.CODEX -> "CODEX"
                SessionKind.CLAUDE -> "CLAUDE"
                SessionKind.SHELL -> "SHELL"
            }
            val item = TextView(this).apply {
                text = (if (session.isRunning) "●  " else "○  ") +
                    (index + 1).toString() + "  " + kind + "\n" + session.title +
                    (if (session.isRunning) "" else "  · exited")
                textSize = 11.5f
                maxLines = 3
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(when {
                    !session.isRunning -> 0xFFD5A64A.toInt()
                    active -> 0xFFEAF6FF.toInt()
                    else -> 0xFF9EADBD.toInt()
                })
                background = roundedSurface(
                    if (active) 0xFF1A2A38.toInt() else 0xFF151C25.toInt(),
                    10f,
                    if (active) 0xFF31536B.toInt() else null,
                )
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt())
                isClickable = true
                isFocusable = true
                tooltipText = "$kind session: ${session.title}${if (session.isRunning) " (running)" else " (exited)"}. Click to switch; long-press for tab actions."
                setOnClickListener {
                    current = session
                    attachCurrent()
                }
                setOnLongClickListener { showTabMenu(session, it); true }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.setMargins(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
            sessionRail.addView(item, params)
        }
    }

    private fun showTabMenu(s: TerminalSession, anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "Rename tab")
        m.menu.add(0, 2, 1, "Duplicate tab")
        m.menu.add(0, 4, 2, "Restart tab")
        m.menu.add(0, 5, 3, "Close other tabs")
        m.menu.add(0, 3, 4, "Close tab")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> renameTab(s)
                2 -> openSession(s.kind)
                4 -> {
                    val kind = s.kind
                    service?.closeSession(s)
                    termView.postDelayed({ openSession(kind) }, 150)
                }
                5 -> {
                    val svc = service ?: return@setOnMenuItemClickListener true
                    svc.sessions.filter { it !== s }.forEach { svc.closeSession(it) }
                    current = s
                    attachCurrent()
                }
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
        m.menu.add(0, 7, 2, "New Claude Code tab")
        m.menu.add(0, 1, 3, "New shell")
        m.menu.add(0, 4, 4, "Set OpenCode as default")
        m.menu.add(0, 5, 5, "Set Codex as default")
        m.menu.add(0, 8, 6, "Set Claude Code as default")
        m.menu.add(0, 6, 7, "Set Shell as default")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> openSession(SessionKind.SHELL)
                2 -> openSession(SessionKind.CODEX)
                3 -> openSession(SessionKind.OPENCODE)
                7 -> openSession(SessionKind.CLAUDE)
                4 -> { env.defaultSessionKind = SessionKind.OPENCODE.name; Toast.makeText(this, "Default: OpenCode", Toast.LENGTH_SHORT).show() }
                5 -> { env.defaultSessionKind = SessionKind.CODEX.name; Toast.makeText(this, "Default: Codex", Toast.LENGTH_SHORT).show() }
                8 -> { env.defaultSessionKind = SessionKind.CLAUDE.name; Toast.makeText(this, "Default: Claude Code", Toast.LENGTH_SHORT).show() }
                6 -> { env.defaultSessionKind = SessionKind.SHELL.name; Toast.makeText(this, "Default: Shell", Toast.LENGTH_SHORT).show() }
            }
            true
        }
        m.show()
    }

    private fun showMainMenu(anchor: View) {
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
        }
        val dialog = AlertDialog.Builder(this).setTitle("ClydeVibe menu").setView(scroll)
            .setNegativeButton("Done", null).create()

        fun section(title: String, subtitle: String? = null) {
            content.addView(TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.1f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((3 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            })
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 11f
                setTextColor(0xFF8293A6.toInt())
                setPadding((3 * dp).toInt(), 0, 0, (5 * dp).toInt())
            })
        }
        fun action(label: String, description: String, id: Int) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 10f)
                isClickable = true
                isFocusable = true
                tooltipText = description
                setOnClickListener {
                    dialog.dismiss()
                    when (id) {
                38 -> openProjectIde()
                39 -> openLinuxDesktop()
                40 -> showSshConnectionDialog()
                41 -> showRdpConnectionDialog()
                37 -> showKeyboardShortcuts()
                36 -> showSettingsDialog()
                1 -> termView.pasteFromClipboard()
                2 -> changeFont(+1f)
                3 -> changeFont(-1f)
                22 -> { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                19 -> termView.sendRaw("\u0003")
                20 -> termView.sendRaw("\u000c")
                23 -> termView.selectAll()
                24 -> shareTerminalText()
                31 -> termView.showKeyboard()
                18 -> updateEverything()
                6 -> requestStorage()
                29 -> { current?.emulator?.clearScrollback(); Toast.makeText(this@MainActivity, "Scrollback cleared", Toast.LENGTH_SHORT).show() }
                33 -> { current?.emulator?.let { it.clearScreen(); it.clearScrollback() }; Toast.makeText(this@MainActivity, "Screen and scrollback cleared", Toast.LENGTH_SHORT).show() }
                25 -> confirmCloseAllTabs()
                9 -> showAbout()
                12 -> showExternalDevices()
                21 -> showSessionInfo()
                35 -> copyDiagnostics()
                13 -> showFindDialog()
                32 -> showSendTextDialog()
                14 -> { termView.copyAll(); Toast.makeText(this@MainActivity, "Terminal text copied", Toast.LENGTH_SHORT).show() }
                34 -> { copyVisibleScreen(); Toast.makeText(this@MainActivity, "Visible screen copied", Toast.LENGTH_SHORT).show() }
                15 -> termView.scrollToTop()
                16 -> termView.scrollToBottom()
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            row.addView(TextView(this).apply {
                text = description
                textSize = 10.5f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (5 * dp).toInt()
            content.addView(row, lp)
        }

        section("Workspace", "Projects, desktop and remote connections")
        action("Project IDE", "Browse projects and preview files.", 38)
        action("LXQt desktop", "Open the optional desktop in its own window.", 39)
        action("Connect via SSH", "Open a remote shell connection.", 40)
        action("Connect via RDP", "Open a remote desktop connection.", 41)
        section("Terminal", "Input, selection and screen controls")
        action("Paste", "Paste clipboard text into the terminal.", 1)
        action("Find in terminal", "Search the current terminal buffer.", 13)
        action("Send text…", "Send a block of text to the active session.", 32)
        action("Show keyboard", "Open the Android on-screen keyboard.", 31)
        action("Select all", "Select terminal text for copying.", 23)
        action("Copy visible screen", "Copy the current visible terminal screen.", 34)
        action("Copy all terminal text", "Copy the terminal buffer.", 14)
        action("Share terminal text", "Share terminal output with another app.", 24)
        action("Send Ctrl+C", "Send an interrupt to the active process.", 19)
        action("Clear screen", "Clear the visible terminal screen.", 20)
        action("Scroll to top", "Move to the start of terminal history.", 15)
        action("Scroll to bottom", "Return to the newest terminal output.", 16)
        section("Sessions & app", "Session controls, settings and support")
        action("Hardware keyboard shortcuts", "View available keyboard shortcuts.", 37)
        action("Close all tabs", "Close every terminal session.", 25)
        action("Session info", "Inspect the active session and terminal dimensions.", 21)
        action("Update everything now", "Update installed tools and check for app updates.", 18)
        action("Grant storage access", "Allow access to shared Android storage.", 6)
        action("External devices", "Manage USB and Bluetooth serial devices.", 12)
        action("Copy diagnostics", "Copy device and runtime details.", 35)
        action("Settings", "Open appearance, Linux, agent and device settings.", 36)
        action("About ClydeVibe", "View version and open-source runtime information.", 9)
        scroll.addView(content)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.9f).toInt(),
            (resources.displayMetrics.heightPixels * 0.84f).toInt(),
        )
    }

    /**
     * Dedicated settings hub. Quick terminal actions remain in the overflow menu;
     * persistent preferences and environment/device management live here.
     */
    private fun showSettingsDialog() {
        val settingsHost = FrameLayout(this).apply {
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categories = listOf(
            "Getting started", "Appearance", "Terminal & input", "Linux environment",
            "Developer workspace", "AI context", "AI agents", "Devices", "App & support"
        )
        val categoryPages = linkedMapOf<String, Pair<android.widget.ScrollView, LinearLayout>>()
        categories.forEach { category ->
            val pageContent = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt())
            }
            val pageScroll = android.widget.ScrollView(this).apply {
                isFillViewport = true
                visibility = if (category == "Getting started") View.VISIBLE else View.GONE
                setBackgroundColor(0xFF0D141D.toInt())
                addView(pageContent)
            }
            categoryPages[category] = pageScroll to pageContent
            settingsHost.addView(pageScroll, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        var content = categoryPages.getValue("Getting started").second
        fun categoryFor(title: String) = when (title) {
            "Getting started" -> "Getting started"
            "Appearance" -> "Appearance"
            "Terminal & input" -> "Terminal & input"
            "Linux environment" -> "Linux environment"
            "Developer workspace" -> "Developer workspace"
            "AI context" -> "AI context"
            "AI agents" -> "AI agents"
            "Devices" -> "Devices"
            "App & support" -> "App & support"
            else -> "App & support"
        }
        fun section(title: String, subtitle: String? = null) {
            content = categoryPages.getValue(categoryFor(title)).second
            val heading = TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(0xFF83CFFF.toInt())
                setPadding((2 * dp).toInt(), (15 * dp).toInt(), 0, (5 * dp).toInt())
            }
            content.addView(heading)
            if (subtitle != null) content.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(0xFF8293A6.toInt())
                setPadding((2 * dp).toInt(), 0, 0, (7 * dp).toInt())
            })
        }

        fun row(title: String, description: String? = null, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
                tooltipText = description ?: title
                setOnClickListener { action() }
            }
            item.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFFE7EEF6.toInt())
            })
            if (description != null) item.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        fun toggle(title: String, description: String, checked: Boolean, enabled: Boolean = true, changed: (Boolean) -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
                background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                isEnabled = enabled
            }
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (enabled) 0xFFE7EEF6.toInt() else 0xFF7A8A9B.toInt())
            })
            labels.addView(TextView(this).apply {
                text = description
                textSize = 11f
                setTextColor(if (enabled) 0xFF91A1B3.toInt() else 0xFF667789.toInt())
                setPadding(0, (2 * dp).toInt(), 0, 0)
            })
            item.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            item.addView(Switch(this).apply {
                isChecked = checked
                isEnabled = enabled
                contentDescription = title
                tooltipText = description
                setOnCheckedChangeListener { _, value -> changed(value) }
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (1 * dp).toInt()
            content.addView(item, lp)
            content.addView(View(this).apply { setBackgroundColor(0xFF263442.toInt()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (1 * dp).toInt()))
        }

        section("Getting started", "Reopen the guided workspace configuration at any time.")
        row("Workspace setup", "Configure your default agent, project directory, model, reusable instructions and update preferences.") {
            showFirstRunSetup()
        }

        section("Appearance", "Tune the terminal display.")
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        }
        val fontInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fontInfo.addView(TextView(this).apply {
            text = "Terminal font size"
            textSize = 14f
            setTextColor(0xFFE7EEF6.toInt())
        })
        val fontValue = TextView(this).apply {
            text = "${termView.fontSizeSp.toInt()} sp"
            textSize = 12f
            setTextColor(0xFF91A1B3.toInt())
        }
        fontInfo.addView(fontValue)
        fontRow.addView(fontInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun fontButton(label: String, delta: Float) = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            minWidth = (36 * dp).toInt()
            minHeight = (34 * dp).toInt()
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            textSize = 13f
            setTextColor(0xFFB8C6D6.toInt())
            background = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            tooltipText = when (label) {
                "−" -> "Decrease terminal font size."
                "+" -> "Increase terminal font size."
                else -> "Reset terminal font size."
            }
            setOnClickListener {
                if (delta == 0f) { termView.fontSizeSp = 14f; env.fontSizeSp = 14f }
                else changeFont(delta)
                fontValue.text = "${termView.fontSizeSp.toInt()} sp"
            }
        }
        fontRow.addView(fontButton("−", -1f))
        fontRow.addView(fontButton("+", 1f))
        fontRow.addView(fontButton("Reset", 0f))
        val fontLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fontLp.bottomMargin = (7 * dp).toInt()
        content.addView(fontRow, fontLp)

        section("Terminal & input")
        toggle(
            "Show extra keys row",
            if (shouldShowPhoneExtraKeys()) "Keep the on-screen Esc, Ctrl, Alt and navigation keys visible."
            else "Available on phone layouts; tablets and DeX use hardware keys.",
            env.showExtraKeys,
            enabled = shouldShowPhoneExtraKeys(),
        ) {
            env.showExtraKeys = it
            refreshExtraKeys()
        }
        toggle("Vibrate on terminal bell", "Haptic feedback when a terminal bell is received.", env.vibrateOnBell) {
            env.vibrateOnBell = it
        }
        toggle("Keep screen awake", "Prevent the display from sleeping while ClydeVibe is open.", env.keepScreenOn) {
            env.keepScreenOn = it
            applyKeepScreenOn()
        }
        toggle("Keep CPU awake", "Hold a wake lock while terminal sessions are running.", env.keepAwake) {
            env.keepAwake = it
            service?.refreshWakeLock()
        }
        row("Show on-screen keyboard", "Open the Android keyboard for text entry.") { termView.showKeyboard() }
        row("Clear terminal scrollback", "Remove scrollback history for the current session.") {
            current?.emulator?.clearScrollback()
            Toast.makeText(this, "Scrollback cleared", Toast.LENGTH_SHORT).show()
        }
        row("Reset terminal state", "Reset the current terminal screen and modes.") {
            current?.emulator?.reset()
            Toast.makeText(this, "Terminal reset", Toast.LENGTH_SHORT).show()
        }

        section("Linux environment", "Runtime options apply to newly opened sessions.")
        toggle("PRoot seccomp acceleration", "Experimental performance option; applies to new tabs.", env.useSeccomp) {
            env.useSeccomp = it
        }
        row("Grant shared storage access", "Allow the Linux environment to access /sdcard.") { requestStorage() }
        row("Run environment setup again", "Repair or refresh installed Linux tools without deleting your home folder.") {
            termView.sendRaw("clydevibe-setup\r")
            Toast.makeText(this, "Environment setup started in the current terminal", Toast.LENGTH_SHORT).show()
        }
        row("Reset Linux environment…", "Delete the Linux environment, projects and agent sign-ins, then reinstall.") { confirmReset() }

        section("Developer workspace", "Build software, manage source code, and connect AI tooling.")
        row("On-device project testing", "Detect the current project's toolchain, check available build tools, and run its tests or build inside Ubuntu/PRoot.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-test detect; clydevibe-test doctor\r")
        }
        row("Project extensions & plugins", "Create, install, enable, disable and explicitly run local extensions. Review code before enabling.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-plugin list\r")
        }
        row("Open developer tool manager", "Browse and install optional language, editor, database and DevOps tool packs.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-tools list\r")
        }
        row("Project profiles", "Save and apply reusable tool-pack profiles per project without storing credentials.") {
            val project = agentProfiles.active()?.projectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = project + "clydevibe-profile help\r")
        }
        row("Local and remote LLM setup", "Connect LM Studio or run a local llama.cpp model.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-llm help\r")
        }
        row("MCP servers and agent skills", "Configure MCP tools and create reusable project skills.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-mcp list; clydevibe-skill list\r")
        }
        row("Git and GitHub", "Open a shell with Git and GitHub CLI status.") {
            openSession(SessionKind.SHELL, initCommand = "git --version; gh auth status\r")
        }
        val activeProjectPath = agentProfiles.active()?.projectPath
        row("Git checkpoints & recovery", "Save a reversible snapshot before agent edits, inspect diffs and restore a checkpoint.") {
            val cd = activeProjectPath?.let { "cd ${shellQuote(it)} && " } ?: ""
            openSession(SessionKind.SHELL, initCommand = cd + "clydevibe-git status\r")
        }
        row("Cloud connections & storage", "Guided provider setup, connection checks, project backup and restore.") {
            openSession(SessionKind.SHELL, initCommand = "clydevibe-cloud wizard\r")
        }

        section("AI context", "Reduce prompt usage by summarizing older conversation history.")
        row("Compact active agent chat", "Send /compact to the current OpenCode, Codex or Claude Code session. This asks the agent to summarize older context and continue with a smaller history.") {
            when (current?.kind) {
                SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE -> {
                    termView.sendRaw("/compact\r")
                    Toast.makeText(this, "Context compaction requested", Toast.LENGTH_SHORT).show()
                }
                else -> Toast.makeText(this, "Open an OpenCode, Codex or Claude Code chat first.", Toast.LENGTH_LONG).show()
            }
        }

        section("AI agents", "Profiles and instructions are saved on this device and survive app and Linux environment updates.")
        row("Agent profiles & instructions", "Create named OpenCode, Codex, Claude Code or shell profiles with a project folder, model and reusable AGENTS.md instructions.") {
            showAgentProfilesDialog()
        }

        section("AI agents", "Choose which terminal session opens by default.")
        row("Default agent: ${runCatching { SessionKind.valueOf(env.defaultSessionKind).label }.getOrDefault("OpenCode")}", "OpenCode is recommended; Codex, Claude Code and Shell remain available.") {
            val choices = arrayOf("OpenCode", "Codex", "Claude Code", "Shell")
            val kinds = arrayOf(SessionKind.OPENCODE, SessionKind.CODEX, SessionKind.CLAUDE, SessionKind.SHELL)
            val selected = kinds.indexOfFirst { it.name == env.defaultSessionKind }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Default session")
                .setSingleChoiceItems(choices, selected) { dialog, which ->
                    env.defaultSessionKind = kinds[which].name
                    dialog.dismiss()
                    showSettingsDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        toggle("Automatic updates", "Check for ClydeVibe and Linux agent updates automatically.", env.autoUpdate) {
            env.autoUpdate = it
        }
        row("Update everything now", "Update Ubuntu packages, OpenCode, Codex and Claude Code when newer versions are available, and check for a ClydeVibe update.") { updateEverything() }

        section("Devices", "Connect external serial hardware and manage Android device settings.")
        row("USB / Bluetooth external devices", "Connect USB serial, Bluetooth SPP or BLE UART adapters.") { showExternalDevices() }
        row("Bluetooth & keyboard settings", "Open Android's Bluetooth and wireless settings.") { openDeviceSettings() }
        row("Android developer settings", "Open the system developer options page.") { openAdbSettings() }

        section("App & support")
        row("Session information", "Inspect the active session and terminal dimensions.") { showSessionInfo() }
        row("Copy diagnostics", "Copy device and runtime details without terminal output or project files.") { copyDiagnostics() }
        row("About ClydeVibe", "Version and open-source runtime information.") { showAbout() }
        val settingsShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF0D141D.toInt())
        }
        val categoryRail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt())
            setBackgroundColor(0xFF101923.toInt())
        }
        val categoryTabs = linkedMapOf<String, TextView>()
        var selectedCategory = "Getting started"
        fun selectCategory(category: String) {
            selectedCategory = category
            categories.forEach { name ->
                categoryPages.getValue(name).first.visibility = if (name == category) View.VISIBLE else View.GONE
                categoryTabs[name]?.apply {
                    setTextColor(if (name == category) 0xFF83CFFF.toInt() else 0xFF91A1B3.toInt())
                    setBackgroundColor(if (name == category) 0xFF1B2A38.toInt() else android.graphics.Color.TRANSPARENT)
                }
            }
        }
        categories.forEach { category ->
            val tab = TextView(this).apply {
                text = category
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(0xFF91A1B3.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * dp).toInt(), 0, (5 * dp).toInt(), 0)
                minHeight = (39 * dp).toInt()
                isClickable = true
                isFocusable = true
                tooltipText = category
                setOnClickListener { selectCategory(category) }
            }
            categoryTabs[category] = tab
            categoryRail.addView(tab, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (2 * dp).toInt() })
        }
        settingsShell.addView(categoryRail, LinearLayout.LayoutParams(
            (154 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT
        ))
        settingsShell.addView(View(this).apply {
            setBackgroundColor(0xFF263442.toInt())
        }, LinearLayout.LayoutParams((1 * dp).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))
        settingsShell.addView(settingsHost, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
        ))
        selectCategory(selectedCategory)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(settingsShell)
            .setNegativeButton("Done", null)
            .create()
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.96f).toInt(),
            (resources.displayMetrics.heightPixels * 0.92f).toInt(),
        )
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

    private fun showVibeCodingCommandCenter() {
        val session = current?.takeIf(::isAgentSession)
            ?: service?.sessions?.lastOrNull(::isAgentSession)
        if (session == null) {
            AlertDialog.Builder(this)
                .setTitle("Vibe coding")
                .setMessage("Start an AI session to send it a project prompt.")
                .setPositiveButton("Open OpenCode") { _, _ -> openSession(SessionKind.OPENCODE) }
                .setNeutralButton("Open Codex") { _, _ -> openSession(SessionKind.CODEX) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (session !== current) {
            current = session
            attachCurrent()
        }
        val templates = listOf(
            "Plan a feature" to "Act as my senior software engineer. Inspect the current project and understand its architecture before proposing anything. Do not edit files yet. Give me a concise implementation plan, files likely to change, risks, and tests to run. Ask only essential clarifying questions.\n\nFeature request: ",
            "Implement a feature" to "Implement the following request in the current project. First inspect the existing code and conventions, then make the smallest coherent change. Add or update regression tests, run relevant checks, fix failures, and summarize changed files and results. Preserve existing behavior unless the request requires changing it. Do not delete user data or perform destructive Git operations.\n\nRequest: ",
            "Debug a problem" to "Debug the following problem in the current project. Inspect the relevant code and reproduce the failure where possible. Identify the root cause before changing code, implement a focused fix, add a regression test, run relevant checks, and explain the result. Do not hide errors or replace a real fix with a workaround.\n\nProblem and reproduction: ",
            "Review code changes" to "Review the current project's uncommitted changes and recent diff as a senior engineer. Do not modify files. Prioritize concrete correctness bugs, regressions, security issues, data loss risks, and missing tests. Report findings first with file and line references; if there are no findings, say so and list remaining test gaps.",
            "Add regression tests" to "Inspect the project's test framework and existing coverage. Identify the most important untested behavior related to the current work, add focused regression tests, run them, and fix any failures. Avoid unrelated refactoring.",
            "Explain this project" to "Explore this repository and explain how the application is structured, its important execution paths, key modules, build and test commands, and where a developer should make common changes. Keep it concise and cite actual file paths."
        )
        AlertDialog.Builder(this)
            .setTitle("Vibe coding")
            .setItems(templates.map { it.first }.toTypedArray()) { _, which ->
                showVibePromptEditor(templates[which].first, templates[which].second)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showVibePromptEditor(title: String, template: String) {
        val target = current?.takeIf(::isAgentSession)
        val prompt = EditText(this).apply {
            setText(template)
            setSelection(text.length)
            hint = "Describe what you want the agent to do"
            minLines = 6
            maxLines = 14
            gravity = Gravity.TOP
            textSize = 14f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
            addView(TextView(this@MainActivity).apply {
                text = "Review the prompt, add your details, then send it to the active AI agent session."
                textSize = 12f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, 0, 0, (8 * dp).toInt())
            })
            addView(prompt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Send to agent") { _, _ ->
                val text = prompt.text.toString().trim()
                if (text.isBlank() || target == null || !target.isRunning) {
                    Toast.makeText(this, "The agent session is no longer available. Open the command center again.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (current !== target) {
                    current = target
                    attachCurrent()
                }
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe AI task", text))
                termView.pasteFromClipboard()
                termView.sendRaw("\r")
                Toast.makeText(this, "Prompt sent to ${target.kind.label}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun isAgentSession(session: TerminalSession): Boolean =
        session.isRunning && (session.kind == SessionKind.OPENCODE || session.kind == SessionKind.CODEX || session.kind == SessionKind.CLAUDE)

    private fun showSendTextDialog() {
        val input = EditText(this).apply {
            hint = "Text to send"
            isSingleLine = false
            minLines = 2
        }
        val padding = (16 * dp).toInt()
        input.setPadding(padding, padding / 2, padding, padding / 2)
        AlertDialog.Builder(this)
            .setTitle("Send text to terminal")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setPositiveButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text)
            }
            .setNeutralButton("Send + Enter") { _, _ ->
                val raw = input.text.toString()
                if (raw.isEmpty()) return@setNeutralButton
                val text = raw.replace("\r\n", "\r").replace("\n", "\r")
                termView.sendRaw(text + "\r")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun findInTerminal(query: String, forward: Boolean) {
        val q = query.trim()
        if (q.isEmpty()) return
        if (!termView.findInTerminal(q, forward)) {
            Toast.makeText(this, "No match found", Toast.LENGTH_SHORT).show()
        }
    }

    private fun changeFont(delta: Float) {
        termView.fontSizeSp = termView.fontSizeSp + delta
        env.fontSizeSp = termView.fontSizeSp
    }

    private fun applyKeepScreenOn() {
        termView.keepScreenOn = env.keepScreenOn
        if (env.keepScreenOn) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateEverything() {
        if (env.isInstalled()) {
            openSession(SessionKind.SHELL, makeCurrent = true, initCommand = "clydevibe-update\r")
            env.lastEnvironmentUpdateMs = System.currentTimeMillis()
            Toast.makeText(this, "Updating Ubuntu packages and newer coding-agent versions…", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Linux update skipped; checking ClydeVibe for an app update.", Toast.LENGTH_LONG).show()
        }
        checkAppUpdate(manual = true)
    }

    private fun maybeCheckAppUpdate() {
        // Run a lightweight background check on every fresh app launch.
        // AppUpdateManager performs network work off the UI thread and only
        // prompts when a newer public GitHub release with an APK is available.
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
                    if (manual) Toast.makeText(this, "ClydeVibe is already up to date", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val parts = result.split("|", limit = 2)
                val apkUrl = parts.getOrNull(1)
                AlertDialog.Builder(this)
                    .setTitle("ClydeVibe ${parts[0]} is available")
                    .setMessage(if (apkUrl == null || apkUrl == "no-apk") "An update is available, but no APK asset was published." else "Download and install the latest ClydeVibe APK?")
                    .setPositiveButton(if (apkUrl == null || apkUrl == "no-apk") "OK" else "Download") { _, _ ->
                        if (apkUrl != null && apkUrl != "no-apk") {
                            val permissionIntent = AppUpdateManager.installPermissionIntent(this)
                            if (permissionIntent != null) {
                                pendingAppUpdateUrl = apkUrl
                                try {
                                    startActivityForResult(permissionIntent, REQUEST_APP_INSTALL_PERMISSION)
                                } catch (e: Exception) {
                                    pendingAppUpdateUrl = null
                                    Toast.makeText(this, "Could not open install permission: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            } else downloadAppUpdate(apkUrl)
                        }
                    }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    private fun downloadAppUpdate(apkUrl: String) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (4 * dp).toInt())
        }
        val message = TextView(this).apply { text = "Downloading the ClydeVibe APK…" }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 1000
        }
        content.addView(message)
        content.addView(progress)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Updating ClydeVibe")
            .setView(content)
            .setCancelable(false)
            .create()
        dialog.show()
        AppUpdateManager.downloadAndInstall(this, apkUrl, { stage, fraction ->
            runOnUiThread {
                if (fraction < 0f) {
                    progress.isIndeterminate = true
                    message.text = stage
                } else {
                    progress.isIndeterminate = false
                    progress.progress = (fraction * 1000f).toInt().coerceIn(0, 1000)
                    message.text = if (fraction >= 1f) stage else "$stage — ${(fraction * 100).toInt().coerceIn(0, 100)}%"
                }
            }
        }) { error ->
            runOnUiThread {
                dialog.dismiss()
                if (error != null) Toast.makeText(this, "ClydeVibe download failed: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun showAgentProfilesDialog() {
        val profiles = agentProfiles.all()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
            setBackgroundColor(0xFF0D141D.toInt())
        }
        if (profiles.isEmpty()) {
            panel.addView(TextView(this).apply {
                text = "No saved agent profiles yet. Create one to remember your agent, project folder, model and project instructions."
                textSize = 13f
                setTextColor(0xFFB8C6D6.toInt())
                setPadding(0, 0, 0, (12 * dp).toInt())
            })
        }
        profiles.forEach { profile ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                background = roundedSurface(0xFF151F2A.toInt(), 12f)
            }
            item.addView(TextView(this).apply {
                text = profile.name
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFE7EEF6.toInt())
            })
            item.addView(TextView(this).apply {
                text = "${profile.agent}  ·  ${profile.projectPath}" + if (profile.model.isBlank()) "" else "  ·  ${profile.model}"
                textSize = 11f
                setTextColor(0xFF91A1B3.toInt())
                setPadding(0, (3 * dp).toInt(), 0, (5 * dp).toInt())
            })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun action(label: String, callback: () -> Unit) {
                actions.addView(Button(this@MainActivity).apply {
                    text = label
                    setOnClickListener { callback() }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            action("Launch") {
                agentProfiles.activeId = profile.id
                val kind = runCatching { SessionKind.valueOf(profile.agent) }.getOrDefault(SessionKind.OPENCODE)
                openSession(kind, initCommand = profileLaunchCommand(profile))
                gitSidebar.refreshStatus()
                Toast.makeText(this, "Launching ${profile.name}", Toast.LENGTH_SHORT).show()
            }
            action("Edit") { showAgentProfileEditor(profile) }
            action("Delete") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete ${profile.name}?")
                    .setMessage("This removes the saved profile from ClydeVibe. It does not delete the project or its AGENTS.md file.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        agentProfiles.delete(profile.id)
                        showAgentProfilesDialog()
                    }.show()
            }
            item.addView(actions)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (8 * dp).toInt()
            panel.addView(item, lp)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(panel) }
        AlertDialog.Builder(this)
            .setTitle("Agent profiles")
            .setView(scroll)
            .setNeutralButton("New profile") { _, _ -> showAgentProfileEditor(null) }
            .setNegativeButton("Done", null)
            .show()
    }

    private fun showAgentProfileEditor(existing: AgentProfile?) {
        val pad = (12 * dp).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun field(hintText: String, value: String, multiline: Boolean = false): EditText {
            val edit = EditText(this).apply {
                hint = hintText
                setText(value)
                textSize = 14f
                if (multiline) {
                    minLines = 4
                    maxLines = 10
                    gravity = Gravity.TOP
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                } else {
                    setSingleLine(true)
            }
            }
            form.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return edit
        }
        val name = field("Profile name", existing?.name.orEmpty())
        val agent = field("Agent: OPENCODE, CODEX, CLAUDE or SHELL", existing?.agent ?: "OPENCODE")
        val project = field("Absolute project folder (e.g. /root/projects/app)", existing?.projectPath ?: "/root")
        val model = field("Model (optional)", existing?.model.orEmpty())
        val instructions = field("Persistent project instructions", existing?.instructions.orEmpty(), true)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create agent profile" else "Edit agent profile")
            .setView(form)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val profileName = name.text.toString().trim()
                val agentName = agent.text.toString().trim().uppercase()
                val projectPath = project.text.toString().trim()
                if (profileName.isBlank() || agentName !in setOf("OPENCODE", "CODEX", "CLAUDE", "SHELL") ||
                    !projectPath.startsWith("/") || projectPath.contains("\n") || projectPath.contains("\r")) {
                    Toast.makeText(this, "Enter a name, a supported agent and an absolute project path.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val profile = AgentProfile(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = profileName,
                    agent = agentName,
                    projectPath = projectPath,
                    model = model.text.toString().trim(),
                    instructions = instructions.text.toString(),
                )
                agentProfiles.save(profile)
                agentProfiles.activeId = profile.id
                Toast.makeText(this, "Profile saved on this device", Toast.LENGTH_SHORT).show()
                showAgentProfilesDialog()
            }
            .show()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /** Applies a profile's instruction block without deleting user-authored AGENTS.md content. */
    private fun profileLaunchCommand(profile: AgentProfile): String {
        val begin = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->"
        val end = "<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->"
        val commands = ArrayList<String>()
        commands += "cd ${shellQuote(profile.projectPath)} || { echo 'Project folder is unavailable'; exec bash -l; }"
        commands += "mkdir -p .clydevibe"
        commands += "printf %s ${shellQuote(profile.instructions)} > .clydevibe/AGENT_INSTRUCTIONS.md"
        commands += "if [ -f AGENTS.md ]; then sed '/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_BEGIN -->$/,/^<!-- CLYDEVIBE_PROFILE_INSTRUCTIONS_END -->$/d' AGENTS.md > .clydevibe/AGENTS.md.tmp && mv .clydevibe/AGENTS.md.tmp AGENTS.md; else : > AGENTS.md; fi"
        if (profile.instructions.isNotBlank()) {
            commands += "printf '\\n$begin\\n' >> AGENTS.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> AGENTS.md"
            commands += "printf '\\n$end\\n' >> AGENTS.md"
        }
        // Claude Code reads CLAUDE.md; keep its generated block separate from user-authored text.
        val claudeBegin = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_BEGIN -->"
        val claudeEnd = "<!-- CLYDEVIBE_CLAUDE_INSTRUCTIONS_END -->"
        commands += "if [ -f CLAUDE.md ]; then sed '/^$claudeBegin$/,/^$claudeEnd$/d' CLAUDE.md > .clydevibe/CLAUDE.md.tmp && mv .clydevibe/CLAUDE.md.tmp CLAUDE.md; else : > CLAUDE.md; fi"
        if (profile.agent == "CLAUDE" && profile.instructions.isNotBlank()) {
            commands += "printf '\\n$claudeBegin\\n' >> CLAUDE.md"
            commands += "cat .clydevibe/AGENT_INSTRUCTIONS.md >> CLAUDE.md"
            commands += "printf '\\n$claudeEnd\\n' >> CLAUDE.md"
        }
        val agentCommand = when (profile.agent) {
            "CODEX" -> "codex"
            "CLAUDE" -> "claude"
            "SHELL" -> "bash -l"
            else -> "opencode"
        }
        val args = if (profile.model.isBlank() || profile.agent == "SHELL") "" else " --model ${shellQuote(profile.model)}"
        commands += "exec $agentCommand$args"
        return commands.joinToString("; ") + "\r"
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
            .setMessage("${manager.status()}\n\nBluetooth supports paired SPP plus BLE UART adapters. USB serial support uses chipset drivers for FTDI, CP210x, CH34x, PL2303, CDC-ACM, and others. After connecting, use `clydevibe-device` in OpenCode or a shell.")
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
            val settingsIntents = listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
            var opened = false
            for (settingsIntent in settingsIntents) {
                try {
                    startActivity(settingsIntent)
                    opened = true
                    break
                } catch (_: Exception) {
                    // OEM builds may omit either settings screen; try the next supported action.
                }
            }
            if (!opened) {
                Toast.makeText(this, "This device does not provide the storage-permission settings screen.", Toast.LENGTH_LONG).show()
                return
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
                    "Runs Ubuntu Linux in an unprivileged proot container inside this app, with Node.js, " +
                    "Codex CLI, Claude Code and OpenCode installed on first launch.\n\n" +
                    "proot is GPL-2.0-or-later; see NOTICE in the source.",
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareTerminalText() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            emu.getText(0, 0, (emu.totalLines() - 1).coerceAtLeast(0), (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Nothing to share", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { startActivity(Intent.createChooser(intent, "Share terminal text")) }
        catch (_: Exception) { Toast.makeText(this, "No app can share text", Toast.LENGTH_SHORT).show() }
    }

    private fun copyVisibleScreen() {
        val emu = current?.emulator ?: return
        val text = synchronized(emu.lock) {
            val start = (emu.totalLines() - emu.rows).coerceAtLeast(0)
            val end = (emu.totalLines() - 1).coerceAtLeast(start)
            emu.getText(start, 0, end, (emu.cols - 1).coerceAtLeast(0))
        }
        if (text.isNotEmpty()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("terminal-screen", text))
        }
    }

    private fun confirmCloseAllTabs() {
        val svc = service ?: return
        if (svc.sessions.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Close all tabs?")
            .setMessage("This will stop all running sessions.")
            .setPositiveButton("Close all") { _, _ ->
                suppressAutoOpen = true
                svc.sessions.toList().forEach { svc.closeSession(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Copies a privacy-safe support report. It deliberately excludes terminal output,
     * commands, environment variables, and Linux-home contents.
     */
    private fun copyDiagnostics() {
        val sessions = service?.sessions.orEmpty()
        val active = sessions.count { it.isRunning }
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val abi = try { env.arch } catch (_: Exception) { Build.SUPPORTED_ABIS.joinToString() }
        val terminalSize = current?.let { session ->
            synchronized(session.emulator.lock) { "${session.emulator.cols}x${session.emulator.rows}" }
        } ?: "none"
        val report = buildString {
            appendLine("ClydeVibe diagnostics")
            appendLine("App version: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("ABI: $abi")
            appendLine("Sessions: ${sessions.size} total, $active running")
            appendLine("Current terminal size: $terminalSize")
            appendLine("Current session kind: ${current?.kind?.name ?: "none"}")
            appendLine("External devices: ${service?.externalDevices?.status() ?: "unavailable"}")
            appendLine("Keep CPU awake: ${env.keepAwake}")
            appendLine("Keep screen on: ${env.keepScreenOn}")
            appendLine()
            appendLine("Privacy: this report contains device/app state only; no terminal text, commands, tokens, or credentials.")
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ClydeVibe diagnostics", report))
        Toast.makeText(this, "Privacy-safe diagnostics copied", Toast.LENGTH_SHORT).show()
    }

    private fun showSessionInfo() {
        val s = current
        val svc = service
        val msg = if (s == null || svc == null) {
            "No active session."
        } else {
            val details = synchronized(s.emulator.lock) {
                val emu = s.emulator
                "Size: ${emu.cols}x${emu.rows}\nHistory lines: ${emu.historySize()}\nMouse mode: ${emu.mouseMode}\nAlt screen: ${emu.altScreen}"
            }
            "Tab: ${s.title}\nKind: ${s.kind.label}\nRunning: ${s.isRunning}\nExit code: ${s.exitCode ?: "-"}\n$details\nFont size: ${"%.1f".format(env.fontSizeSp)}sp\n${svc.externalDevices?.status() ?: "Device bridge unavailable"}"
        }
        AlertDialog.Builder(this)
            .setTitle("Session info")
            .setMessage(msg)
            .setPositiveButton("Copy") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("session-info", msg))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    // =========================================================================================
    // TerminalSession.Listener
    // =========================================================================================

    override fun onSessionChanged(s: TerminalSession) {
        if (s === current) {
            termView.onSessionChanged()
            updateStatusBar()
        }
    }

    override fun onSessionTitle(s: TerminalSession) = refreshTabs()

    override fun onSessionBell(s: TerminalSession) {
        if (s === current && env.vibrateOnBell) termView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    override fun onSessionClipboard(s: TerminalSession, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
        Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    override fun onSessionOpenUrl(s: TerminalSession, url: String) = confirmOpenUrl(url)

    override fun onSessionFinished(s: TerminalSession, exitCode: Int) {
        finishGitOperation(s, exitCode)
        val svc = service
        if (s === current) Toast.makeText(this, "${s.title} exited ($exitCode)", Toast.LENGTH_SHORT).show()
        if (s === current) {
            current = svc?.sessions?.lastOrNull { !it.userClosed }
            if (current != null) attachCurrent()
            // Do not automatically respawn a session that exited. In particular, a PRoot
            // startup error can exit immediately; retrying here creates a rapid restart loop
            // that can make the app appear to crash. Keep the terminal visible for inspection
            // and let the user explicitly open a new session.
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