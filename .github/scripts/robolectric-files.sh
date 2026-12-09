#!/usr/bin/env bash
# Robolectric's two big files, into a local Maven repository (~/.m2/repository unless one is given):
# - its native runtime (165 MB, on the unit tests' classpath), which Gradle reads from here when the build is given
#   the folder (booklarkLocalMaven, settings.gradle.kts);
# - Android 15 made for the JVM (207 MB), which Robolectric fetches itself while the tests run, looking here first.
# Maven Central often answers GitHub's machines "too many requests" for files this size, and Gradle's own cache
# never kept the first one (setup-gradle's entry with it in could not be saved, so each run fetched it again): CI
# keeps this folder between runs, and this script fills it only with what isn't kept, each file checked against its
# SHA-256 here. Another Robolectric version needs other files, and still works: they are then fetched as before.
set -euo pipefail

repo="${1:-$HOME/.m2/repository}"
central=https://repo.maven.apache.org/maven2

# path in the repository, SHA-256
files=(
  "org/robolectric/nativeruntime-dist-compat/1.0.20/nativeruntime-dist-compat-1.0.20.pom 6ed047e73f94de759b41f00a731f3f21a627881561262f74110a59273b238362"
  "org/robolectric/nativeruntime-dist-compat/1.0.20/nativeruntime-dist-compat-1.0.20.jar f25c88ce3a02c5f88cf2fb474c2e9c220ec5fa7ba3ac3deeef3d6d26d7861385"
  "org/robolectric/android-all-instrumented/15-robolectric-14663667-2-i7/android-all-instrumented-15-robolectric-14663667-2-i7.pom 82efbc778a961b5dee247b5847e15580e07b0a796fcd8df614e21fd16be8f820"
  "org/robolectric/android-all-instrumented/15-robolectric-14663667-2-i7/android-all-instrumented-15-robolectric-14663667-2-i7.jar 725bfeef52877008fda3ee2ab764577f50d4195ac8954ee54b937f1266bf48bb"
)

for entry in "${files[@]}"; do
  read -r path sha <<< "$entry"
  out="$repo/$path"
  if [ -f "$out" ] && echo "$sha  $out" | sha256sum --check --status; then
    echo "kept: $path"
    continue
  fi
  mkdir -p "$(dirname "$out")"
  # curl waits as long as a "too many requests" answer asks (Retry-After), or else from 1 s, doubling
  curl --fail --silent --show-error --location --retry 10 --retry-max-time 1500 --output "$out.part" "$central/$path"
  if ! echo "$sha  $out.part" | sha256sum --check --status; then
    echo "::error::$path from Maven Central isn't the file expected (SHA-256 $(sha256sum "$out.part" | cut -c1-64))"
    rm -f "$out.part"
    exit 1
  fi
  mv "$out.part" "$out"
  echo "fetched: $path"
done
