#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
./scripts/build-rust.sh
./gradlew :app:assembleDebug
echo "OK: app/build/outputs/apk/debug/app-debug.apk"
