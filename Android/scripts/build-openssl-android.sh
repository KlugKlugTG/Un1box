#!/bin/bash
# Static OpenSSL 3 for the guest's proxy, one prefix per ABI the APK ships.
#
# The proxy (Portable/network) is C++17 over OpenSSL 3, and the APK compiles it natively, so every ABI in
# targetAbis needs its own libssl.a/libcrypto.a prefix. The app build takes that prefix as -PnetworkDeps and
# builds the proxy only when it is given one; without it the APK is built exactly as before, with no proxy
# compiled in (see docs/NETWORK.md).
#
# The tarball is never unpacked unverified. The checksum is the one OpenSSL publishes beside the release
# (openssl-<version>.tar.gz.sha256); pass it in, or fix it here once:
#
#   ANDROID_NDK_ROOT="$ANDROID_HOME/ndk/28.2.13676358" OPENSSL_SHA256=<published sha256> \
#     ./Android/scripts/build-openssl-android.sh arm64-v8a x86_64
#
# It prints the -PnetworkDeps to use per ABI, and refuses to run without a checksum: a build with the wrong
# bytes in it is worse than no build.
set -euo pipefail

VERSION=${OPENSSL_VERSION:-3.0.15}
SHA256=${OPENSSL_SHA256:-}
URL=https://github.com/openssl/openssl/releases/download/openssl-${VERSION}/openssl-${VERSION}.tar.gz
API=${ANDROID_API_LEVEL:-29}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT=${OPENSSL_ANDROID_OUT:-${ROOT}/build/openssl/${VERSION}}
NDK=${ANDROID_NDK_ROOT:-${ANDROID_HOME:-}/ndk/28.2.13676358}

die() { echo "build-openssl-android: $*" >&2; exit 1; }

[ -n "$SHA256" ] || die "set OPENSSL_SHA256 to the sha256 OpenSSL publishes with ${VERSION} (openssl-${VERSION}.tar.gz.sha256)"
case "$SHA256" in *[!0-9a-fA-F]*|"") die "OPENSSL_SHA256 is not a hex digest" ;; esac
[ ${#SHA256} -eq 64 ] || die "OPENSSL_SHA256 must be 64 hex characters"

ABIS=("$@")
[ ${#ABIS[@]} -gt 0 ] || ABIS=(arm64-v8a x86_64)

[ -n "$NDK" ] && [ -d "$NDK" ] || die "set ANDROID_NDK_ROOT to an installed NDK (28.2 is what the APK is built with)"
TOOLCHAIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64
[ -d "$TOOLCHAIN" ] || TOOLCHAIN=$NDK/toolchains/llvm/prebuilt/darwin-x86_64
[ -x "$TOOLCHAIN/bin/clang" ] || die "no clang in $TOOLCHAIN: is $NDK an NDK?"

jobs=$( (command -v nproc >/dev/null && nproc) || sysctl -n hw.ncpu 2>/dev/null || echo 4)
mkdir -p "$OUT/dist"

TARBALL=$OUT/dist/openssl-${VERSION}.tar.gz
if [ ! -f "$TARBALL" ]; then
    echo "fetching $URL"
    curl -fsSL -o "$TARBALL.part" "$URL" || die "could not fetch $URL"
    mv "$TARBALL.part" "$TARBALL"
fi
echo "${SHA256}  ${TARBALL}" | (command -v sha256sum >/dev/null && sha256sum -c - || shasum -a 256 -c -) \
    || die "the tarball at $TARBALL is not ${SHA256}: delete it and fetch again"

SRC=$OUT/src/openssl-${VERSION}
if [ ! -d "$SRC" ]; then
    mkdir -p "$OUT/src"
    tar -xzf "$TARBALL" -C "$OUT/src"
fi

for abi in "${ABIS[@]}"; do
    case "$abi" in
        arm64-v8a)   target=android-arm64 ;;
        armeabi-v7a) target=android-arm ;;
        x86_64)      target=android-x86_64 ;;
        x86)         target=android-x86 ;;
        *) die "unknown ABI ${abi} (arm64-v8a, armeabi-v7a, x86_64, x86)" ;;
    esac
    prefix=$OUT/$abi
    if [ -f "$prefix/lib/libssl.a" ] && [ -f "$prefix/lib/libcrypto.a" ]; then
        echo "${abi}: already built at ${prefix}"
        continue
    fi
    build=$OUT/build-${abi}
    rm -rf "$build" "$prefix"
    mkdir -p "$build"
    echo "${abi}: configuring ${target} for API ${API}"
    (
        cd "$build"
        ANDROID_NDK_ROOT="$NDK" PATH="$TOOLCHAIN/bin:$PATH" \
            "$SRC/Configure" "$target" -D__ANDROID_API__="$API" \
            no-shared no-tests no-apps no-ui-console \
            --prefix="$prefix" --openssldir="$prefix/ssl" >"$OUT/configure-${abi}.log" 2>&1 \
            || { tail -30 "$OUT/configure-${abi}.log" >&2; die "${abi}: Configure failed"; }
        # Legacy stays in: the proxy answers old guests with old TLS, so the provider is part of the point.
        ANDROID_NDK_ROOT="$NDK" PATH="$TOOLCHAIN/bin:$PATH" make -j"$jobs" >"$OUT/make-${abi}.log" 2>&1 \
            || { tail -30 "$OUT/make-${abi}.log" >&2; die "${abi}: make failed"; }
        make install_sw >"$OUT/install-${abi}.log" 2>&1 \
            || { tail -30 "$OUT/install-${abi}.log" >&2; die "${abi}: install_sw failed"; }
    )
    [ -f "$prefix/lib/libssl.a" ] || die "${abi}: no libssl.a in ${prefix}/lib"
    [ -f "$prefix/lib/libcrypto.a" ] || die "${abi}: no libcrypto.a in ${prefix}/lib"
    echo "${abi}: ${prefix}"
done

echo
echo "OpenSSL ${VERSION} is built. Pass the prefix for the ABI being assembled:"
for abi in "${ABIS[@]}"; do
    echo "  ${abi}: -PnetworkDeps=${OUT}/${abi}  (or -DLT_NETWORK_DEPS=... for cmake directly)"
done
