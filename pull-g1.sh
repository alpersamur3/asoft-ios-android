#!/bin/bash
# Drawing through the phone's own Vulkan driver (G1, HostedGate: a phone without Adreno): the GPU process into
# app/src/oneios/jniLibs beside the engine, which every build carries, and the Metal-to-Vulkan layer it loads into a debug
# build's assets (app/src/debug/assets/hosted), which no release has:
#   bash pull-g1.sh [path of libasoftgpuhost.so] [path of libreims_vgpu.so]
# A release downloads the layer at the first start that draws that way (setup/hosted27.json vulkanLayer, HostedVulkanLayer); a
# debug build copies it from its asset instead and never downloads. The SHA-256 of each must be the one
# app/src/main/assets/hosted/runtime.json records (gpu_host, vulkan_layer). The files are gitignored: no commit carries them.
# A layer left in jniLibs by an older pull-g1.sh is removed (it would put 20 MB into every APK, a release's too).
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
HOST=${1:-/d/asoft-android/g1-024/libasoftgpuhost.so}
LAYER=${2:-/c/asoft-runs/g1-020/libreims_vgpu.so}
LIBS=$HERE/app/src/oneios/jniLibs/arm64-v8a
ASSETS=$HERE/app/src/debug/assets/hosted
JSON=$HERE/app/src/main/assets/hosted/runtime.json
want() { python -I -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]]["sha256"])' "$JSON" "$1"; }
check() {
    local file=$1 key=$2 got
    got=$(sha256sum "$file" | cut -d' ' -f1)
    if [ "$(want "$key")" != "$got" ]; then
        echo "pull-g1: $file is $got, runtime.json ($key) records $(want "$key")" >&2
        exit 1
    fi
}
check "$HOST" gpu_host
check "$LAYER" vulkan_layer
mkdir -p "$LIBS" "$ASSETS"
cp "$HOST" "$LIBS/libasoftgpuhost.so"
cp "$LAYER" "$ASSETS/libreims_vgpu.so"
rm -f "$LIBS/libreims_vgpu.so"
ls -l "$LIBS/libasoftgpuhost.so" "$ASSETS/libreims_vgpu.so"
echo "$(want gpu_host)  jniLibs libasoftgpuhost.so"
echo "$(want vulkan_layer)  debug asset hosted/libreims_vgpu.so"
