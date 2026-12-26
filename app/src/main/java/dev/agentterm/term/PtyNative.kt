package dev.agentterm.term

/** Thin JNI binding over src/main/cpp/pty.c. No Android dependencies on purpose. */
object PtyNative {
    init {
        System.loadLibrary("agentterm")
    }

    /**
     * Forks [cmd] attached to a new PTY.
     * @return the master file descriptor, or -1 on failure. The child pid is stored in outPid[0].
     */
    @JvmStatic
    external fun open(
        cmd: String, cwd: String?, args: Array<String>, env: Array<String>,
        rows: Int, cols: Int, outPid: IntArray,
    ): Int

    @JvmStatic
    external fun setSize(fd: Int, rows: Int, cols: Int, xpix: Int, ypix: Int)

    /** Blocks until the child exits. Returns the exit code, or -signal. */
    @JvmStatic
    external fun waitFor(pid: Int): Int

    /** Sends [sig] to the child's process group and to the child. */
    @JvmStatic
    external fun signal(pid: Int, sig: Int)
}
