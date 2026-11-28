# Dashboard profile discovery

```mermaid
sequenceDiagram
    actor User
    participant UI as ServersRoute
    participant C as ServersController
    participant D as DashboardProfileDiscovery
    participant H as Hermes dashboard
    participant S as ServerRepository
    User->>UI: Enter dashboard URL and sign in
    UI->>C: Discover profiles
    C->>D: Sign in and read roster
    D->>H: POST password login
    H-->>D: Session cookie
    D->>H: GET profile roster
    H-->>D: Profiles
    D-->>C: Valid named profiles
    C->>S: Store dashboard login securely and add profiles
    User->>UI: Select a profile
    UI->>C: Connect with that profile's API key
```
