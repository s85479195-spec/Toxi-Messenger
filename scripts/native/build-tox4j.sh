#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Toxi contributors
# SPDX-License-Identifier: GPL-3.0-only
#
# Builds libtox4j-c.so, the native half of TokTok/jvm-toxcore-c, with c-toxcore,
# libsodium, opus, libvpx and protobuf-lite linked in statically.
#
# Usage: scripts/native/build-tox4j.sh [TARGET...]
#   TARGET is an Android ABI (arm64-v8a armeabi-v7a x86 x86_64), built with the
#   NDK's own toolchain into $OUT_DIR/<abi>/, or "host": a Linux x86_64 build
#   for JVM tests in $WORK_DIR/host/lib/. Default: the four Android ABIs.
#
# Environment:
#   ANDROID_NDK_HOME  NDK to use (default: $ANDROID_SDK_ROOT/ndk/$NDK_VERSION)
#   WORK_DIR          build tree (default: build/native)
#   SRC_DIR           dependency sources (default: $WORK_DIR/src); missing ones are fetched
#   OUT_DIR           stripped Android libraries, jniLibs layout (default: $WORK_DIR/jniLibs)
#   HOST_PROTOC       protoc $PROTOC_VERSION for this machine; built from the
#                     pinned protobuf sources when unset
#   JOBS              parallel jobs (default: nproc)
#   <NAME>_URL        fetch a source from elsewhere, e.g. LIBVPX_URL=file:///mirror/libvpx;
#                     the pinned commit is still enforced
#
# The bindings themselves come from the third_party/jvm-toxcore-c submodule,
# which the Gradle build compiles too; it has to be at TOX4J_COMMIT.
#
# Every dependency step leaves a stamp named after its pinned commit in
# $WORK_DIR/<target>/prefix. After changing build flags in this script, delete
# $WORK_DIR/<target> to rebuild from scratch.

set -euo pipefail

script_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
root_dir=$(cd "$script_dir/../.." && pwd)

names=(LIBSODIUM OPUS LIBVPX ABSEIL PROTOBUF TOXCORE TOX4J)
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
tox4j_src=$root_dir/third_party/jvm-toxcore-c

log() { printf '=== %s\n' "$*" >&2; }
die() {
  printf 'error: %s\n' "$*" >&2
  exit 1
}

targets=("$@")
[[ ${#targets[@]} -gt 0 ]] || targets=(arm64-v8a armeabi-v7a x86 x86_64)

need_ndk=false
for target in "${targets[@]}"; do
  [[ $target == host ]] || need_ndk=true
done
if $need_ndk; then
  sdk_root=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
  ndk=${ANDROID_NDK_HOME:-${sdk_root:+$sdk_root/ndk/$NDK_VERSION}}
  [[ -n $ndk && -f $ndk/build/cmake/android.toolchain.cmake ]] ||
    die "NDK not found; set ANDROID_NDK_HOME or ANDROID_SDK_ROOT"
  ndk_rev=$(sed -n 's/^Pkg\.Revision *= *//p' "$ndk/source.properties")
  [[ $ndk_rev == "$NDK_VERSION" ]] || die "NDK is $ndk_rev, expected $NDK_VERSION"
  toolchain=$ndk/toolchains/llvm/prebuilt/linux-x86_64
  [[ -d $toolchain ]] || die "only linux-x86_64 build machines are supported"
fi

# Keep absolute build paths out of the binaries.
prefix_map="-ffile-prefix-map=$src_dir=/src -ffile-prefix-map=$tox4j_src=/tox4j -ffile-prefix-map=$work_dir=/build"
if $need_ndk; then prefix_map+=" -ffile-prefix-map=$ndk=/ndk"; fi

# run_logged LOG CMD...: runs CMD with its output in LOG, shows the tail on failure.
run_logged() {
  local logfile=$1
  shift
  if ! "$@" >>"$logfile" 2>&1; then
    tail -n 60 "$logfile" >&2
    die "failed: $* (full log: $logfile)"
  fi
}

# check_commit DIR COMMIT
check_commit() {
  local actual
  actual=$(git -C "$1" rev-parse HEAD)
  [[ $actual == "$2" ]] || die "$1 is at $actual, expected $2"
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
  check_commit "$dir" "$commit"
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
  [[ -e $tox4j_src/.git ]] ||
    die "$tox4j_src is missing; run: git submodule update --init third_party/jvm-toxcore-c"
  check_commit "$tox4j_src" "$TOX4J_COMMIT"
  mkdir -p "$src_dir"
  fetch LIBSODIUM libsodium
  fetch OPUS opus
  fetch LIBVPX libvpx
  fetch ABSEIL abseil-cpp
  fetch PROTOBUF protobuf
  fetch TOXCORE c-toxcore
  apply_patch "$src_dir/libvpx" "$script_dir/patches/libvpx-android.patch"
}

# protobuf builds the pinned Abseil checkout as part of itself (and installs it
# next to protobuf); never a system Abseil, never a download at configure time.
protobuf_absl=(
  -Dprotobuf_FORCE_FETCH_DEPENDENCIES=ON
  -DFETCHCONTENT_SOURCE_DIR_ABSL="$src_dir/abseil-cpp"
  -DFETCHCONTENT_FULLY_DISCONNECTED=ON
  -DABSL_PROPAGATE_CXX_STD=ON
  -DCMAKE_CXX_STANDARD=17
)

# Generated sources must come from the protoc that matches the runtime library.
host_protoc() {
  local protoc=${HOST_PROTOC:-}
  if [[ -z $protoc ]]; then
    protoc=$work_dir/protoc/bin/protoc
    if [[ ! -x $protoc ]]; then
      log "Building host protoc $PROTOC_VERSION"
      local build=$work_dir/protoc/build
      rm -rf "$build"
      mkdir -p "$build"
      run_logged "$build.log" cmake -S "$src_dir/protobuf" -B "$build" -G Ninja \
        -DCMAKE_BUILD_TYPE=Release \
        -Dprotobuf_BUILD_TESTS=OFF \
        -Dprotobuf_BUILD_SHARED_LIBS=OFF \
        -Dprotobuf_WITH_ZLIB=OFF \
        "${protobuf_absl[@]}"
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

build_target() {
  local target=$1 clang_target='' host='' vpx_target
  local -a vpx_extra=()
  case $target in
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
  host)
    [[ $(uname -sm) == "Linux x86_64" ]] || die "the host target is only supported on Linux x86_64"
    vpx_target=x86_64-linux-gcc
    ;;
  *) die "unknown target '$target'" ;;
  esac

  local prefix=$work_dir/$target/prefix build=$work_dir/$target/build
  local logs=$work_dir/$target/logs
  mkdir -p "$prefix" "$build" "$logs"
  local -a cc_env cmake_common configure_host=()
  if [[ $target == host ]]; then
    cc_env=("CC=cc" "CXX=c++" "LD=cc" "AR=ar" "RANLIB=ranlib" "NM=nm" "STRIP=strip")
    cmake_common=(-G Ninja)
  else
    local cc=$toolchain/bin/$clang_target$ANDROID_API-clang
    cc_env=(
      "CC=$cc" "CXX=$cc++" "LD=$cc"
      "AR=$toolchain/bin/llvm-ar" "RANLIB=$toolchain/bin/llvm-ranlib"
      "NM=$toolchain/bin/llvm-nm" "STRIP=$toolchain/bin/llvm-strip"
    )
    cmake_common=(
      -G Ninja
      -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake"
      -DANDROID_ABI="$target"
      -DANDROID_PLATFORM="android-$ANDROID_API"
      -DANDROID_STL=c++_static
    )
    configure_host=(--host="$host")
    vpx_extra+=(--libc="$toolchain/sysroot")
  fi
  cc_env+=(
    "CFLAGS=-O2 -fPIC -DNDEBUG $prefix_map" "CXXFLAGS=-O2 -fPIC -DNDEBUG $prefix_map"
    "PKG_CONFIG_LIBDIR=$prefix/lib/pkgconfig" "PKG_CONFIG_PATH="
  )
  cmake_common+=(
    -DCMAKE_BUILD_TYPE=Release
    -DCMAKE_INSTALL_PREFIX="$prefix"
    -DCMAKE_INSTALL_LIBDIR=lib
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
    log "$target: $name"
    rm -rf "${build:?}/$name" "$logs/$name.log"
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
    log "$target: $name"
    rm -rf "${build:?}/$name" "$logs/$name.log"
    mkdir -p "$build/$name"
    run_logged "$logs/$name.log" \
      env -C "$build/$name" "${cc_env[@]}" "$src/configure" --prefix="$prefix" "$@"
    run_logged "$logs/$name.log" env "${cc_env[@]}" make -C "$build/$name" -j "$jobs"
    run_logged "$logs/$name.log" env "${cc_env[@]}" make -C "$build/$name" install
    touch "$(stamp "$name" "$commit")"
  }

  configure_dep libsodium "$src_dir/libsodium" "$LIBSODIUM_COMMIT" \
    "${configure_host[@]}" --disable-shared --enable-static --with-pic \
    --disable-dependency-tracking --libdir="$prefix/lib"

  cmake_dep opus "$src_dir/opus" "$OPUS_COMMIT" \
    -DOPUS_BUILD_SHARED_LIBRARY=OFF -DOPUS_BUILD_TESTING=OFF \
    -DOPUS_BUILD_PROGRAMS=OFF -DBUILD_TESTING=OFF

  # toxav only uses VP8 (toxav/video.c), so VP9 is not built.
  local vpx_as
  case $target in arm*) vpx_as="AS=$cc -c" ;; *) vpx_as=AS=nasm ;; esac
  cc_env+=("$vpx_as")
  configure_dep libvpx "$src_dir/libvpx" "$LIBVPX_COMMIT" \
    --target="$vpx_target" \
    --enable-pic --enable-static --disable-shared --disable-vp9 \
    --enable-realtime-only --disable-examples --disable-tools \
    --disable-docs --disable-unit-tests "${vpx_extra[@]}"
  unset 'cc_env[-1]'

  cmake_dep protobuf "$src_dir/protobuf" "$PROTOBUF_COMMIT" \
    -Dprotobuf_BUILD_TESTS=OFF -Dprotobuf_BUILD_CONFORMANCE=OFF \
    -Dprotobuf_BUILD_EXAMPLES=OFF -Dprotobuf_BUILD_PROTOC_BINARIES=OFF \
    -Dprotobuf_BUILD_LIBPROTOC=OFF -Dprotobuf_BUILD_SHARED_LIBS=OFF \
    -Dprotobuf_BUILD_LIBUPB=OFF -Dprotobuf_INSTALL=ON \
    -Dprotobuf_WITH_ZLIB=OFF "${protobuf_absl[@]}"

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
  log "$target: tox4j"
  rm -rf "$build/tox4j" "$logs/tox4j.log"
  run_logged "$logs/tox4j.log" cmake -S "$tox4j_src/lib/src/main/cpp" \
    -B "$build/tox4j" "${cmake_common[@]}" \
    -DCMAKE_PROJECT_INCLUDE="$protoc_include" \
    -Dprotobuf_DIR="$prefix/lib/cmake/protobuf" \
    -Dabsl_DIR="$prefix/lib/cmake/absl" \
    -Dutf8_range_DIR="$prefix/lib/cmake/utf8_range"
  run_logged "$logs/tox4j.log" cmake --build "$build/tox4j" -j "$jobs"

  local lib=$build/tox4j/libtox4j-c.so
  if [[ $target == host ]]; then
    install -D -m 0644 "$lib" "$work_dir/host/lib/libtox4j-c.so"
    verify "$target" "$work_dir/host/lib/libtox4j-c.so" readelf nm
  else
    install -D -m 0644 "$lib" "$work_dir/symbols/$target/libtox4j-c.so"
    mkdir -p "$out_dir/$target"
    "$toolchain/bin/llvm-strip" --strip-unneeded -o "$out_dir/$target/libtox4j-c.so" "$lib"
    verify "$target" "$out_dir/$target/libtox4j-c.so" "$toolchain/bin/llvm-readelf" "$toolchain/bin/llvm-nm"
  fi
}

# verify TARGET LIB READELF NM: checks what Android refuses to load or what
# would break at runtime.
verify() {
  local target=$1 lib=$2 readelf=$3 nm=$4 machine expect_machine expect_align=
  case $target in
  arm64-v8a) expect_machine=AArch64 expect_align=0x4000 ;;
  armeabi-v7a) expect_machine=ARM ;;
  x86) expect_machine="Intel 80386" ;;
  x86_64) expect_machine="Advanced Micro Devices X86-64" expect_align=0x4000 ;;
  host) expect_machine="Advanced Micro Devices X86-64" ;;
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
  log "$target OK: $(stat -c %s "$lib") bytes, LOAD align $aligns, NEEDED $needed, $jni JNI functions ($group group)"
}

fetch_sources
protoc=$(host_protoc)
for target in "${targets[@]}"; do
  build_target "$target"
done
