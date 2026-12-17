#!/usr/bin/env bash
# One-command unit test, signed release APK build, verification, and packaging script
# for OpenHealth Android (`lite` flavor, arm64-v8a Rust core).
#
# Usage:
#   ./build_apk.sh                  # test + build signed release APK + verify + dist/
#   ./build_apk.sh --rebuild-rust   # also cross-compile liboura_core.so via NDK 26 clang
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$HERE/../.." && pwd)"

REBUILD_RUST=0
while [ $# -gt 0 ]; do
    case "$1" in
        --rebuild-rust)
            REBUILD_RUST=1
            shift
            ;;
        -h|--help)
            echo "Usage: $0 [--rebuild-rust]"
            exit 0
            ;;
        *)
            echo "Unknown option: $1" >&2
            echo "Usage: $0 [--rebuild-rust]" >&2
            exit 2
            ;;
    esac
done

# Configure JDK 21 and Android SDK defaults if not already overridden by the caller.
if [ -z "${JAVA_HOME:-}" ] && [ -d "/home/mario/.local/android-build/jdk21" ]; then
    export JAVA_HOME="/home/mario/.local/android-build/jdk21"
fi
if [ -n "${JAVA_HOME:-}" ]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi

if [ -z "${ANDROID_HOME:-}" ] && [ -d "/home/mario/.local/android-build/sdk" ]; then
    export ANDROID_HOME="/home/mario/.local/android-build/sdk"
fi
if [ -z "${ANDROID_HOME:-}" ] || [ ! -d "$ANDROID_HOME" ]; then
    echo "ERROR: ANDROID_HOME is not set or does not exist (${ANDROID_HOME:-unset})" >&2
    exit 1
fi
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"

if [ -d "$HOME/.cargo/bin" ]; then
    export PATH="$HOME/.cargo/bin:$PATH"
fi

if [ "$REBUILD_RUST" -eq 1 ]; then
    echo "==> cross-compiling liboura_core.so for aarch64-linux-android via NDK 26 clang"
    NDK_DIR="$(ls -1d "$ANDROID_HOME"/ndk/26.* 2>/dev/null | sort -V | tail -1 || true)"
    if [ -z "$NDK_DIR" ]; then
        NDK_DIR="$(ls -1d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1 || true)"
    fi
    if [ -z "$NDK_DIR" ] || [ ! -d "$NDK_DIR" ]; then
        echo "ERROR: Android NDK not found under $ANDROID_HOME/ndk" >&2
        exit 1
    fi
    NDK_BIN="$(ls -1d "$NDK_DIR"/toolchains/llvm/prebuilt/*/bin 2>/dev/null | head -1 || true)"
    if [ -z "$NDK_BIN" ] || [ ! -d "$NDK_BIN" ]; then
        echo "ERROR: NDK LLVM toolchain bin not found under $NDK_DIR" >&2
        exit 1
    fi

    CLANG_CC="$NDK_BIN/aarch64-linux-android28-clang"
    CLANG_CXX="$NDK_BIN/aarch64-linux-android28-clang++"
    if [ ! -x "$CLANG_CC" ]; then
        CLANG_CC="$NDK_BIN/aarch64-linux-android24-clang"
        CLANG_CXX="$NDK_BIN/aarch64-linux-android24-clang++"
    fi
    if [ ! -x "$CLANG_CC" ]; then
        echo "ERROR: aarch64-linux-android clang wrapper not found in $NDK_BIN" >&2
        exit 1
    fi

    export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CLANG_CC"
    export CC_aarch64_linux_android="$CLANG_CC"
    export CXX_aarch64_linux_android="$CLANG_CXX"
    export AR_aarch64_linux_android="$NDK_BIN/llvm-ar"
    export RANLIB_aarch64_linux_android="$NDK_BIN/llvm-ranlib"

    ( cd "$REPO_ROOT" && cargo build -p oura-core --lib --release --target aarch64-linux-android )

    SO_SRC="$REPO_ROOT/target/aarch64-linux-android/release/liboura_core.so"
    if [ ! -f "$SO_SRC" ]; then
        echo "ERROR: expected Rust build output missing: $SO_SRC" >&2
        exit 1
    fi
    mkdir -p "$HERE/app/src/main/jniLibs/arm64-v8a"
    cp "$SO_SRC" "$HERE/app/src/main/jniLibs/arm64-v8a/liboura_core.so"
    echo "    staged arm64-v8a/liboura_core.so ($(du -h "$SO_SRC" | cut -f1))"
fi

echo "==> running unit tests and assembling liteRelease APK"
( cd "$HERE" && ./gradlew --no-daemon :app:testLiteDebugUnitTest :app:assembleLiteRelease )

OUT_DIR="$HERE/app/build/outputs/apk/lite/release"
APK_SRC="$OUT_DIR/app-lite-release.apk"
if [ ! -f "$APK_SRC" ]; then
    if [ -f "$OUT_DIR/app-lite-release-unsigned.apk" ]; then
        echo "ERROR: only unsigned APK was produced ($OUT_DIR/app-lite-release-unsigned.apk)." >&2
        echo "Configure apps/android/signing.properties or OPENHEALTH_KEYSTORE_PASS / OPENHEALTH_KEY_ALIAS / OPENHEALTH_KEY_PASS." >&2
        exit 1
    fi
    echo "ERROR: expected release APK not found at $APK_SRC" >&2
    exit 1
fi

APKSIGNER=""
if [ -x "$ANDROID_HOME/build-tools/36.0.0/apksigner" ]; then
    APKSIGNER="$ANDROID_HOME/build-tools/36.0.0/apksigner"
else
    APKSIGNER="$(ls -1 "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)"
fi
if [ -z "$APKSIGNER" ] || [ ! -x "$APKSIGNER" ]; then
    echo "ERROR: apksigner not found under $ANDROID_HOME/build-tools" >&2
    exit 1
fi

echo "==> verifying APK signature via $APKSIGNER"
"$APKSIGNER" verify --print-certs "$APK_SRC"

echo "==> verifying lib/arm64-v8a/liboura_core.so inside APK"
python3 -c 'import sys, zipfile; sys.exit(0 if "lib/arm64-v8a/liboura_core.so" in zipfile.ZipFile(sys.argv[1]).namelist() else 1)' "$APK_SRC" || {
    echo "ERROR: lib/arm64-v8a/liboura_core.so is missing from $APK_SRC" >&2
    exit 1
}

DIST_DIR="$HERE/dist"
DIST_APK="$DIST_DIR/OpenHealth.apk"
VERSION_JSON="$DIST_DIR/version.json"
mkdir -p "$DIST_DIR"
cp "$APK_SRC" "$DIST_APK"

METADATA_JSON="$OUT_DIR/output-metadata.json"
python3 - "$DIST_APK" "$METADATA_JSON" "$HERE/app/build.gradle.kts" "$VERSION_JSON" <<'PY'
import datetime
import hashlib
import json
import os
import re
import sys

apk_path, metadata_path, gradle_path, out_path = sys.argv[1:5]

version_name = None
version_code = None

if os.path.isfile(metadata_path):
    with open(metadata_path, "r", encoding="utf-8") as fh:
        meta = json.load(fh)
    elements = meta.get("elements") or []
    if elements:
        version_name = elements[0].get("versionName")
        version_code = elements[0].get("versionCode")

if version_name is None or version_code is None:
    with open(gradle_path, "r", encoding="utf-8") as fh:
        gradle_text = fh.read()
    if version_code is None:
        m = re.search(r"\bversionCode\s*=\s*(\d+)", gradle_text)
        version_code = int(m.group(1)) if m else 1
    if version_name is None:
        m = re.search(r'\bversionName\s*=\s*"([^"]+)"', gradle_text)
        base_name = m.group(1) if m else "0.1.0"
        ms = re.search(r'create\("lite"\).*?versionNameSuffix\s*=\s*"([^"]+)"', gradle_text, re.S)
        version_name = base_name + (ms.group(1) if ms else "")

h = hashlib.sha256()
with open(apk_path, "rb") as fh:
    for chunk in iter(lambda: fh.read(65536), b""):
        h.update(chunk)

payload = {
    "versionName": str(version_name),
    "versionCode": int(version_code),
    "sha256": h.hexdigest(),
    "sizeBytes": os.path.getsize(apk_path),
    "builtAtUtc": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
}

with open(out_path, "w", encoding="utf-8") as fh:
    json.dump(payload, fh, indent=2)
    fh.write("\n")

print(json.dumps(payload, indent=2))
PY

echo "==> packaged signed release APK: $DIST_APK"
echo "==> wrote metadata: $VERSION_JSON"
