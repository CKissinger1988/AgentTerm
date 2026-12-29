package dev.clydevibe.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.clydevibe.MainActivity
import dev.clydevibe.env.AppEnv
import dev.clydevibe.env.SessionKind
import dev.clydevibe.service.TerminalService
import java.io.File

/** In-app view of the Ubuntu toolchain with explicit, user-triggered installs. */
class EnvironmentWorkbenchActivity : Activity() {
    private lateinit var runner: ProjectCommandRunner
    private lateinit var env: AppEnv
    private lateinit var output: TextView
    private lateinit var status: TextView
    private lateinit var remoteHost: EditText
    private lateinit var remoteUser: EditText
    private lateinit var remotePort: EditText
    private lateinit var remotePath: EditText
    private var terminalService: TerminalService? = null
    private var terminalBound = false

    private val terminalConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            terminalService = (binder as TerminalService.LocalBinder).service
        }
        override fun onServiceDisconnected(name: ComponentName) {
            terminalService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        env = AppEnv(this)
        val linuxPath = intent.getStringExtra(EXTRA_PROJECT).orEmpty().ifBlank { "/root" }
        val root = env.rootfs.canonicalFile
        val requested = File(root, linuxPath.trimStart('/')).canonicalFile
        val project = if (requested == root || requested.path.startsWith(root.path + File.separator)) requested
            else File(root, "root")
        runner = ProjectCommandRunner(env, project)
        buildUi()
        runTool("doctor")
    }

    override fun onStart() {
        super.onStart()
        if (!terminalBound) {
            terminalBound = bindService(Intent(this, TerminalService::class.java), terminalConnection, Context.BIND_AUTO_CREATE)
        }
    }

    override fun onStop() {
        if (terminalBound) {
            try { unbindService(terminalConnection) } catch (_: IllegalArgumentException) {}
            terminalBound = false
            terminalService = null
        }
        super.onStop()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(10))
            setBackgroundColor(0xff0b0f14.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Ubuntu environment & toolchains"
            textSize = 17f
            setTextColor(0xff83cfff.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(-1, dp(44)))
        status = TextView(this).apply {
            text = "Checking environment…"
            textSize = 12f
            setTextColor(0xffaebdca.toInt())
        }
        root.addView(status)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(action("Run doctor") { runTool("doctor") }, LinearLayout.LayoutParams(0, dp(38), 1f))
        actions.addView(action("List tools") { runTool("list") }, LinearLayout.LayoutParams(0, dp(38), 1f))
        actions.addView(action("Stop") { runner.stop(); status.text = "Stopping command…" }, LinearLayout.LayoutParams(0, dp(38), 1f))
        root.addView(actions)
        root.addView(TextView(this).apply {
            text = "Install toolchains"
            textSize = 13f
            setTextColor(0xff83cfff.toInt())
            setPadding(0, dp(12), 0, dp(4))
        })
        val profiles = listOf(
            "Core CLI" to "core", "Web / Node" to "web", "Python" to "python",
            "Native / C++" to "native", "Go" to "go", "Rust" to "rust",
            "Java / Gradle" to "java", "Databases" to "database",
            "MCP / agent tools" to "mcp", "Local LLM (llama.cpp)" to "llama",
            "Cloud tools" to "cloud", "Remote SSH" to "remote",
        )
        profiles.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { (label, profile) ->
                row.addView(action("Install $label") { runTool("install $profile") },
                    LinearLayout.LayoutParams(0, dp(38), 1f))
            }
            if (pair.size == 1) row.addView(TextView(this), LinearLayout.LayoutParams(0, dp(38), 1f))
            root.addView(row)
        }
        root.addView(TextView(this).apply {
            text = "Remote development (SSH)"
            textSize = 13f
            setTextColor(0xff83cfff.toInt())
            setPadding(0, dp(12), 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "Profiles store only host, user, port, and remote path. Passwords and private keys are never saved. SSH host-key approval and key passphrase prompts stay interactive in the terminal."
            textSize = 11f
            setTextColor(0xff9eafbf.toInt())
            setPadding(0, 0, 0, dp(6))
        })
        remoteHost = remoteInput("Host or IP address")
        remoteUser = remoteInput("SSH username")
        remotePort = remoteInput("Port").apply { setText("22"); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        remotePath = remoteInput("Remote project path").apply { setText("/root") }
        addRemoteField(root, "Host", remoteHost)
        addRemoteField(root, "User", remoteUser)
        addRemoteField(root, "Port", remotePort)
        addRemoteField(root, "Path", remotePath)
        val remoteActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        remoteActions.addView(action("Connect SSH") { connectRemote(readRemoteProfile()) }, LinearLayout.LayoutParams(0, dp(38), 1f))
        remoteActions.addView(action("Save profile") { saveRemoteProfile(readRemoteProfile()) }, LinearLayout.LayoutParams(0, dp(38), 1f))
        remoteActions.addView(action("Saved profiles") { showSavedRemoteProfiles() }, LinearLayout.LayoutParams(0, dp(38), 1f))
        remoteActions.addView(action("SSH key help") { showRemoteKeyHelp() }, LinearLayout.LayoutParams(0, dp(38), 1f))
        root.addView(remoteActions)
        output = TextView(this).apply {
            text = "Choose a toolchain to install. Package installation runs inside Ubuntu PRoot."
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(0xffd5e0eb.toInt())
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(0xff111923.toInt())
        }
        root.addView(ScrollView(this).apply { addView(output) },
            LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun remoteInput(hintText: String) = EditText(this).apply {
        hint = hintText
        isSingleLine = true
        textSize = 12f
        setTextColor(0xffdce6f2.toInt())
        setHintTextColor(0xff71849a.toInt())
        setPadding(dp(8), dp(4), dp(8), dp(4))
    }

    private fun addRemoteField(root: LinearLayout, caption: String, field: EditText) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@EnvironmentWorkbenchActivity).apply {
                text = caption
                textSize = 11f
                setTextColor(0xff91a4b8.toInt())
            }, LinearLayout.LayoutParams(dp(58), dp(38)))
            addView(field, LinearLayout.LayoutParams(0, dp(38), 1f))
        }
        root.addView(row, LinearLayout.LayoutParams(-1, dp(40)))
    }

    private fun readRemoteProfile(): RemoteSshProfile? {
        val port = remotePort.text.toString().trim().toIntOrNull()
        if (port == null) {
            Toast.makeText(this, "Enter a valid SSH port.", Toast.LENGTH_SHORT).show()
            return null
        }
        val profile = RemoteSshProfile(
            host = remoteHost.text.toString().trim(),
            username = remoteUser.text.toString().trim(),
            port = port,
            remotePath = remotePath.text.toString().trim(),
        )
        val error = profile.validationError()
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
            return null
        }
        return profile
    }

    private fun connectRemote(profile: RemoteSshProfile?) {
        if (profile == null) return
        if (!File(env.rootfs, "usr/bin/ssh").isFile) {
            AlertDialog.Builder(this)
                .setTitle("OpenSSH client is not installed")
                .setMessage("Install the Remote SSH toolchain first. This installs the OpenSSH client; it does not create or store a private key.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Install") { _, _ -> runTool("install remote") }
                .show()
            return
        }
        val service = terminalService
        if (service == null) {
            Toast.makeText(this, "Terminal service is still starting. Try again in a moment.", Toast.LENGTH_LONG).show()
            return
        }
        val session = service.createSession(SessionKind.SHELL, 100, 30, workingDirectory = "/root")
        if (session == null) {
            Toast.makeText(this, "Could not start an SSH terminal session.", Toast.LENGTH_LONG).show()
            return
        }
        session.customName = "SSH ${profile.username}@${profile.host}"
        session.workspaceName = "Remote"
        service.rememberWorkspace("Remote")
        service.saveSessionProfile(session)
        service.setActiveSession(session)
        session.write(profile.command() + "\r")
        output.text = "Connecting to ${profile.displayName}…\n\nSSH host-key approval and private-key passphrase prompts will appear in the terminal. No password or key is stored by ClydeVibe."
        status.text = "Remote SSH session started. Switch to the terminal to approve the host key and complete authentication."
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun saveRemoteProfile(profile: RemoteSshProfile?) {
        if (profile == null) return
        val prefs = getSharedPreferences("remote_development", MODE_PRIVATE)
        val profiles = loadRemoteProfiles().filterNot {
            it.host == profile.host && it.username == profile.username && it.port == profile.port && it.remotePath == profile.remotePath
        }.toMutableList()
        profiles.add(profile)
        val encoded = profiles.map { item ->
            org.json.JSONObject()
                .put("host", item.host)
                .put("username", item.username)
                .put("port", item.port)
                .put("remotePath", item.remotePath)
                .toString()
        }.toSet()
        prefs.edit().putStringSet("ssh_profiles", encoded).apply()
        status.text = "Saved SSH profile ${profile.displayName}. No credentials were stored."
    }

    private fun loadRemoteProfiles(): List<RemoteSshProfile> {
        val encoded = getSharedPreferences("remote_development", MODE_PRIVATE)
            .getStringSet("ssh_profiles", emptySet()).orEmpty().toList()
        return encoded.mapNotNull { raw ->
            runCatching {
                val item = org.json.JSONObject(raw)
                RemoteSshProfile(
                    host = item.getString("host"),
                    username = item.getString("username"),
                    port = item.optInt("port", 22),
                    remotePath = item.optString("remotePath", "/root"),
                ).takeIf { it.validationError() == null }
            }.getOrNull()
        }
    }

    private fun showRemoteKeyHelp() {
        AlertDialog.Builder(this)
            .setTitle("SSH key authentication")
            .setMessage(
                "1. In the local ClydeVibe terminal, run: ssh-keygen -t ed25519 -C clydevibe\\n\\n" +
                    "2. Keep the private key inside Ubuntu at ~/.ssh/id_ed25519 and protect it with a passphrase. ClydeVibe does not read or copy the private key into a profile.\\n\\n" +
                    "3. Add ~/.ssh/id_ed25519.pub to the remote account's ~/.ssh/authorized_keys using your server's approved access method.\\n\\n" +
                    "4. Connect from this panel. SSH will ask you to verify the server host key and, when needed, enter your key passphrase in the terminal. Never share the private key."
            )
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showSavedRemoteProfiles() {
        val profiles = loadRemoteProfiles()
        if (profiles.isEmpty()) {
            Toast.makeText(this, "No saved SSH profiles yet.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Saved remote environments")
            .setItems(profiles.map { "${it.displayName} · ${it.remotePath}" }.toTypedArray()) { _, index ->
                val selected = profiles[index]
                remoteHost.setText(selected.host)
                remoteUser.setText(selected.username)
                remotePort.setText(selected.port.toString())
                remotePath.setText(selected.remotePath)
                connectRemote(selected)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun runTool(arguments: String) {
        status.text = "Running clydevibe-tools $arguments…"
        output.text = ""
        runner.run("clydevibe-tools $arguments", object : ProjectCommandRunner.Listener {
            override fun onOutput(text: String) { output.append(text) }
            override fun onFinished(exitCode: Int?, error: String?) {
                status.text = error ?: "Finished with exit code ${exitCode ?: "unknown"}"
            }
        })
    }

    private fun action(label: String, callback: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 11f
        gravity = Gravity.CENTER
        setTextColor(0xffdceeff.toInt())
        setPadding(dp(5), dp(5), dp(5), dp(5))
        setBackgroundColor(0xff1b3448.toInt())
        isClickable = true
        isFocusable = true
        setOnClickListener { callback() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        runner.close()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PROJECT = "dev.clydevibe.ENVIRONMENT_PROJECT"
    }
}
