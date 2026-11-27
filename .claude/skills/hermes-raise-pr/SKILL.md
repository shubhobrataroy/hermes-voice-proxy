---
name: hermes-raise-pr
description: Prepare and open a pull request for Hermes Voice Proxy the way the owner expects - tests and Android build, screenshots committed and embedded for every UI change, a Mermaid diagram for every logic change, and a description with Verified and Not verified sections. Use whenever you are about to create a PR, push a branch for review, or update a PR's description in this repo, and when the user says "create a PR", "raise a PR", "open a PR with screenshots" or "PR with a diagram".
---

# Raise a PR in Hermes Voice Proxy

The rules are in `CONTRIBUTING.md` at the repo root. Read it once, then do these steps in order. Do not open the PR until every step that applies is done.

## 1. Decide what the PR needs

Look at the diff against the base (`git diff --stat origin/develop...HEAD`, or the base the user named):

- Any file under `shared/src/commonMain/kotlin/dev/hermesvoice/ui/`, `nav/`, `composeResources/`, `androidApp/src/main/res/`, the manifest, or user-visible strings → **UI change → screenshots**.
- Any other behaviour change (voice session, routing, Hermes client/SSE, models, settings logic, platform services, threading) → **logic change → diagram**.
- Both → both. Docs-only or build-only → neither, but say so.

## 2. Tests and build

```bash
./gradlew :shared:desktopTest :shared:testAndroidHostTest --no-configuration-cache
./gradlew :androidApp:assembleDebug -PsideBySide --no-configuration-cache
```

Record the test counts (from `shared/build/test-results/**/TEST-*.xml` or the Gradle output). Fix failures; never delete a test to pass. Run them in the background if they take more than ~2 minutes.

## 3. Screenshots (UI change)

Use the `hermes-run-on-android` skill to install the side-by-side build and drive it. For each changed screen and state:

```bash
mkdir -p docs/screenshots/<feature>
android screen capture -o docs/screenshots/<feature>/<screen>-<state>.png
```

- **Look at every PNG** with your image viewer before using it: right screen, right state, no key or secret visible, nothing half-loaded.
- For "before" images, check out the base in a separate worktree, build and capture there, or note that the screen is new.
- A state the emulator can't reach (a spoken voice turn) may be rendered headlessly on desktop from the real composable; label it "rendered on desktop, not from a device" in the PR.
- Keep files small (phone width, PNG). Commit them on the PR branch, then push.

Embed them by the commit SHA that contains them (the repo is private; relative paths don't render):

```bash
SHA=$(git rev-parse HEAD)
echo "<img src=\"https://github.com/shubhobrataroy/hermes-voice-proxy/blob/$SHA/docs/screenshots/<feature>/<file>.png?raw=true\" width=\"250\" alt=\"<caption>\">"
```

Put them in a table, 2–3 per row, a header cell naming screen and state, and a line saying where they came from (device, Android version, real or stand-in Hermes).

## 4. Diagram (logic change)

Write Mermaid in the PR body:

- States → `stateDiagram-v2`; calls over time (app ↔ Hermes ↔ engines) → `sequenceDiagram`; decisions, fallbacks, pipelines → `flowchart`; new types and dependencies → `classDiagram` or `flowchart`.
- Only what the PR touches, plus one step either side. Mark new/changed nodes (`:::new` + `classDef new fill:#dff5e1,stroke:#2e7d32`).
- Use code names (`VoiceSessionController`, `ReplyVoicer`, `LanguageRoutingTextToSpeech`) so the reviewer can find them.
- Check it against the code, line by line: every arrow must be something the code does.
- Check it parses: paste it into a scratch `.md` and render it (GitHub preview, or `npx -y @mermaid-js/mermaid-cli -i x.md -o x.svg` if available). A diagram that fails to render is a missing diagram.
- If it documents something lasting (architecture, a state machine), also commit it to `docs/diagrams/<topic>.md`.

## 5. Write the description

Fill `.github/pull_request_template.md`. Write it to a scratch file and pass it with `gh pr create --body-file`, so Markdown and HTML survive.

- Summary: user-visible change first, then how.
- Screenshots / Diagram as above.
- Where it differs from `design/` or from the request, and why.
- Verified: exact commands, test counts, what was done on which device.
- Not verified: everything you didn't run (physical phone, real voice turn, Gemma/LFM3, iOS, desktop window, TalkBack). Never leave it empty unless everything was truly run.
- End with the attribution line your harness gives.

## 6. Open it

```bash
gh pr create --base develop --head <branch> --title "<plain user-facing title>" --body-file <file>
```

Then open the PR page (or `gh pr view --web`) and check that every image loads and every Mermaid block renders. Fix and `gh pr edit --body-file` if not.

## Never

- Embed a screenshot that shows the API key or a token.
- Claim something was verified that wasn't.
- Push to `main` or merge the PR yourself unless the user says so.
