# Find profiles with a saved dashboard login

```mermaid
flowchart TD
    A[Tap Find profiles] --> B[ServersController reads saved login]
    B -->|Missing| C[Show dashboard sign-in]
    B -->|Saved| D[DashboardProfileDiscovery signs in and reads roster]
    D -->|Success| E[Update saved profile list]
    D -->|Authentication rejected| C
    D -->|Unavailable| F[Show connection error]
```
