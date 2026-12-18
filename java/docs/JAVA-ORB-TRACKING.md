# Bounded XP orb visibility and tracking

Reference: `ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80`,
Minecraft 26.4.1 / protocol 779. `ExperienceOrbTracking` is an owner-thread
adapter for one unnamed, unmounted experience orb and one same-level viewer.
It is not wired to the public listener and does not simulate orb physics,
collection, XP merges, portals, arbitrary entities or multiple viewers.

The world owner supplies the authoritative poses and dirty bits, using the
visibility phase first when the tracked section or viewer/chunk state changes.
Like Calcite, the adapter applies an inclusive horizontal radius, limited by
view distance, and scales the six-chunk tracking range by the configured
integer percentage. A chunk that is ready but still pending does not pair;
an accessible nearby chunk in view that is not ready can pair before it is
sent. The level-opening exception and sent/inaccessible ordering are explicit.
Pairing uses the tracker's last transmitted base, velocity, angles and
non-default values, not a fresh snapshot of the moved orb. The bundle contains
spawn and optional metadata; loss of visibility sends a single removal.
Hidden ticks still advance the shared base. Motion precedes position and dirty
metadata, with 20-run and 60-run cadence and absolute movement when required.

The native witness `tools/reference/orb_view_fixture.calx` uses unmodified
upstream `ChunkSender`, `Tracker.of_orb`, `Tracker.send_changes` and protocol
encoders. Its small witness spells out the original private network pairing
and visibility orchestration for these fixtures; it does not launch the
original game server. Its 21 ordered clientbound bodies and the silent phases
are compared byte-for-byte with Java in `ExperienceOrbTrackingTest`. That
test also checks distance/radius boundaries, default-value omission,
thread ownership, rejects mismatched chunks and invalid poses, and tests
stationary cadence, exact +8-block absolute encoding, and dirty re-sends.

Generate the synthetic native witness from a disposable copy of the pinned
upstream source with its pinned Calx compiler:

    cp /path/to/java/tools/reference/orb_view_fixture.calx src/orb_view_fixture.calx
    calx build --release src/orb_view_fixture.calx -o /tmp/orb-view-fixture
    /tmp/orb-view-fixture

After `./build.sh test`, check the emitted packets and view parameters using
a local official bundle and JDK 25:

    python3 tools/check-vanilla-play-prefix.py --upstream /local/pinned/calcite \
       --bundle /local/server-26.4.1.jar --jdk25 /local/jdk25 --orb-view

Mojang's local codecs check the 21 emitted bodies. An independent
`OrbViewOracle` checks the official orb registration and its type parameters,
plus native `ChunkTrackingView` geometry from negative, zero and world-border
centers. No login, auth service, vendor binaries or game data are distributed.
This is a protocol and bounded state-machine check, not a full-game or
performance comparison.
