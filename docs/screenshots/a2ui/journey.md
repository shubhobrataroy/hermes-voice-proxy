# Journey: Choose a time in a reply

## Results

On a Redmi K20 Pro running Android 16, an authenticated Hermes server generated a card with **Sketch** and **Riddle** buttons. The saved user turn had choice origin, and its action identified the Sketch button on that card. The next assistant turn completed with a sketch prompt. The original card and the completed conversation had the same server session ID. The user recalled tapping Riddle, so this run verifies the recorded Sketch round trip and leaves the Riddle selection unverified. [Live follow-up on the K20 Pro](k20-live-sketch.png)

### Emulator with a stand-in server

All steps passed on the dedicated API 36.1 emulator using the synthetic stand-in server and the rebuilt side-by-side APK. An earlier build left the last display label below the viewport; the rebuilt app showed both labels without scrolling.

### Action: Tap the Chat tab ✅
- **Commands**: `adb -s emulator-5574 shell input tap 413 2244`

### Action: Enter "Show openings" in the message field and send it ✅
- **Commands**: `adb -s emulator-5574 shell input tap 458 2066`, `adb -s emulator-5574 shell input text 'Show%sopenings'`, `adb -s emulator-5574 shell input tap 958 1427`

### Action: Wait for the reply to finish ✅
- **Commands**: `android layout --device=emulator-5574 --pretty`

### Action: Verify that the answer shows two time choices, 10:00 AM and 2:30 PM ✅
- **Screenshot**: [choices](choices.png)
- **Comment**: Both choices were visible and exposed click actions.

### Action: Tap the 2:30 PM choice ✅
- **Commands**: `adb -s emulator-5574 shell input tap 460 975`

### Action: Wait for the next reply to finish ✅
- **Commands**: `android layout --device=emulator-5574 --pretty`

### Action: Verify that the user row shows 2:30 PM and Hermes asks what to schedule at that time ✅
- **Screenshot**: [chosen time](chosen-time.png)
- **Comment**: The user row and expected follow-up appeared; the original choices were disabled.

### Action: Enter "Show schedule" in the message field and send it ✅
- **Commands**: `adb -s emulator-5574 shell input tap 458 2066`, `adb -s emulator-5574 shell input text 'Show%sschedule'`, `adb -s emulator-5574 shell input tap 958 1427`

### Action: Wait for the reply to finish ✅
- **Commands**: `android layout --device=emulator-5574 --pretty`

### Action: Verify that the new card displays both times as ordinary text ✅
- **Screenshot**: [display](display.png)
- **Comment**: Both labels were visible without scrolling and had no click action.
