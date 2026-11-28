#!/data/data/com.tagkit/files/usr/bin/bash
# Sign in to Codex CLI through its app-server, which starts the same localhost OAuth
# callback server as "codex login" but with open_browser=false. On Android, "codex login"
# calls webbrowser::open() and panics because ndk-context is not initialized in a CLI.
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
exec {app_out}<&"${APP[0]}" {app_in}>&"${APP[1]}"
trap 'exec {app_in}>&- {app_out}<&- 2>/dev/null || true; kill "$app_pid" 2>/dev/null || true' EXIT INT TERM HUP

send() {
	printf '%s\n' "$1" >&"$app_in"
}

send '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"agent-kit","version":"1"}}}'

initialized=0
login_id=""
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
		send '{"jsonrpc":"2.0","id":2,"method":"account/login/start","params":{"type":"chatgpt"}}'
		continue
	fi

	if [ "$id" = "2" ]; then
		err=$(jq -r '.error.message // empty' <<<"$line" 2>/dev/null)
		if [ -n "$err" ]; then
			echo "$err" >&2
			exit 1
		fi
		auth_url=$(jq -r '.result.authUrl // empty' <<<"$line" 2>/dev/null)
		login_id=$(jq -r '.result.loginId // empty' <<<"$line" 2>/dev/null)
		if [ -z "$auth_url" ]; then
			echo "Codex did not return a sign-in address." >&2
			exit 1
		fi
		echo "Open this page in your browser to sign in:"
		echo "$auth_url"
		continue
	fi

	method=$(jq -r '.method // empty' <<<"$line" 2>/dev/null) || continue
	if [ "$method" = "account/login/completed" ]; then
		got_id=$(jq -r '.params.loginId // empty' <<<"$line" 2>/dev/null)
		if [ -n "$login_id" ] && [ -n "$got_id" ] && [ "$got_id" != "$login_id" ]; then
			continue
		fi
		if [ "$(jq -r '.params.success // false' <<<"$line" 2>/dev/null)" = "true" ]; then
			echo "Successfully logged in"
			exit 0
		fi
		err=$(jq -r '.params.error // "Sign-in did not finish."' <<<"$line" 2>/dev/null)
		echo "$err" >&2
		exit 1
	fi
done

echo "Codex exited before sign-in finished." >&2
exit 1
