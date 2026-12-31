package dev.clydevibe.ui

import android.app.Activity
import android.content.res.Configuration
import dev.clydevibe.voice.WorkbenchWakeNavigation
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.clydevibe.env.AppEnv
import dev.clydevibe.env.LaunchBuilder
import dev.clydevibe.env.SessionKind
import dev.clydevibe.term.PtyNative
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** A separate, resizable Android window for the optional PRoot LXQt desktop. */
class LinuxDesktopActivity : Activity() {
    private val workbenchWake = WorkbenchWakeNavigation(this)
    private lateinit var env: AppEnv
    private lateinit var runtime: DesktopRuntime
    private lateinit var remoteRuntime: DesktopRuntime
    private lateinit var resizeRuntime: DesktopRuntime
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var web: WebView
    private lateinit var installButton: Button
    private lateinit var checkButton: Button
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private val main = Handler(Looper.getMainLooper())
    private var retryCount = 0
    private var pendingRdpCommand: String? = null
    private var activeGeometry: String? = null
    private var desktopSessionReady = false
    private var resizeInFlight = false
    private var pendingLiveResize = false
    private val liveResize = Runnable { applyLiveResize() }
    private val retryLoad = object : Runnable {
        override fun run() {
            if (isFinishing || !runtime.isRunning || retryCount++ > 60) return
            web.loadUrl(DESKTOP_URL)
            main.postDelayed(this, 1500)
        }
    }

    override fun onResume() { super.onResume(); workbenchWake.resume() }

    override fun onPause() { workbenchWake.pause(); super.onPause() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        env = AppEnv(this)
        runtime = DesktopRuntime(env)
        remoteRuntime = DesktopRuntime(env)
        resizeRuntime = DesktopRuntime(env)
        pendingRdpCommand = intent.getStringExtra(EXTRA_RDP_COMMAND)
        buildUi()
        updateInstalledState()
        if (isDesktopInstalled()) pendingRdpCommand?.let { command ->
            pendingRdpCommand = null
            openRdp(command)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        scheduleLiveResize()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingRdpCommand = intent.getStringExtra(EXTRA_RDP_COMMAND)
        if (isDesktopInstalled()) pendingRdpCommand?.let { command ->
            pendingRdpCommand = null
            openRdp(command)
        } else updateInstalledState()
    }

    private fun buildUi() {
        val dp = resources.displayMetrics.density
        fun px(n: Int) = (n * dp).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(8), px(12), px(8))
            setBackgroundColor(0xFF10151D.toInt())
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(TextView(this).apply {
            text = "LXQt desktop"
            textSize = 19f
            setTextColor(Color.WHITE)
            gravity = android.view.Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(0, px(48), 1f))
        installButton = Button(this).apply {
            text = "Install"
            tooltipText = "Install LXQt, VNC, SSH, and RDP tools into Ubuntu."
            setOnClickListener { installDesktop() }
        }
        checkButton = Button(this).apply {
            text = "Check"
            tooltipText = "Verify LXQt, X11, VNC, noVNC, SSH, and RDP components."
            setOnClickListener { checkDesktop() }
        }
        startButton = Button(this).apply {
            text = "Start"
            tooltipText = "Start the separate LXQt desktop window."
            setOnClickListener { startDesktop() }
        }
        stopButton = Button(this).apply {
            text = "Stop"
            tooltipText = "Stop the desktop and its local display server."
            setOnClickListener { stopDesktop() }
            isEnabled = false
        }
        bar.addView(installButton)
        bar.addView(checkButton)
        bar.addView(startButton)
        bar.addView(stopButton)
        root.addView(bar)
        status = TextView(this).apply {
            text = "Preparing Linux desktop…"
            textSize = 13f
            setTextColor(0xFFB7C4D2.toInt())
            setPadding(px(4), px(2), px(4), px(8))
        }
        root.addView(status)
        web = WebView(this).apply {
            setBackgroundColor(0xFF242A32.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun onReceivedError(
                    view: WebView,
                    request: android.webkit.WebResourceRequest,
                    error: android.webkit.WebResourceError,
                ) {
                    if (request.isForMainFrame && runtime.isRunning && retryCount < 24) {
                        main.removeCallbacks(retryLoad)
                        main.postDelayed(retryLoad, 1000)
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (url.startsWith("http://127.0.0.1:6080/")) main.removeCallbacks(retryLoad)
                }
            }
        }
        web.addOnLayoutChangeListener { _: View, _, _, _, _, _, _, _, _ -> scheduleLiveResize() }
        root.addView(web, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val logScroll = ScrollView(this).apply {
            isFillViewport = false
            addView(TextView(this@LinuxDesktopActivity).also { log = it })
        }
        log.apply {
            textSize = 11f
            setTextColor(0xFF9EABB9.toInt())
            setPadding(px(4), px(6), px(4), px(4))
            text = ""
        }
        root.addView(logScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(116)))
        setContentView(root)
    }

    private fun updateInstalledState() {
        val installed = isDesktopInstalled()
        installButton.isEnabled = !runtime.isRunning
        checkButton.isEnabled = !runtime.isRunning
        startButton.isEnabled = installed && !runtime.isRunning
        stopButton.isEnabled = runtime.isRunning
        status.text = when {
            runtime.isRunning -> "LXQt is starting. The desktop canvas will connect automatically."
            installed -> "LXQt is installed and ready to start in this window."
            else -> "Install LXQt with ready-to-use SSH and RDP launchers in the Ubuntu environment."
        }
    }

    private fun checkDesktop() {
        if (!env.isInstalled()) {
            status.text = "Complete Ubuntu setup before checking LXQt."
            return
        }
        checkButton.isEnabled = false
        status.text = "Checking LXQt and desktop dependencies…"
        log.text = ""
        runtime.run("clydevibe-desktop doctor", object : DesktopRuntime.Listener {
            override fun onOutput(text: String) = appendLog(text)
            override fun onFinished(code: Int?, error: String?) {
                updateInstalledState()
                status.text = if (error != null) "Desktop check failed: $error"
                    else if (code == 0) "LXQt desktop checks passed."
                    else "Desktop check failed (exit $code). Install or repair the desktop packages."
            }
        })
    }

    private fun installDesktop() {
        if (runtime.isRunning) return
        if (!env.isInstalled()) {
            status.text = "Finish the initial Ubuntu setup before installing LXQt."
            appendLog("Linux runtime is not ready yet (PRoot not found). Complete Ubuntu setup on the main screen first.\n")
            return
        }
        installButton.isEnabled = false
        checkButton.isEnabled = false
        startButton.isEnabled = false
        status.text = "Installing LXQt and the local desktop viewer…"
        appendLog("Installing LXQt, SSH, FreeRDP, TigerVNC and noVNC…\n")
        runtime.run(
            "clydevibe-desktop install",
            object : DesktopRuntime.Listener {
                override fun onOutput(text: String) = appendLog(text)
                override fun onFinished(code: Int?, error: String?) {
                    updateInstalledState()
                    if (code == 0 && error == null) {
                        val rdpCommand = pendingRdpCommand
                        pendingRdpCommand = null
                        if (rdpCommand != null) openRdp(rdpCommand)
                        else status.text = "LXQt installed. Select Start to open the desktop."
                        Toast.makeText(this@LinuxDesktopActivity, "LXQt installation complete", Toast.LENGTH_SHORT).show()
                    } else {
                        status.text = "Installation stopped${error?.let { ": $it" } ?: formatExit(code)}."
                        appendLog("\nInstallation failed. Check Ubuntu setup and network access, then try again.\n")
                    }
                }
            },
        )
    }

    private fun formatExit(code: Int?): String = when {
        code == null -> " (no exit status)"
        code < 0 -> " (signal ${-code})"
        else -> " (exit $code)"
    }

    private fun currentGeometry(): String {
        val config = resources.configuration
        val desktopLayout = LayoutPolicy.isDesktopLayout(config.screenWidthDp, config.orientation)
        val fallback = resources.displayMetrics
        val windowWidth = web.width.takeIf { it > 0 } ?: fallback.widthPixels
        val windowHeight = web.height.takeIf { it > 0 } ?: fallback.heightPixels
        return DesktopGeometry.forWindow(windowWidth, windowHeight, desktopLayout)
    }

    private fun scheduleLiveResize() {
        if (!desktopSessionReady || !runtime.isRunning) return
        main.removeCallbacks(liveResize)
        main.postDelayed(liveResize, 450)
    }

    private fun applyLiveResize() {
        if (!runtime.isRunning || !desktopSessionReady) return
        val geometry = currentGeometry()
        if (!DesktopLiveResize.shouldResize(desktopSessionReady, activeGeometry, geometry)) return
        if (DesktopLiveResize.parse(geometry) == null) return
        if (resizeInFlight) {
            pendingLiveResize = true
            return
        }
        resizeInFlight = true
        pendingLiveResize = false
        appendLog("Resizing the live LXQt display to $geometry…\n")
        resizeRuntime.run("clydevibe-desktop resize $geometry", object : DesktopRuntime.Listener {
            override fun onOutput(text: String) = appendLog(text)
            override fun onFinished(code: Int?, error: String?) {
                resizeInFlight = false
                if (error == null && code == 0) {
                    activeGeometry = geometry
                    status.text = "LXQt desktop ready ($geometry)."
                } else {
                    appendLog("Live resize was unavailable; the viewer continues scaling the current desktop.\n")
                    status.text = "LXQt is running. Window resize is using viewer scaling until the display can change."
                }
                if (pendingLiveResize) scheduleLiveResize()
            }
        })
    }

    private fun startDesktop(remoteCommand: String? = null) {
        if (runtime.isRunning) return
        retryCount = 0
        desktopSessionReady = false
        resizeInFlight = false
        pendingLiveResize = false
        main.removeCallbacks(liveResize)
        web.loadUrl("about:blank")
        val geometry = currentGeometry()
        activeGeometry = geometry
        var desktopReady = false
        var remoteStarted = false
        val startupOutput = StringBuilder()
        status.text = "Starting the LXQt display ($geometry)…"
        appendLog("Starting a supervised, loopback-only LXQt/VNC session…\n")
        main.postDelayed(retryLoad, 4500)
        runtime.run("CLYDEVIBE_DESKTOP_GEOMETRY=$geometry clydevibe-desktop start",
            object : DesktopRuntime.Listener {
                override fun onOutput(text: String) {
                    appendLog(text)
                    if (!desktopReady) {
                        startupOutput.append(text)
                        if (startupOutput.length > 8192) startupOutput.delete(0, startupOutput.length - 8192)
                        if (startupOutput.contains("LXQt desktop ready")) {
                            desktopReady = true
                            desktopSessionReady = true
                            main.removeCallbacks(retryLoad)
                            web.loadUrl(DESKTOP_URL)
                            scheduleLiveResize()
                        }
                    }
                    if (desktopReady && !remoteStarted && remoteCommand != null) {
                        remoteStarted = true
                        openRdp(remoteCommand)
                    }
                }
                override fun onFinished(code: Int?, error: String?) {
                    main.removeCallbacks(retryLoad)
                    main.removeCallbacks(liveResize)
                    desktopSessionReady = false
                    resizeRuntime.stop()
                    remoteRuntime.stop()
                    web.loadUrl("about:blank")
                    updateInstalledState()
                    if (error != null) status.text = "Desktop stopped: $error"
                    else if (code != 0) status.text = "Desktop stopped (exit $code)."
                    else status.text = "Desktop stopped."
                }
            },
        )
        updateInstalledState()
    }
    private fun stopDesktop() {
        main.removeCallbacks(retryLoad)
        main.removeCallbacks(liveResize)
        desktopSessionReady = false
        resizeRuntime.stop()
        runtime.stop()
        remoteRuntime.stop()
        web.loadUrl("about:blank")
        updateInstalledState()
        status.text = "Desktop stopped."
    }

    private fun openRdp(command: String) {
        if (!runtime.isRunning) {
            startDesktop(command)
            return
        }
        remoteRuntime.run("export DISPLAY=:1; exec $command", object : DesktopRuntime.Listener {
            override fun onOutput(text: String) = appendLog(text)
            override fun onFinished(code: Int?, error: String?) {
                if (error != null) appendLog("\nRDP stopped: $error\n")
                else if (code != 0) appendLog("\nRDP stopped (exit $code).\n")
            }
        })
    }

    private fun appendLog(text: String) {
        runOnUiThread {
            log.append(text)
            if (log.length() > 32_000) log.text = log.text.takeLast(24_000)
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(retryLoad)
        main.removeCallbacks(liveResize)
        runtime.close()
        remoteRuntime.close()
        resizeRuntime.close()
        web.destroy()
        super.onDestroy()
    }

    private fun fileExists(root: java.io.File, path: String) = java.io.File(root, path.removePrefix("/")).isFile

    private fun isDesktopInstalled() = fileExists(env.rootfs, "/usr/bin/Xtigervnc") &&
        fileExists(env.rootfs, "/usr/bin/startlxqt") && fileExists(env.rootfs, "/usr/bin/websockify") &&
        fileExists(env.rootfs, "/usr/share/novnc/vnc.html") && fileExists(env.rootfs, "/usr/bin/xdpyinfo") &&
        fileExists(env.rootfs, "/usr/bin/dbus-run-session") && fileExists(env.rootfs, "/usr/bin/curl") &&
        fileExists(env.rootfs, "/usr/bin/ssh") &&
        fileExists(env.rootfs, "/usr/bin/python3") &&
        fileExists(env.rootfs, "/usr/local/bin/clydevibe-vnc-resize") &&
        (fileExists(env.rootfs, "/usr/bin/xfreerdp") || fileExists(env.rootfs, "/usr/bin/xfreerdp3")) &&
        fileExists(env.rootfs, "/usr/local/bin/clydevibe-ssh-connect") &&
        fileExists(env.rootfs, "/usr/local/bin/clydevibe-rdp-connect")

    companion object {
        const val EXTRA_RDP_COMMAND = "dev.clydevibe.extra.RDP_COMMAND"
        private const val DESKTOP_URL = "http://127.0.0.1:6080/vnc.html?autoconnect=true&resize=scale&host=127.0.0.1&port=6080&path=websockify"
    }
}

/**
 * A process rooted in the app's existing Ubuntu/PRoot filesystem.
 * Uses the same native PTY launch path as terminals and project commands: Android's
 * Java ProcessBuilder cannot execute PRoot from the app's private data directory.
 */
private class DesktopRuntime(private val env: AppEnv) : AutoCloseable {
    interface Listener {
        fun onOutput(text: String)
        fun onFinished(code: Int?, error: String?)
    }

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "clydevibe-linux-desktop").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)
    @Volatile private var activePid = 0
    @Volatile private var active = false
    val isRunning: Boolean get() = active

    fun run(command: String, listener: Listener) {
        stop()
        if (!env.isInstalled()) {
            listener.onFinished(null, "Linux runtime is not installed yet; complete Ubuntu setup first")
            return
        }
        val runId = generation.incrementAndGet()
        active = true
        worker.execute {
            var childPid = 0
            var descriptor: ParcelFileDescriptor? = null
            try {
                val launch = LaunchBuilder.build(env, SessionKind.SHELL)
                val args = launch.args.dropLast(1) + listOf("--noprofile", "--norc", "-c", command)
                val pidOut = IntArray(1)
                val fd = PtyNative.open(
                    launch.cmd, launch.cwd, args.toTypedArray(), launch.env.toTypedArray(), 32, 160, pidOut,
                )
                if (fd < 0 || pidOut[0] <= 0) {
                    active = false
                    main.post { if (generation.get() == runId) listener.onFinished(null, "Could not start the Linux runtime") }
                    return@execute
                }
                childPid = pidOut[0]
                activePid = childPid
                if (generation.get() != runId) {
                    PtyNative.signal(childPid, 15)
                    PtyNative.waitFor(childPid)
                    return@execute
                }
                val pfd = ParcelFileDescriptor.adoptFd(fd)
                descriptor = pfd
                FileInputStream(pfd.fileDescriptor).use { stream ->
                    InputStreamReader(stream, Charsets.UTF_8).use { reader ->
                        val buffer = CharArray(4096)
                        while (true) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            if (count > 0) {
                                val text = String(buffer, 0, count)
                                    .replace(ANSI_CONTROL, "")
                                    .replace("\r\n", "\n")
                                    .replace('\r', '\n')
                                main.post { if (generation.get() == runId) listener.onOutput(text) }
                            }
                        }
                    }
                }
                val code = PtyNative.waitFor(childPid)
                if (activePid == childPid) activePid = 0
                if (generation.get() == runId) {
                    active = false
                    main.post { if (generation.get() == runId) listener.onFinished(code, null) }
                }
            } catch (failure: Exception) {
                if (childPid > 0) {
                    try { PtyNative.signal(childPid, 9) } catch (_: Exception) {}
                    try { PtyNative.waitFor(childPid) } catch (_: Exception) {}
                }
                if (activePid == childPid) activePid = 0
                if (generation.get() == runId) {
                    active = false
                    val message = failure.message ?: "Linux process failed"
                    main.post { if (generation.get() == runId) listener.onFinished(null, message) }
                }
            } catch (failure: LinkageError) {
                if (activePid == childPid) activePid = 0
                if (generation.get() == runId) {
                    active = false
                    main.post { if (generation.get() == runId) listener.onFinished(null, "Linux runtime is unavailable") }
                }
            } finally {
                try { descriptor?.close() } catch (_: IOException) {}
            }
        }
    }

    fun stop() {
        generation.incrementAndGet()
        active = false
        val pid = activePid
        activePid = 0
        if (pid > 0) {
            try { PtyNative.signal(pid, 15) } catch (_: Exception) {}
            Thread({
                try { PtyNative.waitFor(pid) } catch (_: Exception) {}
            }, "clydevibe-desktop-stop").start()
        }
    }

    override fun close() {
        stop()
        worker.shutdownNow()
    }

    private companion object {
        val ANSI_CONTROL = Regex("\\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007]*(?:\\u0007|\\u001B\\\\))")
    }
}
