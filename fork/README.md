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
3. `fork/repoint-deb.sh` is installed into the bootstrap as an apt
   `DPkg::Pre-Install-Pkgs` hook and patches every downloaded `.deb` the same way.

The technique is from hacksynth/termagent (GPL-3.0).

## What was verified (2026-11-27, Pixel 10 Pro Fold, Android 17, debug build)

- Installs next to `com.termux`; the bootstrap second stage completes.
- `apt-get install` from the official repo works through the hook (jq, git,
  android-tools, tmux, nmap), and so does a full upgrade of 60 packages.
- The glibc repo works: `install.sh` from termux-agent-kit (with the id replaced in its
  four scripts) installs Claude Code, and `claude --version` prints 2.1.332.
- Antigravity CLI 1.5.18 installs with Google's installer and runs.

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
- Not tested yet: a fresh agent sign-in, adb pairing from inside the app, Termux:API, plugins.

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

## Moving data from Termux

See [migrate/README.md](migrate/README.md).
