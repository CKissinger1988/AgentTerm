import dev.agentterm.term.PtyNative
import java.io.FileDescriptor
import java.io.FileInputStream

/** Host-side (desktop Linux) smoke test of pty.c + PtyNative. Run via tools/test-pty.sh. */
private fun fdOf(n: Int): FileDescriptor {
    val fd = FileDescriptor()
    val f = FileDescriptor::class.java.getDeclaredField("fd")
    f.isAccessible = true
    f.setInt(fd, n)
    return fd
}

private fun check(cond: Boolean, msg: String) {
    if (!cond) { System.err.println("FAIL: $msg"); System.exit(1) }
    println("ok: $msg")
}

fun main() {
    val pid = IntArray(1)
    val fd = PtyNative.open(
        "/bin/sh", "/tmp",
        arrayOf("sh", "-c", "echo hello-\$FOO; stty size; tty | grep -q /dev/ && echo has-tty; test -t 0 && echo t0; exit 7"),
        arrayOf("FOO=bar", "PATH=/usr/bin:/bin"),
        24, 80, pid,
    )
    check(fd >= 0 && pid[0] > 0, "spawn returned fd=$fd pid=${pid[0]}")
    val input = FileInputStream(fdOf(fd))
    val sb = StringBuilder()
    val buf = ByteArray(4096)
    try {
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            sb.append(String(buf, 0, n))
        }
    } catch (_: java.io.IOException) { /* EIO when the slave closes: expected */ }
    val out = sb.toString()
    check(out.contains("hello-bar"), "environment passed to child")
    check(out.contains("24 80"), "initial window size applied")
    check(out.contains("has-tty") && out.contains("t0"), "child has a controlling tty on stdin")
    check(PtyNative.waitFor(pid[0]) == 7, "exit code propagated")

    // Resize + signal round trip.
    val pid2 = IntArray(1)
    val fd2 = PtyNative.open("/bin/sh", null, arrayOf("sh", "-c", "trap 'echo got-winch' WINCH; echo ready; while :; do sleep 0.05; done"),
        arrayOf("PATH=/usr/bin:/bin"), 10, 40, pid2)
    check(fd2 >= 0, "second spawn")
    val in2 = FileInputStream(fdOf(fd2))
    val got = StringBuilder()
    val reader = Thread {
        try { val b = ByteArray(1024); while (true) { val n = in2.read(b); if (n <= 0) break; got.append(String(b, 0, n)) } } catch (_: Exception) {}
    }
    reader.isDaemon = true
    reader.start()
    val t0 = System.currentTimeMillis()
    while (!got.contains("ready") && System.currentTimeMillis() - t0 < 3000) Thread.sleep(20)
    PtyNative.setSize(fd2, 30, 100, 0, 0)
    val t1 = System.currentTimeMillis()
    while (!got.contains("got-winch") && System.currentTimeMillis() - t1 < 3000) Thread.sleep(20)
    check(got.contains("got-winch"), "SIGWINCH delivered after setSize")
    PtyNative.signal(pid2[0], 15)
    check(PtyNative.waitFor(pid2[0]) == -15, "signal() terminates the child (waitFor = -SIGTERM)")

    // Failed exec reports on the pty and exits 127.
    val pid3 = IntArray(1)
    val fd3 = PtyNative.open("/nonexistent/binary", null, arrayOf("x"), arrayOf("A=b"), 5, 5, pid3)
    check(fd3 >= 0, "fork succeeds even if exec will fail")
    check(PtyNative.waitFor(pid3[0]) == 127, "exec failure exits 127")
    println("ALL PTY TESTS PASSED")
}
