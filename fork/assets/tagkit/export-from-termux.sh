#!/data/data/com.termux/files/usr/bin/bash
# export-from-termux.sh PORT TOKEN
#
# Run in the original Termux. Streams your home directory, the list of packages you
# installed and a few system settings to the importer that is waiting in Agent Kit on
# this phone (127.0.0.1:PORT). Nothing in Termux is changed or deleted.
#
# Not sent, because the other side rebuilds or re-downloads them: caches, the patched
# Claude Code binary, Gradle's download caches, and the ~/storage links.
set -uo pipefail
PORT=${1:?usage: export-from-termux.sh PORT TOKEN}; TOKEN=${2:?usage: export-from-termux.sh PORT TOKEN}
[ "${PREFIX:-}" = /data/data/com.termux/files/usr ] || { echo "export: run this in Termux" >&2; exit 1; }

stage=$(mktemp -d "$TMPDIR/tagkit-export.XXXXXX"); trap 'rm -rf "$stage"' EXIT
M=$stage/.tagkit-migrate; mkdir -p "$M/prefix-etc"
apt-mark showmanual > "$M/packages.txt" 2>/dev/null
{
	echo "exported=$(date -u +%FT%TZ)"
	echo "android=$(getprop ro.build.version.release 2>/dev/null)"
	echo "claude=$(command -v claude >/dev/null 2>&1 && echo yes || echo no)"
} > "$M/info.txt"
[ -d "$PREFIX/etc/ssh" ] && cp -a "$PREFIX/etc/ssh" "$M/prefix-etc/ssh"

EXCLUDES=(./.cache ./storage ./.local/share/claude-native ./.gradle/caches ./.gradle/daemon
	./.gradle/wrapper/dists ./.gradle/native ./.npm/_cacache)
args=(); for e in "${EXCLUDES[@]}"; do args+=("--exclude=$e"); done

exec 3<>"/dev/tcp/127.0.0.1/$PORT" || { echo "export: nothing is listening on port $PORT. Start the import in Agent Kit first." >&2; exit 1; }
printf '%s\n' "$TOKEN" >&3
echo "export: sending $(du -sh "$HOME" 2>/dev/null | cut -f1) (before exclusions) ..."
tar -cf - --warning=no-file-changed --warning=no-file-removed -C "$stage" .tagkit-migrate -C "$HOME" "${args[@]}" . >&3
rc=$?
exec 3>&-
# tar exits 1 when a file changed while it was being read, which is normal on a live system
[ $rc -le 1 ] || { echo "export: tar failed with status $rc" >&2; exit $rc; }
echo "export: done"
