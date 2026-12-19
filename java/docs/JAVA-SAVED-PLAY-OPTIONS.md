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

## Prepared solo owner

`PreparedWorldPlay.verifiedPreparationWithClientOptions` is a separate opt-in
for one pose-only saved Overworld peer. It seeds settings from the existing
post-verifier Finish acknowledgement, checks the displayed hat against that
same result, and binds the committed entity and original realm/collision
lease. A request may change the stored client preference, but the prepared
server view stays at radius 2; it cannot load another cohort. Hat and dirty
hand/skin packets go only to this connection's existing writer.

`PreparedVerifiedSpawnTest` drives the in-memory post-verifier framing and
checks the pinned native hat and metadata bodies, an unchanged repeat, and
the lack of an options route without the explicit opt-in. No launcher or
default packet policy changes, and client preferences are not saved to disk.

## Setup for a stock-like prepared loopback

`PreparedLoopbackService.runWithDryWalkingAndOptions` composes the existing
verified client-options receipt and the checked dry saved-world walking owner
in one explicit local TCP lease. It uses the post-Configuration settings for
the initial hat and the same trusted placement for walking, applies later
options without widening the fixed prepared view, and saves only the pose
after a clean writer drain. Options are negotiated again on reconnect.

`PreparedDryOptionsTcpTest` uses a local test verifier, encrypted and
compressed frames, the recorded options/hat/metadata packets, the ordinary
teleport and loaded acknowledgements, chunk-batch acknowledgement, crouch
and movement, a normal 15-second keepalive, and a fresh encrypted reconnect.
Set `CALCITE_TEST_REGISTRY_SNAPSHOT` for the test to use the exact pinned
registry. No Mojang account, public listener, signed chat, command, edit,
recipe, or reload path is enabled by this explicit walking route.

The same route answers repeated 64-bit Play latency requests using its
existing bounded writer, without touching simulation, player saves, or
the separate keepalive challenge. The encrypted fixture compares the
original response bytes and verifies new tokens on both connections.
