# Hermes profiles in Voice and Chat

```mermaid
flowchart TD
    Entry["Voice and Chat profile pill"] --> Picker["ProfilePickerContent"]:::new
    Picker --> Manage["ProfilesRoute: manage"]:::new
    Servers["Servers profile button"] --> Manage
    Manage --> Details["ProfileDetailContent"]:::new
    Manage -->|Refresh| Login["Read the saved dashboard login and address"]
    Login -->|Both available| Roster["DashboardProfileDiscovery: GET /api/profiles"]:::new
    Login -->|Only address missing| Address["Confirm the dashboard address and reuse the saved login"]
    Login -->|Login missing or rejected| SignIn["Enter dashboard credentials"]
    Address --> Roster
    SignIn --> Roster
    Roster -->|Verified| Remember["Store the verified address with the saved login"]
    Roster --> Saved["ServerRepository: merge profile metadata"]
    Details -->|Open| Info["DashboardProfileDiscovery: read profile SOUL and skills"]:::new
    Details -->|Change voice| Saved
    Details -->|Clear local chat| Clear["ConversationController: clear the scoped store"]:::new
    Picker -->|Select| Guard["ProfilesRoute: confirm only when ending an active voice turn"]:::new
    Manage -->|Select| Guard
    Details -->|Talk| Guard
    Guard -->|Proceed| Switch["ServersController: probe the route using its own stored key if available"]
    Switch -->|Probe succeeds| Bind["Bind the target conversation and activate its endpoint"]
    Switch -->|Probe fails| Current["Keep the existing conversation and endpoint"]
    classDef new fill:#dff5e1,stroke:#2e7d32
```
