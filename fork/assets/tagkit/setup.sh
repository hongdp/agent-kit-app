#!/data/data/com.tagkit/files/usr/bin/bash
# setup.sh STEP: one step of the first-run setup. The app runs the steps in order and
# shows their progress; see lib.sh for the lines it reads. Every step can be run again
# after a failure or an interruption.
#
#   base     finish the bootstrap, then bring every package to a matching version
#   tools    the packages the agents need to work on the phone
#   claude   Claude Code (official linux-arm64 build on Termux's glibc)
#   agy      Antigravity CLI (Google's installer)
#   codex    Codex CLI (official Termux package)
#
# The claude step is install.sh from https://github.com/hongdp/termux-agent-kit; the
# three files in claude/ are that repo's, with the package id replaced.
set -uo pipefail
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$HERE/lib.sh"

case "${1:-}" in
base)
	step "Preparing the package system"
	# A terminal's first login runs the bootstrap's second stage; nothing has logged in yet.
	second=$PREFIX/etc/profile.d/01-termux-bootstrap-second-stage-fallback.sh
	if [ -r "$second" ]; then . "$second" || fail bootstrap; fi
	# The hook that re-points downloaded packages was unpacked with the bootstrap, where
	# an app update does not reach it. Put this version's in place before apt runs.
	install -D -m 0755 "$HERE/repoint-deb.sh" "$PREFIX/libexec/tagkit/repoint-deb" || fail bootstrap
	# Until this version the hook left links inside packages pointing into Termux, which
	# this app cannot read; among them the keys apt checks its package lists with.
	find "$PREFIX" -xdev -type l -lname '/data/data/com.termux/*' -print0 2>/dev/null |
		while IFS= read -r -d '' link; do
			target=$(readlink "$link") && ln -sfn "/data/data/com.tagkit/${target#/data/data/com.termux/}" "$link"
		done
	# Until this version the "am" command was pointed at a Java class that does not
	# exist under this app's id; see repoint-deb.sh.
	if grep -q 'com\.tagkit\.termuxam' "$PREFIX/bin/am" 2>/dev/null; then
		sed -i 's/com\.tagkit\.termuxam/com.termux.termuxam/g' "$PREFIX/bin/am" || fail bootstrap
	fi
	# Finish whatever an interrupted earlier run left half installed.
	dpkg --configure -a || fail apt
	step "Checking for updates"
	$APT_UPDATE || fail update
	# Must come before any install: on a fresh bootstrap a partial upgrade leaves curl
	# without the library version it needs.
	step "Updating the base system"
	$APT full-upgrade || fail apt
	;;

tools)
	step "Installing git, adb and other tools"
	$APT install git android-tools tmux nmap jq curl || fail apt
	;;

claude)
	[ "$(uname -m)" = aarch64 ] || fail arch
	step "Installing the glibc runtime"
	if ! dpkg -s glibc-repo >/dev/null 2>&1; then
		$APT install glibc-repo || fail apt
		$APT_UPDATE || fail update
	fi
	$APT install glibc patchelf curl jq || fail apt
	step "Installing the launcher"
	ROOT=$HOME/.local/share/claude-native
	install -d "$ROOT/shim" || fail claude
	install -m 0755 "$HERE/claude/claude" "$PREFIX/bin/claude" || fail claude
	install -m 0755 "$HERE/claude/claude-termux-update" "$PREFIX/bin/claude-termux-update" || fail claude
	install -m 0755 "$HERE/claude/shim-bash" "$ROOT/shim/bash" || fail claude
	# Prints its own "==>" lines: downloading, patching, active version.
	"$PREFIX/bin/claude-termux-update" "${2:-latest}" || fail claude
	;;

agy)
	step "Downloading Google's installer"
	installer=$TMPDIR/install-agy.sh
	curl -fsSL https://antigravity.google/cli/install.sh -o "$installer" || fail net
	step "Installing Antigravity CLI"
	bash "$installer" </dev/null || fail agy
	rm -f "$installer"
	# The installer puts agy in ~/.local/bin, which is not on the path by default.
	printf '%s\n' 'case ":$PATH:" in *":$HOME/.local/bin:"*) ;; *) export PATH="$HOME/.local/bin:$PATH" ;; esac' \
		> "$PREFIX/etc/profile.d/tagkit-path.sh"
	step "Checking that it starts"
	timeout 60 "$HOME/.local/bin/agy" --version </dev/null || fail agy
	;;

codex)
	case "$(uname -m)" in
		aarch64|x86_64) ;;
		*) fail codex_arch ;;
	esac
	step "Installing Codex CLI"
	reinstall=""
	if dpkg -s codex >/dev/null 2>&1 && [ ! -x "$PREFIX/bin/codex" ]; then
		reinstall="--reinstall"
	fi
	$APT install $reinstall codex ripgrep jq || fail codex
	# The repoint hook repacks the ~360 MB codex .deb uncompressed; drop the cached copy.
	apt-get clean || true
	step "Checking that it starts"
	timeout 60 "$PREFIX/bin/codex" --version </dev/null || fail codex
	;;

*)
	echo "usage: setup.sh base|tools|claude|agy|codex" >&2
	exit 2
	;;
esac
