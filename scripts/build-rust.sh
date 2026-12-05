#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../core-rust"
cargo ndk -t arm64-v8a -o ../app/src/main/jniLibs build --release
echo "OK: app/src/main/jniLibs/arm64-v8a/libcore_rust.so"
