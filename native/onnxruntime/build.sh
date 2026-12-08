#!/usr/bin/env bash
# Builds ONNX Runtime's shared library with only the operators Booklark's models use (ops.config) and no telemetry,
# from source pinned to commits:
#
#   build.sh <arm64-v8a|x86_64|host> <work dir> <out dir>
#
# The phone libraries replace the Maven package's libonnxruntime.so and its JNI library, libonnxruntime4j_jni.so (built
# here from the same source, against this runtime: jni/CMakeLists.txt); the package's Java classes, of the same
# release, stay. The host one lets the JVM tests run the models on what the phones get. Needs git, curl, patch,
# python3, a JDK (javac) and, from the Android SDK (ANDROID_HOME), CMake 4.1.2 with its Ninja and NDK 29.0.14206865.
#
# ONNX Runtime fetches its dependencies as GitHub archives checked by SHA-1 (cmake/deps.txt). Those archives can't
# be fetched everywhere this is built, so each comes from git at the commit its archive was made of (the commit is
# checked after the fetch), with the patches ONNX Runtime would apply to it; the release files (protobuf's source
# and protoc) go into ONNX Runtime's mirror folder, where deps.txt's SHA-1 still checks them.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
target=${1:?arm64-v8a, x86_64 or host}
work=$(mkdir -p "${2:?work dir}" && cd "$2" && pwd)
out=$(mkdir -p "${3:?out dir}" && cd "$3" && pwd)

ORT=(https://github.com/microsoft/onnxruntime fab30a46491a40f5e4c968b80e8a59acbbb91b53) # v1.32.0
CMAKE_VERSION=4.1.2
NDK_VERSION=29.0.14206865
ANDROID_API=26

# name (as ONNX Runtime declares it), git address, commit (deps.txt's archive)
DEPS=(
  "abseil_cpp https://github.com/abseil/abseil-cpp 987c57f325f7fa8472fa84e1f885f7534d391b0d"      # 20250814.0
  "re2 https://github.com/google/re2 6dcd83d60f7944926bfd308cc13979fc53dd69ca"                    # 2024-07-02
  "date https://github.com/HowardHinnant/date 6e921e1b1d21e84a5c82416ba7ecd98e33a436d0"           # v3.0.1
  "mp11 https://github.com/boostorg/mp11 0a0b5fb001ce0233ae3a6f99d849c0649e5a7361"                # boost-1.82.0
  "nlohmann_json https://github.com/nlohmann/json 9cca280a4d0ccf0c08f47a99aa71d1b0e52f8d03"       # v3.11.3
  "pytorch_cpuinfo https://github.com/pytorch/cpuinfo 66ee79c038d70dad9f08705b2c9b3e58f6d8f512"
  "GSL https://github.com/microsoft/GSL 249146590e322123cd0b378b1f364d6069717687"                 # v4.2.1
  "safeint https://github.com/dcleblanc/SafeInt 4cafc9196c4da9c817992b20f5253ef967685bf8"         # 3.0.28
  "flatbuffers https://github.com/google/flatbuffers 0100f6a5779831fa7a651e4b67ef389a8752bd9b"    # v23.5.26
  "onnx https://github.com/onnx/onnx e1ac8e74b620bbdc7ba07f0440806bd93f651a28"                    # v1.23.2
  "Eigen3 https://github.com/eigen-mirror/eigen bc3b39870ecb690a623a3f49149a358b95c5781d"
  "kleidiai https://github.com/ARM-software/kleidiai 74b1a12d3620c89dae4766de640e064952000f4d"    # v1.30.0
)
# deps.txt names of the release files put in the mirror
RELEASES=(protobuf protoc_linux_x64)

# git checkout of $2 at commit $3 in $1, checked
fetch() {
  if [ ! -d "$1/.git" ]; then
    git init -q "$1"
    git -C "$1" remote add origin "$2"
  fi
  if [ "$(git -C "$1" rev-parse -q --verify HEAD || true)" != "$3" ]; then
    git -C "$1" fetch -q --depth 1 origin "$3"
    git -C "$1" checkout -q --detach FETCH_HEAD
  fi
  [ "$(git -C "$1" rev-parse HEAD)" = "$3" ] || { echo "$1 is not at $3" >&2; exit 1; }
}

fetch "$work/src/onnxruntime" "${ORT[@]}"
ort=$work/src/onnxruntime
patches=$ort/cmake/patches

# the release files, checked against deps.txt
for name in "${RELEASES[@]}"; do
  IFS=';' read -r _ url sha1 < <(grep "^$name;" "$ort/cmake/deps.txt")
  file=$work/mirror/${url#https://}
  if [ ! -f "$file" ] || [ "$(sha1sum "$file" | cut -d' ' -f1)" != "$sha1" ]; then
    mkdir -p "$(dirname "$file")"
    curl -sSfL --retry 4 -o "$file.part" "$url"
    mv "$file.part" "$file"
  fi
  [ "$(sha1sum "$file" | cut -d' ' -f1)" = "$sha1" ] || { echo "$url doesn't match deps.txt" >&2; exit 1; }
done

# each dependency copied for this target and patched as ONNX Runtime's cmake/external files patch it there
deps=$work/$target/deps
rm -rf "$deps"
mkdir -p "$deps"
defines=()
for line in "${DEPS[@]}"; do
  read -r name url commit <<<"$line"
  fetch "$work/src/$name" "$url" "$commit"
  cp -a "$work/src/$name" "$deps/$name"
  defines+=("FETCHCONTENT_SOURCE_DIR_$(echo "$name" | tr '[:lower:]' '[:upper:]')=$deps/$name")
done
p() { (cd "$deps/$1" && shift && for f in "$@"; do patch -s --binary --ignore-whitespace -p1 < "$f"; done); }
p abseil_cpp "$ort/cmake/vcpkg-ports/abseil/absl_cuda_warnings.patch" "$ort/cmake/vcpkg-ports/abseil/absl_cuda13_member_template.patch"
p date "$patches/date/date.patch"
p Eigen3 "$patches/eigen/s390x-build-werror.patch" "$patches/eigen/sse2-pcmp-lt-int64-sign.patch"
p GSL "$patches/gsl/1213.patch"
p flatbuffers "$patches/flatbuffers/flatbuffers.patch"
p onnx "$patches/onnx/onnx.patch"
if [ "$target" = host ]; then
  (cd "$deps/pytorch_cpuinfo" && patch -s -p1 < "$patches/cpuinfo/fix_missing_sysfs_fallback.patch")
fi
p pytorch_cpuinfo "$patches/cpuinfo/enable_deinit_refcounting.patch"

sdk=${ANDROID_HOME:?ANDROID_HOME}
cmake_bin=$sdk/cmake/$CMAKE_VERSION/bin
args=(
  # built for speed as Microsoft builds its own Android package (Release, with link-time optimisation): the voices
  # must keep ahead of the listener on slow phones, and -Os made Supertonic 10 to 20% slower
  --build_dir "$work/$target/build" --config Release --enable_lto --update --build --parallel
  --build_shared_lib --skip_tests --skip_submodule_sync --compile_no_warning_as_error
  --cmake_path "$cmake_bin/cmake" --cmake_generator Ninja
  --include_ops_by_config "$here/ops.config" --disable_ml_ops
  --no_telemetry
  --cmake_extra_defines "onnxruntime_CMAKE_DEPS_MIRROR_DIR=$work/mirror"
  onnxruntime_BUILD_UNIT_TESTS=OFF "${defines[@]}"
)
# (build.py stops when run as root, as in a container, unless told it may)
if [ "$(id -u)" = 0 ]; then args+=(--allow_running_as_root); fi
case "$target" in
  arm64-v8a|x86_64)
    args+=(--android --android_abi "$target" --android_api "$ANDROID_API"
      --android_sdk_path "$sdk" --android_ndk_path "$sdk/ndk/$NDK_VERSION")
    ;;
  host) ;;
  *) echo "unknown target $target" >&2; exit 1 ;;
esac

# the op reducer reads ONNX Runtime's flatbuffers schema code, which needs flatbuffers' Python package: from its source
PATH="$cmake_bin:$PATH" PYTHONPATH="$work/src/flatbuffers/python" python3 "$ort/tools/ci_build/build.py" "${args[@]}"

lib=$(find "$work/$target/build/Release" -maxdepth 1 -name 'libonnxruntime.so*' -type f | head -1)
if [ "$target" = host ]; then
  cp "$lib" "$out/libonnxruntime.so"
  strip --strip-unneeded "$out/libonnxruntime.so"
  ls -l "$out/libonnxruntime.so"
  exit 0
fi
ndk_bin=$sdk/ndk/$NDK_VERSION/toolchains/llvm/prebuilt/linux-x86_64/bin
"$ndk_bin/llvm-strip" --strip-unneeded -o "$out/libonnxruntime.so" "$lib"

# the JNI library: its headers from the same checkout's Java classes (javac -h), then built against this runtime
jni=$work/$target/jni
rm -rf "$jni"
mkdir -p "$jni/classes" "$jni/headers"
javac=javac
if [ -n "${JAVA_HOME:-}" ]; then javac=$JAVA_HOME/bin/javac; fi
mapfile -t java_sources < <(find "$ort/java/src/main/java" "$ort/java/src/main/jvm" -name '*.java' | sort)
"$javac" -nowarn -h "$jni/headers" -d "$jni/classes" "${java_sources[@]}"
"$cmake_bin/cmake" -S "$here/jni" -B "$jni/build" -G Ninja -DCMAKE_MAKE_PROGRAM="$cmake_bin/ninja" \
  -DCMAKE_TOOLCHAIN_FILE="$sdk/ndk/$NDK_VERSION/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$target" -DANDROID_PLATFORM="android-$ANDROID_API" -DCMAKE_BUILD_TYPE=Release \
  -DORT_SOURCE="$ort" -DORT_BUILD="$work/$target/build/Release" -DORT_LIBRARY="$out/libonnxruntime.so" \
  -DJNI_HEADERS="$jni/headers"
"$cmake_bin/cmake" --build "$jni/build"
"$ndk_bin/llvm-strip" --strip-unneeded -o "$out/libonnxruntime4j_jni.so" "$jni/build/libonnxruntime4j_jni.so"
ls -l "$out/libonnxruntime.so" "$out/libonnxruntime4j_jni.so"
