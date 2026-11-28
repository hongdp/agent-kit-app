# lib.sh: sourced by the scripts the app runs outside a terminal (setup.sh, import.sh).
#
# The app starts them with the same environment a terminal session gets, minus what the
# login script adds. This file adds that part, and the two kinds of line the app reads
# from their output:
#
#   ==> text         what the step is doing now (shown under the step's title)
#   @@error CODE     why the step failed (the app has a sentence for each code)
#
# Everything else goes to the log the user can open.

PREFIX=${PREFIX:-/data/data/com.tagkit/files/usr}
HOME=${HOME:-/data/data/com.tagkit/files/home}
TMPDIR=${TMPDIR:-$PREFIX/tmp}
export PREFIX HOME TMPDIR LC_ALL=C DEBIAN_FRONTEND=noninteractive
mkdir -p "$HOME" "$TMPDIR"

# termux-exec, as $PREFIX/bin/login sets it up
if [ -z "${LD_PRELOAD:-}" ] && [ -f "$PREFIX/lib/libtermux-exec-ld-preload.so" ]; then
	export LD_PRELOAD="$PREFIX/lib/libtermux-exec-ld-preload.so"
	"$PREFIX/bin/sh" -c "coreutils --coreutils-prog=true" >/dev/null 2>&1 || unset LD_PRELOAD
fi

# Keep the settings files already on the phone when a package brings its own version,
# wait for another apt instead of failing, and treat an unreachable server as an error.
APT="apt-get -y -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold -o DPkg::Lock::Timeout=120"
APT_UPDATE="apt-get update -o APT::Update::Error-Mode=any -o DPkg::Lock::Timeout=120"

step() { echo "==> $*"; }
fail() { echo "@@error $1"; exit 1; }
