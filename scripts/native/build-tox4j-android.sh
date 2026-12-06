#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 aTox Modern contributors
# SPDX-License-Identifier: GPL-3.0-only
#
# Cross-compiles libtox4j-c.so (TokTok/jvm-toxcore-c) for Android with the
# NDK's own toolchain. c-toxcore, libsodium, opus, libvpx and protobuf-lite are
# linked statically into one shared library per ABI.
#
# Usage: scripts/native/build-tox4j-android.sh [ABI...]
#   ABI is one of arm64-v8a armeabi-v7a x86 x86_64 (default: all four).
#
# Environment:
#   ANDROID_NDK_HOME  NDK to use (default: $ANDROID_SDK_ROOT/ndk/$NDK_VERSION)
#   WORK_DIR          build tree (default: build/native)
#   SRC_DIR           sources (default: $WORK_DIR/src); missing ones are fetched
#   OUT_DIR           stripped libraries, jniLibs layout (default: $WORK_DIR/jniLibs)
#   HOST_PROTOC       protoc $PROTOC_VERSION for this machine; built from the
#                     pinned protobuf sources when unset
#   JOBS              parallel jobs (default: nproc)
#   <NAME>_URL        fetch a source from elsewhere, e.g. LIBVPX_URL=file:///mirror/libvpx;
#                     the pinned commit is still enforced
#
# Every dependency step leaves a stamp named after its pinned commit in
# $WORK_DIR/<abi>/prefix. After changing build flags in this script, delete
# $WORK_DIR/<abi> to rebuild from scratch.

set -euo pipefail

script_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
root_dir=$(cd "$script_dir/../.." && pwd)

names=(LIBSODIUM OPUS LIBVPX PROTOBUF TOXCORE TOX4J)
declare -A url_override=()
for name in "${names[@]}"; do
  var=${name}_URL
  if [[ -n ${!var:-} ]]; then url_override[$name]=${!var}; fi
done
# shellcheck source=versions.env
source "$script_dir/versions.env"
for name in "${!url_override[@]}"; do
  printf -v "${name}_URL" '%s' "${url_override[$name]}"
done

work_dir=${WORK_DIR:-$root_dir/build/native}
src_dir=${SRC_DIR:-$work_dir/src}
out_dir=${OUT_DIR:-$work_dir/jniLibs}
jobs=${JOBS:-$(nproc)}
sdk_root=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
ndk=${ANDROID_NDK_HOME:-${sdk_root:+$sdk_root/ndk/$NDK_VERSION}}

log() { printf '=== %s\n' "$*" >&2; }
die() {
  printf 'error: %s\n' "$*" >&2
  exit 1
}

[[ -n $ndk && -f $ndk/build/cmake/android.toolchain.cmake ]] ||
  die "NDK not found; set ANDROID_NDK_HOME or ANDROID_SDK_ROOT"
ndk_rev=$(sed -n 's/^Pkg\.Revision *= *//p' "$ndk/source.properties")
[[ $ndk_rev == "$NDK_VERSION" ]] || die "NDK is $ndk_rev, expected $NDK_VERSION"
toolchain=$ndk/toolchains/llvm/prebuilt/linux-x86_64
[[ -d $toolchain ]] || die "only linux-x86_64 build machines are supported"
sysroot=$toolchain/sysroot

# Keep absolute build paths out of the binaries.
prefix_map="-ffile-prefix-map=$src_dir=/src -ffile-prefix-map=$work_dir=/build -ffile-prefix-map=$ndk=/ndk"

# run_logged LOG CMD...: runs CMD with its output in LOG, shows the tail on failure.
run_logged() {
  local logfile=$1
  shift
  if ! "$@" >>"$logfile" 2>&1; then
    tail -n 60 "$logfile" >&2
    die "failed: $* (full log: $logfile)"
  fi
}

# fetch NAME DIR: makes $src_dir/DIR a checkout of the pinned ${NAME}_COMMIT.
fetch() {
  local name=$1 dir=$src_dir/$2
  local url_var=${name}_URL ref_var=${name}_REF commit_var=${name}_COMMIT
  local url=${!url_var} ref=${!ref_var} commit=${!commit_var}
  if [[ ! -d $dir/.git ]]; then
    log "Fetching $2 $ref from $url"
    rm -rf "$dir.tmp"
    git init -q "$dir.tmp"
    git -C "$dir.tmp" fetch -q --depth=1 "$url" "$ref"
    git -C "$dir.tmp" -c advice.detachedHead=false checkout -q FETCH_HEAD
    git -C "$dir.tmp" submodule -q update --init --recursive --depth=1
    mv "$dir.tmp" "$dir"
  fi
  local actual
  actual=$(git -C "$dir" rev-parse HEAD)
  [[ $actual == "$commit" ]] || die "$2 is at $actual, expected $commit ($ref)"
}

# apply_patch DIR PATCH: applies PATCH once; a reapplied run is a no-op.
apply_patch() {
  local dir=$1 patch=$2
  if git -C "$dir" apply --check "$patch" 2>/dev/null; then
    git -C "$dir" apply "$patch"
  elif ! git -C "$dir" apply --reverse --check "$patch" 2>/dev/null; then
    die "cannot apply $patch to $dir"
  fi
}

fetch_sources() {
  mkdir -p "$src_dir"
  fetch LIBSODIUM libsodium
  fetch OPUS opus
  fetch LIBVPX libvpx
  fetch PROTOBUF protobuf
  fetch TOXCORE c-toxcore
  fetch TOX4J jvm-toxcore-c
  apply_patch "$src_dir/libvpx" "$script_dir/patches/libvpx-android.patch"
}

# Generated sources must come from the protoc that matches the runtime library.
host_protoc() {
  local protoc=${HOST_PROTOC:-}
  if [[ -z $protoc ]]; then
    protoc=$work_dir/host/bin/protoc
    if [[ ! -x $protoc ]]; then
      log "Building host protoc $PROTOC_VERSION"
      local build=$work_dir/host/build/protobuf
      rm -rf "$build"
      mkdir -p "$build"
      run_logged "$build.log" cmake -S "$src_dir/protobuf" -B "$build" -G Ninja \
        -DCMAKE_BUILD_TYPE=Release \
        -DCMAKE_INSTALL_PREFIX="$work_dir/host" \
        -Dprotobuf_BUILD_TESTS=OFF \
        -Dprotobuf_BUILD_SHARED_LIBS=OFF \
        -Dprotobuf_ABSL_PROVIDER=module \
        -Dprotobuf_WITH_ZLIB=OFF \
        -DABSL_PROPAGATE_CXX_STD=ON
      run_logged "$build.log" cmake --build "$build" --target protoc -j "$jobs"
      install -D -m 0755 "$build/protoc" "$protoc"
    fi
  fi
  local version
  version=$("$protoc" --version)
  [[ $version == "libprotoc $PROTOC_VERSION" ]] ||
    die "$protoc reports '$version', expected 'libprotoc $PROTOC_VERSION'"
  printf '%s\n' "$protoc"
}

build_abi() {
  local abi=$1 clang_target host vpx_target
  local -a vpx_extra=()
  case $abi in
  arm64-v8a)
    clang_target=aarch64-linux-android host=aarch64-linux-android
    vpx_target=arm64-android-gcc
    ;;
  armeabi-v7a)
    clang_target=armv7a-linux-androideabi host=arm-linux-androideabi
    vpx_target=armv7-android-gcc
    # The hand-written NEON assembly does not build with clang; the NEON
    # intrinsics versions are used instead.
    vpx_extra=(--disable-neon-asm)
    ;;
  x86)
    clang_target=i686-linux-android host=i686-linux-android
    vpx_target=x86-android-gcc
    ;;
  x86_64)
    clang_target=x86_64-linux-android host=x86_64-linux-android
    vpx_target=x86_64-android-gcc
    ;;
  *) die "unknown ABI '$abi'" ;;
  esac

  local prefix=$work_dir/$abi/prefix build=$work_dir/$abi/build
  local logs=$work_dir/$abi/logs
  mkdir -p "$prefix" "$build" "$logs"
  local cc=$toolchain/bin/$clang_target$ANDROID_API-clang
  local -a cc_env=(
    "CC=$cc" "CXX=$cc++" "LD=$cc"
    "AR=$toolchain/bin/llvm-ar" "RANLIB=$toolchain/bin/llvm-ranlib"
    "NM=$toolchain/bin/llvm-nm" "STRIP=$toolchain/bin/llvm-strip"
    "CFLAGS=-O2 -fPIC -DNDEBUG $prefix_map" "CXXFLAGS=-O2 -fPIC -DNDEBUG $prefix_map"
    "PKG_CONFIG_LIBDIR=$prefix/lib/pkgconfig" "PKG_CONFIG_PATH="
  )
  local -a cmake_common=(
    -G Ninja
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake"
    -DANDROID_ABI="$abi"
    -DANDROID_PLATFORM="android-$ANDROID_API"
    -DANDROID_STL=c++_static
    -DCMAKE_BUILD_TYPE=Release
    -DCMAKE_INSTALL_PREFIX="$prefix"
    -DCMAKE_PREFIX_PATH="$prefix"
    -DCMAKE_FIND_ROOT_PATH="$prefix"
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON
    -DCMAKE_C_FLAGS="$prefix_map"
    -DCMAKE_CXX_FLAGS="$prefix_map"
  )
  # CMake projects find their pkg-config dependencies through this.
  local -x PKG_CONFIG_LIBDIR=$prefix/lib/pkgconfig PKG_CONFIG_PATH=

  stamp() { printf '%s/.%s-%s.stamp' "$prefix" "$1" "$2"; }

  # cmake_dep NAME SRC COMMIT ARGS...: configure, build and install a CMake project.
  cmake_dep() {
    local name=$1 src=$2 commit=$3
    shift 3
    [[ -e $(stamp "$name" "$commit") ]] && return
    log "$abi: $name"
    rm -rf "$build/$name" "$logs/$name.log"
    run_logged "$logs/$name.log" cmake -S "$src" -B "$build/$name" "${cmake_common[@]}" "$@"
    run_logged "$logs/$name.log" cmake --build "$build/$name" -j "$jobs"
    run_logged "$logs/$name.log" cmake --install "$build/$name"
    touch "$(stamp "$name" "$commit")"
  }

  # configure_dep NAME SRC COMMIT ARGS...: same for configure scripts (out of tree).
  configure_dep() {
    local name=$1 src=$2 commit=$3
    shift 3
    [[ -e $(stamp "$name" "$commit") ]] && return
    log "$abi: $name"
    rm -rf "$build/$name" "$logs/$name.log"
    mkdir -p "$build/$name"
    run_logged "$logs/$name.log" \
      env -C "$build/$name" "${cc_env[@]}" "$src/configure" --prefix="$prefix" "$@"
    run_logged "$logs/$name.log" env "${cc_env[@]}" make -C "$build/$name" -j "$jobs"
    run_logged "$logs/$name.log" env "${cc_env[@]}" make -C "$build/$name" install
    touch "$(stamp "$name" "$commit")"
  }

  configure_dep libsodium "$src_dir/libsodium" "$LIBSODIUM_COMMIT" \
    --host="$host" --disable-shared --enable-static --with-pic \
    --disable-dependency-tracking

  cmake_dep opus "$src_dir/opus" "$OPUS_COMMIT" \
    -DOPUS_BUILD_SHARED_LIBRARY=OFF -DOPUS_BUILD_TESTING=OFF \
    -DOPUS_BUILD_PROGRAMS=OFF -DBUILD_TESTING=OFF

  # toxav only uses VP8 (toxav/video.c), so VP9 is not built.
  local vpx_as=()
  case $abi in arm*) vpx_as=("AS=$cc -c") ;; x86*) vpx_as=(AS=nasm) ;; esac
  cc_env+=("${vpx_as[@]}")
  configure_dep libvpx "$src_dir/libvpx" "$LIBVPX_COMMIT" \
    --target="$vpx_target" --libc="$sysroot" \
    --enable-pic --enable-static --disable-shared --disable-vp9 \
    --enable-realtime-only --disable-examples --disable-tools \
    --disable-docs --disable-unit-tests "${vpx_extra[@]}"
  unset 'cc_env[-1]'

  cmake_dep protobuf "$src_dir/protobuf" "$PROTOBUF_COMMIT" \
    -Dprotobuf_BUILD_TESTS=OFF -Dprotobuf_BUILD_CONFORMANCE=OFF \
    -Dprotobuf_BUILD_EXAMPLES=OFF -Dprotobuf_BUILD_PROTOC_BINARIES=OFF \
    -Dprotobuf_BUILD_LIBPROTOC=OFF -Dprotobuf_BUILD_SHARED_LIBS=OFF \
    -Dprotobuf_INSTALL=ON -Dprotobuf_ABSL_PROVIDER=module \
    -Dprotobuf_WITH_ZLIB=OFF -DABSL_PROPAGATE_CXX_STD=ON \
    -DCMAKE_CXX_STANDARD=17

  cmake_dep toxcore "$src_dir/c-toxcore" "$TOXCORE_COMMIT" \
    -DENABLE_STATIC=ON -DENABLE_SHARED=OFF -DBOOTSTRAP_DAEMON=OFF \
    -DDHT_BOOTSTRAP=OFF -DUNITTEST=OFF -DAUTOTEST=OFF -DBUILD_TOXAV=ON \
    -DMUST_BUILD_TOXAV=ON -DEXPERIMENTAL_API=ON

  # protobuf_generate() runs protobuf::protoc, which a cross build of
  # protobuf does not provide: point it at the host protoc.
  local protoc_include=$build/host-protoc.cmake
  cat >"$protoc_include" <<EOF
if(NOT TARGET protobuf::protoc)
  add_executable(protobuf::protoc IMPORTED)
  set_target_properties(protobuf::protoc PROPERTIES IMPORTED_LOCATION "$protoc")
endif()
EOF
  log "$abi: tox4j"
  rm -rf "$build/tox4j" "$logs/tox4j.log"
  run_logged "$logs/tox4j.log" cmake -S "$src_dir/jvm-toxcore-c/lib/src/main/cpp" \
    -B "$build/tox4j" "${cmake_common[@]}" \
    -DCMAKE_PROJECT_INCLUDE="$protoc_include" \
    -Dprotobuf_DIR="$prefix/lib/cmake/protobuf" \
    -Dabsl_DIR="$prefix/lib/cmake/absl" \
    -Dutf8_range_DIR="$prefix/lib/cmake/utf8_range"
  run_logged "$logs/tox4j.log" cmake --build "$build/tox4j" -j "$jobs"

  local lib=$build/tox4j/libtox4j-c.so
  install -D -m 0644 "$lib" "$work_dir/symbols/$abi/libtox4j-c.so"
  mkdir -p "$out_dir/$abi"
  "$toolchain/bin/llvm-strip" --strip-unneeded -o "$out_dir/$abi/libtox4j-c.so" "$lib"
  verify_abi "$abi" "$out_dir/$abi/libtox4j-c.so"
}

# verify_abi ABI LIB: checks what Android will refuse or what would break at runtime.
verify_abi() {
  local abi=$1 lib=$2 machine expect_machine expect_align
  local readelf=$toolchain/bin/llvm-readelf nm=$toolchain/bin/llvm-nm
  case $abi in
  arm64-v8a) expect_machine=AArch64 expect_align=0x4000 ;;
  armeabi-v7a) expect_machine=ARM expect_align= ;;
  x86) expect_machine="Intel 80386" expect_align= ;;
  x86_64) expect_machine="Advanced Micro Devices X86-64" expect_align=0x4000 ;;
  esac
  machine=$("$readelf" -h "$lib" | sed -n 's/^ *Machine: *//p')
  [[ $machine == "$expect_machine" ]] || die "$lib: machine '$machine', expected '$expect_machine'"
  if "$readelf" -d "$lib" | grep -q TEXTREL; then
    die "$lib has text relocations, which Android refuses to load"
  fi
  local aligns
  aligns=$("$readelf" -lW "$lib" | awk '$1 == "LOAD" { print $NF }' | sort -u | tr '\n' ' ')
  if [[ -n $expect_align && $aligns != "$expect_align " ]]; then
    die "$lib: LOAD alignment '$aligns', expected $expect_align (16 KB pages)"
  fi
  local needed
  needed=$("$readelf" -d "$lib" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p' | tr '\n' ' ')
  local jni group
  jni=$("$nm" -D --defined-only "$lib" | awk '{ print $NF }' | grep -c '^Java_' || true)
  group=$("$nm" -D --defined-only "$lib" | awk '{ print $NF }' | grep -c '^Java_im_tox_tox4j_impl_jni_ToxCoreJni_toxGroup' || true)
  [[ $group -gt 0 ]] || die "$lib exports no NGC group functions"
  log "$abi OK: $(stat -c %s "$lib") bytes, LOAD align $aligns, NEEDED $needed, $jni JNI functions ($group group)"
}

abis=("$@")
[[ ${#abis[@]} -gt 0 ]] || abis=(arm64-v8a armeabi-v7a x86 x86_64)

fetch_sources
protoc=$(host_protoc)
for abi in "${abis[@]}"; do
  build_abi "$abi"
done
