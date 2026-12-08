#!/usr/bin/env bash
# Writes ops.config, the operators Booklark's ONNX Runtime keeps: those of the models in the folders given (Supertonic 3,
# a Piper voice and the text recognition packs, as the tests' BOOKLARK_SUPERTONIC, BOOKLARK_PIPER and BOOKLARK_OCR hold
# them), of the same models as ONNX Runtime optimises them, of every Piper voice in the catalogue and every script
# recogniser (read over the network, without their weights), and fused.config's.
#
#   ops.sh <models folder>...    (OPS_OUT=<file> writes elsewhere than ops.config)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
version=$(sed -n 's/^onnxruntime *= *"\(.*\)"/\1/p' "$root/gradle/libs.versions.toml")
jar=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/com.microsoft.onnxruntime/onnxruntime/$version" \
    -name "onnxruntime-$version.jar" | head -1)
[ -n "$jar" ] || { echo "ONNX Runtime $version's jar isn't in Gradle's cache: run the :voices tests once" >&2; exit 1; }

tmp=$(mktemp -d)
trap 'rm -r "$tmp"' EXIT
models=()
pairs=()
while IFS= read -r -d '' m; do
    copy="$tmp/$(( ${#pairs[@]} / 2 )).onnx"
    models+=("$m" "$copy")
    pairs+=("$m" "$copy")
done < <(find "$@" -name '*.onnx' -print0 | sort -z)
[ ${#pairs[@]} -gt 0 ] || { echo "no .onnx files in $*" >&2; exit 1; }
java -cp "$jar" "$here/Optimize.java" "${pairs[@]}"

python3 -I "$here/ops.py" \
    --piper "$root/voices/src/main/resources/piper-voices.json" \
    --ocr "$root/vision/src/main/kotlin/com/brainiac/booklark/vision/OcrPacks.kt" \
    --extra "$here/fused.config" \
    --header "Operators Booklark's models use, before and after ONNX Runtime's optimisations (ALL_OPT), at each model's opset:" \
    --header "the models here, every Piper catalogue voice and every script recogniser (read from the start of their files)," \
    --header "and the fused operators ONNX Runtime makes on arm64 as on x86. Written by ops.sh. domain;opset;operators" \
    "${models[@]}" > "$tmp/ops.config"
mv "$tmp/ops.config" "${OPS_OUT:-$here/ops.config}"
