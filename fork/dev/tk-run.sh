#!/data/data/com.termux/files/usr/bin/bash
# tk-run.sh: run a shell script (from stdin or as arguments) inside the com.tagkit app's
# environment through adb run-as. Only works with debuggable builds. For testing.
P=/data/data/com.tagkit/files
if [ $# -gt 0 ]; then printf '%s\n' "$*"; else cat; fi | adb shell run-as com.tagkit /system/bin/env -i \
	HOME=$P/home PREFIX=$P/usr PATH=$P/usr/bin TMPDIR=$P/usr/tmp LANG=en_US.UTF-8 TERM=xterm-256color \
	LD_PRELOAD=$P/usr/lib/libtermux-exec-ld-preload.so ANDROID_DATA=/data ANDROID_ROOT=/system \
	TERMUX_VERSION=0.118.0 TERMUX__PREFIX=$P/usr TERMUX_APP__PACKAGE_NAME=com.tagkit DEBIAN_FRONTEND=noninteractive \
	$P/usr/bin/bash -l
