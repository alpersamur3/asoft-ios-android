#!/bin/bash
# build.sh: the iOS 27 .ipa installer (asoft-ipa) the app ships as assets/hosted/asoft-ipa. Run in the WSL build distro,
# with the ios toolchain of asoft-macos (ios-clang, ios-sign.py, macho-check.py) in $TC:
#   TC=/root/asoft-macos/oneios/scripts/ios bash dev/asoft-ipa/build.sh
# The CDHash it prints must be Ipa27.INSTALLER_CDHASH (the app refuses another one); a changed main.m means a new constant.
set -e
here="$(cd "$(dirname "$0")" && pwd)"
: "${TC:?set TC to the ios toolchain folder}"
out="${OUT:-$here/out}"
mkdir -p "$out"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cp "$here/main.m" "$here/ents.plist" "$work/"
cd "$work"
"$TC/ios-clang" -O2 -Wall -Wno-unused-parameter -fobjc-arc main.m -framework Foundation -lz -o asoft-ipa
python3 "$TC/ios-sign.py" --identifier com.asoft.ipa --entitlements ents.plist asoft-ipa
python3 "$TC/macho-check.py" asoft-ipa
cp asoft-ipa "$out/"
sha256sum "$out/asoft-ipa"
