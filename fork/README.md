# Fork notes

This tree is termux-app with the package id changed from `com.termux` to `com.tagkit`,
so that it installs next to the official Termux and still uses the official packages.

## How the rename works

Termux packages are compiled for `/data/data/com.termux/files/usr`. `com.tagkit` is also
10 bytes, so the id can be replaced byte for byte without changing any file size:

1. `fork/rename.sh` renames the id throughout the app source (dotted, JNI and path
   forms, plus the source directories). The external `com.termux:termux-am-library`
   keeps its name.
2. `fork/patch-bootstrap.sh` runs at build time (`patchBootstraps` in `app/build.gradle`)
   on the verified upstream bootstrap zips and writes `tagkit-bootstrap-<arch>.zip`,
   which is what the app embeds.
3. `fork/assets/tagkit/repoint-deb.sh` is installed into the bootstrap as an apt
   `DPkg::Pre-Install-Pkgs` hook and patches every downloaded `.deb` the same way:
   file contents, and the targets of links. The setup's first step installs it again,
   so a fix to it reaches a prefix that an older version of the app unpacked.

The technique is from hacksynth/termagent (GPL-3.0).

## What was verified (2026-11-27, Pixel 10 Pro Fold, Android 17, debug build)

- Installs next to `com.termux`; the bootstrap second stage completes.
- `apt-get install` from the official repo works through the hook (jq, git,
  android-tools, tmux, nmap), and so does a full upgrade of 60 packages.
- The glibc repo works: `install.sh` from termux-agent-kit (with the id replaced in its
  four scripts) installs Claude Code, and `claude --version` prints 2.1.332.
- Antigravity CLI 1.5.18 installs with Google's installer and runs.
- Codex CLI 0.172.0 installs from the official Termux repo (`apt-get install codex`) through
  the repoint hook in ~5 s and runs.

## The setup screen

The launcher opens `KitActivity` (package `com.tagkit.kit`), not the terminal. Its
first screen has a card for each agent with one line on its state and four buttons,
each of which does what is missing or undoes what is there:

| Button | |
| --- | --- |
| Install / Uninstall | Uninstalling removes the program (`Agent.programFiles()`, or `apt-get remove codex` for Codex CLI); settings, history and the sign-in stay. It asks first. |
| Sign in / Sign out | See "Signing in". Signing out runs `claude auth logout` or `codex logout`; Antigravity has no such command, so its credentials file is removed. It asks first. |
| Remote on / Remote off | See "Remote control". One switch per agent. |
| Open Claude app / Open ChatGPT app / Open web page | Where the user talks to the agent: the Claude or ChatGPT app if it is on the phone; else the page the agent's remote control named for this phone; else its general page. |

Under the agents' cards: a card for adb, with a switch ("Connecting adb to the
phone"); while a remote control is on, what that means and whether Android lets the
app run in the background without battery restrictions, with the button that changes
it; "Import from Termux"; the button into the terminal; the app's version.

The launcher icon is the app's own, a phone with a spark on a blue ground, so that it
is not taken for Termux: `ic_kit_foreground.xml` for Android 8 and newer, and PNG
files for older ones that `fork/dev/make-icon.py` draws from the same shapes.

- `SetupService` is a foreground service that runs the scripts in `fork/assets/tagkit`
  one step at a time (`setup.sh base`, `tools`, `claude`, `agy`, `codex`; `import.sh --finish`)
  and feeds their output to the screen. `lib.sh` documents the two kinds of line the
  scripts use to talk to the app: `==> what is happening` and `@@error CODE`. Each code
  has a sentence in `res/values/tagkit.xml` (`kit_error_CODE`).
- The scripts are copied from the APK to `/data/data/com.tagkit/files/tagkit/` on every
  run. The whole output of the last run is in `setup.log` there.
- `fork/assets/tagkit/claude/` is `claude`, `claude-termux-update` and `shim-bash` from
  [termux-agent-kit](https://github.com/hongdp/termux-agent-kit) (commit 38b605d) with
  the package id replaced, and the `claude` step of `setup.sh` is that repo's
  `install.sh`. To take a newer version: copy the three files again through
  `sed 's/com\.termux/com.tagkit/g'`.
- A setup that the system kills is remembered (preference file `tagkit_setup`), and the
  screen offers to continue it. Every step can be run twice.
- The two edits this needed in upstream files are made by `fork/wire-kit.py`.
- Tests: `./gradlew :app:testDebugUnitTest --tests 'com.tagkit.kit.*'`.

What was checked on the phone (2026-11-27, Pixel 10 Pro Fold, Android 17):

- On a wiped install: the bootstrap unpacks from the first screen; ticking both agents
  and tapping Install runs the four steps to "All set" in about three minutes; Claude
  Code 2.1.332 and Antigravity CLI 1.5.18 are installed and start; the first screen
  then shows both as installed. After the base upgrade (which replaces
  `termux-keyring`) no link points into Termux and `apt-get update` keeps working.
- Over an existing install: the first screen shows what is installed and Claude Code's
  version; a setup marked as interrupted comes back with "Try again"; a step that fails
  shows its sentence, the end of the output and the retry button; the log file is
  written.
- Import: the waiting screen appears with its command, and "Copy command" and "Open
  Termux" work. The transfer itself has not been run through the screen.

Not checked yet: an import through the screen from start to finish, and that the open
log keeps the newest line in view (changed after the owner saw it stand still once the
first step had filled the screen; built and installed, not yet looked at on the phone).

## Signing in

The first screen shows for each installed agent whether it is signed in (whether its
credentials file exists: `~/.claude/.credentials.json`,
`~/.gemini/antigravity-cli/antigravity-oauth-token`, `~/.codex/auth.json`) and offers
"Sign in". `SignIn.java` then runs the agent's own sign-in in an ordinary terminal session
that nobody has to look at, which gives it a terminal, the app's foreground service and so
network while the user is in the browser. The screen reads the address of the sign-in page
off that session's screen and opens it, waits, and types a code into the session if the page
gave the user one. "Sign in in the terminal instead" opens the terminal, where that session
is in the list.

What the three commands do (Claude Code 2.1.332, Antigravity CLI 1.5.18, Codex CLI 0.172.0):

- `claude auth login` prints a few lines: the address, then `Paste code here if
  prompted >`. It ends by itself, with status 0, when the browser has reported back or
  a code was accepted. It honours `BROWSER`, which the app sets to `true` so that only
  the app opens the page. It can be run again while signed in.
- `agy` has no sign-in command. Started without credentials it draws a menu, "Select
  login method", with Google OAuth selected; the app answers it with Enter. Then it
  shows the address and a field for a code, and after signing in it goes on to its
  normal screen, so the app ends the session once the credentials file is written. It
  breaks the address at the terminal's width, which is why the session is 2000 columns
  wide. It does not honour `BROWSER` and also tries to open the page itself. It cannot
  even start without network: `lookup localhost: no such host`.
- `codex login` panics on Android inside Rust's `webbrowser` / `ndk-context` crate
  (`android context was not initialized`). Instead, `fork/assets/tagkit/codex/login.sh`
  runs `codex app-server --stdio` and sends `account/login/start` (`{"type":"chatgpt"}`),
  which binds the same local OAuth callback server (`127.0.0.1:1455`) with
  `open_browser=false`, prints `authUrl`, waits for `account/login/completed`, and exits
  with status 0 once `~/.codex/auth.json` is written. Because it completes via the
  localhost callback rather than a pasted code, the code field is hidden on the sign-in
  screen.

Checked on the phone (2026-11-27): the signed-in state on the first screen; for Claude
Code, tapping the button opens the authorization page in Chrome, a wrong code brings
the command's complaint onto the screen, and Cancel ends the command; for Antigravity,
tapping the button gets past the menu and opens Google's account page, and when the
owner signed in there the credentials file was written and the app ended the session,
as intended; for Codex CLI, tapping Sign in opened OpenAI's login page in Chrome, wrote
`~/.codex/auth.json`, and updated the card to "Installed, version 0.172.0. Signed in.". Not seen yet: the "signed in" screen itself, which the owner saw for
Antigravity but no test captured (during the first Claude test the credentials were
rewritten and the command ended, which is what success looks like, but nobody was
watching the screen); a code typed for Antigravity; the terminal button; the page
staying scrollable above the keyboard.

Each start of `agy` has a `dbus-daemon` started that puts itself in the background and
stays when `agy` ends; such processes count against Android's limit on what apps keep
running outside their own process. Nothing says which `agy` a bus belongs to, so
`SessionBuses.java` notes which launched session buses exist before the app starts
`agy`, for a sign-in or for remote control, and ends the ones that have appeared since
when that `agy` has ended. A bus that something else in the terminal had started in the
meantime would go with it; the bus of an `agy` that the service found running after it
was itself restarted stays. Checked on the phone (2026-11-28): ending `agy` under
remote control removed its bus within four seconds, and the `agy` started in its place
had one of its own. Not checked for a sign-in.

## Connecting adb to the phone

Agents operate the phone through adb connected to the phone itself over wireless
debugging. The first screen has a card for it that says whether adb is connected, with
a switch and a page that sets it up. Off drops the connection and ends the adb
server, and nothing connects again until it is switched on; it is on unless the user
switches it off. The switch is about this app's connection: wireless debugging itself
is a setting of the phone and is not touched.

- `Adb.java` runs the adb from the android-tools package with its server on port 5038
  (Termux's own uses 5037). `AdbOutput.java` reads its output; `adb connect` exits
  with 0 when it fails.
- This adb (1.0.41, android-tools 37.0.0) has no mDNS support, so the ports are found
  with Android's `NsdManager` (`AdbDiscovery.java`): `_adb-tls-pairing._tcp` while the
  pairing dialog is open, `_adb-tls-connect._tcp` while wireless debugging is on. Only
  a service at one of this phone's own addresses counts; other devices on the Wi-Fi
  announce theirs too.
- `AdbLink.java` holds the state. Every time the screen comes to the front it checks
  `adb devices` and, if nothing is connected, connects to the port wireless debugging
  uses now; that is how a changed port is followed. If that fails, the page starts a
  pairing: `PairingService.java` waits for the pairing dialog and asks for the six
  digits in a notification, which can be answered on top of Settings (the digits stop
  working when the dialog closes, and it closes when Settings is left). The page also
  has a field for the digits, for people who put Settings beside it in split screen.
- An app in the background has no network on Android 17, not even to itself: started
  then, adb hangs and each attempt leaves an adb server behind. So the check runs only
  while the screen is in front, which it is not behind the lock screen although
  Android calls the activity resumed there. The agent service has a foreground service
  and can check at any time.

Checked on the phone (2026-11-27): after the app's adb server had been ended, opening
the screen found the port and connected by itself, and the line said so. Not checked:
a pairing, with the digits typed into the notification or into the page; the phone was
already paired. The output formats in `AdbOutputTest` are what this adb printed there.

## Remote control

"Remote on" on an agent's card has `AgentService.java` keep that agent's remote
control running: `claude remote-control`, so that the phone can be chosen in the Claude
app under Code; `agy remote-control serve`, which runs Antigravity CLI's persistent
Remote Control daemon directly in the foreground (since `agy remote-control start`
refuses on Android without systemd/launchd), reusing one persistent `installation_uuid`
and `cliRemoteControlHostname` (initialized by `AgyConfig.java` to the phone's model
when unset) across restarts instead of leaving an offline entry behind each time; or
Codex CLI via `fork/assets/tagkit/codex/remote-control.sh` (which drives `codex
app-server --stdio` and sends `remoteControl/enable` with `ephemeral: true`, because
`codex remote-control --no-daemon` binds a Unix socket under `/tmp` which on Android is
owned by `shell` uid 2000 and fails Codex's socket-parent ownership check). For Codex,
the card also offers "Pair device", which sends `pair <n>` to `remote-control.sh` to
call `remoteControl/pairing/start` (`manualCode: true`) on the running app-server and
shows the 8-character pairing code with a Copy button. The service runs while any
agent's switch is on.

- Each agent runs in an ordinary terminal session named `agent-claude`, `agent-agy` or
  `agent-codex`, in `~/projects/phone`. The service looks at the sessions every two
  seconds. An agent
  that ends is started again after 5 s, then 15 s, 45 s and 2 min 15 s if it keeps
  ending within a minute of starting; after four such ends in a row it is left alone
  until remote control is turned off and on. The end of what is on each terminal is
  shown on the first screen: it is where the agent says who is connected or why it
  gave up.
- `~/projects/phone` gets `AGENTS.md` (how to operate the phone, and the rules from
  PLAN.md), `CLAUDE.md` linking to it, and `act.sh`, from `fork/assets/tagkit/phone`.
  A file that exists is never replaced.
- Claude Code is started with `--permission-mode auto` and the phone's model as its
  name. Both agents ask once whether the folder can be trusted: `claude
  remote-control` with "Trust <folder>? [y/N]", Antigravity with a menu, "Do you trust
  the contents of this project?", on which yes is selected. The service answers yes:
  the folder and what is in it are the app's, and the user turned remote control on.
- Started while it runs, the service makes its agents match the switches; that is how
  a second agent's switch takes effect. (Stopping and starting the service in one go
  loses the start: a service that stops itself is destroyed with its queued start.)
- The sessions are not login shells, so the service gives them what a login adds:
  the adb server port 5038, `~/.local/bin` on the path, and termux-exec.
- It is a foreground service with a wake lock and a Wi-Fi lock, so the phone answers
  with its screen off; that costs battery. Every 30 s — and immediately when Android's
  `NetworkCallback` (`NetworkMonitor.java`) reports a Wi-Fi change — it has `AdbLink`
  drop stale offline entries and reconnect through `NsdManager` (`_adb-tls-connect._tcp`)
  without exposing port 5555. During discovery, `AdbLink` keeps listening until a port
  actually connects so a stale cached mDNS port from the previous Wi-Fi does not block
  recovery.
- When validated internet returns after an outage or network switch, agents that backed
  off or gave up (`GAVE_UP`) are woken immediately. For Antigravity CLI, `AgyHealth.java`
  also checks the tail of `~/.gemini/antigravity-cli/cli.log`: if WebChannel stays closed
  (`Failed before open` / `Connection loop exited`) or transport-level signaling polls
  keep failing after a network switch while validated internet is up, the service restarts
  `agy remote-control serve` (sending `SIGTERM` first for up to 3 s before falling back
  to `SIGKILL`, and cleaning up its D-Bus session bus) so it does not stay wedged.
- "On" is a preference. `BootReceiver` starts the service again after a boot or an
  update of the app, and the system restarts it after killing the app; a session that
  is still there is taken over, not started twice.
- The first screen asks for the exemption from battery restrictions if the app does
  not have it.

Not done here: after a restart of the phone, Android has wireless debugging off. The
app could turn it back on if it were given `WRITE_SECURE_SETTINGS` through its own adb
connection, but that is a change to the phone's security settings that nobody asked
for; until the owner decides, the first screen just says that agents cannot operate
the phone.

Checked on the phone (2026-11-27/28): turning it on creates the folder and starts
`claude remote-control`, which reports "Connected" with the phone's model; Antigravity
gets past its question and shows its address; Codex CLI stays running via
`remote-control.sh` (`codex app-server --stdio`) alongside Claude Code and Antigravity,
and "Pair device" generated a manual pairing code that paired the phone with the
ChatGPT app; an agent whose process is ended is back within ten seconds; after an update
of the app the service and agents come back by themselves; turning it off ends them. With
the cards, all three agents were seen running with their switches on after an update, and
were still running, never restarted, 10 h 38 min later, the next morning. Not
checked: a restart of the phone, the battery exemption button, an agent actually operating
the phone from a session started in the Claude or ChatGPT app, and, on the cards,
Uninstall, Sign out and Install (for Codex, `setup.sh codex` was run and verified via
`run-as`).

## The built-in API

Agents use a few commands that a program in a terminal cannot carry out by itself.
In Termux they come with the Termux:API app. Here the app answers them itself:

| Command | What it does |
| --- | --- |
| `termux-clipboard-set [TEXT]` | Puts text (or standard input) on the clipboard. Typing into apps is done by pasting. |
| `termux-clipboard-get` | Prints the clipboard. Android only allows it while the app is on screen. |
| `termux-notification [-t TITLE] [-c CONTENT] [-i ID] [--ongoing]` | Shows a notification; `termux-notification-remove ID` removes it. |
| `termux-battery-status` | Prints the battery's state as JSON, with the Termux:API names. |
| `termux-wake-lock`, `termux-wake-unlock` | Termux's own; they need nothing from here. |

- The commands are scripts in `fork/assets/tagkit/api`. The app copies them to
  `$PREFIX/libexec/tagkit/bin` whenever it starts and puts that folder first on the
  path (`etc/profile.d/tagkit-api.sh` for terminals; the agent service for its
  sessions). Not into `bin`: the termux-api package has commands of the same names.
- A command asks with a broadcast to `ApiReceiver.java`, which is not exported, sent
  with `termux-am` through the socket inside the app. It names a pipe for the answer
  and, if it has text, a file with it. The answer's first line is `ok` or `error
  MESSAGE`. The command opens the pipe before it asks; the app does not wait for a
  reader that is not coming.
- `ApiCommandsTest` runs the real scripts with the build machine's bash against a
  stand-in for the app.
- The rest of Termux:API (camera, location, SMS, sensors and so on) is not there.

Checked on the phone (2026-11-27), by running the commands in the app's environment
through `run-as`: the battery's state in under half a second; a notification shown
and removed; text with quotes and Chinese put on the clipboard and read back the same;
the clipboard cleared. Not checked: the commands called by an agent in a session.

## Releasing

A release is made by a workflow when a version tag is pushed. The first one, 0.1.0, was
made on 2026-11-28.

- **Version.** `kitVersion` in `gradle.properties` is Agent Kit's own version
  (the latest release, which is also what a build from source calls itself). The app's `versionName` is Termux's with it behind,
  `0.118.0+kit.0.1.0`, because packages read `versionName` as `TERMUX_VERSION` and
  compare it; `versionCode` is `118 * 1000000 + major * 10000 + minor * 100 + patch`,
  so it grows with either. `BuildConfig.KIT_VERSION` is what the app shows and
  compares.
- **Key.** The release build is signed with the keystore named by
  `TAGKIT_RELEASE_STORE_FILE`, with `TAGKIT_RELEASE_STORE_PASSWORD`,
  `TAGKIT_RELEASE_KEY_ALIAS` and `TAGKIT_RELEASE_KEY_PASSWORD`. Without them
  `assembleRelease` leaves the APKs unsigned. The key is never in the repository: the
  owner keeps the keystore, and the workflow gets it from four repository secrets, which
  can be written but not read back.
- **Workflow.** Pushing a tag like `v0.1.0` runs `.github/workflows/release.yml`: it
  runs the tests, builds the release APKs with the version from the tag, signs them
  with the keystore from four repository secrets (named at the top of the file), and
  publishes a GitHub release with the arm64 and the universal APK. The notes are the
  section of `fork/CHANGELOG.md` named after the version; the workflow stops if there
  is none.
- **Update check.** GitHub releases do not update by themselves. `UpdateCheck.java`
  asks GitHub for the latest release once a day while the first screen is open; if it
  is newer, the screen says so with a button to the release's page. Nothing is
  downloaded or installed by the app. If the request fails, nothing is shown.

To make a release: put a section named after the new version at the top of
`fork/CHANGELOG.md`, set `kitVersion` in `gradle.properties` and in `fork/wire-kit.py` to
it, merge that, and push the tag `v<version>` on the merged commit. The keystore must not
be lost: an app can only ever be updated by APKs signed with the same key.
Installing a release over a debug build does not work, and the other way round
neither: they are signed with different keys, and Android then wants the app
uninstalled first, which deletes its data. Move data with "Import from Termux" or the
backup described under "Developing".

Checked: `assembleRelease` builds with code shrinking on; without the key variables
the APK is unsigned, with them (the test key) it is signed; `-PkitVersion=0.1.0` gives
`0.118.0+kit.0.1.0` and code 118000100. The release build signed with the test key was
installed on the phone over the debug build: the service came back with both agents
and nothing crashed; its screen was not looked at, the phone had locked. The release
workflow made 0.1.0 on its first run; both APKs were then downloaded from the release
page and are signed with the release key, with version `0.118.0+kit.0.1.0` and code
118000100. Not checked: installing an APK from the release page on a phone (the test
phone has the debug build with the owner's data, which a release cannot replace), and
the update check against a real release.

## Found along the way

- `glibc` and `openssl-glibc` ship a `conffiles` list that `dpkg-deb -b` rejects, so the
  hook repacks with `--nocheck`.
- Install on a fresh bootstrap must start with `apt-get full-upgrade`; otherwise curl
  is upgraded without the library it needs.
- Under `adb shell run-as` the SELinux context is `runas_app`, and termux-exec then
  starts programs through the system linker, which cannot load the non-PIE glibc
  binary (`unexpected e_type: 2`). In the app's own sessions (`untrusted_app_27`) it
  works. Test glibc programs in an app session, not through run-as.
- This app's `adb` and Termux's `adb` both use server port 5037. Starting one can kill
  the other's server. The app should set `ANDROID_ADB_SERVER_PORT` to its own port.
- The app sets `ANDROID_ADB_SERVER_PORT=5038` in `etc/profile.d/tagkit.sh` for the adb port clash above.
- The hook used to leave the targets of links inside packages pointing into
  `com.termux`, which this app cannot read. The first upgrade of `termux-keyring` then
  broke `apt-get update` for good (`NO_PUBKEY`); pip's and Java's CA bundles and glibc's
  terminfo were dangling too (1,074 links on the test phone). Fixed in the hook, and
  `setup.sh base` repairs links left by the old one. Checked on the test phone: no link
  points into Termux any more and `gpgv` accepts the cached package list with the
  repaired keys. An `apt-get update` after the fix has not been run yet (see the note
  on background network below).
- The `am` command did nothing and reported success. It starts a Java class from an
  APK in its package; the hook had replaced the id in the script's class name, but
  inside the APK the class is still `com.termux.termuxam.Am`. The hook now leaves that
  name alone and `setup.sh base` repairs an installed script. `termux-am`, which asks
  through a socket in the app, was not affected, and is what this app's own commands
  use.
- A plain `apt-get update` exits 0 when it cannot verify or reach a repository. The
  scripts pass `-o APT::Update::Error-Mode=any` so that it fails.
- The native library embeds the patched bootstrap through an `.incbin` that the native
  build does not track. `patchBootstraps` now re-patches when the hook or the patch
  script changes and touches the including file; before that, a changed hook did not
  reach the APK until a clean build.
- Android 17 gives an app in the background no network (`dumpsys netpolicy` shows
  `blocked=APP_BACKGROUND`). Work that downloads must run in a foreground service, as
  `SetupService` and Termux's own service do. For testing it means that a command run
  through `run-as` has network only while the app is on screen and the phone unlocked.
- With the agent service running, the app keeps its network while the phone is locked
  and dozing: `dumpsys netpolicy` shows `procState=FGS` and `effective=NONE` for the
  app, and a request from the app's environment reached the internet.
- Not tested yet: adb pairing from inside the app, plugins.

## Dev helper

`fork/dev/tk-run.sh` runs a script inside the installed debug app through `run-as`.

## Developing

- **Usual build machine:** the home server. `. ../env.sh && ./gradlew --no-daemon assembleDebug`
  takes under a minute; copy the arm64 APK to the phone and `adb install -r` it.
- **Without that machine:** edit anywhere (the phone has a clone), push to `main`, and
  the Build workflow produces the APK. Fetch it with
  `gh run download --repo hongdp/agent-kit-app -n agent-kit-debug-arm64-v8a`.
  The phone itself cannot build the app: there is no Android NDK for it.
- **Running a script in an app session:** write a guarded `~/.bash_profile` through
  `run-as`, relaunch the activity, and read the output file back (see the notes above
  on why `run-as` alone is not enough).
- **After `adb install -r`:** Android 17 reopens the screen the app was showing before
  the update and clears anything started in the first seconds. Wait about five seconds
  before `am start -n com.tagkit/.kit.KitActivity`.
- **The screen locks after 30 seconds** on the test phone, and a locked phone ends any
  test that taps. Agree with the owner beforehand how the screen stays on.
- **Termux may be showing a running agent.** Before pasting anything into Termux, look
  at a screenshot. To get a shell of your own without touching the session on screen:
  `am start -a android.intent.action.RUN -n com.termux/.app.TermuxActivity
  --activity-clear-task`, which is what the launcher's "New session" shortcut does.
  An edge swipe does not open the drawer; the system takes it as Back.
- **Backing up and restoring the app's data** (done once, compared file by file, no
  differences): `tar` under `run-as`, with the data sent over plain TCP on the Wi-Fi
  at about 65 MB/s. The adb connection itself manages 8 MB/s.
  - Out: `adb exec-out "run-as com.tagkit $PREFIX/bin/tar -cf - -C /data/data/com.tagkit . | cat"`
    works (without the `| cat` nothing arrives); faster is piping into the system's
    `nc SERVER PORT` with `nc -l PORT` on the server.
  - Back, after `pm clear`, when the app has no tar of its own:
    `sleep 86400 | { nc SERVER PORT; pkill -x sleep; } | run-as com.tagkit /system/bin/tar -x -o -C /data/data/com.tagkit --exclude='./cache*' --exclude='./code_cache*'`
    with `zstd -dc backup | nc -l -N PORT` on the server. The system's `nc` stops at
    once if its input is closed, hence the `sleep`. The two cache folders are left for
    the system to make. Permissions granted to the app survive `pm clear`.
- **Starting a setup run without tapping:** `am` does not work under `run-as`. Stop the
  app, write `<map><string name="pending">install:</string></map>` to
  `shared_prefs/tagkit_setup.xml` through `run-as`, and open the screen: it offers to
  continue a setup of the two package steps. Delete the file afterwards.

## Moving data from Termux

See [migrate/README.md](migrate/README.md).
