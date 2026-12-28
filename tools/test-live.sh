#!/usr/bin/env bash
# Runs the emulator against real programs (sh, python curses, tput) on a host PTY. Needs gcc, a JDK, kotlinc, python3.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../app/src/main/java/dev/clydevibe/term"
out="$(mktemp -d)"
JH="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(which javac)")")")}"
gcc -shared -fPIC -O2 -I"$JH/include" -I"$JH/include/linux" "$here/../app/src/main/cpp/pty.c" -o "$out/libclydevibe.so"
kotlinc -nowarn "$src/PtyNative.kt" "$src/TerminalEmulator.kt" "$src/CharWidth.kt" "$src/Palette.kt" "$here/EmulatorLiveTest.kt" -d "$out/classes"
python3 - "$here/../app/src/main/java/dev/clydevibe/env/RootfsConfigurator.kt" "$out/xdg-open" <<'PY'
import re, sys
src = open(sys.argv[1]).read()
m = re.search(r'private val XDG_OPEN = """\n(.*?)""".trimStart\(\)', src, re.S)
open(sys.argv[2], 'w').write(m.group(1).replace("${'$'}", "$"))
PY
KOTLIN_LIB="$(dirname "$(readlink -f "$(which kotlinc)")")/../lib/kotlin-stdlib.jar"
LD_PRELOAD_ARG=()
if [ -n "${PREFIX:-}" ] && [ -f "$PREFIX/lib/libtermux-exec.so" ]; then
    LD_PRELOAD_ARG=(-Dtest.ldpreload="$PREFIX/lib/libtermux-exec.so")
fi
java -Dxdgopen="$out/xdg-open" -Dtest.path="$PATH" "${LD_PRELOAD_ARG[@]}" --add-opens java.base/java.io=ALL-UNNAMED -Djava.library.path="$out" -cp "$out/classes:$KOTLIN_LIB" EmulatorLiveTestKt
