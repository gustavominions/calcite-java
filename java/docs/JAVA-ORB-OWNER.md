# One authenticated Play observer for an experience orb

This opt-in adapter composes [bounded orb visibility](JAVA-ORB-TRACKING.md)
with the existing owner-thread `BoundedPlayTranscript`. Only the explicitly
installed session owner supplies observations. Egress uses the same bounded
FIFO writer as other Play traffic, keeping each pairing bundle contiguous.
The adapter cannot produce arbitrary packet bodies from its source or accept
orb inputs from a socket. No new production entry point or listener is enabled.

`PlayOrbTracking` observes one unnamed, unmounted orb in the same level as
one admitted viewer. World accessibility stays authoritative; the adapter
also checks the actual viewer's pending and sent column state. It processes
orb changes before the current tick queues new chunk batches, and never treats
an unqueued chunk as already sent. An accessible column not ready in the
original world can still pair through Calcite's existing exception; the
exercised ready column is delivered before its orb. Removal retires the
lease. The same observer can also stay installed across the controlled
registry restart described below.

`LoopbackPlayTranscriptTest` uses an encrypted and compressed TCP loopback,
a local fixture verifier, the coordinator thread and a persisted Anvil
column. The test checks the 22 verified Play-join packets and initial chunk
batch, and then compares the 12 received orb packet bodies byte-for-byte:
pairing bundle, motion and delta, losing range, pairing again from the last
sent base, and final removal. It verifies that source callbacks stop after
removal and the authenticated lease drains on EOF. No external sign-in is
involved. Registry reentry, placement and mining tests remain unchanged.

`tools/reference/orb_owner_fixture.calx` generated
`src/test/resources/wire/orb-owner-779.hex` using the pinned upstream
`Tracker` and encoders. The fixture drives the scheduled pose and visibility
transitions; it is not a capture from the live original server. Mojang's
official offline packet codecs also accept all 12 bodies. This is not a claim
of complete entity simulation or server-wide parity or throughput.

To regenerate the synthetic packet oracle in a disposable checkout of
`ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80`:

    cp /path/to/java/tools/reference/orb_owner_fixture.calx src/orb_owner_fixture.calx
    calx build --release src/orb_owner_fixture.calx -o /tmp/orb-owner-fixture
    /tmp/orb-owner-fixture

Run `./build.sh test` from the Java project to exercise the loopback.

## Same-player registry reentry

Pinned `Network.resume_registry_play` replaces the connection's chunk
sender and silently removes the player's entry from the level tracker
memberships. The replacement Play listener is empty; there is **no**
`remove_entities` packet merely because the listener was replaced. The
orb tracker remains alive during configuration: its pose and last sent
state can change, but it publishes no Play packets to the configuring
viewer. The clean resume recomputes pairing against the new view, before
post effects and inventory. An accessible unready column can pair at that
point; a ready column waits for a fresh chunk batch. An orb removed while
configuring cannot appear again. Fresh dirty state observed at ACK is held
for the next owner tick rather than injected into the bootstrap bundle.

`PlayerReconnectTest` exercises the original no-orb case and ready,
not-ready and removed orb cases over a real encrypted/compressed fixture
connection with a second independent peer. The ready case resends the actual
stored Anvil column before pairing; the not-ready case supplies a deliberately
unavailable replacement column and compares pairing before post effects.
The scripted pose change during configuration is reflected in the second
spawn's base and motion, without replaying the old movement packets.
`tools/reference/orb_registry_fixture.calx` generated the nine
`src/test/resources/wire/orb-registry-779.hex` packet bodies using the
pinned native tracker and encoders. All nine also pass the pinned official
Minecraft packet codecs. The private Calcite network ordering is reflected
by the fixture; the fixture does not start the original server.
