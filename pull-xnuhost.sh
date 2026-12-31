#!/bin/bash
# iOS 27's engine (xnuhost, with and without root) and its audio helper into app/src/oneios/jniLibs, which every build carries:
#   bash pull-xnuhost.sh [path of libxnuhost.so] [path of liboneiosaudio.so]
# The default is the build runtime.json describes (the one engine of all four hosted systems, iOS 27, macOS, watchOS and iOS 16, with the
# phone's-own-Vulkan way of a phone without Adreno: asoft/ios7-engine 2f91405 = f0649ff + the clock for timed + room in iOS 7's boot arguments; f0649ff = 3e792a3 + iOS 7; asoft/engine-020-16k 3e792a3 = 1c2ea43 (asoft/engine-020-kva-limit) + the cache file; 1c2ea43 = a3fc7d1 (asoft/engine-020-uskip) + the mapping limit fix; a3fc7d1 = asoft/engine-020-take-1221 a100410 (721b30b + six fixes from reports of other phones) + unmap-skip);
# the audio helper is the one built with the RGBA engine (3b265bb1, asoft names in its environment, the ones this engine gives).
# The SHA-256 of each must be the one app/src/main/assets/hosted/runtime.json records (engine, audio_helper). The files are gitignored: no commit carries them, every APK does (app/build.gradle).
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=${1:-/c/asoft-runs/three/libxnuhost-024.so}
HELPER=${2:-/d/asoft-android/tmp-979/engine-rgba/liboneiosaudio.so}
OUT=$HERE/app/src/oneios/jniLibs/arm64-v8a
JSON=$HERE/app/src/main/assets/hosted/runtime.json
want() { python -I -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]]["sha256"])' "$JSON" "$1"; }
check() {
    local file=$1 key=$2 got
    got=$(sha256sum "$file" | cut -d' ' -f1)
    if [ "$(want "$key")" != "$got" ]; then
        echo "pull-xnuhost: $file is $got, runtime.json ($key) records $(want "$key")" >&2
        exit 1
    fi
}
check "$SRC" engine
check "$HELPER" audio_helper
mkdir -p "$OUT"
# the files here may be hard links that other worktrees share: replaced, never written into
rm -f "$OUT/libxnuhost.so" "$OUT/liboneiosaudio.so"
cp "$SRC" "$OUT/libxnuhost.so"
cp "$HELPER" "$OUT/liboneiosaudio.so"
ls -l "$OUT/libxnuhost.so" "$OUT/liboneiosaudio.so"
echo "$(want engine)  libxnuhost.so"
echo "$(want audio_helper)  liboneiosaudio.so"
