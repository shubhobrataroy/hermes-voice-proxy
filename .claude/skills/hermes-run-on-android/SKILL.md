---
name: hermes-run-on-android
description: Build, install, launch and drive the Hermes Voice Proxy Android app on the HermesVoice_API36 emulator or the shared OnePlus test phone using the `android` CLI and adb, connect it to a Hermes server, read the UI with `android layout`, and capture screenshots for PRs. Use whenever you need to run this app on Android, check a change on a device or emulator, take app screenshots, or reach Hermes from the phone.
---

# Run Hermes Voice Proxy on Android

Uses the `android` CLI (`android help`; install per the `android-cli` skill). Read `.claude/skills/android-cli/references/interact.md` before using `android layout` or `android screen`.

## 1. Pick a device

```bash
adb devices -l
android emulator list
```

- **Emulator (default for UI work and screenshots):** `HermesVoice_API36` (Android 16, big data partition). The `Pixel_8` AVD is too full for the debug APK.
  ```bash
  android emulator start HermesVoice_API36
  ```
- **Phone:** OnePlus 11 (`CPH2447`, USB) is the main test phone; use it for voice, microphone and on-device models. Other sessions use it too: don't uninstall apps, clear data or delete models you didn't put there. Ask before installing over the user's own build.
- Pass `--device=<serial>` to every `android` command, and `-s <serial>` to `adb`, when more than one device is attached.

## 2. Build and install the side-by-side build

```bash
./gradlew :androidApp:assembleDebug -PsideBySide --no-configuration-cache
android install --device=<serial> --apks=androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb -s <serial> shell monkey -p dev.hermesvoice.hermes_voice_proxy.kmp -c android.intent.category.LAUNCHER 1
```

`-PsideBySide` gives app id `dev.hermesvoice.hermes_voice_proxy.kmp` ("Hermes Voice KMP"), so it never overwrites the main app and its downloaded models. Check the APK path with `ls androidApp/build/outputs/apk/debug/` if the name differs. `android run --apks=… --device=…` installs and launches in one step.

## 3. Reach a Hermes server

| Where Hermes runs | URL in the app |
| --- | --- |
| On this Mac, from the emulator | `http://10.0.2.2:8642` |
| On this Mac, phone on the same LAN | `http://<mac-lan-ip>:8642` |
| Through USB (any phone) | `adb reverse tcp:18642 tcp:18642`, then `http://127.0.0.1:18642`; if Hermes is on another machine, first `ssh -L 18642:127.0.0.1:8642 <host>` |

The API key lives only in `~/.hermes/.env` on the Hermes host. Type it into the app with `adb shell input text` if needed, **never print it, log it, commit it or leave it visible in a screenshot**. If you can't get it without showing it, ask the user to type it on the device.

For screenshots that don't need a real agent, a small stand-in server that answers `/health`, `/v1/models`, `/v1/capabilities` and streams `/v1/chat/completions` is fine; say so in the PR.

## 4. Drive the app

- `android layout --device=<serial> --pretty` — the UI tree. Compose test tags are **not** exposed as resource ids, so find elements by `text` / `contentDesc` (tabs: Voice, Chat, Models, Settings).
- `adb shell input tap X Y` at an element's `center`; `adb shell input text "hello%sworld"`; `adb shell input keyevent 66` for Enter; scroll slowly with `adb shell input swipe x y1 x y2 500`.
- After each action, `android layout --diff` (or `layout` again) to confirm the screen changed.
- When `layout` fails (animation, WebView), use `android screen capture --annotate -o /tmp/x.png` and `android screen resolve`.
- Grant the mic prompt when it appears: tap "While using the app" (or `adb shell pm grant dev.hermesvoice.hermes_voice_proxy.kmp android.permission.RECORD_AUDIO`).
- Logs: `adb logcat --pid=$(adb shell pidof dev.hermesvoice.hermes_voice_proxy.kmp)`.

## 5. Screenshots

```bash
mkdir -p docs/screenshots/<feature>
android screen capture --device=<serial> -o docs/screenshots/<feature>/<screen>-<state>.png
```

Open and look at every PNG before keeping it. Wait for loading to finish; scroll and capture again for long screens (`<screen>-more.png`). Then follow the `hermes-raise-pr` skill to embed them.

## 6. Leave the device as you found it

Stop emulators you started (`android emulator stop HermesVoice_API36`), remove `adb reverse` rules you added (`adb reverse --remove tcp:18642`), and leave the phone's other apps and models alone.
