import dev.clydevibe.term.PtyNative
import dev.clydevibe.term.TerminalEmulator
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream

/** Runs real programs on a host PTY and checks what the emulator makes of their output. */
private fun fdOf(n: Int): FileDescriptor {
    val fd = FileDescriptor()
    val f = FileDescriptor::class.java.getDeclaredField("fd"); f.isAccessible = true; f.setInt(fd, n)
    return fd
}

private fun screen(t: TerminalEmulator): List<String> {
    val base = t.totalLines() - t.rows
    return (0 until t.rows).map { y -> val sb = StringBuilder(); t.lineAt(base + y).text(0, t.cols, sb); sb.toString().trimEnd() }
}

private fun check(cond: Boolean, msg: String) {
    if (!cond) { System.err.println("FAIL: $msg"); System.exit(1) }
    println("ok: $msg")
}

private fun run(script: String, cols: Int, rows: Int, millis: Long, env: List<String> = emptyList(), onUrl: (String) -> Unit = {}): TerminalEmulator {
    val pid = IntArray(1)
    val baseEnv = listOf(
        "TERM=xterm-256color",
        "PATH=" + System.getProperty("test.path", "/usr/bin:/bin:/usr/local/bin"),
        "LANG=C.UTF-8",
    ) + System.getProperty("test.ldpreload")?.let { listOf("LD_PRELOAD=$it") }.orEmpty()
    val fd = PtyNative.open(
        "/bin/sh", null, arrayOf("sh", "-c", script),
        (baseEnv + env).toTypedArray(),
        rows, cols, pid,
    )
    check(fd >= 0, "spawned: ${script.take(40)}")
    val out = FileOutputStream(fdOf(fd))
    val emu = TerminalEmulator(cols, rows, 1000, object : TerminalEmulator.Host {
        override fun write(data: ByteArray) { try { out.write(data); out.flush() } catch (_: Exception) {} }
        override fun onOpenUrl(url: String) { onUrl(url) }
    })
    val input = FileInputStream(fdOf(fd))
    val reader = Thread {
        val buf = ByteArray(8192)
        try { while (true) { val n = input.read(buf); if (n <= 0) break; emu.process(buf, 0, n) } } catch (_: Exception) {}
    }
    reader.isDaemon = true; reader.start()
    reader.join(millis)
    PtyNative.signal(pid[0], 9)
    PtyNative.waitFor(pid[0])
    return emu
}

fun main() {
    // 1. Plain shell output with colours and cursor movement.
    val a = run("printf 'one\\ntwo\\n\\033[31mred\\033[0m\\n'; stty size; printf 'abc\\033[2D12\\n'", 40, 10, 800)
    val sa = screen(a)
    check(sa.take(3) == listOf("one", "two", "red"), "multi-line output: ${sa.take(3)}")
    check(sa[3] == "10 40", "kernel PTY size matches emulator: '${sa[3]}'")
    check(sa[4] == "a12", "cursor-left + overwrite: '${sa[4]}'")

    // 2. A curses app: alternate screen, boxes via line-drawing charset, colours, and it must get
    //    answers to terminal queries (getch/initscr talk to the terminal).
    val py = """
import curses,time
def main(s):
    curses.start_color(); curses.use_default_colors()
    curses.init_pair(1, curses.COLOR_RED, -1)
    s.box()
    s.addstr(2, 4, "Hello curses", curses.color_pair(1) | curses.A_BOLD)
    s.addstr(4, 4, "unicode: é世")
    s.refresh(); time.sleep(30)
curses.wrapper(main)
"""
    val b = run("python3 -c '${py.replace("'", "'\\''")}'", 40, 10, 2000)
    val sb = screen(b)
    sb.forEach { println("   |$it") }
    check(sb.any { it.contains("Hello curses") }, "curses text rendered")
    check(sb[0].startsWith("┌") && sb[0].trimEnd().endsWith("┐"), "curses box top uses DEC line-drawing -> Unicode: '${sb[0]}'")
    check(sb[1].startsWith("│"), "curses box side")
    check(sb.any { it.contains("unicode: é世") }, "wide/accented chars")
    val row2 = b.lineAt(b.totalLines() - b.rows + 2)
    val x = sb[2].indexOf('H')
    check((row2.at[x].toInt() and TerminalEmulator.ATTR_BOLD) != 0, "bold attribute applied")
    check(row2.fg[x] == (TerminalEmulator.COLOR_PALETTE or 1), "red foreground applied")

    // 3. Scroll region: text outside the region stays put, text inside scrolls and falls off the top.
    //    "HERE" starts inside rows 2..5; three line feeds at the region's bottom scroll it away.
    val c = run("tput clear; tput cup 4 10; printf 'HERE'; tput cup 0 0; printf 'TOP'; tput csr 2 5; tput cup 5 0; printf 'x\\ny\\nz\\n'", 30, 8, 800)
    val sc = screen(c)
    check(sc == listOf("TOP", "", "x", "y", "z", "", "", ""), "scroll region semantics: $sc")
    check(c.historySize() == 0, "partial scroll regions do not leak into scrollback")

    // 4. The xdg-open shim (extracted from RootfsConfigurator by test-live.sh) must reach the app,
    //    and must refuse anything that is not a plain http(s) URL.
    val xdg = System.getProperty("xdgopen")
    if (xdg != null) {
        val opened = ArrayList<String>()
        run("sh $xdg 'https://example.com/a?b=c&d=e'", 60, 5, 600) { opened.add(it) }
        check(opened == listOf("https://example.com/a?b=c&d=e"), "xdg-open delivers the URL to the app: $opened")
        opened.clear()
        run("sh $xdg 'javascript:alert(1)'; sh $xdg 'file:///data/data/x'; sh $xdg 'intent://x#Intent;end'", 60, 5, 600) { opened.add(it) }
        check(opened.isEmpty(), "non-http(s) schemes are refused: $opened")
        opened.clear()
        run("sh $xdg \"\$(printf 'https://x.com/\\033]52;c;QUJD\\007')\"", 60, 5, 600) { opened.add(it) }
        check(opened.isEmpty(), "URL smuggling escape sequences is refused: $opened")
    }
    println("ALL LIVE TESTS PASSED")
}
