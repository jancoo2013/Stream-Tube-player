#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
test -n "$sdk"
ndk="$sdk/ndk/28.2.13676358"
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$bin/aarch64-linux-android26-clang"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
test -x "$CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"
cd "$root/rust/android-bridge"
cargo build --locked --release --target aarch64-linux-android --lib
so="$PWD/target/aarch64-linux-android/release/libvideoplayer_bridge.so"
"$bin/llvm-readelf" -h "$so" | grep -E 'Machine:.*AArch64'
"$bin/llvm-readelf" -lW "$so" | python3 -c 'import sys; rows=[l.split() for l in sys.stdin if l.strip().startswith("LOAD ")]; assert rows and all(int(r[-1],16)>=16384 for r in rows), rows; print("ELF LOAD alignment >= 16 KiB:", len(rows))'
"$bin/llvm-nm" -D --defined-only "$so" | grep 'Java_com_jancoo2013_videoplayer_NativeCore_exchangeNative$'
dest="$root/android/app/build/generated/rustJniLibs/arm64-v8a"
mkdir -p "$dest"
cp "$so" "$dest/"
mkdir -p "$root/android/app/build/generated/rustAssets/licenses"
cp "$root/third_party/stream-tube/LICENSE" "$root/android/app/build/generated/rustAssets/licenses/stream-tube-MIT.txt"
