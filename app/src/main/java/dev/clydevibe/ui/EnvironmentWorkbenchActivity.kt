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
import android.widget.CheckBox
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
    private lateinit var projectRoot: File
    private var lastPreviewFingerprint: String? = null
    private var lastPreviewSessionId: Int? = null
    private var lastPreviewStartedAtMs: Long? = null
    private lateinit var output: TextView
    private lateinit var status: TextView
    private lateinit var hostSummary: TextView
    private lateinit var remoteHost: EditText
    private lateinit var remoteUser: EditText
    private lateinit var remotePort: EditText
    private lateinit var remotePath: EditText
    private lateinit var remoteTaskCommand: EditText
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
        projectRoot = if (requested == root || requested.path.startsWith(root.path + File.separator)) requested
            else File(root, "root")
        runner = ProjectCommandRunner(env, projectRoot)
        buildUi()
        refreshHostSummary()
        runTool("doctor")
    }

    override fun onResume() {
        super.onResume()
        if (::hostSummary.isInitialized) refreshHostSummary()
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
        val hostRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(6))
        }
        hostSummary = TextView(this).apply {
            text = "Checking Android host…"
            textSize = 11f
            setTextColor(0xffaebdca.toInt())
            maxLines = 2
        }
        hostRow.addView(hostSummary, LinearLayout.LayoutParams(0, -2, 1f))
        hostRow.addView(action("Host details") { showHostDetails() }, LinearLayout.LayoutParams(dp(96), dp(34)))
        root.addView(hostRow)
        status = TextView(this).apply {
            text = "Checking environment…"
            textSize = 12f
            setTextColor(0xffaebdca.toInt())
        }
        root.addView(status)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(action("Run doctor") { runTool("doctor") }, LinearLayout.LayoutParams(0, dp(38), 1f))
        actions.addView(action("List tools") { runTool("list") }, LinearLayout.LayoutParams(0, dp(38), 1f))
        actions.addView(action("Processes") { showProcessInventory() }, LinearLayout.LayoutParams(0, dp(38), 1f))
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
        remoteTaskCommand = remoteInput("Remote build/test command").apply { setText("npm test") }
        addRemoteField(root, "Host", remoteHost)
        addRemoteField(root, "User", remoteUser)
        addRemoteField(root, "Port", remotePort)
        addRemoteField(root, "Path", remotePath)
        addRemoteField(root, "Task", remoteTaskCommand)
        root.addView(action("Run remote task") { runRemoteTask(readRemoteProfile()) }, LinearLayout.LayoutParams(-1, dp(38)))
        val remoteActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        remoteActions.addView(action("Connect SSH") { connectRemote(readRemoteProfile()) }, LinearLayout.LayoutParams(0, dp(38), 1f))
        remoteActions.addView(action("Save profile") { saveRemoteProfile(readRemoteProfile()) }, LinearLayout.LayoutParams(0, dp(38), 1f))
        remoteActions.addView(action("Saved profiles") { showSavedRemoteProfiles() }, LinearLayout.LayoutParams(0, dp(38), 1f))
        remoteActions.addView(action("SSH key help") { showRemoteKeyHelp() }, LinearLayout.LayoutParams(0, dp(38), 1f))
        root.addView(remoteActions)
        val pushActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pushActions.addView(action("Preview push") { runRemoteSync(readRemoteProfile(), RemoteSyncDirection.PUSH, preview = true) },
            LinearLayout.LayoutParams(0, dp(38), 1f))
        pushActions.addView(action("Apply push") { runRemoteSync(readRemoteProfile(), RemoteSyncDirection.PUSH, preview = false) },
            LinearLayout.LayoutParams(0, dp(38), 1f))
        root.addView(pushActions)
        val pullActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pullActions.addView(action("Preview pull") { runRemoteSync(readRemoteProfile(), RemoteSyncDirection.PULL, preview = true) },
            LinearLayout.LayoutParams(0, dp(38), 1f))
        pullActions.addView(action("Apply pull") { runRemoteSync(readRemoteProfile(), RemoteSyncDirection.PULL, preview = false) },
            LinearLayout.LayoutParams(0, dp(38), 1f))
        root.addView(pullActions)
        root.addView(action("Browse remote files") { showRemoteBrowser(readRemoteProfile()) },
            LinearLayout.LayoutParams(-1, dp(38)))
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

    private fun refreshHostSummary() {
        val abis = android.os.Build.SUPPORTED_ABIS.toList()
        hostSummary.text = "Android host: " + android.os.Build.MODEL + " · " +
            AndroidHostDiagnostics.compatibilitySummary(abis, android.os.Build.VERSION.SDK_INT)
    }

    private fun showHostDetails() {
        AlertDialog.Builder(this)
            .setTitle("Android device compatibility")
            .setMessage(AndroidHostDiagnostics.collect(this, env.rootfs))
            .setPositiveButton("Close", null)
            .show()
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
            showRemoteInstallRequired()
            return
        }
        startRemoteTerminalCommand(
            profile,
            "SSH ${profile.username}@${profile.host}",
            profile.command(),
            "Connecting to ${profile.displayName}… Host-key approval and key passphrase prompts appear in the terminal.",
        )
    }

    private fun showRemoteInstallRequired() {
        AlertDialog.Builder(this)
            .setTitle("Remote tools are not installed")
            .setMessage("Install the Remote SSH toolchain to add OpenSSH and rsync locally. The remote Linux host must also have rsync installed. This does not create or store a private key.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Install") { _, _ -> runTool("install remote") }
            .show()
    }

    private fun showRemoteBrowser(profile: RemoteSshProfile?) {
        if (profile == null) return
        if (!File(env.rootfs, "usr/bin/ssh").isFile || !File(env.rootfs, "usr/bin/scp").isFile) {
            showRemoteInstallRequired()
            return
        }
        loadRemoteDirectory(profile, "")
    }

    private fun loadRemoteDirectory(profile: RemoteSshProfile, relativePath: String) {
        val command = runCatching { RemoteFileBrowserSupport.directoryCommand(profile, relativePath) }.getOrElse {
            Toast.makeText(this, it.message ?: "Invalid remote directory.", Toast.LENGTH_LONG).show()
            return
        }
        val captured = StringBuilder()
        status.text = "Listing remote files…"
        output.text = "Remote file browsing requires key-based SSH. Connect SSH first to approve the host key and unlock/configure your key."
        runner.run(command, object : ProjectCommandRunner.Listener {
            override fun onOutput(text: String) {
                if (captured.length < RemoteFileBrowserSupport.MAX_OUTPUT_CHARS) {
                    captured.append(text.take(RemoteFileBrowserSupport.MAX_OUTPUT_CHARS - captured.length))
                }
            }

            override fun onFinished(exitCode: Int?, error: String?) {
                val raw = captured.toString()
                if (error != null || exitCode != 0) {
                    output.text = DebugAssist.redact(raw).ifBlank {
                        "Remote listing failed. Connect SSH interactively first, approve the host key, and ensure key-based authentication is available."
                    }
                    status.text = error ?: "Remote listing failed · exit code ${exitCode ?: "unknown"}"
                    return
                }
                val listing = RemoteFileBrowserSupport.parseListing(raw)
                status.text = "Remote directory loaded · ${listing.entries.size} entries"
                showRemoteDirectory(profile, relativePath, listing)
            }
        })
    }

    private fun showRemoteDirectory(
        profile: RemoteSshProfile,
        relativePath: String,
        listing: RemoteFileBrowserSupport.Listing,
    ) {
        val labels = listing.entries.map { entry ->
            if (entry.isDirectory) "📁  ${entry.name}" else
                "${entry.name}  ·  ${formatRemoteSize(entry.sizeBytes)}"
        }.toTypedArray()
        val rootLabel = profile.remotePath.trimEnd('/').ifBlank { "/" }
        val pathLabel = if (relativePath.isBlank()) rootLabel else
            (if (rootLabel == "/") "" else rootLabel) + "/" + relativePath
        val builder = AlertDialog.Builder(this)
            .setTitle("Remote files · $pathLabel")
        if (listing.entries.isEmpty()) {
            builder.setMessage("This remote directory contains no regular files or subdirectories.")
        } else {
            builder.setItems(labels) { _, index ->
                val entry = listing.entries[index]
                val child = RemoteFileBrowserSupport.childPath(relativePath, entry.name)
                if (entry.isDirectory) loadRemoteDirectory(profile, child)
                else showRemoteFileActions(profile, child, entry)
            }
        }
        builder.setNegativeButton("Close", null)
        if (relativePath.isNotBlank()) {
            builder.setNeutralButton("Up one level") { _, _ ->
                loadRemoteDirectory(profile, RemoteFileBrowserSupport.parentPath(relativePath))
            }
        }
        builder.show()
        if (listing.truncated || listing.skippedEntries > 0) {
            Toast.makeText(this, "Showing the first ${listing.entries.size} safe entries; ${listing.skippedEntries} invalid entries skipped.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showRemoteFileActions(
        profile: RemoteSshProfile,
        relativePath: String,
        entry: RemoteFileBrowserSupport.Entry,
    ) {
        val builder = AlertDialog.Builder(this)
            .setTitle(entry.name)
            .setMessage("Remote path: ${profile.remotePath.trimEnd('/')}/$relativePath\nSize: ${formatRemoteSize(entry.sizeBytes)}\n\nOnly regular files are shown. Download copies this file into the current project; it does not modify the remote host.")
            .setNegativeButton("Close", null)
        if (entry.sizeBytes <= RemoteFileBrowserSupport.MAX_DOWNLOAD_BYTES) {
            builder.setPositiveButton("Download to project") { _, _ ->
                downloadRemoteFile(profile, relativePath, entry)
            }
        } else {
            builder.setNeutralButton("Too large to download", null)
        }
        builder.show()
    }

    private fun downloadRemoteFile(
        profile: RemoteSshProfile,
        relativePath: String,
        entry: RemoteFileBrowserSupport.Entry,
    ) {
        if (entry.sizeBytes > RemoteFileBrowserSupport.MAX_DOWNLOAD_BYTES) {
            Toast.makeText(this, "Remote files over 64 MB are not downloaded by this browser.", Toast.LENGTH_LONG).show()
            return
        }
        val project = runCatching { projectRoot.canonicalFile }.getOrNull()
        val root = runCatching { env.rootfs.canonicalFile }.getOrNull()
        if (project == null || root == null || !project.path.startsWith(root.path + File.separator)) {
            Toast.makeText(this, "Current project path is invalid.", Toast.LENGTH_LONG).show()
            return
        }
        val directory = runCatching { File(project, "remote-downloads").canonicalFile }.getOrNull()
            ?: return
        if (!directory.path.startsWith(project.path + File.separator)) {
            Toast.makeText(this, "Download directory escapes the project.", Toast.LENGTH_LONG).show()
            return
        }
        if (!directory.exists() && !directory.mkdirs()) {
            Toast.makeText(this, "Could not create the remote-downloads folder.", Toast.LENGTH_LONG).show()
            return
        }
        val fileName = System.currentTimeMillis().toString() + "-" +
            RemoteFileBrowserSupport.safeDownloadName(entry.name)
        val target = File(directory, fileName)
        val created = runCatching {
            target.canonicalPath.startsWith(directory.canonicalPath + File.separator) && target.createNewFile()
        }.getOrDefault(false)
        if (!created) {
            Toast.makeText(this, "Could not reserve a safe download path.", Toast.LENGTH_LONG).show()
            return
        }
        val localLinuxPath = "/" + target.relativeTo(root).path
        val command = runCatching {
            RemoteFileBrowserSupport.downloadCommand(profile, relativePath, localLinuxPath)
        }.getOrElse {
            target.delete()
            Toast.makeText(this, it.message ?: "Invalid remote file path.", Toast.LENGTH_LONG).show()
            return
        }
        val captured = StringBuilder()
        status.text = "Downloading ${entry.name}…"
        runner.run(command, object : ProjectCommandRunner.Listener {
            override fun onOutput(text: String) {
                if (captured.length < 16_000) captured.append(text.take(16_000 - captured.length))
            }

            override fun onFinished(exitCode: Int?, error: String?) {
                if (error != null || exitCode != 0 || !target.isFile || target.length() > RemoteFileBrowserSupport.MAX_DOWNLOAD_BYTES) {
                    target.delete()
                    output.text = DebugAssist.redact(captured.toString())
                    status.text = error ?: "Remote download failed · exit code ${exitCode ?: "unknown"}"
                } else {
                    output.text = "Downloaded remote file to project: remote-downloads/$fileName"
                    status.text = "Remote file downloaded · ${formatRemoteSize(target.length())}"
                }
            }
        })
    }

    private fun formatRemoteSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "%.1f KB".format(java.util.Locale.US, bytes / 1024.0)
        else -> "%.1f MB".format(java.util.Locale.US, bytes / (1024.0 * 1024.0))
    }

    private fun startRemoteTerminalCommand(
        profile: RemoteSshProfile,
        title: String,
        command: String,
        message: String,
    ): dev.clydevibe.term.TerminalSession? {
        val service = terminalService
        if (service == null) {
            Toast.makeText(this, "Terminal service is still starting. Try again in a moment.", Toast.LENGTH_LONG).show()
            return null
        }
        val session = service.createSession(SessionKind.SHELL, 100, 30, workingDirectory = "/root")
        if (session == null) {
            Toast.makeText(this, "Could not start the remote terminal session.", Toast.LENGTH_LONG).show()
            return null
        }
        session.customName = title
        session.workspaceName = "Remote"
        service.rememberWorkspace("Remote")
        service.saveSessionProfile(session)
        service.setActiveSession(session)
        session.write(command + "\r")
        output.text = message
        status.text = "Remote command started in a separate terminal session."
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        return session
    }

    private fun runRemoteTask(profile: RemoteSshProfile?) {
        if (profile == null) return
        if (!File(env.rootfs, "usr/bin/ssh").isFile) {
            showRemoteInstallRequired()
            return
        }
        val task = remoteTaskCommand.text.toString().trim()
        val command = runCatching { profile.taskCommand(task) }.getOrElse {
            Toast.makeText(this, it.message ?: "Invalid remote task.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Run remote build/test task?")
            .setMessage(
                "Host: ${profile.displayName}\nProject: ${profile.remotePath}\nCommand: $task\n\n" +
                    "This executes the command on the remote Linux host in the configured project directory."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Run task") { _, _ ->
                startRemoteTerminalCommand(
                    profile,
                    "Remote task · ${profile.host}",
                    command,
                    "Remote task started. Review its output and exit status in the terminal.",
                )
            }
            .show()
    }

    private fun runRemoteSync(profile: RemoteSshProfile?, direction: RemoteSyncDirection, preview: Boolean) {
        if (profile == null) return
        if (!File(env.rootfs, "usr/bin/ssh").isFile || !File(env.rootfs, "usr/bin/rsync").isFile) {
            showRemoteInstallRequired()
            return
        }
        val localPath = "/" + projectRoot.relativeTo(env.rootfs).path
        val applyCommand = runCatching {
            profile.rsyncCommand(localPath, direction, dryRun = false)
        }.getOrElse {
            Toast.makeText(this, it.message ?: "Could not prepare remote sync.", Toast.LENGTH_LONG).show()
            return
        }
        val command = if (preview) {
            runCatching { profile.rsyncCommand(localPath, direction, dryRun = true) }.getOrElse {
                Toast.makeText(this, it.message ?: "Could not prepare remote preview.", Toast.LENGTH_LONG).show()
                return
            }
        } else applyCommand
        val directionLabel = if (direction == RemoteSyncDirection.PUSH) "push" else "pull"
        if (preview) {
            lastPreviewFingerprint = null
            lastPreviewSessionId = null
            lastPreviewStartedAtMs = null
            val session = startRemoteTerminalCommand(
                profile,
                "Sync preview · $directionLabel · ${profile.host}",
                command,
                "Rsync dry-run preview started. Review every listed file in the terminal. Apply remains locked until this exact preview finishes successfully.",
            ) ?: return
            lastPreviewFingerprint = applyCommand
            lastPreviewSessionId = session.id
            lastPreviewStartedAtMs = session.startedAtMs
            return
        }
        val previewSession = terminalService?.sessions?.firstOrNull {
            it.id == lastPreviewSessionId && it.startedAtMs == lastPreviewStartedAtMs
        }
        val completedPreviewExitCode = if (previewSession == null) {
            val id = lastPreviewSessionId
            val startedAt = lastPreviewStartedAtMs
            if (id != null && startedAt != null) terminalService?.completedSessionExitCode(id, startedAt) else null
        } else null
        val previewMatches = RemoteSyncPreviewGate.canApply(
            lastPreviewFingerprint,
            applyCommand,
            lastPreviewSessionId,
            previewSession?.id ?: lastPreviewSessionId?.takeIf { completedPreviewExitCode != null },
            lastPreviewStartedAtMs,
            previewSession?.startedAtMs ?: lastPreviewStartedAtMs?.takeIf { completedPreviewExitCode != null },
            previewSession?.isRunning ?: (completedPreviewExitCode == null),
            previewSession?.exitCode ?: completedPreviewExitCode,
            System.currentTimeMillis(),
        )
        if (!previewMatches) {
            Toast.makeText(this, "Run and review a successful, recent preview for this exact host, path, project, and direction before applying.", Toast.LENGTH_LONG).show()
            return
        }
        val approval = CheckBox(this).apply {
            text = "I reviewed the rsync preview and approve overwriting matching files."
            setTextColor(0xffdce6f2.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val details = TextView(this).apply {
            text = if (direction == RemoteSyncDirection.PUSH) {
                "This copies the local project to the remote directory and can overwrite remote files with matching paths."
            } else {
                "This copies the remote project into the local workspace and can overwrite local files with matching paths."
            } + "\n\nNo destination files are deleted. Git metadata, build output, APKs, SSH material, and .env files are excluded."
            textSize = 12f
            setTextColor(0xffaebdca.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(details)
            addView(approval)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Apply remote project $directionLabel?")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply", null)
            .create()
        dialog.setOnShowListener {
            val apply = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            apply.isEnabled = false
            approval.setOnCheckedChangeListener { _, checked -> apply.isEnabled = checked }
            apply.setOnClickListener {
                dialog.dismiss()
                lastPreviewFingerprint = null
                lastPreviewSessionId = null
                lastPreviewStartedAtMs = null
                startRemoteTerminalCommand(
                    profile,
                    "Sync $directionLabel · ${profile.host}",
                    command,
                    "Applying the reviewed rsync transfer. Check the terminal for progress and any SSH prompts.",
                )
            }
        }
        dialog.show()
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
                "1. In the local ClydeVibe terminal, run: ssh-keygen -t ed25519 -C clydevibe\n\n" +
                    "2. Keep the private key inside Ubuntu at ~/.ssh/id_ed25519 and protect it with a passphrase. ClydeVibe does not read or copy the private key into a profile.\n\n" +
                    "3. Add ~/.ssh/id_ed25519.pub to the remote account's ~/.ssh/authorized_keys using your server's approved access method.\n\n" +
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

    /** Inspect Linux processes inside the selected Ubuntu/PRoot project environment. */
    private fun showProcessInventory() {
        status.text = "Inspecting Ubuntu processes…"
        output.text = ""
        val captured = StringBuilder()
        runner.run(
            "if command -v ps >/dev/null 2>&1; then " +
                "printf 'PID  PPID  STATE  ELAPSED  CPU%  MEM%  COMMAND\\n'; " +
                "COLUMNS=220 ps -ww -eo pid,ppid,stat,etime,pcpu,pmem,comm,args --sort=-pcpu | head -n 60; " +
                "else echo 'procps is not installed. Install the Core CLI / environment tools first.'; exit 127; fi",
            object : ProjectCommandRunner.Listener {
                override fun onOutput(text: String) {
                    if (captured.length < 32_000) captured.append(text.take(32_000 - captured.length))
                    output.text = DebugAssist.redact(captured.toString())
                }
                override fun onFinished(exitCode: Int?, error: String?) {
                    status.text = error ?: if (exitCode == 0) {
                        "Process inventory refreshed · up to 59 processes · read-only"
                    } else {
                        "Process inventory failed (exit ${exitCode ?: "unknown"})."
                    }
                }
            },
        )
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
