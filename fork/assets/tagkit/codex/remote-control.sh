#!/data/data/com.tagkit/files/usr/bin/bash
# Keeps Codex CLI reachable via remote control through "codex app-server --stdio".
# On Android, "codex remote-control --no-daemon" creates a Unix socket under /tmp,
# which is owned by shell (uid 2000) and rejected by Codex's socket-parent check.
# Running app-server over stdio avoids any Unix socket and keeps the relay in the foreground.
#
# Reading "pair [N]" on standard input requests a manual pairing code from the running
# app-server and prints "Pairing code (#N): XXXX-XXXX" (or "Pairing error (#N): ...").
set -uo pipefail

PREFIX=${PREFIX:-/data/data/com.tagkit/files/usr}
CODEX=${CODEX:-$PREFIX/bin/codex}

if [ ! -x "$CODEX" ]; then
	echo "codex is not installed." >&2
	exit 1
fi
if ! command -v jq >/dev/null 2>&1; then
	echo "jq is not installed." >&2
	exit 1
fi

coproc APP { exec "$CODEX" app-server --stdio; }
app_pid=$APP_PID
exec {app_out}<&"${APP[0]}" {app_in}>&"${APP[1]}" {orig_in}<&0
stdin_pid=""

cleanup() {
	[ -n "$stdin_pid" ] && kill "$stdin_pid" 2>/dev/null || true
	exec {app_in}>&- {app_out}<&- {orig_in}<&- 2>/dev/null || true
	kill "$app_pid" 2>/dev/null || true
}
trap cleanup EXIT INT TERM HUP

start_stdin_reader() {
	# Forward "pair [N]" lines from AgentService (or a terminal user) to app-server.
	# Read from orig_in because background subshells in non-interactive bash default
	# fd 0 to /dev/null; redirect stdout/stderr so pipes are never held open.
	(
		auto_seq=0
		while IFS= read -r cmd <&"$orig_in"; do
			cmd=${cmd//$'\r'/}
			case "$cmd" in
				pair|"pair "*)
					seq=${cmd#pair}
					seq=${seq// /}
					case "$seq" in
						''|*[!0-9]*)
							auto_seq=$((auto_seq + 1))
							seq=$auto_seq
							;;
					esac
					req_id=$((100 + seq))
					printf '{"jsonrpc":"2.0","id":%d,"method":"remoteControl/pairing/start","params":{"manualCode":true}}\n' "$req_id" >&"$app_in" || break
					;;
			esac
		done
	) >/dev/null 2>&1 &
	stdin_pid=$!
}

send() {
	printf '%s\n' "$1" >&"$app_in"
}

echo "Starting Codex remote control..."
send '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"agent-kit","version":"1"},"capabilities":{"experimentalApi":true}}}'

initialized=0
enabled=0
last_status=""
while IFS= read -r line <&"$app_out"; do
	[ -n "$line" ] || continue
	id=$(jq -r 'if .id == null then "" else (.id | tostring) end' <<<"$line" 2>/dev/null) || continue

	if [ "$id" = "1" ] && [ "$initialized" -eq 0 ]; then
		err=$(jq -r '.error.message // empty' <<<"$line" 2>/dev/null)
		if [ -n "$err" ]; then
			echo "$err" >&2
			exit 1
		fi
		initialized=1
		send '{"jsonrpc":"2.0","method":"initialized","params":{}}'
		send '{"jsonrpc":"2.0","id":2,"method":"remoteControl/enable","params":{"ephemeral":true}}'
		continue
	fi

	if [ "$id" = "2" ]; then
		err=$(jq -r '.error.message // empty' <<<"$line" 2>/dev/null)
		if [ -n "$err" ]; then
			echo "$err" >&2
			exit 1
		fi
		enabled=1
		start_stdin_reader
		status=$(jq -r '.result.status // empty' <<<"$line" 2>/dev/null)
		name=$(jq -r '.result.serverName // "this phone"' <<<"$line" 2>/dev/null)
		if [ "$status" = "connected" ] && [ "$last_status" != "connected" ]; then
			echo "Connected for remote control as $name."
			last_status="connected"
		elif [ "$status" = "connecting" ] && [ "$last_status" != "connecting" ]; then
			echo "Connecting remote control as $name..."
			last_status="connecting"
		elif [ "$status" = "errored" ]; then
			echo "Remote control connection errored on $name." >&2
			exit 1
		elif [ "$status" = "disabled" ]; then
			echo "Remote control is disabled on $name." >&2
			exit 1
		fi
		continue
	fi

	case "$id" in
		''|*[!0-9]*) ;;
		*)
			if [ "$id" -gt 100 ]; then
				seq=$((id - 100))
				err=$(jq -r '.error.message // empty' <<<"$line" 2>/dev/null)
				if [ -n "$err" ]; then
					echo "Pairing error (#$seq): $err"
				else
					code=$(jq -r '.result.manualPairingCode // empty' <<<"$line" 2>/dev/null)
					if [ -n "$code" ]; then
						echo "Pairing code (#$seq): $code"
					else
						echo "Pairing error (#$seq): Codex did not return a pairing code."
					fi
				fi
				continue
			fi
			;;
	esac

	method=$(jq -r '.method // empty' <<<"$line" 2>/dev/null) || continue
	if [ "$method" = "remoteControl/status/changed" ] && [ "$enabled" -eq 1 ]; then
		status=$(jq -r '.params.status // empty' <<<"$line" 2>/dev/null)
		name=$(jq -r '.params.serverName // "this phone"' <<<"$line" 2>/dev/null)
		if [ "$status" != "$last_status" ]; then
			case "$status" in
				connected) echo "Connected for remote control as $name." ;;
				connecting) echo "Connecting remote control as $name..." ;;
				errored) echo "Remote control connection errored on $name." >&2 ;;
				disabled) echo "Remote control was disabled." >&2; exit 1 ;;
			esac
			last_status="$status"
		fi
	fi
done

echo "Codex remote control exited." >&2
exit 1
