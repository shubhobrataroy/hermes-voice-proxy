---
name: hermes-on-device-models
description: Check, benchmark and debug Hermes Voice Proxy's primary on-device models - Gemma 4 E2B (multilingual recogniser and voice companion, LiteRT-LM via the Transcription SDK AAR) and LFM3 Omni 2B (speech in and out, LiteRT graphs) - on the Android test phone. Use for any change to speech recognition, voices, the reply rewriter, model downloads or the engines under shared/src/androidMain, when asked to "test on the phone", "check Gemma", "check LFM3", measure speed, or when a model silently falls back to the phone's built-in voice.
---

# Gemma 4 E2B and LFM3 Omni on the phone

These two are the owner's primary models. Verify a speech change with them **first** and report their results first; the phone's built-in recogniser/voice and the sherpa-onnx models (Piper, Kokoro, Moonshine) are fallbacks.

Set the device and app up with the `hermes-run-on-android` skill. Use the **OnePlus 11** (`CPH2447`, 16 GB) — the emulator has no usable mic and is too slow for these models.

## The models

| Model | Files (under the app's `files/models/`) | Runtime | Notes |
| --- | --- | --- | --- |
| Gemma 4 E2B | `gemma-4-e2b/gemma-4-E2B-it.litertlm` (2.6 GB) | LiteRT-LM via `androidApp/libs/sbr-transcriber-litert-lm-release.aar` (`GemmaEngine`, one engine shared by recogniser and companion) | Stay on `litertlm-android` **0.17.1**: 0.18.1+ removed constructors the AAR calls |
| LFM3 Omni 2B | `lfm3-omni-2b/LFM3-Omni-2B_int8.litertlm` (3.2 GB) + `work/` | LiteRT 2.x graphs cut from the bundle by byte offset (`shared/src/androidMain/.../lfm3/`) | English only. First load unpacks ~5 GB into `work/` and takes minutes |
| LFM3 Omni 2B voice | `lfm3-omni-2b-voice/` | same | LFM3 speaks only when **both** parts are installed (each model folder has a `.installed` marker written by `FileModelManager`); otherwise the app quietly uses the phone's voice |

The `lfm3-omni-on-device` personal skill (if you have it) has the full LFM3 runtime write-up.

## Don't re-download what's already there

Models are big and the phone is shared. If another build of the app on the phone already has them, copy instead of downloading:

```bash
# from the main app to the side-by-side build (both debuggable)
adb shell "run-as dev.hermesvoice.hermes_voice_proxy tar -cf - -C files models" \
  | adb shell "run-as dev.hermesvoice.hermes_voice_proxy.kmp tar -xf - -C files"
```

Check free space first (`adb shell df -h /data`). Never delete model files you didn't put there.

## Quick checks in the app

1. Models tab → each model's **Test** button transcribes the bundled sample recording and shows load time and transcription time. Record both.
2. Models tab → make Gemma (or LFM3) the active recogniser; for LFM3 also the active voice.
3. Settings → Voice route **Always on-device**, then a real spoken turn on the Voice tab against a Hermes server. Note: did it hear you, did the companion rewrite the reply (Gemma), did LFM3 speak it.
4. Watch `adb logcat --pid=$(adb shell pidof dev.hermesvoice.hermes_voice_proxy.kmp)` for engine errors and fallbacks.

Baseline on the OnePlus 11 (Kotlin build, 2026-11-14), to spot regressions:

| | Load | 2.1 s sample |
| --- | --- | --- |
| Gemma 4 E2B recogniser | ~15 s | ~2.9 s |
| LFM3 Omni recogniser | ~9 s | ~2.4 s |
| LFM3 voice | LM load ~11 s, first audio ~1.7 s | ~1.2–1.5 s compute per second of speech (CPU) |

## LFM3 from adb, without the UI (debug builds)

`androidApp/src/debug/.../Lfm3DebugReceiver.kt` prints one JSON line per run to logcat tag `Lfm3Bench`. Its header comment has the exact commands; the receiver is in the app's own package, so for the side-by-side build use `-n dev.hermesvoice.hermes_voice_proxy.kmp/dev.hermesvoice.android.Lfm3DebugReceiver`. Ops: `load`, `asr` (`--es wav <path>`), `tts` (`--es text "..."`), `bench`, `stop`.

```bash
adb logcat -c && adb shell am broadcast -n <pkg>/dev.hermesvoice.android.Lfm3DebugReceiver --es op bench --es text "Hello there."
adb logcat -s Lfm3Bench
```

## Known behaviour to check for

- With a nonsense reply from Hermes, the Gemma companion has answered the user's question itself instead of rewording Hermes's reply. A change to `ReplyVoicer` prompts must be checked for this.
- Hands-free can pick up TV or video speech as a turn; that's accepted behaviour (the turn rule is 1.4 s quiet after real words), not a bug to fix unasked.
- Bangla goes to Gemma; LFM3 is English only. A reply in a language the voice can't read is translated, else handed to the phone's voice, else the app says it's on screen.

## Reporting

In the PR's Verified / Not verified sections, say per model: installed or not, Test button numbers, whether a live turn was run, on which phone. If you couldn't run Gemma or LFM3, say so plainly; don't let a fallback engine's success stand in for them.
