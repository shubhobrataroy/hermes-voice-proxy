# Raising a pull request

This guide is for everyone who opens a PR here: people and coding agents (Claude Code, Codex, Gemini and the rest). Agents follow it exactly; [AGENTS.md](AGENTS.md) points them here.

A PR is not ready for review until a reviewer can see what changed **without checking out the branch**:

- **UI change → screenshots.** Every screen, state or component you changed, as it looks after the change. Before/after when you changed something that already existed.
- **Logic change → a diagram.** The flow, state machine or sequence you added or changed, drawn so the reviewer can check it against the code.
- A change that is both needs both.

A PR that is missing them gets sent back, whoever opened it.

## 1. Branch and base

- Cut feature branches from `develop` and open the PR into `develop`. Only release merges and fixes the owner asks for go into `main`.
- One topic per PR. Split unrelated changes.
- Title: what the user gets, in plain words ("Find the right model: three-step journey on the Models tab"), not the code ("Add FinderKey").

### Android beta releases

Every push to `main` runs the desktop and Android host tests and publishes the signed APK for the pushed commit as a GitHub prerelease. Testers can install the `.beta` package alongside their existing Hermes Voice app. Later betas update that installation in place.

PRs into `develop` run the same tests and assemble the beta APK. Signing and publishing run only on pushes to `main`. The release notes include the installation instruction and GitHub's generated summary of merged PRs since the previous beta in the commit history.

The first APK is `v0.0.1-beta.1`. Subsequent tags use `v<versionName>-beta.<versionCode>`, with the Actions run number plus one as the Android version code. Rerunning a job keeps its build number. To change the beta version name, edit `androidApp/build.gradle.kts`.

The workflow reads two repository Actions secrets, `ANDROID_BETA_KEYSTORE_BASE64` (base64-encoded PKCS12 keystore with the alias `beta`) and `ANDROID_BETA_KEYSTORE_PASSWORD` (the store and key password). Keep a backup of the original signing key so future APKs can update existing beta installations.

## 2. Before you open it

```bash
./gradlew :shared:desktopTest :shared:testAndroidHostTest --no-configuration-cache   # logic and screen tests
./gradlew :androidApp:assembleDebug -PsideBySide --no-configuration-cache            # Android build
```

`--no-configuration-cache` is needed on the owner's Mac (a global Gradle setting conflicts). Add tests for new logic (`shared/src/commonTest`) and new screens (`shared/src/desktopTest`). Never delete a test to make the build pass; say so in the PR if you changed one.

Then run the change on Android (emulator or phone) — that is also where your screenshots come from. See [`.claude/skills/hermes-run-on-android`](.claude/skills/hermes-run-on-android/SKILL.md).

## 3. Screenshots (UI changes)

**What counts as a UI change:** anything under `shared/src/commonMain/kotlin/dev/hermesvoice/ui/`, `nav/`, `composeResources/`, the Android theme/manifest/styles, or wording the user sees.

**What to capture**

- Each screen you touched, in the state you changed (empty, loading, error, filled, scrolled further down, dialog or sheet open).
- Before and after when you changed an existing screen. Capture "before" from `develop` first.
- Light/dark or small/large width only if your change affects them.

**How to capture** (preferred first):

1. **Real Android build** on the emulator `HermesVoice_API36` or a phone, with the `android` CLI:
   ```bash
   android screen capture -o docs/screenshots/<feature>/<screen>-<state>.png
   ```
2. **Headless desktop render** of the real composable, only when a state can't be reached on a device (for example a spoken voice turn on the emulator). Label it in the PR as "rendered on desktop, not from a device".
3. Never a mock-up, design board or edited image presented as the app.

**Where they go**

- Commit the PNGs to the PR branch under `docs/screenshots/<feature>/` (kebab-case names: `voice-ready.png`, `models-more.png`). Keep each under ~500 KB; phone width is fine.
- The repo is private, so plain relative paths don't render in the PR body. Link them by commit SHA with `?raw=true`:
  ```html
  <img src="https://github.com/shubhobrataroy/hermes-voice-proxy/blob/<commit-sha>/docs/screenshots/<feature>/voice-ready.png?raw=true" width="250" alt="Voice, ready">
  ```
- Lay them out in a table, two or three per row, each with a caption naming the screen and state.
- Say where each came from: device model or emulator, Android version, real or stand-in Hermes server.

## 4. Diagrams (logic changes)

**What counts as a logic change:** voice session states, routing (`VoiceRoute`, language routing), listening/turn rules, Hermes API/SSE handling, model download/verify/unpack, persistence, platform services, threading or anything that changes what happens in what order.

**What to draw** — pick the type that matches the change:

| Change | Diagram |
| --- | --- |
| New or changed states (`VoiceSessionState`, download state) | `stateDiagram-v2` |
| Calls between app, Hermes and on-device engines over time | `sequenceDiagram` |
| A decision or pipeline (route choice, fallback chain) | `flowchart` |
| New modules, interfaces or who-depends-on-whom | `flowchart` / `classDiagram` |

**How**

- Write it in **Mermaid** inside the PR body. GitHub renders it, and the source stays reviewable as text.
- Show only what the PR touches, plus one step either side for context. Mark what is new or changed (for example `:::new` with a `classDef`, or a note).
- Use the names that are in the code (`ReplyVoicer`, `PcmSpeechToText`), so the reviewer can find them.
- If the diagram should outlive the PR (architecture, a state machine people will come back to), also commit it to `docs/diagrams/<topic>.md`.
- An image (PNG/SVG) is fine when Mermaid can't express it; commit it under `docs/diagrams/` and link it like a screenshot.

Example:

````markdown
```mermaid
sequenceDiagram
  participant U as User
  participant S as VoiceSession
  participant H as Hermes
  participant C as ReplyVoicer (Gemma)
  U->>S: speaks (turn ends after 1.4 s quiet)
  S->>H: POST /v1/chat/completions (SSE)
  H-->>S: hermes.tool.progress
  S-->>U: holding line
  H-->>S: reply done
  S->>C: rewrite for listening
  C-->>S: short script
  S-->>U: speaks
```
````

## 5. The PR description

Use the template ([`.github/pull_request_template.md`](.github/pull_request_template.md)); it opens automatically. Fill every section; delete one only when it truly does not apply and say why.

- **Summary** — what changed for the user, then how, in a few lines.
- **Screenshots** / **Diagram** — as above.
- **Where it differs** from the design boards in `design/` or from what was asked, and why.
- **Verified** — the exact commands, test counts, and what you did on which device.
- **Not verified** — what you could not run (no physical phone, no real voice turn, iOS not run, a model not downloaded). This section is required; an empty one means you claim everything was checked.

Write plainly. Do not claim the app does something it does not (for example that Hermes picks a model, or that battery use was measured).

## 6. Rules that always apply

- Never put the Hermes API key, tokens or anything from `~/.hermes/.env` in code, logs, screenshots or the PR. Crop or blur a screenshot that shows the key field filled.
- Don't log transcripts or reply text.
- Gemma 4 E2B and LFM3 Omni are the primary on-device models. A change that touches speech must say how it behaves with them, and should be tried with them first; the built-in and sherpa-onnx engines are fallbacks.
- Several sessions share the OnePlus 11 test phone. Install the `-PsideBySide` build (app id `dev.hermesvoice.hermes_voice_proxy.kmp`), not over the main app, and don't wipe app data or models you didn't create.

## Checklist for agents

Before you call `gh pr create`:

- [ ] Base is `develop` (or what the owner said).
- [ ] Tests and the Android build pass; counts are in the PR.
- [ ] UI changed → PNGs committed under `docs/screenshots/<feature>/` and embedded by commit SHA.
- [ ] Logic changed → a Mermaid diagram in the PR body.
- [ ] "Not verified" says honestly what wasn't run.
- [ ] No secrets in the diff, the screenshots or the body.
- [ ] PR body ends with the attribution line your harness asks for.

The [`hermes-raise-pr`](.claude/skills/hermes-raise-pr/SKILL.md) skill walks an agent through all of this.
