`sbr-transcriber-litert-lm-release.aar` is a prebuilt copy of the
Transcription SDK library (`:sbr-transcriber-litert-lm`, commit 9bb6166,
built 2026-10-04). The app uses its `LiteRtEngine` (Gemma on LiteRT-LM) for
on-device multilingual transcription. Rebuild it in that project with
`./gradlew :sbr-transcriber-litert-lm:assembleRelease` and copy it here to
update. Its transitive dependencies are declared in `../build.gradle.kts`.

## Licence

The Transcription SDK is closed source. Copyright (c) 2026 Shubhobrata Roy,
all rights reserved. Its source is in a private repository and is not
published with this project.

The AAR is shipped here only so that this app can be built. Whatever licence
this repository carries does not cover the AAR. You may not extract, modify,
redistribute or reuse it outside builds of this app without written permission
from the copyright holder.

The AAR depends on these third-party libraries, which are fetched from Maven
under their own licences and are not part of the AAR: LiteRT-LM
(`com.google.ai.edge.litertlm`, Apache-2.0), Ktor, kotlinx.coroutines and
kotlinx.serialization (Apache-2.0), and AndroidX Core (Apache-2.0).
