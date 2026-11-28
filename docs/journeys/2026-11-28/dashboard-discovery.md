# Dashboard profile discovery on Redmi K20 Pro

The side-by-side app on Android 16 used the real Hermes API server and dashboard.

- Signed in to the dashboard from the phone. A newly created test profile appeared in the picker.
- Created a second test profile after sign-in. Closing and reopening the picker discovered it automatically.
- Entered the first test profile's separate API key and selected it successfully. Switched back to Personal and observed its existing chat.
- Force-stopped and reopened the app. The saved dashboard login and discovered profiles were available after restart. Selected Coding and opened its chat.

The dashboard sign-in screenshot was captured before entering credentials. The two newly created gateway profiles and their entries remain available for inspection.

The Coding chat was opened after restart. A prior synthetic marker was not visible, so this test does not assert that the pre-existing Coding transcript matched its earlier contents.
