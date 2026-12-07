#!/usr/bin/env bash
set -euo pipefail
# Compile le moteur Rust inspector-core (parse/filtre/diagnostic) en
# libinspector_core.so pour l'Inspector. Étape OPT-IN : sans ce .so,
# l'application replie automatiquement sur l'implémentation Kotlin.
#
# Prérequis : cargo, cargo-ndk (`cargo install cargo-ndk`) et le NDK Android
# (ANDROID_NDK_HOME pointant vers <sdk>/ndk/<version>).
#
# Usage : scripts/build-inspector-core.sh [arm64-v8a|armeabi-v7a|x86_64|all]

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ABI="${1:-arm64-v8a}"

command -v cargo >/dev/null || { echo "cargo requis (rustup)" >&2; exit 1; }
command -v cargo-ndk >/dev/null 2>&1 || cargo ndk --version >/dev/null 2>&1 || {
    echo "cargo-ndk requis : cargo install cargo-ndk" >&2
    exit 1
}

build_one() {
    local abi="$1"
    (cd "$ROOT/inspector-core" && cargo ndk -t "$abi" \
        -o "$ROOT/inspector/app/src/main/jniLibs" build --release)
    echo "OK: inspector/app/src/main/jniLibs/$abi/libinspector_core.so"
}

case "$ABI" in
    all)
        for abi in arm64-v8a armeabi-v7a x86_64; do
            build_one "$abi"
        done
        ;;
    arm64-v8a|armeabi-v7a|x86_64)
        build_one "$ABI"
        ;;
    *)
        echo "ABI inconnue : $ABI (arm64-v8a, armeabi-v7a, x86_64 ou all)" >&2
        exit 1
        ;;
esac
