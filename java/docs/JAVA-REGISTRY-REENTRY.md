# Opt-in same-connection registry configuration reentry

Reference: `ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80` /
Minecraft 26.4.1, protocol 779. No default listener or runtime invokes the reload.

Bind a `RegistryReconfiguration` from the authenticated `ActivePlayChannel`
with the new server-owned configuration. The owner suspends ordinary Play
output and writes each step's bodies in order. The bounded machine:

1. Sends Play `start_configuration`; drops old Play input until the transition
   acknowledgement.
2. Sends the new known-pack offer only. It sends neither fresh configuration
   branding/features, code of conduct, a new pack, nor a spawn reservation.
3. Accepts the compact branch only when the answer exactly matches the offer.
   Sends registry packets, then tags, then Configuration Finish. A duplicate
   known-pack answer after synchronization does not resend anything.
4. On the client Finish, returns the same verifier-bound profile and latest
   options/brand, not a new session or login. An owner supplies resumed
   Play packets, including the actual entity, menus, attributes, position,
   view, and fresh client caches, before restarting normal gameplay.

Malformed or trailing transition ACKs and early Finish do not permit resume.
The original registry-reload path peeks at the Play acknowledgement ID; this
port additionally requires that its empty body actually be empty. The machines
are scoped to the authenticated channel and capped at 64 inbound frames per
transition. The caller owns the socket deadline, closes it after failure, and
blocks conflicting producers while reconfiguring. This is not a hot-restart
adoption flow or an implementation of the resumed world.

## Evidence

- The pinned Calx compiler generated ten exact oracle bodies from
  `tools/reference/registry_reload_fixture.calx`. To regenerate, copy it to
  `src/` in a disposable pinned checkout and execute the program after
  `calx build --release src/registry_reload_fixture.calx`.
- Unit tests verify the wire order and fail-closed boundaries. Encrypted and
  compressed loopback tests run **two** rebuilds on one connection, covering
  compact and full packet branches with one authentication, and retain updated
  client options between rebuilds.
- The official 26.4.1 Mojang bundle, SHA-256
  `ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96`,
  decoded the actual Java-emitted packets: six clientbound cases via Calcite's
  PacketCheck and four serverbound cases via bound configuration/Play codecs.
  All passed; tag-map iteration order is not a canonical-byte requirement.
  The entries are deliberately synthetic so this validates packet codecs,
  not a complete set of registries that a real client can install.
