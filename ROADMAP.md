# Roadmap

Planned work and the decisions it depends on. Done items move to the README.

## Servers

- **LAN discovery service type: `_hermes._tcp`.** The Servers screen lists Hermes servers
  announced on the Wi-Fi under this DNS-SD type (`HERMES_SERVICE_TYPE` in
  `shared/src/commonMain/.../servers/ServerDiscovery.kt`). Android looks with `NsdManager`;
  desktop and iOS find nothing yet. Hermes does not announce itself today, so a server shows
  up only when it is published by hand, for example:

  ```sh
  avahi-publish-service hermes _hermes._tcp 8642          # Linux
  dns-sd -R hermes _hermes._tcp local 8642                 # macOS
  ```

  A TXT record `scheme=https` makes the app use https. Next: ask Hermes to announce this
  type itself, then add discovery on iOS (`NWBrowser`, which also needs the Bonjour service
  listed in `Info.plist`).
- **One copy of the key in use.** The key of the server in use is also kept in the
  pre-servers key slot that `ConnectionController` restores from. Both are in secure
  storage; folding them into one slot would let `ConnectionController` read keys from
  `ServerKeyStore` directly.
