<div align="center">

# Agent Kit

**Run AI coding agents natively on your Android phone and let them operate it — without using a terminal.**

Claude Code, Antigravity CLI, and Codex CLI in one standalone Android app. No root, no proot, no VM.

[![Release](https://img.shields.io/github/v/release/hongdp/agent-kit-app?label=release)](https://github.com/hongdp/agent-kit-app/releases/latest)
[![Build](https://github.com/hongdp/agent-kit-app/actions/workflows/build.yml/badge.svg)](https://github.com/hongdp/agent-kit-app/actions/workflows/build.yml)
[![License: GPL-3.0-only](https://img.shields.io/badge/License-GPL--3.0--only-blue.svg)](LICENSE.md)
![Platform: Android](https://img.shields.io/badge/platform-Android%207%2B-3DDC84)

</div>

---

Agent Kit packages what otherwise takes Termux, Termux:API, manual package setup, wireless `adb` pairing, and terminal sessions into a single Android app with buttons for everything. The full terminal is still one tap away whenever you want it.

It installs side-by-side with official Termux under package ID `com.tagkit`, leaves any existing Termux installation untouched, and can import your existing Termux files, packages, and sign-ins in one step.

## Screenshots

<p align="center">
  <img src="fork/media/home-top.png" alt="Agent Kit home screen showing Claude Code, Antigravity CLI, and Codex CLI cards with remote control running" width="44%" />
  &nbsp;&nbsp;
  <img src="fork/media/home-bottom.png" alt="Agent Kit phone control (adb) card, remote control note, battery optimization status, Import from Termux, and Open terminal" width="44%" />
</p>

## Supported agents

| Agent | Installation | Sign-in | Remote control & client |
| --- | --- | --- | --- |
| **Claude Code** | Official `linux-arm64` binary on Termux glibc (`arm64-v8a`) | Browser OAuth / code paste | `claude remote-control` (`--permission-mode auto`) → Claude app or `claude.ai/code` |
| **Antigravity CLI (`agy`)** | Google's official installer | Browser OAuth / code paste | `agy --remote-control` → Antigravity web page |
| **Codex CLI** | Official native Android package from Termux (`arm64-v8a` / `x86_64`) | Browser OAuth via `app-server` | `codex app-server` remote control + **Pair device** code → ChatGPT app or `chatgpt.com/codex` |

## Features

- **One-screen agent management.** Each agent has a card with **Install / Uninstall**, **Sign in / Sign out**, **Remote on / Remote off**, and a shortcut to its client app or web page. Uninstalling removes only the binary; settings, history, and sign-ins stay intact.
- **No-terminal sign-in.** Opens the agent's authorization page in your browser while keeping the background callback session alive, and handles pasting codes when needed.
- **Phone control over wireless debugging (`adb`).** Walks through Developer options and pairing with a notification code input (no typing ports), discovers changing wireless-debugging ports automatically via Android `NsdManager`, and provides a master **Turn on / Turn off** switch on the home screen.
- **Persistent remote control service.** Keeps selected agents running in `~/projects/phone` (pre-populated with `AGENTS.md`, `CLAUDE.md`, and `act.sh`), restarts them with backoff if they exit, holds wake/Wi-Fi locks so the phone answers with the screen off, and resumes automatically after app updates or reboots.
- **Built-in Termux:API commands.** `termux-clipboard-set`, `termux-clipboard-get`, `termux-notification`, `termux-notification-remove`, `termux-battery-status`, and wake-lock commands are handled directly by Agent Kit — no separate Termux:API app required.
- **Import from Termux.** Stream your home directory, sign-ins, and package list from an existing Termux installation into Agent Kit over loopback with one pasted command. Nothing in Termux is modified.
- **In-app update check.** Checks GitHub Releases once a day and notifies you when a newer version is available.

## Download & Quick Start

1. **Install the APK** from the [latest GitHub Release](https://github.com/hongdp/agent-kit-app/releases/latest).
   - Pick `arm64-v8a` for modern 64-bit ARM phones (smaller download), or `universal` for any supported architecture.
   - Distributed via GitHub Releases (not Google Play), because `targetSdk` must stay 28 so binaries in app storage can execute.
2. **Install & sign in to an agent.** Open Agent Kit, wait a few seconds for the base system to unpack, then tap **Install** and **Sign in** on Claude Code, Antigravity CLI, or Codex CLI.
   - Already set up in Termux? Tap **Import from Termux** instead.
3. **Connect `adb` to this phone.** On the **Control of this phone (adb)** card, tap **Set up**, enable Wireless debugging in Developer options, tap *Pair device with pairing code*, and enter the 6-digit code in the notification.
4. **Turn on Remote control.** Tap **Remote on** on your agent's card, allow the battery optimization exemption so Android doesn't kill the background service, and open the agent from its client:
   - **Claude Code:** tap **Open Claude app** (under *Code*) or visit `claude.ai/code`.
   - **Antigravity CLI:** tap **Open web page**.
   - **Codex CLI:** tap **Pair device** to generate an 8-character pairing code, tap **Copy**, then tap **Open ChatGPT app** (or visit `chatgpt.com/codex`) and enter the code under *Codex → Remote → Add device*.

> **Compatibility note:** So far Agent Kit has been tested primarily on a Pixel 10 Pro Fold (Android 17). On Android 12+, if background agents are killed unexpectedly, disable child/phantom process restrictions in Developer options (*Disable child process restrictions*) and allow unrestricted battery usage for Agent Kit.

## Safety

Granting an AI agent `adb` access lets it tap, type, and read the screen across apps.

- You can disable phone control at any time with **Turn off** on the **Control of this phone (adb)** card (drops the connection and stops the app's `adb` server).
- The bundled `~/projects/phone/AGENTS.md` instructs agents to stop before spending money or sending messages to others, leave system settings unchanged unless asked, and never attempt to get past the lock screen.
- Claude Code remote sessions default to `--permission-mode auto`.

## Building from Source

Requires JDK 21 and the Android SDK + NDK.

```sh
./gradlew --no-daemon assembleDebug
./gradlew --no-daemon :app:testDebugUnitTest --tests 'com.tagkit.kit.*'
```

See the documentation in `fork/` for architecture details, verification notes, and release instructions:

- [fork/README.md](fork/README.md) — how the `com.tagkit` rename, repoint hook, setup service, sign-in, adb pairing, remote control, built-in API, and releases work
- [fork/PLAN.md](fork/PLAN.md) — design decisions and roadmap
- [fork/CHANGELOG.md](fork/CHANGELOG.md) — release history

## Related & Credits

- **Terminal-only guide & scripts:** [termux-agent-kit](https://github.com/hongdp/termux-agent-kit) (by the same author)
- **Upstream base:** Modified from [Termux](https://github.com/termux/termux-app). Agent Kit is an independent fork and is not affiliated with or supported by the Termux project.
- Package-ID byte-repointing technique inspired by [hacksynth/termagent](https://github.com/hacksynth/termagent).

## License

Licensed under **GPL-3.0-only**, same as Termux. See [LICENSE.md](LICENSE.md).
