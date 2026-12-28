#!/usr/bin/env bash
# Builds libclydevibe.so for both ABIs using a Termux clang + Android NDK sysroot.
# Needed when building the APK on-device (Android/Termux), where Google's x86_64
# CMake/NDK binaries cannot run. Desktop Linux hosts use the CMake build instead.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/.." && pwd)"
src="$root/app/src/main/cpp/pty.c"
out="$root/app/src/main/jniLibs"

NDK="${ANDROID_NDK_HOME:-$HOME/android-sdk/ndk/27.2.12479018/toolchains/llvm/prebuilt/linux-x86_64}"
JH="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(which javac)")")")}"
[ -d "$NDK/sysroot" ] || { echo "Android NDK sysroot not found at $NDK" >&2; exit 1; }

mkdir -p "$out/arm64-v8a" "$out/x86_64"

# arm64-v8a: Termux clang already targets aarch64-linux-android + Bionic.
clang -shared -fPIC -O2 -Wall -Wextra \
    -I"$JH/include" -I"$JH/include/linux" \
    -Wl,-z,max-page-size=16384 \
    "$src" -o "$out/arm64-v8a/libclydevibe.so"

# x86_64: cross-compile using the NDK sysroot and compiler-rt archives.
RT="$NDK/lib/clang/18/lib/linux"
RT_LINK="$PREFIX/lib/clang/21/lib/x86_64-unknown-linux-android26"
mkdir -p "$RT_LINK"
ln -sf "$RT/libclang_rt.builtins-x86_64-android.a" "$RT_LINK/libclang_rt.builtins.a"
ln -sf "$RT/x86_64/libunwind.a" "$RT_LINK/libunwind.a"
clang -target x86_64-linux-android26 --sysroot="$NDK/sysroot" \
    -shared -fPIC -O2 -Wall -Wextra \
    -I"$JH/include" -I"$JH/include/linux" \
    "-L$RT/x86_64" -Wl,-z,max-page-size=16384 \
    "$src" -o "$out/x86_64/libclydevibe.so"

if command -v llvm-strip >/dev/null 2>&1; then
    llvm-strip --strip-unneeded "$out/arm64-v8a/libclydevibe.so" "$out/x86_64/libclydevibe.so"
fi

echo "Built:"
file "$out/arm64-v8a/libclydevibe.so" "$out/x86_64/libclydevibe.so"
