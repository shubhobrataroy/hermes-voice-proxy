---
name: hermes-journeys
description: Run Hermes Voice Proxy's user journeys (XML test scripts in this skill's journeys/ folder) on an Android emulator or phone with the `android` CLI, and write a pass/fail report with screenshots. Use before raising a PR that touches screens or navigation, when asked to "run the journeys", "smoke test the app", "check the app end to end on a device", or when adding a journey for a new feature.
---

# Hermes journeys

A journey is an XML list of `<action>`s that a person would do, checked on a real device. They are the device-level smoke tests for this app; the Compose UI tests in `shared/src/desktopTest` are the unit-level ones.

Before running one, read `.claude/skills/android-cli/references/journeys.md` and `interact.md` and follow them exactly. Set the app up with the `hermes-run-on-android` skill (side-by-side build, a Hermes server it can reach).

## Journeys

| File | Covers | Needs |
| --- | --- | --- |
| `journeys/connect.xml` | First run: enter server, test connection, start | Fresh install of the side-by-side build, a reachable Hermes |
| `journeys/tabs.xml` | Bottom bar: every tab opens its screen, back goes home | Connected app |
| `journeys/typed-chat.xml` | Typed message, streamed reply, new conversation | Connected app, Hermes that answers |
| `journeys/a2ui-choices.xml` | Tap a time choice, receive its follow-up, view a display-only card | Connected app, synthetic A2UI replies described in the journey |
| `journeys/models.xml` | Models tab lists voices and recognisers with sizes; free space shown | Connected app |
| `journeys/settings.xml` | Voice route options, spoken language sheet | Connected app |

`{{SERVER_URL}}` in a journey means the URL from the `hermes-run-on-android` table. The API key is never written in a journey; if the server needs one, enter it as that skill describes, outside the journey report.

## Running

1. Evaluate each `<action>` in order, exactly as written. The XML is the truth: if the app disagrees, the journey fails.
2. Capture a screenshot at each "Verify" step into `docs/journeys/<date>/<journey>/` (or a scratch folder if it won't go in a PR).
3. Write the report as `journeys.md` describes, one file per journey, and list the failures in your reply.

Keep troubleshooting to a minimum while running: report, don't fix. Fixing is a separate step.

## Adding a journey

When a PR adds a screen or flow, add or update a journey in `journeys/` in the same PR. Rules:

- Describe what the user sees and does ("Tap the Send button"), using the visible labels. Compose test tags are not visible to `android layout`.
- Where wording differs between branches, describe the control ("the button that starts the voice session") rather than quoting a label that may change.
- One flow per file, a `<description>` saying what it needs set up first.
- No secrets, no personal URLs: use `{{SERVER_URL}}`.
