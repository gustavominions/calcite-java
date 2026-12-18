# Opt-in loopback Play transcript

`BoundedPlayTranscript` joins the authenticated conversation handoff to the existing player motion controller and saved-chunk view. It is one explicitly opened session, not a listener or a game server. No existing public listener or default login mode changes.

## Ownership and shutdown

* Authenticated stream reader stays on the wire conversation thread. One separate, scoped writer may frame, encrypt, compress and send packets; the world coordinator never reads or writes packet bodies directly on the socket.
* The owner advances an admitted session with `tick(monotonicMillis)`. It alone processes teleport acknowledgment, client-ready, movement, tick-end, chunk acknowledgments and keep-alive, and advances the saved view. Other Play packets fail closed; they are not claimed to implement general Play.
* Ingress size and count, output groups and bytes, per-tick chunk quota, and asynchronous save-read slots are bounded. In a natural EOF/half-close, the owner consumes already received input, drains pending output and closes the source. Call `shutdownOnCoordinator()` before stopping the tick owner to cancel pending world work and wake the blocked reader. The caller must still close the actual socket and own its I/O deadlines.

## What the test demonstrates

`LoopbackPlayTranscriptTest` uses an ephemeral TCP socket bound to loopback and the actual Login/Configuration session, X25519 handshake, AES framing and compression. It counts 22 pre-chunk packet bodies in their expected order. It reads a real temporary Anvil file and compares the transmitted FULL/lighted chunk body byte-for-byte with the read-only feed, inside matching start/finish markers. It then processes chunk acknowledgment, teleport acknowledgment, player-loaded, rotation and tick-end on the owner. It sends EOF immediately after ingress to test the drain race, verifies a truncated ACK is rejected, and separately shuts down the owner while the client socket is still open.

**Injected test-only inputs:** local fixture authority returns a preselected profile; no requests to Mojang or any external service. Dimension and metadata are a one-chunk fixture, with minimal collision geometry for its saved stone block, fixture chunk readiness, empty peer list, and fixture commands/recipes/inventory. Verified here means the test login accepts the fixture authority's profile and rejects what this narrow contract does not support. This is not proof of public authentication, saving, persistent world simulation, full PLAY support, or performance parity.

### Persisted boundary movement and owner close

The extended loopback test writes four chunks to actual Anvil files (including a negative region coordinate), then reads the stone collision cells from the same persisted palettes the client receives. Its runner first receives the exact stored bodies for the center, its eastern neighbor, and the west edge. An accepted on-foot movement from x=15.5 to x=16.25 crosses into chunk (1,0). The client first receives cache center (1,0), then seven ordered forget packets for column x=-3, then the exact saved body for the newly visible eastern edge (4,0). It does not receive that edge before movement. Incoming movement and teardown share one platform owner; no socket worker mutates the session, its view, or movement state.

`BoundedPlayTranscript.Host.closed` is an optional owner-thread callback, invoked once for every successfully installed Play session, after disposing its saved chunk source and before releasing the transport. It receives the last authoritative movement snapshot and PEER_EOF, REJECTED_PACKET, TRANSPORT_FAILURE, OWNER_FAILURE or OWNER_SHUTDOWN. The fixture registers and removes its authenticated player on that owner and tests no player remains after clean EOF, malformed ACK, or a coordinator stop while the connection is still open. EOF drains already accepted input; explicit stop cancels future work. A pre-Play login failure still belongs to the spawn/reservation cleanup, not this callback.

The fixture only has a handful of persisted chunks and stone collision boxes. It is not a production chunk manager, public listener, live-player save system, or general world simulation.
