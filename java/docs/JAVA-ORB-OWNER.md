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
lease. A conflicting registry-resume option is explicitly rejected pending
support for replaying the observer state across reconfiguration.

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
