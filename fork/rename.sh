#!/bin/bash
# Rename the upstream Termux package id (com.termux) to this fork's id, which must
# also be exactly 10 bytes so that prebuilt Termux packages can be byte-patched.
# Run once on a fresh checkout of termux-app.
set -euo pipefail
NEW=${1:-com.tagkit}
[ ${#NEW} -eq 10 ] || { echo "package id must be 10 bytes, got ${#NEW}" >&2; exit 1; }
NEW_US=${NEW//./_}; NEW_SL=${NEW//.//}
export LC_ALL=C
# 1. file contents: dotted, JNI (underscore) and path (slash) forms. The slash form
#    must not touch URLs such as github.com/termux/...
grep -rIlZ -e "com\.termux" -e "com_termux" -e "com/termux" --exclude-dir=.git --exclude-dir=fork . \
  | xargs -0 sed -i -e "s/com\.termux/$NEW/g" -e "s/com_termux/$NEW_US/g" -e "s#\(^\|[^.a-zA-Z]\)com/termux#\1$NEW_SL#g"
# 2. things that must keep the upstream name: the external am library and its imports
grep -rIlZ -e "$NEW:termux-am-library" -e "$NEW\.am\." --exclude-dir=.git --exclude-dir=fork . \
  | xargs -0 -r sed -i -e "s/$NEW:termux-am-library/com.termux:termux-am-library/g" -e "s/$NEW\.am\./com.termux.am./g"
# 3. source directories
find . -type d -path "*/com/termux" -not -path "./.git/*" | while read -r d; do mv "$d" "$(dirname "$d")/${NEW#com.}"; done
