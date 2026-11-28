# How a reply card continues a Hermes conversation

```mermaid
sequenceDiagram
    participant H as Hermes
    participant C as ConversationController
    participant D as ReplyDecoder
    participant V as VoiceSession
    participant U as ChatScreen
    participant S as ConversationStore
    H-->>C: Stream reply text
    C->>D: Feed each text delta
    Note over C,D: New bounded A2UI decoder for each attempt
    D-->>C: Prose as it arrives
    C-->>U: Update assistant text
    opt Voice turn
        C-->>V: Deliver prose for speech or rewriting
    end
    D-->>C: Validated surface on completion
    C-->>U: Render information or choices
    opt Tap a current choice
        U->>C: Select message ID and component ID
        C->>C: Check session, endpoint and availability
        C->>S: Save consumed choice and pending user turn
        alt Save succeeded and turn still active
            C->>H: Send action and context in original session
            H-->>C: Stream next reply
        else Save failed
            C-->>U: Show typed follow-up guidance
        end
    end
```
