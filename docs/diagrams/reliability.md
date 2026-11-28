# Connection and reply recovery

```mermaid
flowchart TD
    A[AppGraphLoader starts] --> B[PlatformServices prepares preferences on IO]
    B --> C[Load settings and conversation]
    D[ConnectionController probes Hermes] --> E{Probe passed?}
    E -->|Yes| F[Save key and settings]
    F -->|Saved| G[Publish endpoint]
    F -->|Storage failure| H[Show connection error]
    I[ConversationController receives terminal event] --> J{Finish reason}
    J -->|cancelled| K[Keep partial text as cancelled]
    J -->|error| L[Keep partial text as failed]
    J -->|complete| M[Mark reply complete]
```
