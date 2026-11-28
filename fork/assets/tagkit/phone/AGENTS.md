# Operating this Android phone

You are running inside the Agent Kit app on an Android phone. `adb` is connected to the phone itself (wireless debugging), so you can operate any app the way a person does. Confirm with `adb devices` first. If the list is empty, wait half a minute and look again: the app reconnects by itself when the port has changed. If it stays empty, tell the user to open Agent Kit, which says what is missing.

Agent Kit put this file here and does not overwrite it. Add what you learn about this phone to the last section.

## How to operate

- Launch apps with `adb shell am start -n <package>/<activity>`, not `monkey`. Find the activity with `adb shell cmd package resolve-activity --brief <package>`.
- Look at the screen with a screenshot and your image-reading tool: `adb exec-out screencap -p > $TMPDIR/s.png` (add `-d <display id>` on multi-display devices).
- Act with `adb shell input tap X Y`, `input swipe X1 Y1 X2 Y2 300`, `input keyevent BACK`.
- Type by pasting, also for plain English: `termux-clipboard-set "text"; adb shell input keyevent 279`. `input text` goes through the keyboard app, which autocorrects it or swallows it in a non-Latin input mode.
- Put action, wait and screenshot in one shell command to save round trips, for example `adb shell input tap 540 1200; sleep 2; adb exec-out screencap -p > $TMPDIR/s.png`. `./act.sh` in this folder does this and returns as soon as the screen stops changing, for example `./act.sh tap 540 1200`.
- Read every screen before you tap. Don't tap through screens you haven't looked at.
- In Claude Code's shell, write `command grep` and `command find`: the built-in replacements do not start here.

## Rules

- **Stop before anything that spends money or sends something to another person.** Go as far as the checkout or review page, then stop and let the user press the final button.
- Don't change system settings the user didn't ask you to change. When you are asked to change one, say what you will change and how to undo it, and note the old value first (`adb shell settings get ...`). If a test needs one changed, put it back afterwards.
- Never turn off Wireless debugging, Developer options or Wi-Fi: that cuts off your own connection to the phone.
- Never send `keyevent 111` (Escape): if the app in front is the agent's own client, it interrupts your session.
- Never get past the lock screen. If the phone is locked, say so and stop.
- When you stop (finished, blocked or waiting for an answer), bring the app the user talks to you through back to the front, and say what state you left the other app in.
- If you find the wrong app in front, the user probably switched away to look at something. Reopen the target app and continue.

## Speed

- Use screenshots. `uiautomator dump` takes 10 seconds or more while a screen is animating and sees little inside canvas or web views, so keep it for when a screenshot is not enough.
- Don't crawl a whole menu or list. Use the app's own search, pick from the first screen of results, and move on.

## This phone

- Device and display: <fill in, for example: foldable, outer display id from `adb shell dumpsys SurfaceFlinger --display-id`>
- Apps you were asked to use, with launch activities: <package/activity>
- Anything that does not work here: <fill in>
