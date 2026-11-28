# Switching Hermes profiles

```mermaid
sequenceDiagram
    actor User
    participant UI as Chat or Voice
    participant Switch as ServersController
    participant Store as PrefsConversationStore
    participant Gateway as Hermes gateway
    User->>UI: Select a saved server and profile
    UI->>Switch: Select profile
    alt Chat or Voice is busy
        Switch-->>UI: Keep the current selection
    else Idle
        Switch->>Store: Prepare the target chat and session ID
        Switch->>Gateway: Probe target route with its saved credential
        alt Authenticated and reachable
            Switch->>Switch: Bind target chat and endpoint, clear old voice state
            Switch-->>UI: Return to the originating tab
            User->>UI: Type or speak
            UI->>Gateway: Send using the selected route and its chat session
            Gateway-->>UI: Stream the reply
            UI->>Store: Save the turn under its originating server and profile
        else Rejected or unavailable
            Switch-->>UI: Show the error and keep the previous chat
        end
    end
```
