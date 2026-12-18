# Saved-world admission over local encrypted TCP

`calcite.world.SavedWorldTcpAdmissionTest` composes the existing saved-world
lock/read path, configuration owner bridge, and bounded Play transcript.
It makes no change to a server entry point or to the Play runtime. The only
listener is a temporary socket bound to loopback by the test. The verifier
is injected and deterministic; there is no Mojang call or external login.

With `CALCITE_TEST_REGISTRY_SNAPSHOT` pointing at the verified local 26.4.1
export, it runs a real handshake, X25519/AES and zlib negotiation, then sends
the complete 34 registry packets, their 601 entries and tags over TCP. The
client's claimed UUID has a different real file in the same fixture. The
test verifies that the injected authority chooses the correct saved UUID and
the actual pose, realm, game mode and held slot from its player file.

The owner prepares only after loaded Anvil data comes off a separate storage
lane, allocates no entity before the Configuration Finish acknowledgement,
and then streams the initial Play metadata and an exact saved chunk body.
The client accepts the teleport and moves within that saved chunk. A move
into a stone wall is rejected using collision shapes loaded from the same
Anvil region. Client EOF drains the last teleport acknowledgement and releases
the Play owner; the world lock is not released until shutdown has drained.

A separate connection with a verified profile whose necessary terrain is
absent stops before the finish/Play transition and never allocates an entity.
The fixture compares every saved file before and after both runs, ignoring
only the session lock file, and verifies that the lease can be reopened.
The headless composition deliberately streams one saved chunk and uses a
minimal inventory/recipe/command snapshot. It is not a production launcher
or a claim of general Play parity.

The ordinary standalone suite skips this specific socket test if the local
registry export is not configured. No game binaries or registry export are
bundled in the overlay.
