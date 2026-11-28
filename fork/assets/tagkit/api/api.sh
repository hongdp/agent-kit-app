# api.sh: sourced by the commands in bin/. They are Agent Kit's own versions of the
# Termux:API commands that agents use; the app answers them itself, so no second app
# has to be installed.
#
# A command asks the app with a broadcast and reads the answer from a pipe it made:
#
#   kit_api METHOD [--es NAME VALUE ...]     text for the app, if any, is in $KIT_API_IN
#
# The first line of the answer is "ok" or "error MESSAGE"; the rest is the result.

kit_api() {
	local method=$1; shift
	local dir status line answer am
	dir=$(mktemp -d "${TMPDIR:-/data/data/com.tagkit/files/usr/tmp}/kit-api.XXXXXX") || return 1
	mkfifo "$dir/out" || { rm -rf "$dir"; return 1; }
	if [ -n "${KIT_API_IN:-}" ]; then
		printf '%s' "$KIT_API_IN" > "$dir/in"
		set -- --es in "$dir/in" "$@"
	fi
	# Start reading before asking: the app writes its answer while the request is still
	# being delivered, and would wait for a reader that only came afterwards. If nothing
	# comes at all, do not wait for ever.
	exec {answer}< <(timeout "${KIT_API_TIMEOUT:-10}" cat "$dir/out")
	# termux-am asks through a socket inside the app. Plain "am" starts a Java program
	# for every call, and is the fallback where termux-am is missing.
	am=termux-am; command -v termux-am >/dev/null 2>&1 || am=am
	if ! $am broadcast --user 0 -n com.tagkit/.kit.ApiReceiver -a com.tagkit.kit.API \
		--es method "$method" --es out "$dir/out" "$@" >/dev/null 2>&1; then
		exec {answer}<&-
		rm -rf "$dir"
		echo "${0##*/}: could not reach Agent Kit" >&2
		return 1
	fi
	status=0
	if IFS= read -r line <&"$answer"; then
		case $line in
			ok) cat <&"$answer" ;;
			error*) echo "${0##*/}: ${line#error }" >&2; status=1 ;;
			*) echo "${0##*/}: unexpected answer from Agent Kit" >&2; status=1 ;;
		esac
	else
		echo "${0##*/}: Agent Kit did not answer" >&2; status=1
	fi
	exec {answer}<&-
	rm -rf "$dir"
	return $status
}
