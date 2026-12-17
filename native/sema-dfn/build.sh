#!/bin/bash
# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
# S3-06a (ADR-020): builds libsema_dfn.so for arm64-v8a into ai-android-bundled/src/main/jniLibs/ and records its
# SHA-256 in BUILD.txt. Needs rustup with aarch64-linux-android and the NDK (ANDROID_NDK_HOME, or the newest under
# ~/Library/Android/sdk/ndk). CI has no Rust: the .so is committed; rerun this after any change to the crate.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$here/../.."
ndk="${ANDROID_NDK_HOME:-$(ls -d "$HOME"/Library/Android/sdk/ndk/* 2>/dev/null | sort -V | tail -1)}"
host="$(ls "$ndk/toolchains/llvm/prebuilt" | head -1)"
tc="$ndk/toolchains/llvm/prebuilt/$host/bin"
api=31
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$tc/aarch64-linux-android$api-clang"
export CC_aarch64_linux_android="$tc/aarch64-linux-android$api-clang"
export AR_aarch64_linux_android="$tc/llvm-ar"
# The paths of this machine (panic messages carry them) stay out of the library.
remap="--remap-path-prefix=${CARGO_HOME:-$HOME/.cargo}=/cargo --remap-path-prefix=$(cd "$root" && pwd)=/semapod"
remap="$remap --remap-path-prefix=$HOME=/home"
export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,--build-id=none $remap"
target_dir="${CARGO_TARGET_DIR:-$here/target}"
cd "$here"
cargo build --locked --release --target aarch64-linux-android
out="$root/ai-android-bundled/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
cp "$target_dir/aarch64-linux-android/release/libsema_dfn.so" "$out/"
{
  echo "libsema_dfn.so (arm64-v8a), built by native/sema-dfn/build.sh"
  echo "rustc: $(rustc --version)"
  echo "ndk: $(basename "$ndk"), api $api"
  echo "sha256: $(shasum -a 256 "$out/libsema_dfn.so" | cut -d' ' -f1)"
  echo "bytes: $(wc -c < "$out/libsema_dfn.so" | tr -d ' ')"
} > "$here/BUILD.txt"
cat "$here/BUILD.txt"
