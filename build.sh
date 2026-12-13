#!/usr/bin/env bash
# build.ps1 for Linux and macOS, and what the GitHub workflows run: the native library, then the APK.
#
#   ./build.sh                 the quick debug build, Sonora-Personal-<version>.apk
#   ./build.sh --preview       a copy that installs beside the real app, Sonora-Preview-<version>.apk
#   ./build.sh --release       shrunk, optimised and not debuggable, Sonora-Personal-<version>-release.apk
#   ./build.sh --release --unsigned   the same APK before it is signed, Sonora-Personal-<version>-unsigned.apk
#   ./build.sh --skip-native   keep the native library already in app/src/main/jniLibs
#
# It needs ANDROID_HOME with an NDK in it, a JDK, and Rust with the aarch64-linux-android target.
#
# The APK is signed with Sonora's own key and its rotation record, as build.ps1 signs it. They are looked for in
# SONORA_SIGNING (a folder holding sonora-release.jks, old-debug.keystore and lineage.bin, by default
# ~/.sonora-signing), and the key's password is read from SONORA_SIGN_PASS. Without them a debug or preview
# build keeps the debug key, and a release stops, since an unsigned APK installs nowhere.
#
# --unsigned is what the Release workflow builds: GitHub never holds the key. scripts/sign-release.ps1 signs that
# APK on the computer that does, and scripts/verify-release.py shows the two hold the same files.
set -euo pipefail
cd "$(dirname "$0")"

kind=debug; native=1; unsigned=0; architectures=(arm64-v8a)
for arg in "$@"; do
    case "$arg" in
        --release) kind=release ;;
        --preview) kind=preview ;;
        --skip-native) native=0 ;;
        --unsigned) unsigned=1 ;;
        --x86_64) architectures+=(x86_64) ;;
        *) echo "Unknown option: $arg" >&2; exit 2 ;;
    esac
done

[ "$unsigned" = 0 ] || [ "$kind" = release ] || { echo '--unsigned goes with --release.' >&2; exit 2; }

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -n "$sdk" ] && [ -d "$sdk" ] || { echo 'Android SDK not found. Set ANDROID_HOME.' >&2; exit 1; }
echo "sdk.dir=$sdk" > local.properties

if [ "$native" = 1 ]; then
    ndk="$(find "$sdk/ndk" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -1)"
    [ -n "$ndk" ] || { echo 'Install the Android NDK with the SDK manager first.' >&2; exit 1; }
    case "$(uname -s)" in Darwin) host=darwin-x86_64 ;; *) host=linux-x86_64 ;; esac
    toolchain="$ndk/toolchains/llvm/prebuilt/$host"
    resources="$(find "$toolchain/lib/clang" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
    # The QuickJS bindings are generated while building, which takes a libclang of the host's own.
    if [ -z "${LIBCLANG_PATH:-}" ]; then
        found="$(find /usr/lib -maxdepth 1 -type d -name 'llvm-*' 2>/dev/null | sort -V | tail -1)"
        if [ -n "$found" ] && ls "$found"/lib/libclang*.so* >/dev/null 2>&1; then export LIBCLANG_PATH="$found/lib"; fi
    fi
    for architecture in "${architectures[@]}"; do
        case "$architecture" in
            arm64-v8a) target=aarch64-linux-android ;;
            x86_64) target=x86_64-linux-android ;;
        esac
        name="${target//-/_}"; upper="$(echo "$name" | tr '[:lower:]' '[:upper:]')"
        export "CARGO_TARGET_${upper}_LINKER=$toolchain/bin/${target}26-clang"
        export "CC_${name}=$toolchain/bin/${target}26-clang"
        export "AR_${name}=$toolchain/bin/llvm-ar"
        export "BINDGEN_EXTRA_CLANG_ARGS_${name}=--target=${target}26 --sysroot=$toolchain/sysroot -resource-dir=$resources"
        rustup target add "$target" >/dev/null
        (cd native && cargo build --release --locked --target "$target")
        mkdir -p "app/src/main/jniLibs/$architecture"
        cp "native/target/$target/release/libsonora_android.so" "app/src/main/jniLibs/$architecture/libsonora_android.so"
    done
fi

case "$kind" in
    release) ./gradlew assembleRelease lintRelease; built=app/build/outputs/apk/release/app-release-unsigned.apk ;;
    preview) ./gradlew assemblePreview; built=app/build/outputs/apk/preview/app-preview.apk ;;
    *) ./gradlew assembleDebug lintDebug; built=app/build/outputs/apk/debug/app-debug.apk ;;
esac
# The version comes from app/build.gradle, which writes it here while it builds.
version="$(tr -d '[:space:]' < app/build/version.txt)"
case "$kind" in
    release) destination="Sonora-Personal-$version-release.apk" ;;
    preview) destination="Sonora-Preview-$version.apk" ;;
    *) destination="Sonora-Personal-$version.apk" ;;
esac

if [ "$unsigned" = 1 ]; then
    destination="Sonora-Personal-$version-unsigned.apk"
    cp "$built" "$destination"
    echo "APK, not signed: $destination"
    exit 0
fi

signing="${SONORA_SIGNING:-$HOME/.sonora-signing}"
if [ -f "$signing/sonora-release.jks" ] && [ -n "${SONORA_SIGN_PASS:-}" ]; then
    apksigner="$(find "$sdk/build-tools" -mindepth 2 -maxdepth 2 -name apksigner ! -path '*-rc*' | sort -V | tail -1)"
    [ -n "$apksigner" ] || { echo 'apksigner was not found in the Android SDK build-tools.' >&2; exit 1; }
    # The rotation record carries the old debug key's consent, so the APK installs over a debug-signed one;
    # Android 8.0-8.1 still check the old key.
    "$apksigner" sign --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false --rotation-min-sdk-version 28 \
        --ks "$signing/old-debug.keystore" --ks-key-alias androiddebugkey --ks-pass pass:android \
        --next-signer --ks "$signing/sonora-release.jks" --ks-key-alias sonora --ks-pass env:SONORA_SIGN_PASS \
        --lineage "$signing/lineage.bin" --out "$destination" "$built"
    "$apksigner" verify "$destination"
elif [ "$kind" = release ]; then
    echo 'A release build needs the release key: a folder with sonora-release.jks, old-debug.keystore and lineage.bin' >&2
    echo '(SONORA_SIGNING, by default ~/.sonora-signing) and its password in SONORA_SIGN_PASS.' >&2
    exit 1
else
    echo 'No release key: the APK keeps the debug key.' >&2
    cp "$built" "$destination"
fi
echo "APK: $destination"
