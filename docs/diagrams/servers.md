# Servers: saving, checking and switching

How the saved servers, their health checks and the server in use fit together. New parts are
green.

```mermaid
flowchart LR
  subgraph UI
    Voice[VoiceScreen pill]
    Settings[SettingsScreen row]
    Servers[ServersScreen]:::new
    Editor[ServerEditorScreen]:::new
    First[ConnectScreen first run]
  end
  Voice --> Servers
  Settings --> Servers
  Servers -->|Add / Edit| Editor
  Editor -->|save| SC
  Servers --> SC[ServersController]:::new
  SC --> Repo[ServerRepository]:::new
  Repo --> Prefs[(PrefsServerStore<br/>servers_v1)]:::new
  Repo --> Keys[(ServerKeyStore<br/>Keystore / Keychain)]:::new
  SC -->|checkAll, parallel, 4 s timeout| Probe[ServerProbe]:::new
  Editor -->|Test| Tester[ServerTester]:::new --> Probe
  First --> CC[ConnectionController]
  CC --> Probe
  SC -->|select: switchTo url, key| CC
  CC -->|activeEndpoint| Api[ActiveApi<br/>engine:remote]
  CC -->|activeEndpoint| SC
  SC -->|startDiscovery| Disc[ServerDiscovery<br/>NsdServerDiscovery on Android]:::new
  Conv[ConversationController] -->|failures| SC
  classDef new fill:#dff5e1,stroke:#2e7d32
```

## Auto-switch

```mermaid
sequenceDiagram
  participant Conv as ConversationController
  participant SC as ServersController
  participant Probe as ServerProbe
  participant CC as ConnectionController
  participant UI as ServerNotice
  Conv->>SC: failures emits HermesUnreachable / HermesTimeout
  SC->>SC: mark the server in use offline
  alt autoSwitch off
    SC-->>Conv: nothing more (the turn already shows its error)
  else autoSwitch on
    loop next servers in list order, wrapping
      SC->>Probe: probe(baseUrl, key) within 4 s
      Probe-->>SC: online / needsKey / offline
    end
    SC->>CC: switchTo(first online)
    CC-->>SC: activeEndpoint = new server
    SC->>UI: "Office stopped answering. Now using Home lab." (5 s)
  end
```

Switching by hand (`ServersController.select`) is refused while a voice or chat turn runs
(`switchBlocked`), and for a server whose last check found it offline. A server that answers
401/403 shows "Needs key"; picking it opens Edit.

On the first start after the update, `ServerRepository.load` turns the one server saved by
earlier versions (`AppSettings.serverUrl` and its key) into the first entry, in use.
