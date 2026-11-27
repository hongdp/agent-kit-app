# Moving from Termux to Agent Kit

Android keeps each app's files private, so Agent Kit cannot read Termux's data by
itself. The two scripts here send it across over a local connection on the phone.
Nothing in Termux is changed or deleted.

1. In an Agent Kit session: `bash import.sh`. It prints a port and a one-time token.
2. In Termux: `bash export-from-termux.sh PORT TOKEN`.

## What carries over

| | How |
| --- | --- |
| Everything in the home directory: projects, dotfiles, `~/bin` | Copied. Project folders are never edited. |
| Agent sign-ins (Claude Code, Antigravity CLI), `gh`, rclone, SSH keys | Copied with the home directory; no new sign-in needed. |
| Claude Code's per-folder history and memory | Renamed to the new paths, so sessions and memory are found again. |
| adb pairing with this phone | The adb key is copied, so no new pairing is needed. |
| Installed packages | Installed again from the list of what you had installed. |
| SSH host keys and sshd settings | Copied from `$PREFIX/etc/ssh`. |
| Claude Code itself | Reinstalled, because its patched binary is tied to the old paths. |

Settings files (dot entries in home, and `~/bin`) that contain the old app's paths are
updated to this app's paths. Only path forms are replaced, so a note that merely
mentions `com.termux` stays as written.

## What does not

- Caches (`~/.cache`, Gradle's download caches). They are rebuilt on demand.
- `~/storage`. Run `termux-setup-storage` in Agent Kit and grant access again.
- Anything scheduled through the Termux app (for example jobs made with
  `termux-job-scheduler`) and running programs such as tmux sessions.
- Other files under `$PREFIX` that you edited by hand. Copy those yourself.
- Scripts inside project folders keep their old `#!/data/data/com.termux/...` first
  line. Whether they still start in Agent Kit has not been checked.

## Tested

2026-11-27, Pixel 10 Pro Fold: a 3.7 GB home (2.0 GB after exclusions) transferred in
17 seconds. Afterwards, in an Agent Kit session: Claude Code reported signed in, its
memory was found under the new path, a project's `git status` was clean, `gh` was
signed in, rclone listed its remotes, `ssh` to another machine worked with the copied
key, and `adb connect` worked without pairing.

The token only stops another app on the phone from connecting to the port first; the
data is not encrypted in transit, which is acceptable for a connection that never
leaves the device.
