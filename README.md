<p align="center">
  <img src="docs/site/icon.svg" width="88" alt="Hermes Voice Proxy icon">
</p>

<h1 align="center">Hermes Voice Proxy</h1>

<p align="center">
  <b>Hermes thinks on your server. Your phone does the talking.</b><br>
  The voice front end for <a href="https://github.com/NousResearch/hermes-agent">Hermes Agent</a>: the phone listens and speaks on the device, and only text travels to the server.
</p>

<p align="center">
  <a href="https://shubhobrataroy.github.io/hermes-voice-proxy/">Website</a> ·
  <a href="#why-it-exists">Why</a> ·
  <a href="#screens">Screens</a> ·
  <a href="#what-it-does">Features</a> ·
  <a href="#models-android">Models</a> ·
  <a href="#build-and-test">Build</a> ·
  <a href="CONTRIBUTING.md">Contributing</a> ·
  <a href="LICENSE">Licence</a>
</p>

<p align="center">
  <img src="docs/site/voice-listening.webp" width="230" alt="Voice screen while listening: this phone listens, Hermes answers, this phone speaks">
  &nbsp;&nbsp;
  <img src="docs/site/voice-working.webp" width="230" alt="Voice screen while Hermes runs a command, with its tool activity listed">
  &nbsp;&nbsp;
  <img src="docs/site/chat.webp" width="230" alt="Chat screen with a streamed reply and a tool call">
</p>

## Why it exists

Hermes is a good harness for running and automating daily life, but it belongs on a server: it needs a server's computing power, and its own voice is limited and hard to customise. A phone is the opposite. It is always with you and has a microphone and a speaker, but it cannot run a whole agent harness.

So each machine does the job it is good at. You talk to the phone. The phone recognises and produces speech with models that run on the device, and talks to Hermes in text. Speech work moves off the server, and reaching Hermes from your pocket needs no typing.

```mermaid
flowchart LR
  you(["You"]) <-->|voice| phone["This phone<br>listens and speaks"]
  phone <-->|text only| hermes["Hermes server<br>thinks and acts"]
  classDef device fill:#DCF3EE,stroke:#0B7D70,color:#121317
  classDef server fill:#E8EBFD,stroke:#4A5FD6,color:#121317
  class phone device
  class hermes server
```

## Screens

Captures of the real Android build.

| Connect | Reply cards | Models | Servers |
| --- | --- | --- | --- |
| <img src="docs/site/connect.webp" width="200" alt="Connect screen with server address, API key and connection checks"> | <img src="docs/site/reply-cards.webp" width="200" alt="A Hermes reply offering two appointment times as buttons"> | <img src="docs/site/models.webp" width="200" alt="Models screen listing on-device voices and recognisers"> | <img src="docs/site/servers.webp" width="200" alt="Servers screen with four Hermes servers and their status"> |
| Enter the address and test it | Cards and choices you tap | Download and choose voices | Several servers, automatic switch |

The same story as a web page: **[shubhobrataroy.github.io/hermes-voice-proxy](https://shubhobrataroy.github.io/hermes-voice-proxy/)** (source in [`docs/index.html`](docs/index.html)).

## How it is built

A Kotlin Multiplatform app that connects to a remote [Hermes Agent](https://github.com/NousResearch/hermes-agent) server and acts as its voice front end. Hermes replies in text; when the server has no voice of its own, the phone does the speech recognition and the speaking.

The UI is Compose Multiplatform with Navigation 3. Android is the main target. iOS and desktop builds exist and share all logic and screens; see "Platforms" for what each one can do.

## What it does

- **Onboarding** – on first launch, six steps (Welcome, How it works, Permissions, Find your server, Voice setup, Ready) before the main screens. The app language can be switched to Bangla (per-app language); permissions are asked one card at a time; servers announced on the Wi‑Fi are listed and connected with the usual health check; "No server — use this phone only" makes the on-device model (Gemma 4 E2B) answer instead of Hermes; the voice step recommends models for the chosen languages from the model finder and downloads them in the background (WorkManager, optionally Wi‑Fi only); Ready offers suggestions that start a spoken turn. Skip jumps to Ready. A killed app resumes at the step it reached; installs that already have a server skip it; Settings → About → Replay onboarding shows it again (`onboarding/`, `ui/onboarding/`, diagram in [docs/diagrams/onboarding.md](docs/diagrams/onboarding.md)).
- **Connect** – enter server URL and API key, probe `/health`, `/v1/models` (auth) and `/v1/capabilities`; the URL is kept in preferences, the key in the platform keystore.
- **Hermes profiles** – tap the profile pill in Voice or Chat to switch. Choose **Manage profiles**, or open **Profiles** on a saved server, to find profiles from its Hermes dashboard. The picker refreshes a configured dashboard when it opens. The details show the dashboard's model, skills and SOUL.md excerpt when available. Selecting a profile connects directly using its saved key, or without a key when the gateway allows it. If the gateway requires a new key, enter it under the profile's connection settings. **Add profile** registers an existing route by name. Both tabs share the selection and restore each profile's local conversation and Hermes session after a restart. You can set a local voice, clear local chat, and confirm before ending a running voice turn. A standalone gateway on its own port can be saved as a separate server with its Default profile.
- **Chat** – streamed `POST /v1/chat/completions` (SSE, keepalives, `X-Hermes-Session-Id` continuity, cancel, long waits), history kept on the phone.
- **Reply cards** – Hermes can show information as a card or offer choices you tap to continue the current chat. Voice reads the accompanying prose. See [A2UI reply format](#a2ui-reply-format).
- **Voice** – listen → think → speak loop, spoken sentence by sentence, tap-to-interrupt, hands-free re-listen.
- **Listening** – `PhraseSegmenter` tells speech from noise with an adaptive noise floor and closes a phrase after 700 ms of quiet. A turn rule in `PcmSpeechToText` ends a turn only after 1.4 s of quiet following real words, so clicks, coughs and hum never become a turn. This applies to downloaded recognisers; the phone's built-in recogniser does its own end-of-speech detection.
- **While Hermes works** – short spoken holding lines, and a live view of the agent's tool activity on the Voice screen, driven by real `hermes.tool.progress` stream events with timed fallback lines (`ThinkingNarrator`). Switch them off in Settings.
- **Voice companion** – when Gemma 4 E2B is installed, the same on-device model that listens also words the spoken updates and, once Hermes has finished, rewrites the written reply into a short script for the voice (`ReplyVoicer`). Without it, replies are read as they arrive with code and tables reduced to a one-line mention. Switch it off with "Rewrite replies for listening" in Settings.
- **Languages the voice cannot read** – every voice says which languages it reads. A reply in another language is translated by the companion model into one the voice speaks; failing that, the sentence is handed to the phone's own voice in the right language; failing that, the app says the reply is on the screen instead of reading noise (`SpokenText`, `LanguageRoutingTextToSpeech`).
- **Models** – downloads resume, files are checked against SHA-256, archives are unpacked, and a download can be paused or deleted. You choose the active voice and recogniser there. Model state survives a restart.
- **Find the right model** – from the Models tab, three short steps (this phone, how you'll use it, your matches) suggest the listening model that fits: the phone's memory, chip and free space are read on the device, and the answers on speed, space, offline, uses, languages and question depth rank Gemma 4 E2B, LFM3 Omni and Moonshine Tiny, each with its reasons or what rules it out. A compare view times a sample recording on the downloaded models, and choosing one downloads it and makes it the active recogniser (`models/finder/`, `ui/finder/`).
- **Gateway context** – every chat request tells Hermes what the app is doing for that turn: whether the message was typed or spoken (and by which recogniser, in which language), whether the reply will be shown or spoken (which voice, which languages it reads, whether the companion model rewrites it, whether tool events are narrated, whether hands-free listens again), and how to word the reply for that. It goes as a `system` message Hermes reads and as flat strings in the request's `metadata` object (`GatewayContext`, diagram in `docs/gateway-context.png`).
- **Settings** – voice route (Automatic / Always on-device / Always Hermes), hands-free, keep-awake, spoken language, the thinking narration switch, and About → Replay onboarding.
- **Phone tools** – on Android, Hermes can set alarms and reminders on the phone through a small MCP server in the app (see "Phone tools for Hermes").

## A2UI reply format

The app advertises two A2UI v1.0 catalog IDs in its gateway system message and `metadata.reply_catalogs`. A Hermes model or adapter can produce a card through the existing streaming chat endpoint by writing a complete spoken answer followed by one `a2ui` fenced block. Each line in the block is a JSON message. A server that only sends prose works as before. Generation depends on the model following the request or an adapter supplying the envelopes.

The display catalog (`https://hermesvoice.dev/a2ui/display/v1`) supports `Card` with a child ID, `Column` with child IDs, and `Text` with literal text. For example:

````text
Your next appointment is at two thirty tomorrow.
```a2ui
{"version":"1.0","createSurface":{"surfaceId":"appointment","catalogId":"https://hermesvoice.dev/a2ui/display/v1"}}
{"version":"1.0","updateComponents":{"surfaceId":"appointment","components":[{"id":"root","component":"Card","child":"time"},{"id":"time","component":"Text","text":"Tomorrow · 2:30 PM"}]}}
```
````

The choices catalog (`https://hermesvoice.dev/a2ui/choices/v1`) also accepts `Button` with a child label, a `select` event and string-valued context. Give each choice its own ID. A typical button declaration is:

```json
{"id":"afternoon","component":"Button","child":"afternoonLabel","action":{"event":{"name":"select","context":{"slot":"14:30"}}}}
```

Attach the component to the tree rooted at `root` and include a `Text` node for `afternoonLabel`. The app supports one surface per reply, with a `createSurface` followed by an `updateComponents` message. The limit is 32 KiB, 64 nodes and eight levels. An incomplete or unsupported block falls back to its accompanying prose. Chat history preserves completed cards and Play again speaks their prose.

For interactive choices, the server supplies the usual `X-Hermes-Session-Id`. Tapping an eligible choice displays its label as a user turn and sends a serialized v1.0 `action` envelope in that turn's `content`, using the same session. Its fields identify the surface, source component, event, timestamp and choice context. A selection continues the conversation once. A stale or consumed choice remains readable in history.

[See how reply text, cards and choice actions travel between Hermes, Chat and Voice.](docs/diagrams/a2ui-replies.md)

The catalog IDs identify the app's supported subsets. The message definitions come from the [A2UI v1.0 specification](https://a2ui.org/specification/v1.0-a2ui/).

## Models (Android)

| Model | Kind | Size | Runtime |
| --- | --- | --- | --- |
| Kokoro | Voice | 132 MB | sherpa-onnx |
| Moonshine Tiny (English) | Recogniser | 124 MB | sherpa-onnx |
| Gemma 4 E2B (multilingual, including Bangla) | Recogniser and voice companion | 2.6 GB | LiteRT-LM, one engine shared by both jobs (`GemmaEngine`); the transcription prompt comes from the Transcription SDK AAR in `androidApp/libs/` |
| LFM3 Omni 2B | Speech in and out | 4.0 GB | LiteRT graphs (`shared/src/androidMain/.../lfm3/`) |

The phone's built-in voice and recogniser remain as no-download fallbacks. Earlier builds also offered the Piper · Lessac voice; it was removed because its training data (Blizzard 2013 Lessac) is licensed for research only, and the app deletes its files on start. Android 12 or newer (`minSdk` 31).

### Model and library licences

The model files are not in this repository. The app downloads them at runtime, and each comes with its own terms, which are separate from this project's licence. Check them before any commercial use.

| Component | Licence | Commercial use |
| --- | --- | --- |
| Gemma 4 E2B | [Apache 2.0](https://ai.google.dev/gemma/docs/gemma_4_license) | Yes. Google also publishes Gemma terms of use and a prohibited-use policy; check those too. |
| LFM3 Omni 2B | [LFM Open License v1.0](https://huggingface.co/litert-community/LFM3-Omni-2B-LiteRT/blob/main/LICENSE) | Only for organisations under US$10M annual revenue. Redistribution must include the licence and keep its notices. |
| Moonshine Tiny | [MIT](https://github.com/usefulsensors/moonshine/blob/main/LICENSE) | Yes |
| Kokoro | [Apache 2.0](https://huggingface.co/hexgrad/Kokoro-82M) | Yes |
| sherpa-onnx, LiteRT-LM | Apache 2.0 | Yes |
| Transcription SDK AAR (`androidApp/libs/`) | Closed source, all rights reserved | Only in builds of this app; see `androidApp/libs/README.md` |

## Phone tools for Hermes (MCP)

The app can run a small [MCP](https://modelcontextprotocol.io) server on the phone, so Hermes can act here. Switch on **Settings → Hermes on this phone → Alarms and reminders**; **Connect Hermes** then shows the block to add to `~/.hermes/config.yaml` (the phone's address, port 8765, and an access key), and **Scheduled** lists what is waiting, with a Cancel button for each.

```yaml
mcp_servers:
  phone:
    url: http://<phone-address>:8765/mcp
    headers:
      Authorization: "Bearer <access key>"
```

| Tool | What it does |
| --- | --- |
| `set_alarm` | Rings until dismissed. `time` (`HH:MM` or a date and time) or `in_minutes`, optional `label` and `repeat_days`. |
| `set_reminder` | A notification with `message` at `time` or after `in_minutes`, optional `repeat_days`. |
| `list_scheduled` | What is waiting, soonest first, with ids. |
| `cancel_scheduled` | Cancels one by id. |
| `get_phone_time` | The phone's date, time and time zone. |

How it is built:

- `PhoneTools` (`shared/src/commonMain/.../phonetools/`) is what the shared Settings screen sees: the status as a flow, the switch, a new key, cancel. A platform that has the tools returns one from `PlatformServices.phoneTools`; elsewhere the section is left out. The rest is Android code in `shared/src/androidMain/.../mcp/`, with `AndroidPhoneTools` as the bridge.
- `HttpServer` and `McpEndpoint` speak MCP over Streamable HTTP: one JSON reply per POST, no session, bearer key on every request. `ScheduleTools` holds the tools. All three are plain JVM code with host tests.
- `McpService` is a foreground service, so the server stays up while the app is in the background and comes back after a restart of the phone.
- `PhoneSchedule` keeps the alarms and reminders, arms them with `AlarmManager` and shows them as notifications. They belong to this app, not to the phone's Clock app: Android does not let a background app open Clock to set an alarm.

Limits: the phone and Hermes must be on the same network, and the address in the config has to be changed if the router gives the phone a new one (a fixed address in the router avoids that). Traffic is plain HTTP, like the Hermes API itself. Android only.

## Platforms

| | Android | iOS | Desktop (JVM) |
| --- | --- | --- | --- |
| Connect, chat, settings, all screens | yes | yes | yes |
| Built-in voice | `TextToSpeech` | `AVSpeechSynthesizer` | `say` on macOS |
| Built-in recogniser | `SpeechRecognizer` | `SFSpeechRecognizer` | no |
| Downloaded models | yes | no | no |
| Phone tools for Hermes (alarms, reminders) | yes | no | no |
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
    phonetools/   the contract for the phone's MCP server (alarms and reminders for Hermes)
    onboarding/   first-run state machine, permission mapping, voice-step recommendation
    ui/           theme, shared components, one package per screen
  src/commonMain/composeResources/   fonts (Inter, JetBrains Mono, Noto Sans Bengali), the sample
                                     recording, onboarding strings (values/, values-bn/)
  src/androidMain/                   Android services, sherpa-onnx, Gemma, LFM3, the MCP server
  src/iosMain/                       iOS services
  src/desktopMain/                   desktop services, window, hermes smoke tool
  src/commonTest/                    logic tests (run on every target)
  src/desktopTest/                   Compose UI tests for the screens
  src/androidHostTest/               tests for Android-only helpers
androidApp/                  Android application (MainActivity, manifest)
iosApp/                      Xcode project hosting the shared framework
design/                      the approved light design (six HTML artboards + canvas.json)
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

## Roadmap

- **Bangla copy:** the onboarding strings in `composeResources/values-bn/strings.xml` are still English, each marked `TODO(bn)`, waiting for a native speaker. The rest of the app's text is not in string resources yet.
- **Server discovery:** Hermes does not announce itself over mDNS yet, so the onboarding server list stays empty unless `_hermes._tcp` is published (for example with `avahi-publish-service`).
- **iOS and desktop:** the app language is remembered but not applied on iOS; desktop applies it on the next launch. Neither shows the nearby-devices or notifications cards.
- **On-device answers:** phone-only mode answers with the companion model and no tools; replies are limited to the last few turns.

## Contributing

Pull requests follow [CONTRIBUTING.md](CONTRIBUTING.md): screenshots for every UI change, a diagram for every logic change. Agent notes are in [AGENTS.md](AGENTS.md); project skills (raising a PR, running on Android with the `android` CLI, device journeys, the on-device models, and Google's official Android skills) are in `.claude/skills/`.

## Licence

Source-available, not open source; see [LICENSE](LICENSE). Anyone may fork and modify the code. Selling it or a fork commercially is allowed only if the full source, including the changes, is published under the same licence. The two owners, Shubhobrata Roy and Rahatul Aseaikin Shovo, are exempt and may sell closed-source versions. Downloaded models and third-party libraries keep their own licences (see [Model and library licences](#model-and-library-licences)).
