#!/data/data/com.tagkit/files/usr/bin/bash
# import.sh: run in an Agent Kit session. Receives the stream from
# export-from-termux.sh, unpacks it into this app's home, then makes it work here:
#
#   1. links and settings that contain the old app's paths are pointed at this app
#   2. Claude Code's per-folder history and memory are renamed to the new paths
#   3. the packages you had installed are installed again
#   4. Claude Code is reinstalled if you had it
#
# Project folders (everything in home that does not start with a dot, except ~/bin) are
# copied byte for byte and never edited.
#
# Env: PORT and TOKEN (generated if unset), SKIP_PACKAGES=1 to skip step 3.
set -uo pipefail
OLD=com.termux; NEW=com.tagkit
OLD_D=${OLD//./-}; NEW_D=${NEW//./-}
[ "${PREFIX:-}" = /data/data/$NEW/files/usr ] || { echo "import: run this in Agent Kit" >&2; exit 1; }
PORT=${PORT:-$((20000 + RANDOM % 20000))}
TOKEN=${TOKEN:-$(head -c 12 /dev/urandom | od -An -tx1 | tr -d ' \n')}
LOG=$HOME/.tagkit-import.log
say() { echo "import: $*" | tee -a "$LOG"; }
export LC_ALL=C DEBIAN_FRONTEND=noninteractive
APT="apt-get -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold"

command -v nc >/dev/null 2>&1 || { apt-get update >/dev/null 2>&1; $APT install netcat-openbsd >/dev/null 2>&1; }
command -v nc >/dev/null 2>&1 || { say "cannot install netcat-openbsd"; exit 1; }

say "waiting. In Termux run:  bash export-from-termux.sh $PORT $TOKEN"
nc -l 127.0.0.1 "$PORT" | {
	IFS= read -r tok
	[ "$tok" = "$TOKEN" ] || { echo "import: wrong token, refusing the stream" >&2; exit 1; }
	tar -xpf - -C "$HOME" --no-same-owner
}
rc=${PIPESTATUS[1]}
M=$HOME/.tagkit-migrate
[ "$rc" -eq 0 ] && [ -f "$M/info.txt" ] || { say "transfer failed (status $rc)"; exit 1; }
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
	apt-get update >>"$LOG" 2>&1; $APT full-upgrade >>"$LOG" 2>&1
	repos=$(grep -E -- '-repo$' "$M/packages.txt" | tr '\n' ' ')
	[ -n "$repos" ] && { $APT install $repos >>"$LOG" 2>&1; apt-get update >>"$LOG" 2>&1; }
	want=$(comm -23 <(sort -u "$M/packages.txt") <(dpkg-query -W -f='${Package}\n' 2>/dev/null | sort -u))
	total=$(echo "$want" | grep -c . || true)
	say "installing $total packages ..."
	if [ "$total" -gt 0 ] && ! $APT install $want >>"$LOG" 2>&1; then
		failed=""
		for p in $want; do $APT install "$p" >>"$LOG" 2>&1 || failed="$failed $p"; done
		[ -n "$failed" ] && say "could not install:$failed"
	fi
fi

# 4. Claude Code: the patched binary is tied to the old paths, so install it again
if grep -q '^claude=yes' "$M/info.txt" && [ ! -e "$HOME/.local/share/claude-native/current" ]; then
	say "reinstalling Claude Code ..."
	K=$PREFIX/tmp/termux-agent-kit; rm -rf "$K"
	if git clone -q --depth 1 https://github.com/hongdp/termux-agent-kit.git "$K" >>"$LOG" 2>&1; then
		sed -i "s/${OLD//./\\.}/$NEW/g" "$K/install.sh" "$K/claude" "$K/claude-termux-update" "$K/shim-bash"
		(cd "$K" && bash install.sh) >>"$LOG" 2>&1 && say "Claude Code installed" || say "Claude Code install failed, see $LOG"
	else
		say "could not download the Claude Code installer"
	fi
fi

rm -rf "$M"
say "finished. Shared storage (~/storage) is not carried over: run termux-setup-storage here if you use it."
