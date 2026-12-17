#!/usr/bin/env bash
set -euo pipefail

GMP_VERSION="6.3.0"
MPFR_VERSION="4.2.2"
API_LEVEL="29"
HOST_TRIPLE="aarch64-linux-android"
ABI="arm64-v8a"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
PREFIX="$REPO_ROOT/third_party/gmp-mpfr/$ABI"
LICENSE_DIR="$REPO_ROOT/third_party/gmp-mpfr/licenses"
WORK_DIR="${WORK_DIR:-/tmp/calcora-gmp-mpfr-build}"

resolve_ndk_dir() {
  if [[ -n "${ANDROID_NDK_HOME:-}" && -d "$ANDROID_NDK_HOME" ]]; then
    echo "$ANDROID_NDK_HOME"
    return
  fi
  if [[ -n "${ANDROID_NDK_ROOT:-}" && -d "$ANDROID_NDK_ROOT" ]]; then
    echo "$ANDROID_NDK_ROOT"
    return
  fi
  local local_props="$REPO_ROOT/local.properties"
  if [[ -f "$local_props" ]]; then
    local prop_ndk
    prop_ndk="$(sed -n 's/^ndk\.dir=//p' "$local_props" | tail -n 1)"
    if [[ -n "$prop_ndk" && -d "$prop_ndk" ]]; then
      echo "$prop_ndk"
      return
    fi
  fi
  echo "Unable to locate Android NDK. Set ANDROID_NDK_HOME or ndk.dir in local.properties." >&2
  exit 1
}

download_tarball() {
  local filename="$1"
  local url_primary="$2"
  local url_fallback="$3"
  local dest="$WORK_DIR/downloads/$filename"
  mkdir -p "$(dirname "$dest")"
  if [[ -f "$dest" ]]; then
    return
  fi
  echo "Downloading $filename..."
  if ! curl -fsSL --retry 2 "$url_primary" -o "$dest.tmp"; then
    curl -fsSL --retry 2 "$url_fallback" -o "$dest.tmp"
  fi
  mv "$dest.tmp" "$dest"
}

NDK_DIR="$(resolve_ndk_dir)"
HOST_TAG="$(uname -s | tr '[:upper:]' '[:lower:]')-$(uname -m)"
TOOLCHAIN="$NDK_DIR/toolchains/llvm/prebuilt/$HOST_TAG"
if [[ ! -d "$TOOLCHAIN" ]]; then
  TOOLCHAIN="$(find "$NDK_DIR/toolchains/llvm/prebuilt" -maxdepth 1 -mindepth 1 -type d | head -n 1)"
fi

export CC="$TOOLCHAIN/bin/${HOST_TRIPLE}${API_LEVEL}-clang"
export CXX="$TOOLCHAIN/bin/${HOST_TRIPLE}${API_LEVEL}-clang++"
export AR="$TOOLCHAIN/bin/llvm-ar"
export RANLIB="$TOOLCHAIN/bin/llvm-ranlib"
export NM="$TOOLCHAIN/bin/llvm-nm"
export STRIP="$TOOLCHAIN/bin/llvm-strip"
export LD="$TOOLCHAIN/bin/ld.lld"

JOBS="$(nproc 2>/dev/null || echo 4)"

mkdir -p "$WORK_DIR/src" "$LICENSE_DIR"
rm -rf "$PREFIX"
mkdir -p "$PREFIX"

download_tarball \
  "gmp-${GMP_VERSION}.tar.xz" \
  "https://mirrors.tuna.tsinghua.edu.cn/gnu/gmp/gmp-${GMP_VERSION}.tar.xz" \
  "https://ftp.gnu.org/gnu/gmp/gmp-${GMP_VERSION}.tar.xz"

download_tarball \
  "mpfr-${MPFR_VERSION}.tar.xz" \
  "https://mirrors.tuna.tsinghua.edu.cn/gnu/mpfr/mpfr-${MPFR_VERSION}.tar.xz" \
  "https://ftp.gnu.org/gnu/mpfr/mpfr-${MPFR_VERSION}.tar.xz"

rm -rf "$WORK_DIR/src/gmp-${GMP_VERSION}" "$WORK_DIR/build-gmp"
tar -xf "$WORK_DIR/downloads/gmp-${GMP_VERSION}.tar.xz" -C "$WORK_DIR/src"
mkdir -p "$WORK_DIR/build-gmp"

pushd "$WORK_DIR/build-gmp" >/dev/null
"$WORK_DIR/src/gmp-${GMP_VERSION}/configure" \
  --host="$HOST_TRIPLE" \
  --prefix="$PREFIX" \
  --enable-static \
  --disable-shared \
  --with-pic \
  --disable-cxx \
  CFLAGS="-O3 -fPIC -Wno-implicit-function-declaration -Wno-unused-command-line-argument" \
  CCAS="$CC -c -fPIC"
make -j"$JOBS"
make install
popd >/dev/null

rm -rf "$WORK_DIR/src/mpfr-${MPFR_VERSION}" "$WORK_DIR/build-mpfr"
tar -xf "$WORK_DIR/downloads/mpfr-${MPFR_VERSION}.tar.xz" -C "$WORK_DIR/src"
mkdir -p "$WORK_DIR/build-mpfr"

pushd "$WORK_DIR/build-mpfr" >/dev/null
"$WORK_DIR/src/mpfr-${MPFR_VERSION}/configure" \
  --host="$HOST_TRIPLE" \
  --prefix="$PREFIX" \
  --with-gmp="$PREFIX" \
  --enable-static \
  --disable-shared \
  --enable-thread-safe \
  --with-pic \
  mpfr_cv_have_subnorm_dbl=yes \
  mpfr_cv_have_subnorm_flt=yes \
  mpfr_cv_have_signedz=yes \
  CFLAGS="-O3 -fPIC -Wno-unused-command-line-argument"
make -j"$JOBS"
make install
popd >/dev/null

cp "$WORK_DIR/src/gmp-${GMP_VERSION}/COPYING.LESSERv3" "$LICENSE_DIR/GMP-COPYING.LESSERv3"
cp "$WORK_DIR/src/gmp-${GMP_VERSION}/COPYINGv2" "$LICENSE_DIR/GMP-COPYINGv2"
cp "$WORK_DIR/src/mpfr-${MPFR_VERSION}/COPYING.LESSER" "$LICENSE_DIR/MPFR-COPYING.LESSER"

# Keep only headers and static archives needed by CMake.
rm -rf "$PREFIX/lib/pkgconfig" "$PREFIX/lib/"*.la "$PREFIX/share"

echo "Built GMP ${GMP_VERSION} and MPFR ${MPFR_VERSION} for ${ABI} into ${PREFIX}:"
ls -lh "$PREFIX/include" "$PREFIX/lib"
