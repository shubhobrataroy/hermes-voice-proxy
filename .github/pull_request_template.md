<!--
Read CONTRIBUTING.md before opening this PR.
UI change  -> Screenshots section is required.
Logic change -> Diagram section is required.
Delete a section only if it truly does not apply, and say why in one line.
-->

## Summary

<!-- What changes for the user, then how. A few lines. -->

## Screenshots

<!--
Required for any UI change. Commit PNGs to docs/screenshots/<feature>/ and link them by commit SHA
(the repo is private, so relative paths don't render):
<img src="https://github.com/shubhobrataroy/hermes-voice-proxy/blob/<sha>/docs/screenshots/<feature>/<name>.png?raw=true" width="250" alt="...">
Say where they came from: device or emulator, Android version, real or stand-in Hermes.
-->

| Before | After |
|---|---|
|  |  |

## Diagram

<!--
Required for any logic change. Mermaid renders on GitHub: stateDiagram-v2 for states,
sequenceDiagram for calls over time, flowchart for decisions/pipelines. Use names from the code
and mark what is new.
-->

```mermaid
flowchart LR
  A[before] --> B[changed step]:::new
  classDef new fill:#dff5e1,stroke:#2e7d32
```

## Where it differs from the design or the request

<!-- Or "None". -->

## Verified

- [ ] `./gradlew :shared:desktopTest :shared:testAndroidHostTest --no-configuration-cache` — N tests, 0 failures
- [ ] `./gradlew :androidApp:assembleDebug -PsideBySide --no-configuration-cache` — builds
- [ ] On device: <!-- device / emulator, Android version, what you did -->

## Not verified

<!-- Required. What you could not run: physical phone, a real voice turn, Gemma / LFM3, iOS, desktop window, TalkBack... -->
