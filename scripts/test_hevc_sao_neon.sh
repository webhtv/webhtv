#!/usr/bin/env bash
set -euo pipefail

# Run against the prepared FFmpeg tree and its arm64 config (NDK clang).
src=${1:?usage: bash scripts/test_hevc_sao_neon.sh FFMPEG_SRC CONFIG_DIR CLANG SERIAL}
config=${2:?missing directory containing arm64 config.h}
cc=${3:?missing aarch64-linux-android24-clang path}
serial=${4:?missing explicit adb serial}
root=$(cd "$(dirname "$0")/.." && pwd)
out="$root/build/hevc-sao-test"
mkdir -p "$out"
grep -Fqx "#define ARCH_AARCH64 1" "$config/config.h"
# FFmpeg 9.0.1 supplies five int16_t offsets per plane, not eight.
if sed -n '/^[.]macro  sao_edge_offsets_init/,/^[.]endm/p' "$src/libavcodec/aarch64/h26x/sao_neon.S" | grep -Fq '{v6.8h}, [x3]'; then
    echo "Unexpected full vector load for five SAO offsets" >&2
    exit 1
fi
sed -n '/^#define CMP(/,/^}/p' "$src/libavcodec/h26x/h2656_sao_template.c" > "$out/sao_reference.h"
grep -q "FUNC(sao_edge_filter)" "$out/sao_reference.h"
"$cc" -O3 -Wall -Werror -I"$src" -I"$config" -I"$out" \
    "$root/scripts/tests/hevc_sao_neon.c" "$src/libavcodec/aarch64/h26x/sao_neon.S" \
    -o "$out/hevc_sao"
for size in 8x8 16x16; do
    grep -Fq "= ff_hevc_sao_edge_filter_${size}_10_neon;" "$src/libavcodec/aarch64/hevcdsp_init_aarch64.c"
done
device=(adb -s "$serial")
remote=/data/local/tmp/webhtv-sao-$$
"${device[@]}" push "$out/hevc_sao" "$remote"
trap '"${device[@]}" shell rm -f "$remote"' EXIT
"${device[@]}" shell chmod 700 "$remote"
"${device[@]}" shell "$remote"
