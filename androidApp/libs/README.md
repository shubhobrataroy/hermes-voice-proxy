`sbr-transcriber-litert-lm-release.aar` is a prebuilt copy of the
Transcription SDK library (`:sbr-transcriber-litert-lm`, commit 9bb6166,
built 2026-10-04). The app uses its `LiteRtEngine` (Gemma on LiteRT-LM) for
on-device multilingual transcription. Rebuild it in that project with
`./gradlew :sbr-transcriber-litert-lm:assembleRelease` and copy it here to
update. Its transitive dependencies are declared in `../build.gradle.kts`.
