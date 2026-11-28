# Plan and decisions

For anyone picking this up in a new session, on any machine. Read
[README.md](README.md) in this folder first for how the fork works and what has been
verified; this file says what we are building, what has been decided, and what is next.

## Goal

One Android app, distributed through GitHub releases, that lets someone run AI coding
agents on their phone and have them operate the phone, **without ever using a
terminal**. The terminal stays in the app for people who want it.

The app bundles what today takes two apps and a page of commands: Termux, Termux:API,
the agents, adb to the phone itself, and remote control.

## Decisions (made by the owner; do not reopen without asking)

| Topic | Decision |
| --- | --- |
| Repository | `hongdp/agent-kit-app`, GPL-3.0-only (it is a modified Termux). Public since 2026-11-27. |
| Package id | `com.tagkit`. Final. It must stay 10 bytes; see README.md. |
| App name | Agent Kit |
| Chat | No chat UI in the app. The user talks to the agent through remote control from the Claude app (and the Antigravity web page for `agy`). |
| Distribution | GitHub releases. Not Google Play: `targetSdk` must stay 28 so that programs in app storage can run. |
| Where to build | The home server (fast). If it is unavailable, push to `main` and use the APK from the Build workflow. |
| Coexistence | The app must install next to the official Termux and leave it untouched. |
| Migration | Data must move from Termux into this app with no manual fixing afterwards. |

The release signing key was made on 2026-11-28: the owner holds the keystore, and the
repository has it as secrets for the release workflow. The first version is 0.1.0.

## Where things stand

Done and tested on a Pixel 10 Pro Fold (Android 17):

- The renamed app builds, installs next to Termux and completes its bootstrap.
- Official Termux packages install through the repoint hook, including the glibc repo.
- Claude Code, Antigravity CLI, and Codex CLI run inside the app.
- Data migration from Termux (`fork/migrate/`), tested with a real 2 GB home directory.
- CI builds the debug APK on every push to `main`.

Built and tested except for two points (2026-11-27): the first-run wizard, step 1
below. README.md, "The setup screen", says how it works and exactly what has been
checked on the phone. In short: installing both agents on a wiped install works from
the first screen to "All set"; so do the failure, retry and interrupted paths. An
import through the screen was started but not run to the end, and one fix to the log
view has not been looked at on the phone. For the wipe, the test install was backed up
and restored afterwards; README.md has the commands.

Built, partly tested (2026-11-27): sign-in from the first screen, step 2. README.md,
"Signing in", has how it works and what was checked.

Built and tested on the phone except for a pairing (2026-11-27): connecting adb,
step 3. README.md, "Connecting adb to the phone".

Built and tested on the phone except for a restart of the phone (2026-11-27): the
agent service, step 4. README.md, "Remote control".

Built and tested on the phone (2026-11-27): the first part of step 5, the commands
agents use. README.md, "The built-in API".

Built (2026-11-27): everything of step 6 that does not need the owner. README.md,
"Releasing".

Not started: the rest of step 5 (the Termux:API commands agents do not use).

## What to build next, in order

1. **First-run wizard.** Replaces the terminal as the first screen. *Built; what is
   left:*
   - Run an import through the screen to the end, on a wiped install (ask first, and
     back the install up as README.md describes).
   - Look at the open log during a run: it should stay on the newest line.
   - The `termux-api` package is not installed, because its commands need the
     Termux:API app; that comes with step 5. The project folder with the instruction
     file is not created either; that belongs to step 4.
   - The screen is in English only; the strings are in `res/values/tagkit.xml`.

   What it was asked to do:
   - Run `apt-get full-upgrade` before anything else (a fresh bootstrap breaks `curl`
     otherwise), then install the packages the agents need.
   - Install the agent the user picks. For Claude Code this is `install.sh` from
     [termux-agent-kit](https://github.com/hongdp/termux-agent-kit) with the package
     id replaced; bring that logic into this repo so nothing is cloned at run time.
   - Offer "Import from Termux" (the receiving half of `fork/migrate/`, moved from
     `nc` into the app; the user still pastes one command into Termux).
   - Show progress and a readable error when a step fails, with a way to retry.
2. **Sign-in.** Both agents sign in through a terminal flow that opens a browser and
   takes a pasted code. *Built, by the owner's choice as buttons and a field and not
   as an embedded terminal; the terminal is the fallback. What is left:* see a sign-in
   through to the "signed in" screen for each agent, on an install that is not signed
   in; the other points listed under "Signing in" in README.md.
3. **Wireless debugging pairing.** *Built; what is left:* try a pairing on a phone
   that is not paired yet, with the code typed into the notification.

   What it was asked to do: A screen that walks the user through Developer
   options, takes the pairing code from a notification input (as Shizuku does), and
   finds the pairing and connect ports with Android's `NsdManager`
   (`_adb-tls-pairing._tcp`, `_adb-tls-connect._tcp`) so the user never types a port.
   Reconnect automatically when the port changes.
4. **Agent service.** *Built; what is left:* a restart of the phone, and an agent
   operating the phone from a session started in the Claude app. Each run of `agy`
   leaves a `dbus-daemon` behind; with restarts they add up and count against
   Android's limit on background processes. Decide whether the app may turn wireless
   debugging back on after a restart (README.md, "Remote control").

   What it was asked to do: A foreground service that starts `claude remote-control` (and
   optionally `agy --remote-control`) in a project folder containing the instruction
   file, keeps it running, and restarts it after a crash or a reboot. A status screen
   with start, stop, and what is currently connected.
5. **Built-in Termux:API.** *The first part is built:* clipboard, notifications,
   battery; the wake lock commands are Termux's own. *Left:* the rest of Termux:API.

   What it was asked to do: Start with what the agents use: clipboard (typing text into
   apps is done by pasting), notifications, battery, wake lock. Then the rest.
6. **Release.** *Built:* the version scheme, signing with a key from the environment,
   `fork/CHANGELOG.md`, a workflow that publishes a release when a tag is pushed, and
   the update check. 0.1.0 was released through the workflow on 2026-11-28; README.md,
   "Releasing", lists the steps for the next one. *Left:* an APK from the release page
   has not been installed on a phone yet.

   What it was asked to do: Signed release build, version, changelog, update check.

## Rules that apply to the agent's behaviour on the phone

These come from the owner and from what went wrong during earlier work. They belong in
the instruction file the app installs, and in any test you run on the phone:

- Stop before anything that spends money or sends something to another person; the
  user presses the final button.
- Do not change system settings the user did not ask to change. If a test needs one
  changed, record the old value and put it back.
- Never turn off Wireless debugging, Developer options or Wi-Fi.
- Launch apps with `am start -n <package>/<activity>`, not `monkey`.
- Type text by setting the clipboard and sending `keyevent 279`, not `input text`.
- When a test takes over the screen, switch back to the app the user was in when done.
- The default permission mode for sessions started from the Claude app has been
  `auto` so far. Anything more permissive needs the owner's explicit choice.

## Testing on the phone

- The test phone is reachable in two ways. From Termux on the phone itself (adb to
  `127.0.0.1`), and from the home server, whose adb was paired with the phone on
  2026-11-27. On the server, adb is `~/android-sdk/platform-tools/adb`; it finds the
  phone through mDNS (`adb mdns services`) and reconnects by itself when the port
  changes, as long as both are on the same Wi-Fi and Wireless debugging is on. So a
  session on the server can build, `adb install -r` and test in one place.
- Tests that use the screen need the phone unlocked. It locks itself when it sits idle
  on the charger, and nothing here may get past the lock: check
  `dumpsys window | grep mCurrentFocus` before and after, and stop if it is locked.
- `adb install -r` ends everything running in the app, including an open terminal
  session and the adb server the app started.
- Debug builds are debuggable, so `adb shell run-as com.tagkit` works for copying
  files in and reading results. Do not test glibc programs (Claude Code) through
  `run-as`; README.md explains why and what to do instead.
- The installed debug app on the test phone already contains a migrated copy of the
  owner's real data, including sign-ins and keys. Treat it accordingly, and do not
  wipe it without asking.

## Risks to keep in view

- Byte-patching packages is fragile where an id is inside compressed data. So far no
  package has failed because of it.
- Android kills background processes and limits child processes
  ("phantom process killer"). The service in step 4 has to survive that or tell the
  user which setting to change.
- Upstream changes in Termux, Claude Code or Antigravity CLI can break the app. Keep
  the fork-specific changes small and scripted (`fork/rename.sh`,
  `fork/wire-build.py`) so they can be reapplied on a newer upstream.
- The app gives an AI adb-level control of a phone. Defaults, wording and the
  stop-before-paying rule matter more here than in the guides.
