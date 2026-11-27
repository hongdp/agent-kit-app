#!/data/data/com.tagkit/files/usr/bin/bash
# repoint-deb: rewrite the upstream Termux package id (com.termux) to this app's id
# (com.tagkit) inside every .deb before dpkg unpacks it.
#
# Official Termux packages record absolute paths under /data/data/com.termux/files/usr
# and compile that prefix into binaries. Both ids are 10 bytes, so the replacement
# keeps every file the same size and ELF binaries stay valid.
#
# apt runs this through DPkg::Pre-Install-Pkgs: archive paths arrive on stdin, one per
# line, after apt has verified them and before dpkg runs.
# The technique comes from hacksynth/termagent (GPL-3.0); this script is a rewrite.
set -u
PREFIX=/data/data/com.tagkit/files/usr
FROM='com\.termux'; TO='com.tagkit'; FROM_DIR='com.termux'
export PATH="$PREFIX/bin:$PATH" LC_ALL=C
command -v dpkg-deb >/dev/null 2>&1 || exit 0
status=0
while IFS= read -r deb; do
	case "$deb" in *.deb) ;; *) continue ;; esac
	[ -f "$deb" ] || continue
	work=$(mktemp -d "$PREFIX/tmp/.repoint.XXXXXX") || { status=1; continue; }
	if ! dpkg-deb -R "$deb" "$work/x" 2>/dev/null; then
		echo "repoint-deb: cannot unpack $deb" >&2; rm -rf "$work"; status=1; continue
	fi
	[ -d "$work/x/data/data/$FROM_DIR" ] && mv "$work/x/data/data/$FROM_DIR" "$work/x/data/data/$TO"
	grep -rlaZ "$FROM" "$work/x" 2>/dev/null | xargs -0 -r sed -i "s/$FROM/$TO/g"
	for s in preinst postinst prerm postrm config; do [ -f "$work/x/DEBIAN/$s" ] && chmod 0755 "$work/x/DEBIAN/$s"; done
	for f in control md5sums conffiles triggers shlibs symbols; do [ -f "$work/x/DEBIAN/$f" ] && chmod 0644 "$work/x/DEBIAN/$f"; done
	# -Znone: no recompression, the archive is unpacked again right away.
	# --nocheck: some upstream packages (glibc, openssl-glibc) ship a conffiles list
	# that the build-time check rejects although dpkg installs them fine.
	if dpkg-deb --nocheck -Znone -b "$work/x" "$deb.repointed" >/dev/null 2>&1; then
		mv -f "$deb.repointed" "$deb"
	else
		echo "repoint-deb: cannot repack $deb" >&2; rm -f "$deb.repointed"; status=1
	fi
	rm -rf "$work"
done
exit $status
