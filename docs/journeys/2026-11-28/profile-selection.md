# Hermes profile selection on Redmi K20 Pro

The side-by-side Android 16 app connected to Hermes Agent 0.23.4 on one multiplexed gateway. Two fresh named profiles used separate credentials and the routes `/p/k20-personal` and `/p/k20-coding`.

| Action on the phone | Result |
| --- | --- |
| Open the picker from Chat, select Personal, send a test word, then select Coding and send a different word. | Both profiles received a reply. Each profile’s gateway session contained its own word. Each excluded the other word. |
| Send a follow-up to Coding, switch back to Personal from Voice, open Chat, then send a Personal follow-up. | The picker returned to the tab that opened it. Each follow-up reached the profile’s original remote session. |
| Force-stop the app, reopen it, and revisit both profiles. | The selected profile survived restart. Both saved message lists and both session IDs matched their snapshots from before the restart. The earlier default chat also remained intact after upgrade. |
| Start a Coding voice turn using a prerecorded phrase. | Moonshine Tiny decoded the audio on the K20 Pro. The app sent the recognized words in Coding’s existing session, received the reply and completed speech playback. The regular app displayed the spoken exchange only in Coding after reinstall. |
| Open the picker while listening, try to select Personal, then end the turn and switch. | The picker explained why switching was blocked. The same selection succeeded after End. |
| Try a wrong key for Coding and add a route the gateway does not serve. | Both attempts showed an error. The selected profile and both conversation snapshots stayed intact. |

For the routing check, the phone’s saved session ID was matched to the same session in each profile’s gateway database and authenticated session endpoint. Only comparisons were recorded. Screenshots show the picker, an empty chat, idle Voice and a failed connection with an empty key field.

The voice run used a temporary test APK that supplied one prerecorded 16 kHz mono PCM stream at the microphone boundary. Recognition, the Voice controller, network requests, persistence, and reply playback ran on the phone. The final installation uses the regular microphone and the original recognizer selection.

[Chat](../../screenshots/profile-selection/chat-personal-k20.png) · [Voice](../../screenshots/profile-selection/voice-coding-k20.png) · [Profile picker](../../screenshots/profile-selection/picker-k20.png) · [Unavailable profile](../../screenshots/profile-selection/unavailable-k20.png)

## Not verified

A person speaking into the K20 Pro microphone, iOS execution, and switching during each distinct playback or streaming phase on the phone remain unverified. The system recognizer returned an empty result for the prerecorded input. The successful prerecorded run used Moonshine Tiny.
