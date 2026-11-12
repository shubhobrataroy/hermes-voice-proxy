# Hermes Voice Proxy

A Flutter app that connects to a remote [Hermes Agent](https://github.com/NousResearch/hermes-agent) server and acts as its voice front end. Hermes replies in text; when the server has no voice of its own, the phone does the speech recognition and the speaking.

Android first. iOS project files exist but are untested.

## What works (milestone 1)

- **Connect** – enter server URL and API key, probe `/health`, `/v1/models` (auth) and `/v1/capabilities`; URL is kept in preferences, the key in the Android keystore.
- **Chat** – streamed `POST /v1/chat/completions` (SSE, keepalives, `X-Hermes-Session-Id` continuity, cancel, long waits), history kept on the phone.
- **Voice** – listen → think → speak loop using Android's speech recogniser and text-to-speech, spoken sentence by sentence, tap-to-interrupt, hands-free re-listen.
- **Settings** – voice route (Automatic / Always on-device / Always Hermes), hands-free, keep-awake, spoken language.
- **Models** – designed UI only; downloads are not implemented.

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
  voice/          SpeechToText / TextToSpeech interfaces, voice router,
                  session state machine, sentence splitter
    audio/        mic PCM stream, energy VAD
    engines/      system STT, system TTS, PCM adapter for future models
  features/       the five screens
design/           the approved design (HTML boards)
tool/             hermes_smoke.dart – command-line check against a server
```

Adding a speech model later (Whisper, Gemma 3n, LFM3 Omni): implement `Transcriber` (PCM in, text out) and wrap it in `PcmSpeechToText`, or implement `SpeechToText` / `TextToSpeech` directly, then override `speechToTextProvider` / `textToSpeechProvider`.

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
