#!/data/data/com.tagkit/files/usr/bin/bash
# import.sh: the receiving half of the move from Termux. Takes what
# export-from-termux.sh sends, unpacked into this app's home, and makes it work here:
#
#   1. links and settings that contain the old app's paths are pointed at this app
#   2. Claude Code's per-folder history and memory are renamed to the new paths
#   3. the packages you had installed are installed again
#   4. Claude Code is reinstalled if you had it
#
# Project folders (everything in home that does not start with a dot, except ~/bin) are
# copied byte for byte and never edited.
#
# The app's setup screen receives and unpacks the stream itself and then runs
# "import.sh --finish". Without --finish this script also does the receiving, for use in
# a terminal: it prints the command to run in Termux and waits.
#
# Env: PORT and TOKEN (generated if unset), SKIP_PACKAGES=1 to skip step 3.
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/lib.sh"
OLD=com.termux; NEW=com.tagkit
OLD_D=${OLD//./-}; NEW_D=${NEW//./-}
[ "${PREFIX:-}" = /data/data/$NEW/files/usr ] || { echo "import: run this in Agent Kit" >&2; exit 1; }
LOG=$HOME/.tagkit-import.log
say() { step "$*"; echo "import: $*" >> "$LOG"; }
M=$HOME/.tagkit-migrate

if [ "${1:-}" != --finish ]; then
	PORT=${PORT:-$((20000 + RANDOM % 20000))}
	TOKEN=${TOKEN:-$(head -c 12 /dev/urandom | od -An -tx1 | tr -d ' \n')}
	command -v nc >/dev/null 2>&1 || { $APT_UPDATE >/dev/null 2>&1; $APT install netcat-openbsd >/dev/null 2>&1; }
	command -v nc >/dev/null 2>&1 || { say "cannot install netcat-openbsd"; exit 1; }

	say "waiting. In Termux run:  bash export-from-termux.sh $PORT $TOKEN"
	nc -l 127.0.0.1 "$PORT" | {
		IFS= read -r tok
		[ "$tok" = "$TOKEN" ] || { echo "import: wrong token, refusing the stream" >&2; exit 1; }
		tar -xpf - -C "$HOME" --no-same-owner
	}
	rc=${PIPESTATUS[1]}
	[ "$rc" -eq 0 ] || { say "transfer failed (status $rc)"; fail transfer; }
fi
[ -f "$M/info.txt" ] || { say "nothing was received from Termux"; fail transfer; }
say "received: $(du -sh "$HOME" 2>/dev/null | cut -f1) in home"

# 1. links that point into the old app
n=0
while IFS= read -r -d '' l; do
	t=$(readlink "$l"); ln -sfn "${t//\/data\/data\/$OLD\//\/data\/data\/$NEW\/}" "$l"; n=$((n + 1))
done < <(find "$HOME" -xdev -type l -lname "*/data/data/$OLD/*" -print0 2>/dev/null)
say "relinked $n symlinks"

# 2. settings: dot entries in home and ~/bin. Only path forms are replaced, so a note
#    that merely mentions the old app by name stays as written. Both ids are 10 bytes.
targets=(); for p in "$HOME"/.[!.]* "$HOME/bin"; do [ -e "$p" ] && [ "$p" != "$M" ] && targets+=("$p"); done
list=$(mktemp "$PREFIX/tmp/.import-list.XXXXXX")
grep -rlaZ --exclude-dir=.git -e "/data/data/$OLD\b" -e "-data-data-$OLD_D-" "${targets[@]}" > "$list" 2>/dev/null
xargs -0 -r sed -i -e "s#/data/data/$OLD\b#/data/data/$NEW#g" -e "s#-data-data-$OLD_D-#-data-data-$NEW_D-#g" < "$list"
n=$(tr -cd '\0' < "$list" | wc -c); rm -f "$list"
say "updated paths in $n settings files"
if [ -d "$HOME/.claude/projects" ]; then
	for d in "$HOME/.claude/projects"/-data-data-$OLD_D-*; do
		[ -d "$d" ] && mv "$d" "${d/-data-data-$OLD_D-/-data-data-$NEW_D-}"
	done
fi
left=$(grep -rla --exclude-dir=.git "/data/data/$OLD\b" "$HOME" --exclude-dir=.tagkit-migrate 2>/dev/null | wc -l)
say "$left files in project folders still mention the old paths (left untouched on purpose)"

# system settings carried over
if [ -d "$M/prefix-etc/ssh" ]; then
	mkdir -p "$PREFIX/etc/ssh" && cp -a "$M/prefix-etc/ssh/." "$PREFIX/etc/ssh/"
	grep -rlaZ "/data/data/$OLD\b" "$PREFIX/etc/ssh" 2>/dev/null | xargs -0 -r sed -i "s#/data/data/$OLD\b#/data/data/$NEW#g"
	say "restored ssh host keys and sshd settings"
fi

# 3. packages
if [ "${SKIP_PACKAGES:-0}" != 1 ] && [ -s "$M/packages.txt" ]; then
	say "upgrading the base system ..."
	$APT_UPDATE || fail update
	$APT full-upgrade || fail apt
	repos=$(grep -E -- '-repo$' "$M/packages.txt" | tr '\n' ' ')
	[ -n "$repos" ] && { $APT install $repos; $APT_UPDATE; }
	want=$(comm -23 <(sort -u "$M/packages.txt") <(dpkg-query -W -f='${Package}\n' 2>/dev/null | sort -u))
	total=$(echo "$want" | grep -c . || true)
	say "installing $total packages ..."
	if [ "$total" -gt 0 ] && ! $APT install $want; then
		failed=""
		for p in $want; do $APT install "$p" || failed="$failed $p"; done
		[ -n "$failed" ] && say "could not install:$failed"
	fi
fi

# 4. Claude Code: the patched binary is tied to the old paths, so install it again.
#    setup.sh reports its own failure; the copied data stays for the retry.
if grep -q '^claude=yes' "$M/info.txt" && [ ! -e "$HOME/.local/share/claude-native/current" ]; then
	say "reinstalling Claude Code ..."
	bash "$HERE/setup.sh" claude || exit 1
fi

rm -rf "$M"
say "finished. Shared storage (~/storage) is not carried over: run termux-setup-storage here if you use it."
