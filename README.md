# Hermes Voice Proxy

A Flutter app that connects to a remote [Hermes Agent](https://github.com/NousResearch/hermes-agent) server and acts as its voice front end. Hermes replies in text; when the server has no voice of its own, the phone does the speech recognition and the speaking.

Android first. iOS project files exist but are untested.

## What works (milestone 2)

- **Connect** – enter server URL and API key, probe `/health`, `/v1/models` (auth) and `/v1/capabilities`; URL is kept in preferences, the key in the Android keystore.
- **Chat** – streamed `POST /v1/chat/completions` (SSE, keepalives, `X-Hermes-Session-Id` continuity, cancel, long waits), history kept on the phone.
- **Voice** – listen → think → speak loop, spoken sentence by sentence, tap-to-interrupt, hands-free re-listen.
- **Listening** – a Dart port of the Transcription SDK's `PhraseSegmenter` (`lib/voice/audio/phrase_segmenter.dart`) tells speech from noise with an adaptive noise floor, and closes a phrase after 700 ms of quiet. A turn rule in `lib/voice/engines/pcm_speech_to_text.dart` ends a turn only after 1.4 s of quiet following real words, so clicks, coughs and hum never become a turn. This applies to downloaded recognisers; the phone's built-in recogniser still does its own end-of-speech detection.
- **While Hermes works** – short spoken holding lines, and a live view of the agent's tool activity on the Voice screen. These are driven by real `hermes.tool.progress` stream events, with timed fallback lines (`lib/voice/thinking_narrator.dart`). Switch them off in Settings.
- **Voice companion** – when Gemma 4 E2B is installed, the same on-device model that listens also words the spoken updates from what the agent is really doing, and, once Hermes has finished, rewrites the written reply into a short script for the voice (`lib/voice/reply_voicer.dart`). Without it, replies are read as they arrive with code and tables reduced to a one-line mention. Switch it off with "Rewrite replies for listening" in Settings. Tried once on a OnePlus 11 (2026-11-12): a three-bullet Markdown reply became four plain sentences and the first one started 0.9 s after Hermes finished. The model-worded progress updates and translation of a non-English reply have only been unit-tested with a fake model.
- **Languages the voice cannot read** – every voice says which languages it reads. A reply in another language is translated by the companion model into one the voice speaks; failing that, the sentence is handed to the phone's own voice in the right language; failing that, the app says the reply is on the screen instead of reading noise (`lib/voice/spoken_text.dart`, `lib/voice/engines/language_routing_tts.dart`).
- **Models** – the Models screen is real. Downloads resume, files are checked against SHA-256, archives are unpacked, and a download can be paused or deleted. You choose the active voice and recogniser there. Model state survives a restart (`lib/models/`).
- **Settings** – voice route (Automatic / Always on-device / Always Hermes), hands-free, keep-awake, spoken language, and the thinking narration switch.

## Models

| Model | Kind | Size | Runtime |
| --- | --- | --- | --- |
| Piper · Lessac | Voice | 21 MB | `sherpa_onnx` |
| Kokoro | Voice | 132 MB | `sherpa_onnx` |
| Moonshine Tiny (English) | Recogniser | 124 MB | `sherpa_onnx` |
| Gemma 4 E2B (multilingual, including Bangla) | Recogniser and voice companion | 2.6 GB | LiteRT-LM, one engine shared by both jobs (`GemmaChannel.kt`); the transcription prompt comes from the Transcription SDK AAR in `android/app/libs/` |
| LFM3 Omni 2B | Speech in and out | – | Listed, but marked not available on the phone |

The phone's built-in voice and recogniser remain as no-download fallbacks. The app now needs Android 12 or newer (`minSdk` 31).

## Not done yet

- Interrupting by speaking. Tapping the button interrupts.
- The Hermes-native (Mac) voice route.
- iOS.

## Layout

```
lib/
  app/            app widget, shell with bottom nav, cross-feature providers
  core/           design tokens, theme, shared widgets, icons
  routing/        go_router configuration
  hermes/         API contract, HTTP + SSE client (pure Dart)
  connection/     connect / probe / restore controller
  settings/       AppSettings, stores, controller
  chat/           messages, conversation controller + store
  models/         model catalogue, download / verify / unpack manager
  voice/          SpeechToText / TextToSpeech interfaces, voice router,
                  session state machine, sentence splitter, thinking narrator,
                  reply voicer (spoken script, language checks)
    companion/    the on-device language model contract
    audio/        mic PCM stream, phrase segmenter
    engines/      system STT and TTS, sherpa-onnx voices and recogniser,
                  Gemma (LiteRT-LM), PCM adapter for transcribers
  features/       the screens
design/           the approved design (HTML boards)
tool/             hermes_smoke.dart – command-line check against a server
```

Adding a companion model later (LFM, say): implement `CompanionModel` (text in, streamed text out), mark its catalogue entry `writesText: true`, and return it from `companionModelProvider`.

Adding a speech model later: implement `Transcriber` (PCM in, text out) and wrap it in `PcmSpeechToText`, or implement `SpeechToText` / `TextToSpeech` directly, then override `speechToTextProvider` / `textToSpeechProvider`.

## Build and test

```bash
flutter analyze
flutter test
GRADLE_OPTS="-Dorg.gradle.configuration-cache=false" flutter build apk --debug
```

The `GRADLE_OPTS` part is only needed on machines whose `~/.gradle/gradle.properties` turns on the Gradle configuration cache globally; Flutter's Gradle plugin does not support it yet.

Smoke-test a server from the command line (the key is read from the environment and never printed):

```bash
HERMES_API_KEY=... dart run tool/hermes_smoke.dart http://192.168.1.10:8642
```

## Notes

- Cleartext HTTP is allowed (`usesCleartextTraffic`) because Hermes servers on a home LAN are normally plain HTTP.
- From the Android emulator, the host machine is `http://10.0.2.2:8642`.
- The API key is never written to preferences, logs or source.
