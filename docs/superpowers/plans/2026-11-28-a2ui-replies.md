# A2UI replies implementation plan

**Base** · `develop` at `807a1d50c72e47109360bbd6d0f4d71e3d6eb68e`, verified against remote `develop` on November 28, 2026.

**Goal** · Show a native card inside a Hermes chat reply while the spoken answer remains useful on its own. The owner selected both milestones for the first release on November 28, 2026. Choices are tappable and informational cards are display-only.

**Architecture** · Use the existing Kotlin Multiplatform conversation controller to separate prose from a bounded A2UI surface before text reaches either Chat or Voice. Render the surface with shared Compose components. Keep the current Ktor chat-completions transport and preferences store.

**Protocol reference** · Pin fixtures to A2UI v1.0. The framing below is a proposed convention between Hermes and this app. The upstream specification defines the messages inside that convention. [A2UI specification](https://a2ui.org/specification/v1.0-a2ui/)

## What each milestone delivers

| | Display-only | Tap to continue |
|---|---|---|
| Example reply | Hermes says “You have two openings tomorrow, at ten and two thirty.” The card lists both times. | The same card presents each time as a button. |
| Next turn | The user types or says “Two thirty.” | One tap adds “2:30 PM” to Chat and sends the selection to Hermes in that session. Hermes can then ask what to schedule. |
| Integration to prove | A real Hermes endpoint can emit the agreed reply format. | Hermes can also interpret the action and continue with the right choice. |

Build tasks 1–3 first. A display-only release can go directly to task 5. Task 4 adds interactive choices. The example selects a time and starts a conversation about it. Scheduling an event would be a separate user request.

## Implementation record

Both milestones were implemented on `codex/a2ui-replies`. The shared Compose renderer handles the four supported component types. The gateway identifies a tap as `input_mode=choice`. Choice dispatch waits for the consumed state to be saved, and desktop history uses an atomic file replacement to accommodate cards larger than the JVM preferences limit.

**Verified** · 489 desktop tests and 420 Android host tests passed. The side-by-side Android debug APK built. On an Android 36.1 emulator, tapping 2:30 PM sent the expected component and context in the same session and produced a follow-up. The informational card presented ordinary text. The emulator used a synthetic server. [Journey and screenshots](../../screenshots/a2ui/journey.md)

**Live verification** · On a Redmi K20 Pro, an authenticated Hermes server generated a Sketch/Riddle card and responded to the recorded Sketch selection in the originating session. [Phone screenshot](../../screenshots/a2ui/k20-live-sketch.png)

**Not verified** · The Riddle follow-up, iOS simulator, TalkBack, Gemma 4 E2B, LFM3 Omni and audible playback on physical hardware were not exercised in this run.

## Constraints and review focus

Use shared Compose, existing theme tokens and the existing text route for voice. Keep keys, tokens, transcripts, payloads and reply text out of logs and real user data out of fixtures and screenshots. Run implementation work on a feature branch from `develop`.

Focus review on split delimiters leaking into speech, malformed surfaces losing a valid answer, one corrupt saved card losing chat history, stale taps cancelling another turn, and retrying an action after a session expires. The tasks below assign tests to each case.

## 1. Establish the Hermes reply contract

- [ ] Capture a synthetic Chat baseline screenshot from `develop` before changing the UI. Use the side-by-side Android build.
- [ ] In `README.md`, document a short, independently useful prose answer followed optionally by one line-delimited Markdown fence tagged `a2ui`. Inside it, send one complete v1.0 JSON envelope per line. One reply owns one surface. The initial profile accepts `createSurface` then `updateComponents`, with literal values and a root component. Use a versioned project catalog ID covering Card, Column and Text. Define a second catalog ID for the interactive profile that also accepts Button with an event and literal context. Declare these profiles as subsets. Unsupported versions, catalogs and features use the prose fallback.
- [ ] Put an example of each profile in shared test fixtures. Validate the envelopes and component shapes against the pinned upstream schemas and the declared catalog. Include the exact request note, a synthetic time-choice reply and the expected outgoing action in the contract test. Evaluate the official Compose renderer against the project's Android, desktop and iOS targets. Reuse it if it supports the necessary common targets and profile, otherwise implement the small component mapping in common code.
- [x] Try the contract through a development Hermes endpoint with synthetic prompts and no payload logging. A stand-in server can prove client behavior. Record live producer compatibility separately. If Hermes needs explicit server configuration or an adapter to produce these messages, document the requirement before enabling the capability for users.

## 2. Decode and persist one reply without disrupting speech

Kotlin paths below are relative to `shared/src/commonMain/kotlin/dev/hermesvoice/`. Logic tests use matching packages under `shared/src/commonTest/kotlin/dev/hermesvoice/`.

- [ ] Create `chat/a2ui/ReplyDecoder.kt` and `chat/a2ui/ReplySurface.kt`. Give each HTTP attempt its own decoder. `push(delta: String)` emits prose immediately except for a possible delimiter prefix. A completed top-level tagged fence produces a validated surface. Recognize ordinary Markdown code fences so examples nested inside them stay literal. Preserve surrounding prose and Unicode across arbitrary SSE chunk boundaries.
- [ ] Bound encoded UI data to 32 KiB per turn, 64 component nodes and 8 levels of nesting as proposed client limits. Check limits before recursive traversal. Resolve component IDs after collecting the block. Reject duplicate IDs within one update, cycles, unresolved children and unsupported components. On malformed, oversized or unfinished UI, discard the block while retaining prose outside it. Use bounded discard mode for oversized blocks.
- [ ] In `chat/ConversationController.kt`, route `ChatTextDelta` through the decoder before either updating `ChatMessage.text` or sending to the voice channel. Finalize once on completion. Clear pending UI on abort, failure, retry or a new conversation. A valid card without accompanying prose gets a readable summary derived from its text labels. Keep the existing empty-reply failure for unusable content without prose. Leave tool progress and reasoning on their own event paths.
- [ ] Add an optional validated surface to `chat/ChatMessage.kt`. Save it with the completed assistant row. Decode that field independently so invalid optional data drops only that surface. Preserve the existing `conversation_v1` store, 200-row retention and pending-to-cancelled restore rule in `chat/PrefsConversationStore.kt`. Build ordinary outgoing assistant history from readable text.
- [ ] In `ReplyDecoderTest`, cover every split point in a fixture, split CRLF, Unicode, untagged JSON, Markdown examples, invalid version, oversize, missing close and cyclic references. In `ConversationControllerTest`, feed text, tools and a split block through the real event handler. Assert the collected voice deltas join to the prose alone. Cover cancel, late events, expired-session retry and a new turn. In `ChatMessageTest` and `ConversationStoreTest`, round-trip a valid card, an old text-only record and one corrupt card beside a valid message.

## 3. Ship the display-only card

- [ ] Add `ui/chat/ReplySurfaceCard.kt` and call it from `AssistantMessage` in `ui/chat/ChatScreen.kt`. Keep the summary available for replay and accessibility. Render the validated component tree inline when the reply completes. Give the list a natural reading order, allow wrapping at large font scales and avoid reading duplicated labels to a screen reader.
- [ ] In `gateway/GatewayContext.kt`, advertise the supported display profile in the system note with a compact valid example. Bump `GatewayContext.VERSION` for the changed contract. If using request metadata, keep the existing ceiling of 16 flat string keys and 512 characters per value. The spoken-turn instruction should include enough detail for someone to answer without looking at the screen.
- [ ] Extend `GatewayContextTest` for typed and spoken turns. In desktop `ui/chat/ChatScreenTest.kt`, assert that ordinary replies still show, both example times are readable, no time is clickable and a malformed card leaves the summary. Verify replay uses the summary. In `voice/VoiceSessionTest.kt` and `voice/VoiceSessionVoicerTest.kt`, cover streamed speech and the companion rewrite path with the decoded reply. Neither receives the UI block.

## 4. Add tap-to-continue if selected for release

- [ ] Extend the catalog and gateway note to advertise choices only after the action path is available. Use conversational selection events with literal context for this milestone. The renderer looks up the chosen component in the validated surface.
- [ ] Add `selectReplyChoice(messageId: String, componentId: String)` to `ConversationController` and wire it through `App.kt` and `ChatScreen.kt`. Accept a tap only for the latest completed assistant turn, in the originating session and while idle. Atomically consume its choices before starting the next turn. Older cards remain readable. A tap can never interrupt an active voice or typed turn.
- [ ] Show the selected time as a normal user row. Build a v1.0 renderer-to-agent action from the selected component, surface, event name, literal context and timestamp. Send it as serialized content in the next user message on the existing chat-completions endpoint under the documented Hermes convention. Keep that wire representation separate from the visible label. Carry the same session ID and preserve the meaning of the selected choice when rebuilding history.
- [ ] Apply the existing automatic 404/410 session reset only to ordinary turns. An expired action session should tell the user to request fresh choices. On an ambiguous network failure, offer a typed follow-up and keep the original choices consumed across restore. Suppress the existing generic retry control for such action turns. Enable only conversational selection in the advertised catalog.
- [ ] Extend controller, persistence, HTTP request and desktop screen tests. Use identical visible labels with distinct context to verify selection by ID. Assert a double tap sends one request, a busy or historical card sends none, session loss causes no resend, and restore does not re-enable consumed choices. Complete a synthetic two-turn exchange where tapping “2:30 PM” produces the expected follow-up.

## 5. Verify the selected milestone

- [ ] Run `./gradlew :shared:desktopTest :shared:testAndroidHostTest --no-configuration-cache` and `./gradlew :androidApp:assembleDebug -PsideBySide --no-configuration-cache`. On Windows use `.\gradlew.bat`. On a Mac, run `./gradlew :shared:iosSimulatorArm64Test --no-configuration-cache` and check the card in the iOS host.
- [ ] Use the repository Android and journeys skills to exercise ordinary typed chat, a structured reply, fallback, replay and reopening history. For the interactive milestone, tap a choice and inspect the next turn. Try Gemma 4 E2B and LFM3 Omni where installed and record which speech paths ran.
- [ ] For an implementation PR into `develop`, follow `CONTRIBUTING.md` and `hermes-raise-pr`. Include before/after Android screenshots using synthetic data, a Mermaid sequence diagram tracing Hermes → decoder → Chat/Voice and the optional action return, and an honest **Not verified** section distinguishing a real Hermes exchange from a stand-in.
