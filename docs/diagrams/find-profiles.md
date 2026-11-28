# Find profiles with a saved dashboard login

```mermaid
flowchart TD
    A[Tap Find profiles] --> B[ServersController reads saved login]
    B -->|Login missing| C[Show dashboard sign-in]
    B -->|Login and address saved| D[DashboardProfileDiscovery signs in and reads roster]
    B -->|Only address missing| G[Ask for the dashboard address]
    G -->|Confirm address| D
    G -->|Use a different login| C
    C -->|Sign in and find| D
    D -->|Success| E[Save the verified address with the login and update the profile list]
    D -->|Authentication rejected| C
    D -->|Unavailable| F[Show connection error]
```
