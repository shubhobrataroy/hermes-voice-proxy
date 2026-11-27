# Agent notes for Hermes Voice Proxy

Kotlin Multiplatform app (Compose Multiplatform + Navigation 3) that is the voice front end for a remote [Hermes Agent](https://github.com/NousResearch/hermes-agent) server. Android is the main target; iOS and desktop share all logic and screens. Read [README.md](README.md) for what the app does and where the code lives.

## Raising a PR

Follow [CONTRIBUTING.md](CONTRIBUTING.md). In short: base `develop`; **screenshots for every UI change, a diagram for every logic change**; an honest "Not verified" section. Use the `hermes-raise-pr` skill.

## Skills in this repo

`.claude/skills/` (also reachable as `.agents/skills/` for Codex and other agents):

| Skill | Use it to |
| --- | --- |
| `hermes-raise-pr` | Prepare and open a PR: tests, screenshots, diagrams, description |
| `hermes-run-on-android` | Build, install and drive the app on the emulator or phone with the `android` CLI; capture screenshots |
| `hermes-journeys` | Run the app's user journeys (XML) on a device as a check before a PR |
| `hermes-on-device-models` | Check Gemma 4 E2B and LFM3 Omni on a phone; benchmarks; model files |
| `android-cli` and the other Android skills | Official Google skills, installed with `android skills add <id> --project=.` |

Update the official ones with `android skills update`.

## Facts that save time

- Gradle on the owner's Mac needs `--no-configuration-cache`.
- Tests: `./gradlew :shared:desktopTest :shared:testAndroidHostTest --no-configuration-cache`. Screen tests are in `shared/src/desktopTest`, logic tests in `shared/src/commonTest`.
- Android build to install: `./gradlew :androidApp:assembleDebug -PsideBySide --no-configuration-cache` → app id `dev.hermesvoice.hermes_voice_proxy.kmp`, label "Hermes Voice KMP". Install this one, not the plain id, so you don't overwrite the owner's app and models.
- Emulator: AVD `HermesVoice_API36` (Android 16, large data partition). From the emulator the Mac is `http://10.0.2.2:8642`.
- Phone: OnePlus 11 (CPH2447) over USB is the main test phone and is shared by several sessions — check `adb devices` and don't wipe data or models you didn't create.
- Hermes reached over USB: `adb reverse tcp:18642 tcp:18642`, then `http://127.0.0.1:18642` in the app.
- Primary on-device models: **Gemma 4 E2B** (recogniser + voice companion) and **LFM3 Omni** (speech in and out). Verify these first; built-in and sherpa-onnx engines are fallbacks.
- Gemma stays on `litertlm-android` 0.17.1: 0.18.1+ breaks the Transcription SDK AAR in `androidApp/libs/`.
- Design boards live in `design/`; colours come from `ui/theme` tokens, no inline colour literals.

## Never

- Put the Hermes API key, `~/.hermes/.env` contents or any token in code, logs, screenshots, commits or PR text.
- Log transcripts or reply text.
- Push to `main` or merge a PR unless the owner says so.
