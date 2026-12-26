#!/usr/bin/env bash
# Builds pty.c for the host and runs PtyHostTest against it. Needs: gcc, a JDK, kotlinc.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="$(mktemp -d)"
JH="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(which javac)")")")}"
gcc -shared -fPIC -Wall -Wextra -O2 -I"$JH/include" -I"$JH/include/linux" \
    "$here/../app/src/main/cpp/pty.c" -o "$out/libagentterm.so"
kotlinc -nowarn "$here/../app/src/main/java/dev/agentterm/term/PtyNative.kt" "$here/PtyHostTest.kt" -d "$out/classes"
KOTLIN_LIB="$(dirname "$(readlink -f "$(which kotlinc)")")/../lib/kotlin-stdlib.jar"
java --add-opens java.base/java.io=ALL-UNNAMED -Djava.library.path="$out" -cp "$out/classes:$KOTLIN_LIB" PtyHostTestKt
