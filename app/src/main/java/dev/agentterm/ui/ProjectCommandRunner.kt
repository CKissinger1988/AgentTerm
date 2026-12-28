package dev.agentterm.ui

import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import dev.agentterm.env.AppEnv
import dev.agentterm.env.LaunchBuilder
import dev.agentterm.env.SessionKind
import dev.agentterm.term.PtyNative
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Runs a project command inside the app's Ubuntu/PRoot rootfs and streams plain text output. */
internal class ProjectCommandRunner(
    private val env: AppEnv,
    private val projectRoot: java.io.File,
) : AutoCloseable {
    interface Listener {
        fun onOutput(text: String)
        fun onFinished(exitCode: Int?, error: String?)
    }

    private val generation = AtomicInteger(0)
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "clydevibe-project-command").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var activePid = 0

    fun run(command: String, listener: Listener) {
        stop()
        val runId = generation.incrementAndGet()
        worker.execute {
            var childPid = 0
            var descriptor: ParcelFileDescriptor? = null
            try {
                val launch = LaunchBuilder.build(env, SessionKind.SHELL)
                val linuxProjectPath = "/" + projectRoot.relativeTo(env.rootfs).path
                val script = "cd ${shellQuote(linuxProjectPath)} && $command"
                val args = launch.args.dropLast(1) + listOf("--noprofile", "--norc", "-c", script)
                val pidOut = IntArray(1)
                val fd = PtyNative.open(launch.cmd, launch.cwd, args.toTypedArray(), launch.env.toTypedArray(), 32, 120, pidOut)
                if (fd < 0 || pidOut[0] <= 0) error("Could not start the Linux command")
                childPid = pidOut[0]
                activePid = childPid
                if (generation.get() != runId) {
                    PtyNative.signal(childPid, 15)
                    return@execute
                }

                val processDescriptor = ParcelFileDescriptor.adoptFd(fd)
                descriptor = processDescriptor
                FileInputStream(processDescriptor.fileDescriptor).use { stream ->
                    InputStreamReader(stream, Charsets.UTF_8).use { input ->
                        val chars = CharArray(4096)
                        while (true) {
                            val count = input.read(chars)
                            if (count <= 0) break
                            val output = String(chars, 0, count)
                                .replace(ANSI_CONTROL, "")
                                .replace("\r\n", "\n")
                                .replace('\r', '\n')
                            if (output.isNotEmpty()) main.post {
                                if (generation.get() == runId) listener.onOutput(output)
                            }
                        }
                    }
                }
                val code = PtyNative.waitFor(childPid)
                if (activePid == childPid) activePid = 0
                main.post {
                    if (generation.get() == runId) listener.onFinished(code, null)
                }
            } catch (failure: Exception) {
                if (childPid > 0) {
                    try { PtyNative.signal(childPid, 9) } catch (_: Exception) {}
                    try { PtyNative.waitFor(childPid) } catch (_: Exception) {}
                }
                if (activePid == childPid) activePid = 0
                main.post {
                    if (generation.get() == runId) listener.onFinished(null, failure.message ?: "Command failed")
                }
            } catch (failure: LinkageError) {
                if (activePid == childPid) activePid = 0
                main.post {
                    if (generation.get() == runId) listener.onFinished(null, "Linux runtime is unavailable")
                }
            } finally {
                try { descriptor?.close() } catch (_: IOException) {}
            }
        }
    }

    fun stop() {
        generation.incrementAndGet()
        val pid = activePid
        activePid = 0
        if (pid > 0) {
            try { PtyNative.signal(pid, 15) } catch (_: Exception) {}
        }
    }

    override fun close() {
        stop()
        worker.shutdownNow()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private companion object {
        val ANSI_CONTROL = Regex("\\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007]*(?:\\u0007|\\u001B\\\\))")
    }
}
