# Changes

What each release of Agent Kit adds on top of Termux. The newest is first. The release
workflow takes the notes of a release from the section named after its version.

## 0.1.2

- Antigravity CLI now runs via persistent `agy remote-control serve` instead of
  interactive `agy --remote-control`, reusing one `installation_uuid` and
  `cliRemoteControlHostname` (initialized to the phone's model when unset) across
  restarts instead of leaving offline duplicate connections or empty "Untitled
  Conversation" entries behind.
- Agent stops and restarts send `SIGTERM` first (waiting up to 3 s) before falling back
  to `SIGKILL`, so remote tunnels and lock files shut down cleanly.
- Auto-recover adb and Antigravity remote control after Wi-Fi or network switches:
  drops stale offline adb entries, reconnects over NsdManager, wakes backed-off agents,
  and restarts Antigravity when its WebChannel stalls.

## 0.1.1

- Antigravity CLI no longer leaves a `dbus-daemon` process behind each time it is
  started: the app ends it when that run of Antigravity has ended.

## 0.1.0

- First screen in place of the terminal: a card for each agent (Claude Code,
  Antigravity CLI, Codex CLI) with Install / Uninstall, Sign in / Sign out, Remote on /
  Remote off, and a button to the Claude or ChatGPT app or the agent's web page. The
  terminal is one button away.
- Installing an agent from the screen, with progress, a readable reason when a step
  fails, and "Try again".
- "Import from Termux": bring files, sign-ins and packages over with one pasted command.
- Signing in without a terminal: the sign-in page opens in the browser.
- "Agents can operate this phone": the app connects adb to the phone itself, follows
  the port of wireless debugging as it changes, and walks through pairing the first
  time, with the pairing code typed into a notification.
- Remote control that stays on: a service keeps `claude remote-control`,
  `agy --remote-control`, or Codex remote control running, starts it again when it ends,
  and comes back after a restart.
- `termux-clipboard-set`, `termux-clipboard-get`, `termux-notification` and
  `termux-battery-status` answered by the app itself; no Termux:API app is needed.
- Installs next to Termux and uses Termux's packages.
