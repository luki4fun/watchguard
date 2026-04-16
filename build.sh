#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

usage() {
    echo "Usage: $0 [debug|release|bundle|all] [--install]"
    echo ""
    echo "  debug    Build debug APK (default)"
    echo "  release  Build signed release APK"
    echo "  bundle   Build signed release AAB (for Play Store)"
    echo "  all      Build debug APK + release APK + release AAB"
    echo "  --install  Install the APK on a connected device via adb"
    exit 1
}

BUILD_TYPE="debug"
INSTALL=false

for arg in "$@"; do
    case "$arg" in
        debug|release|bundle|all) BUILD_TYPE="$arg" ;;
        --install) INSTALL=true ;;
        -h|--help) usage ;;
        *) echo "Unknown argument: $arg"; usage ;;
    esac
done

check_signing() {
    if [ ! -f "keystore.properties" ]; then
        echo "ERROR: keystore.properties not found."
        echo "Copy keystore.properties.example to keystore.properties and fill in your keystore details."
        echo "See RELEASE_SETUP.md for instructions."
        exit 1
    fi
}

build_debug() {
    echo "==> Building debug APK..."
    ./gradlew assembleDebug
    echo ""
    echo "Debug APK: app/build/outputs/apk/debug/app-debug.apk"
}

build_release() {
    check_signing
    echo "==> Building release APK..."
    ./gradlew assembleRelease
    echo ""
    echo "Release APK: app/build/outputs/apk/release/app-release.apk"
}

build_bundle() {
    check_signing
    echo "==> Building release AAB..."
    ./gradlew bundleRelease
    echo ""
    echo "Release AAB: app/build/outputs/bundle/release/app-release.aab"
}

install_apk() {
    local apk="$1"
    if [ ! -f "$apk" ]; then
        echo "ERROR: APK not found at $apk"
        exit 1
    fi
    echo "==> Installing $apk..."
    adb install -r "$apk"
}

case "$BUILD_TYPE" in
    debug)
        build_debug
        if $INSTALL; then install_apk "app/build/outputs/apk/debug/app-debug.apk"; fi
        ;;
    release)
        build_release
        if $INSTALL; then install_apk "app/build/outputs/apk/release/app-release.apk"; fi
        ;;
    bundle)
        build_bundle
        if $INSTALL; then echo "Note: AAB cannot be installed directly. Use 'release' for APK install."; fi
        ;;
    all)
        build_debug
        build_release
        build_bundle
        if $INSTALL; then install_apk "app/build/outputs/apk/release/app-release.apk"; fi
        ;;
esac

echo ""
echo "Done."
