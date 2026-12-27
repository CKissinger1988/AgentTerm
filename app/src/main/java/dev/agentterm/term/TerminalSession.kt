package dev.agentterm.term

import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import dev.agentterm.env.LaunchSpec
import dev.agentterm.env.SessionKind
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One running process on a PTY plus its [TerminalEmulator]. Output is parsed on a reader thread;
 * [Listener] callbacks are always delivered on the main thread.
 */
class TerminalSession(
    val id: Int,
    val kind: SessionKind,
    private val spec: LaunchSpec,
    cols: Int,
    rows: Int,
    scrollback: Int,
    private val listener: Listener,
) : TerminalEmulator.Host {

    interface Listener {
        fun onSessionChanged(s: TerminalSession)
        fun onSessionTitle(s: TerminalSession)
        fun onSessionBell(s: TerminalSession)
        fun onSessionClipboard(s: TerminalSession, text: String)
        fun onSessionOpenUrl(s: TerminalSession, url: String)
        fun onSessionFinished(s: TerminalSession, exitCode: Int)
    }

    val emulator = TerminalEmulator(cols, rows, scrollback, this)

    @Volatile var title: String = kind.label
    @Volatile var exitCode: Int? = null
        private set
    @Volatile var userClosed: Boolean = false
        internal set

    private val mainHandler = Handler(Looper.getMainLooper())
    private val changedPosted = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "pty-writer-$id").apply { isDaemon = true } }

    private var pid = 0
    private var fd = -1
    private var pfd: ParcelFileDescriptor? = null
    private var output: FileOutputStream? = null

    val isRunning: Boolean get() = exitCode == null && pid > 0

    /** Spawns the process. Returns false if the PTY or fork failed. */
    fun start(): Boolean {
        val pidOut = IntArray(1)
        val master = PtyNative.open(
            spec.cmd, spec.cwd, spec.args.toTypedArray(), spec.env.toTypedArray(),
            emulator.rows, emulator.cols, pidOut,
        )
        if (master < 0) return false
        fd = master
        pid = pidOut[0]
        val p = ParcelFileDescriptor.adoptFd(master)
        pfd = p
        output = FileOutputStream(p.fileDescriptor)
        val input = FileInputStream(p.fileDescriptor)
        Thread({ readLoop(input) }, "pty-reader-$id").apply { isDaemon = true }.start()
        return true
    }

    private fun readLoop(input: FileInputStream) {
        val buf = ByteArray(32 * 1024)
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                emulator.process(buf, 0, n)
            }
        } catch (_: IOException) {
            // EIO when the slave side closes - normal end of session.
        }
        val code = PtyNative.waitFor(pid)
        exitCode = code
        mainHandler.post {
            closeFd()
            listener.onSessionFinished(this, code)
        }
    }

    fun write(text: String) = write(text.toByteArray(Charsets.UTF_8))

    override fun write(data: ByteArray) {
        if (closed.get()) return
        writer.execute {
            try {
                output?.write(data)
                output?.flush()
            } catch (_: IOException) {
            }
        }
    }

    fun resize(cols: Int, rows: Int, xpix: Int, ypix: Int) {
        if (cols < 2 || rows < 1) return
        emulator.resize(cols, rows)
        if (fd >= 0 && !closed.get()) PtyNative.setSize(fd, rows, cols, xpix, ypix)
    }

    /** Politely hangs up, then force-kills if the process lingers. */
    fun kill(userInitiated: Boolean = false) {
        if (userInitiated) userClosed = true
        if (pid <= 0 || exitCode != null) return
        PtyNative.signal(pid, 1 /* SIGHUP */)
        mainHandler.postDelayed({ if (exitCode == null) PtyNative.signal(pid, 9 /* SIGKILL */) }, 1500)
    }

    private fun closeFd() {
        if (closed.compareAndSet(false, true)) {
            writer.shutdown()
            try { pfd?.close() } catch (_: IOException) {}
        }
    }

    // ---- TerminalEmulator.Host (called from the reader thread) -----------------------------

    override fun onChanged() {
        if (changedPosted.compareAndSet(false, true)) {
            mainHandler.post {
                changedPosted.set(false)
                listener.onSessionChanged(this)
            }
        }
    }

    override fun onTitleChanged(title: String) {
        this.title = title.ifBlank { kind.label }
        mainHandler.post { listener.onSessionTitle(this) }
    }

    override fun onBell() { mainHandler.post { listener.onSessionBell(this) } }
    override fun onClipboardSet(text: String) { mainHandler.post { listener.onSessionClipboard(this, text) } }
    override fun onOpenUrl(url: String) { mainHandler.post { listener.onSessionOpenUrl(this, url) } }
}
