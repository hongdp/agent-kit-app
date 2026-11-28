#!/bin/bash
# patch-bootstrap.sh IN.zip OUT.zip: turn an official Termux bootstrap into one for
# com.tagkit by byte-patching the package id, and add the apt hook that does the
# same to every package installed later.
set -euo pipefail
in=$(realpath "$1"); out=$(realpath -m "$2"); here=$(cd "$(dirname "$0")" && pwd)
export LC_ALL=C
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
unzip -q "$in" -d "$tmp/x"; cd "$tmp/x"
grep -rlaZ 'com\.termux' . | xargs -0 -r sed -i 's/com\.termux/com.tagkit/g'
mkdir -p libexec/tagkit etc/apt/apt.conf.d
cp "$here/assets/tagkit/repoint-deb.sh" libexec/tagkit/repoint-deb
printf '%s\n' 'DPkg::Pre-Install-Pkgs { "/data/data/com.tagkit/files/usr/libexec/tagkit/repoint-deb"; };' > etc/apt/apt.conf.d/99-tagkit-repoint
# Termux's adb uses the default server port; a second server on the same port would
# kill it, so this app gets its own.
mkdir -p etc/profile.d
printf '%s\n' 'export ANDROID_ADB_SERVER_PORT=5038' > etc/profile.d/tagkit.sh
rm -f "$out"; zip -q -r -X "$out" .
left=$(grep -rla 'com\.termux' . | wc -l)
echo "patched $(basename "$in") -> $(basename "$out"): $(find . -type f | wc -l) files, $left still mention com.termux"
