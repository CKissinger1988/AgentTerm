package dev.clydevibe.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** A separate, resizable Android window for the optional PRoot LXQt desktop. */
class LinuxDesktopActivity : Activity() {
    private lateinit var env: AppEnv
    private lateinit var runtime: DesktopRuntime
    private lateinit var remoteRuntime: DesktopRuntime
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var web: WebView
    private lateinit var installButton: Button
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private val main = Handler(Looper.getMainLooper())
    private var retryCount = 0
    private var pendingRdpCommand: String? = null
    private val retryLoad = object : Runnable {
        override fun run() {
            if (isFinishing || !runtime.isRunning || retryCount++ > 24) return
            web.loadUrl(DESKTOP_URL)
            main.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        env = AppEnv(this)
        runtime = DesktopRuntime(env)
        remoteRuntime = DesktopRuntime(env)
        pendingRdpCommand = intent.getStringExtra(EXTRA_RDP_COMMAND)
        buildUi()
        updateInstalledState()
        if (isDesktopInstalled()) pendingRdpCommand?.let { command ->
            pendingRdpCommand = null
            openRdp(command)
        }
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
        startButton.isEnabled = installed && !runtime.isRunning
        stopButton.isEnabled = runtime.isRunning
        status.text = when {
            runtime.isRunning -> "LXQt is starting. The desktop canvas will connect automatically."
            installed -> "LXQt is installed and ready to start in this window."
            else -> "Install LXQt with ready-to-use SSH and RDP launchers in the Ubuntu environment."
        }
    }

    private fun installDesktop() {
        if (runtime.isRunning) return
        installButton.isEnabled = false
        startButton.isEnabled = false
        status.text = "Installing LXQt and the local desktop viewer…"
        appendLog("Installing LXQt, SSH, FreeRDP, TigerVNC and noVNC…\n")
        runtime.run(
            "export DEBIAN_FRONTEND=noninteractive; apt-get update && apt-get install -y --no-install-recommends " +
                "lxqt-core openbox pcmanfm-qt qterminal dbus-x11 tigervnc-standalone-server " +
                "novnc websockify xterm x11-utils fonts-dejavu-core xdg-utils openssh-client freerdp2-x11 && " +
                "install -d -m 0755 /usr/local/bin /root/Desktop && " +
                "cat > /usr/local/bin/clydevibe-ssh-connect <<'EOF'\n" +
                "#!/bin/sh\nexec xterm -title 'SSH connection' -e bash -lc 'read -r -p \"Host (user@host): \" target; " +
                "[ -n \"\$target\" ] || exit 0; read -r -p \"Port [22]: \" port; " +
                "[ -n \"\$port\" ] || port=22; exec ssh -p \"\$port\" -- \"\$target\"'\nEOF\n" +
                "cat > /usr/local/bin/clydevibe-rdp-connect <<'EOF'\n" +
                "#!/bin/sh\nexec xterm -title 'RDP connection' -e bash -lc 'read -r -p \"Server (host[:port]): \" host; " +
                "[ -n \"\$host\" ] || exit 0; read -r -p \"Username: \" user; " +
                "[ -n \"\$user\" ] || exit 0; exec xfreerdp /v:\"\$host\" /u:\"\$user\" /dynamic-resolution /cert:tofu'\nEOF\n" +
                "chmod 0755 /usr/local/bin/clydevibe-ssh-connect /usr/local/bin/clydevibe-rdp-connect && " +
                "cat > /root/Desktop/SSH-Connect.desktop <<'EOF'\n" +
                "[Desktop Entry]\nType=Application\nName=SSH connection\nComment=Connect to a host using OpenSSH\nExec=/usr/local/bin/clydevibe-ssh-connect\nIcon=utilities-terminal\nTerminal=false\nCategories=Network;\nEOF\n" +
                "cat > /root/Desktop/RDP-Connect.desktop <<'EOF'\n" +
                "[Desktop Entry]\nType=Application\nName=RDP connection\nComment=Connect to a Windows or RDP host using FreeRDP\nExec=/usr/local/bin/clydevibe-rdp-connect\nIcon=computer\nTerminal=false\nCategories=Network;\nEOF\n" +
                "chmod 0755 /root/Desktop/SSH-Connect.desktop /root/Desktop/RDP-Connect.desktop",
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
                        status.text = "Installation stopped${error?.let { ": $it" } ?: " (exit $code)"}."
                        appendLog("\nInstallation failed.\n")
                    }
                }
            },
        )
    }

    private fun startDesktop(remoteCommand: String? = null) {
        if (runtime.isRunning) return
        retryCount = 0
        web.loadUrl("about:blank")
        val script = """
            set -eu
            mkdir -p /tmp/clydevibe-xdg-runtime
            chmod 700 /tmp/clydevibe-xdg-runtime
            export XDG_RUNTIME_DIR=/tmp/clydevibe-xdg-runtime
            export DISPLAY=:1
            Xtigervnc :1 -localhost -SecurityTypes None -ac -geometry 1440x900 -depth 24 -rfbport 5901 -desktop 'ClydeVibe LXQt' &
            vnc_pid=${'$'}!
            trap 'kill ${'$'}vnc_pid 2>/dev/null || true' EXIT INT TERM
            n=0
            while [ ${'$'}n -lt 30 ]; do
                if xdpyinfo -display :1 >/dev/null 2>&1; then break; fi
                n=${'$'}((n + 1)); sleep 1
            done
            dbus-run-session -- startlxqt &
            ${remoteCommand?.plus(" &") ?: ""}
            exec websockify --web=/usr/share/novnc 127.0.0.1:6080 127.0.0.1:5901
        """.trimIndent()
        status.text = "Starting the LXQt display…"
        appendLog("Starting a private, loopback-only VNC display…\n")
        runtime.run(script, object : DesktopRuntime.Listener {
            override fun onOutput(text: String) = appendLog(text)
            override fun onFinished(code: Int?, error: String?) {
                main.removeCallbacks(retryLoad)
                web.loadUrl("about:blank")
                updateInstalledState()
                if (error != null) status.text = "Desktop stopped: $error"
                else if (code != 0) status.text = "Desktop stopped (exit $code)."
            }
        })
        updateInstalledState()
        main.postDelayed(retryLoad, 4500)
    }

    private fun stopDesktop() {
        main.removeCallbacks(retryLoad)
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
        runtime.close()
        remoteRuntime.close()
        web.destroy()
        super.onDestroy()
    }

    private fun fileExists(root: java.io.File, path: String) = java.io.File(root, path.removePrefix("/")).isFile

    private fun isDesktopInstalled() = fileExists(env.rootfs, "/usr/bin/Xtigervnc") &&
        fileExists(env.rootfs, "/usr/bin/websockify") && fileExists(env.rootfs, "/usr/share/novnc/vnc.html") &&
        fileExists(env.rootfs, "/usr/bin/ssh") && fileExists(env.rootfs, "/usr/bin/xfreerdp") &&
        fileExists(env.rootfs, "/usr/local/bin/clydevibe-ssh-connect") &&
        fileExists(env.rootfs, "/usr/local/bin/clydevibe-rdp-connect")

    companion object {
        const val EXTRA_RDP_COMMAND = "dev.clydevibe.extra.RDP_COMMAND"
        private const val DESKTOP_URL = "http://127.0.0.1:6080/vnc.html?autoconnect=true&resize=scale&host=127.0.0.1&port=6080&path=websockify"
    }
}

/** A process rooted in the app's existing Ubuntu/PRoot filesystem. */
private class DesktopRuntime(private val env: AppEnv) : AutoCloseable {
    interface Listener {
        fun onOutput(text: String)
        fun onFinished(code: Int?, error: String?)
    }

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "clydevibe-linux-desktop").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)
    @Volatile private var process: Process? = null
    @Volatile private var active = false
    val isRunning: Boolean get() = active

    fun run(command: String, listener: Listener) {
        stop()
        val runId = generation.incrementAndGet()
        active = true
        worker.execute {
            try {
                val launch = LaunchBuilder.build(env, SessionKind.SHELL)
                val args = launch.args.dropLast(1) + listOf("--noprofile", "--norc", "-c", command)
                val builder = ProcessBuilder(listOf(launch.cmd) + args)
                    .directory(java.io.File(launch.cwd))
                    .redirectErrorStream(true)
                launch.env.forEach { entry ->
                    val split = entry.indexOf('=')
                    if (split > 0) builder.environment()[entry.substring(0, split)] = entry.substring(split + 1)
                }
                if (generation.get() != runId) return@execute
                val child = builder.start()
                process = child
                BufferedReader(InputStreamReader(child.inputStream, Charsets.UTF_8)).use { reader ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        if (count > 0) {
                            val text = String(buffer, 0, count)
                            main.post { if (generation.get() == runId) listener.onOutput(text) }
                        }
                    }
                }
                val code = child.waitFor()
                if (process === child) process = null
                if (generation.get() == runId) {
                    active = false
                    main.post { if (generation.get() == runId) listener.onFinished(code, null) }
                }
            } catch (failure: Exception) {
                process = null
                if (generation.get() == runId) {
                    active = false
                    val message = failure.message ?: "Linux process failed"
                    main.post { if (generation.get() == runId) listener.onFinished(null, message) }
                }
            }
        }
    }

    fun stop() {
        generation.incrementAndGet()
        active = false
        process?.let { child ->
            child.destroy()
            Thread({
                try { if (!child.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) child.destroyForcibly() }
                catch (_: InterruptedException) { child.destroyForcibly(); Thread.currentThread().interrupt() }
            }, "clydevibe-desktop-stop").start()
        }
        process = null
    }

    override fun close() {
        stop()
        worker.shutdownNow()
    }
}
