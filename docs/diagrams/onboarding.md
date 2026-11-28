# First-run onboarding

How the first-run flow starts, moves between steps, and what each step hands to the rest of
the app. New parts are green.

## Gating and the step machine

```mermaid
stateDiagram-v2
  [*] --> Load: AppGraphLoader.build
  Load --> Done: record says completed
  Load --> Done: no record + server saved (migration)
  Load --> Resume: record not completed
  Load --> welcome: no record, no server
  Resume --> welcome
  Resume --> how
  Resume --> permissions
  Resume --> server
  Resume --> voice
  Resume --> ready
  welcome --> how: Get started
  welcome --> voice: Connect (I already have a server address)
  how --> permissions
  permissions --> server
  server --> voice: Connect / editor saved / phone only
  voice --> ready: Download / Later / finder done
  how --> ready: Skip
  permissions --> ready: Skip
  server --> ready: Skip
  voice --> ready: Skip
  ready --> Done: Start talking / suggestion / Go to the app
  Done --> [*]: Voice tab
  Done --> welcome: Settings › Replay onboarding
```

`OnboardingController` saves `{completed, furthest}` under `onboarding_v1` on every move, so a
killed app reopens on the furthest step (`AppNav(startOnboarding = furthest)`; each step is its
own `OnboardingKey` on the back stack, so system back walks back through them).

## What the steps use

```mermaid
flowchart LR
  classDef new fill:#dff5e1,stroke:#2e7d32
  Route[OnboardingRoute]:::new --> Ctl[OnboardingController]:::new --> Store[(OnboardingStore<br/>onboarding_v1)]:::new
  Route -->|Welcome pill| Locale[AppLocale<br/>AppCompat per-app language on Android]:::new
  Route -->|Permissions| Perms[AppPermissions<br/>RECORD_AUDIO, NEARBY_WIFI_DEVICES, POST_NOTIFICATIONS]:::new
  Route -->|Server| SC[ServersController]
  SC --> Disc[NsdServerDiscovery<br/>+ multicast lock]
  Route -->|Connect found| Tester[ServerTester] --> Probe[ServerProbe]
  Route -->|ok| SC
  Route -->|needs key| Editor[ServerEditorScreen]
  Route -->|Enter an address| Connect[ConnectScreen]
  Route -->|phone only| Settings[SettingsController<br/>serverMode = phoneOnly]
  Route -->|Voice| Planner[planVoiceSetup]:::new --> Finder[findModels / voicePlans]
  Route -->|Help me choose| FinderFlow[FinderRoute fromOnboarding]
  Route -->|Download| Sched[ModelDownloadScheduler]:::new
  FinderFlow --> Sched
  Sched -->|Android| WM[WorkManager<br/>ModelDownloadWorker]:::new --> MM[FileModelManager.download]
  Sched -->|desktop, iOS| MM
  Route -->|Ready: suggestion| VSC[VoiceSessionController.startTextTurn]:::new
```

## Phone-only mode

```mermaid
flowchart TD
  classDef new fill:#dff5e1,stroke:#2e7d32
  Turn[ConversationController.send] --> Active{ActiveApi.current}
  Active -->|endpoint set| Hermes[Hermes HTTP + SSE]
  Active -->|no endpoint, phoneOnly| Local[OnDeviceHermesApi]:::new
  Active -->|no endpoint, server mode| Fail[Not connected]
  Local -->|companion installed| Gemma[CompanionModel<br/>Gemma 4 E2B]
  Local -->|none| Msg[NO_ON_DEVICE_MODEL_MESSAGE]
  Route[resolveVoiceRoute phoneOnly] -->|always| OnDevice[ActiveVoiceRoute.onDevice]:::new
  Connect[connection.activeEndpoint set] -->|AppGraph| Back[serverMode = server]:::new
```

In phone-only mode the app does not restore or keep reconnecting a server, and the voice
companion is not asked to reword a reply it wrote itself.
