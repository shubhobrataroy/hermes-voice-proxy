# Hermes Voice Proxy

A Kotlin Multiplatform app that connects to a remote [Hermes Agent](https://github.com/NousResearch/hermes-agent) server and acts as its voice front end. Hermes replies in text; when the server has no voice of its own, the phone does the speech recognition and the speaking.

The UI is Compose Multiplatform with Navigation 3. Android is the main target. iOS and desktop builds exist and share all logic and screens; see "Platforms" for what each one can do.

## What it does

- **Connect** – enter server URL and API key, probe `/health`, `/v1/models` (auth) and `/v1/capabilities`; the URL is kept in preferences, the key in the platform keystore.
- **Chat** – streamed `POST /v1/chat/completions` (SSE, keepalives, `X-Hermes-Session-Id` continuity, cancel, long waits), history kept on the phone.
- **Voice** – listen → think → speak loop, spoken sentence by sentence, tap-to-interrupt, hands-free re-listen.
- **Listening** – `PhraseSegmenter` tells speech from noise with an adaptive noise floor and closes a phrase after 700 ms of quiet. A turn rule in `PcmSpeechToText` ends a turn only after 1.4 s of quiet following real words, so clicks, coughs and hum never become a turn. This applies to downloaded recognisers; the phone's built-in recogniser does its own end-of-speech detection.
- **While Hermes works** – short spoken holding lines, and a live view of the agent's tool activity on the Voice screen, driven by real `hermes.tool.progress` stream events with timed fallback lines (`ThinkingNarrator`). Switch them off in Settings.
- **Voice companion** – when Gemma 4 E2B is installed, the same on-device model that listens also words the spoken updates and, once Hermes has finished, rewrites the written reply into a short script for the voice (`ReplyVoicer`). Without it, replies are read as they arrive with code and tables reduced to a one-line mention. Switch it off with "Rewrite replies for listening" in Settings.
- **Languages the voice cannot read** – every voice says which languages it reads. A reply in another language is translated by the companion model into one the voice speaks; failing that, the sentence is handed to the phone's own voice in the right language; failing that, the app says the reply is on the screen instead of reading noise (`SpokenText`, `LanguageRoutingTextToSpeech`).
- **Models** – downloads resume, files are checked against SHA-256, archives are unpacked, and a download can be paused or deleted. You choose the active voice and recogniser there. Model state survives a restart.
- **Gateway context** – every chat request tells Hermes what the app is doing for that turn: whether the message was typed or spoken (and by which recogniser, in which language), whether the reply will be shown or spoken (which voice, which languages it reads, whether the companion model rewrites it, whether tool events are narrated, whether hands-free listens again), and how to word the reply for that. It goes as a `system` message Hermes reads and as flat strings in the request's `metadata` object (`GatewayContext`, diagram in `docs/gateway-context.png`).
- **Settings** – voice route (Automatic / Always on-device / Always Hermes), hands-free, keep-awake, spoken language, and the thinking narration switch.

## Models (Android)

| Model | Kind | Size | Runtime |
| --- | --- | --- | --- |
| Piper · Lessac | Voice | 21 MB | sherpa-onnx |
| Kokoro | Voice | 132 MB | sherpa-onnx |
| Moonshine Tiny (English) | Recogniser | 124 MB | sherpa-onnx |
| Gemma 4 E2B (multilingual, including Bangla) | Recogniser and voice companion | 2.6 GB | LiteRT-LM, one engine shared by both jobs (`GemmaEngine`); the transcription prompt comes from the Transcription SDK AAR in `androidApp/libs/` |
| LFM3 Omni 2B | Speech in and out | 4.0 GB | LiteRT graphs (`shared/src/androidMain/.../lfm3/`) |

The phone's built-in voice and recogniser remain as no-download fallbacks. Android 12 or newer (`minSdk` 31).

## Platforms

| | Android | iOS | Desktop (JVM) |
| --- | --- | --- | --- |
| Connect, chat, settings, all screens | yes | yes | yes |
| Built-in voice | `TextToSpeech` | `AVSpeechSynthesizer` | `say` on macOS |
| Built-in recogniser | `SpeechRecognizer` | `SFSpeechRecognizer` | no |
| Downloaded models | yes | no | no |
| API key storage | Android Keystore | Keychain | memory only |

Desktop exists so the shared code and screens can be run and tested on a computer.

## Layout

```
shared/                      all logic and all UI (Kotlin Multiplatform)
  src/commonMain/kotlin/dev/hermesvoice/
    app/          the app graph: stores, controllers, model manager, voice session
    nav/          Navigation 3 back stack, tab shell with the bottom bar
    hermes/       API contract, Ktor HTTP + SSE client
    connection/   connect / probe / restore controller
    settings/     AppSettings, stores, controller
    chat/         messages, conversation controller + store
    models/       model catalogue, download / verify / unpack manager
    voice/        SpeechToText / TextToSpeech interfaces, voice router, session state
                  machine, sentence splitter, thinking narrator, reply voicer
      companion/  the on-device language model contract
      audio/      phrase segmenter, microphone contract
      engines/    PCM recogniser adapter, neural voice, Gemma and LFM3 engines, and the
                  backend interfaces each platform implements
    platform/     PlatformServices: everything the app needs from the device
    ui/           theme, shared components, one package per screen
  src/commonMain/composeResources/   fonts, the sample recording
  src/androidMain/                   Android services, sherpa-onnx, Gemma, LFM3
  src/iosMain/                       iOS services
  src/desktopMain/                   desktop services, window, hermes smoke tool
  src/commonTest/                    logic tests (run on every target)
  src/desktopTest/                   Compose UI tests for the screens
  src/androidHostTest/               tests for Android-only helpers
androidApp/                  Android application (MainActivity, manifest)
iosApp/                      Xcode project hosting the shared framework
design/                      the approved design (HTML boards)
```

Adding a companion model later: implement `CompanionModel` (text in, streamed text out), mark its catalogue entry `writesText = true`, and return it from `VoiceEngines.companionModel`.

Adding a speech model later: implement `Transcriber` (PCM in, text out), which `PcmSpeechToText` wraps, or implement `SpeechToText` / `TextToSpeech` directly, then return it from `VoiceEngines.speechToText` / `textToSpeech`.

## Build and test

```bash
./gradlew :shared:desktopTest :shared:testAndroidHostTest   # logic and screen tests
./gradlew :shared:iosSimulatorArm64Test                     # logic tests on Kotlin/Native
./gradlew :androidApp:assembleDebug                         # Android APK
./gradlew :shared:run                                       # desktop window
```

iOS: open `iosApp/iosApp.xcodeproj` in Xcode and run the `iosApp` scheme (it builds the shared framework through Gradle).

`./gradlew :androidApp:assembleDebug -PsideBySide` builds the Android app under its own id and the name "Hermes Voice KMP", so it can be installed next to another build without touching that one's data.

Smoke-test a server from the command line (the key is read from the environment and never printed): run `dev.hermesvoice.tools.HermesSmokeKt` from the desktop source set with the server URL as its argument and `HERMES_API_KEY` set.

LFM3 on a debug build can be driven over adb; see the comment at the top of `androidApp/src/debug/kotlin/dev/hermesvoice/android/Lfm3DebugReceiver.kt`.

## Notes

- Cleartext HTTP is allowed because Hermes servers on a home LAN are normally plain HTTP.
- From the Android emulator, the host machine is `http://10.0.2.2:8642`.
- The API key is never written to preferences, logs or source.
- The Android app keeps the application id of the earlier Flutter build. Installed over it, it finds the downloaded models again and imports the settings and chat history once; the API key has to be entered again.
- sherpa-onnx's Android library is fetched by Gradle from the project's GitHub releases (see `settings.gradle.kts`).

## Contributing

Pull requests follow [CONTRIBUTING.md](CONTRIBUTING.md): screenshots for every UI change, a diagram for every logic change. Agent notes are in [AGENTS.md](AGENTS.md); project skills (raising a PR, running on Android with the `android` CLI, device journeys, the on-device models, and Google's official Android skills) are in `.claude/skills/`.
