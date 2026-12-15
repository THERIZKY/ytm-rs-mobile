#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
cd "${ROOT_DIR}"

CARGO_FLAGS=()
if [[ "${1:-}" == "--release" ]]; then
  CARGO_FLAGS+=(--release)
  # Preserve .symtab UniFFI metadata so uniffi-bindgen can inspect the release .so while keeping opt/LTO.
  export CARGO_PROFILE_RELEASE_STRIP=false
fi

JNILIBS_DIR="android/app/src/main/jniLibs"
KOTLIN_SRC_DIR="android/app/src/main/java"
KOTLIN_PKG_DIR="${KOTLIN_SRC_DIR}/com/ytm/mobile/ffi"
SO_PATH="${JNILIBS_DIR}/arm64-v8a/libytm_ffi.so"

# Ensure 16 KB ELF alignment required on Android 15+ devices.
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="${CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS:--C link-arg=-Wl,-z,max-page-size=16384}"

echo "==> Building ytm-ffi for Android (arm64-v8a)..."
mkdir -p "${JNILIBS_DIR}"
cargo ndk -t arm64-v8a -o "${JNILIBS_DIR}" build -p ytm-ffi "${CARGO_FLAGS[@]}"

echo "==> Generating Kotlin UniFFI bindings into ${KOTLIN_PKG_DIR}/..."
mkdir -p "${KOTLIN_PKG_DIR}"
BINDGEN_FLAGS=()
if ! command -v ktlint >/dev/null 2>&1; then
  BINDGEN_FLAGS+=(--no-format)
fi
cargo run -p ytm-ffi --features cli --bin uniffi-bindgen -- generate \
  --library "${SO_PATH}" \
  --language kotlin \
  --out-dir "${KOTLIN_SRC_DIR}" \
  "${BINDGEN_FLAGS[@]}"

echo "==> Done:"
echo "    Native library : ${SO_PATH}"
echo "    Kotlin bindings: ${KOTLIN_PKG_DIR}/ytm_ffi.kt"
