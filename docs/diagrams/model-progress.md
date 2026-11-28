# On-device voice progress

The Voice screen waits for `SpeechToText.prepare()` before showing Listening. The voice picker reports model loading and audio preparation separately. Its Playing state follows the playback-start callback when the engine provides one.

```mermaid
flowchart TD
    subgraph Listen["VoiceSession"]
        Idle["Ready"] -->|Talk| LoadRecognizer["preparing · SpeechToText.prepare()"]:::new
        LoadRecognizer -->|Ready| ListenReady["listening · SpeechToText.listen()"]
        LoadRecognizer -->|Cancel, End, mute or failure| Idle
    end

    subgraph Preview["VoicePreview"]
        PreviewIdle["Preview button"] -->|Preview| LoadVoice["loading · TextToSpeech.prepare()"]:::new
        LoadVoice -->|Ready| PrepareAudio["preparing · TextToSpeech.speakPreview()"]:::new
        PrepareAudio -->|Playback starts| Playing["playing"]:::new
        Playing -->|Playback ends| PreviewIdle
        PrepareAudio -->|Completes without a playback-start event| PreviewIdle
        LoadVoice -->|Failure| PreviewError["Preview button and voice error"]
        PrepareAudio -->|Failure| PreviewError
        Playing -->|Failure| PreviewError
        PreviewError -->|Retry| LoadVoice
        LoadVoice -->|Stop| PreviewIdle
        PrepareAudio -->|Stop| PreviewIdle
        Playing -->|Stop| PreviewIdle
    end

    classDef new fill:#dff5e1,stroke:#2e7d32,color:#172b1a
```
