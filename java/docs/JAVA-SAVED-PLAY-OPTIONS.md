# Saved Play client options over an explicit bounded connection

This opt-in owner route is independent of the default listener. It consumes the
same verified configuration result and exact committed `PlayerPlacement` as the
socket it is opened for. A copied or another player's placement cannot opt in.
The local options object is not used by regular Play routes.

After accepting Play `client_information`, the owner sends any hat-bit change
in the tab list. It keeps the active viewport until the chunk-tracking phase;
it then uses the signed request and server/forced view policy. Only afterward
does it flush the subject's hand/skin metadata. The explicit tab audience
only contains current admitted leases on the same coordinator. A peer without
an entity pairing does not receive the subject's entity metadata. There is no
inference of entity visibility from shared dimension or from the tab list.

The bounded route does not compose with registry reentry, dimension replacement,
fixed saved-distance graphs, or a wider-than-32 Calcite view. It does not send
forced-view log messages or bind authenticated external clients. No new
listener or world write is introduced.

`SavedPlayClientOptionsTcpTest` executes two independently verified synthetic
profiles using encrypted and compressed loopback TCP, pinned registry
configuration and actual Anvil chunks loaded from a temporary world. The test:

- observes the changed signed request and the old sent edge at the pre-tracking
  owner phase; proves the ordinary radius shrinks from 4 to 2 afterward;
- pins the exact original immediate HAT and downstream skin/hand bodies, and
  checks all 68 forgets in order, including an actually sent saved edge chunk;
- keeps the second viewer's forced radius and saved edge intact, sends it the
  authorized tab action but no unrelated view or entity metadata, and verifies
  that it can separately change its own skin after the first peer disconnects;
- runs with cross-claimed login UUIDs chosen by the fixture verifier instead,
  rejects a copied placement and one with the other identity, and closes only
  the peer that appends a foreign UUID to a malformed options packet;
- leaves the exact level, player and region file bytes unchanged.

Requires the same local trusted registry snapshot as the existing
`SavedWorldTcpAdmissionTest`, via `CALCITE_TEST_REGISTRY_SNAPSHOT`. No official
Minecraft content is distributed with the patch.
