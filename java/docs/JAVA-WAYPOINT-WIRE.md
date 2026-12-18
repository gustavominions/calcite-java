# UUID locator-bar waypoint packets

Reference: ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80,
Minecraft 26.4.1 / protocol 779. PlayWaypointPackets implements the
clientbound waypoint bodies that Calcite emits: track, untrack, update;
a source UUID, a named style, optional 24-bit RGB, and block, chunk or
azimuth location. A canonical untrack uses the default style, no explicit
color and the empty location variant. A zero RGB value is explicit black
and is not treated as an absent color.

Block coordinates use three signed VarInts, not a packed BlockPos. The
codec preserves the finite float azimuth provided by the owner. It does
not calculate a direction, choose who to notify or maintain tracker links.
Invalid operation/location combinations, unknown variants, overlong styles,
non-finite angles and truncated or trailing data are rejected. Mojang's
general codec also supports a textual waypoint identifier; pinned
Calcite's sender does not emit it, and this UUID-only path rejects it
explicitly.

The opt-in PlayDimensionTransition.WaypointBoundary accepts ordered
already-selected old/new links for the travelling player only. Old
untrack packets sit after old entity removals and before the teleport.
New track packets sit after setting the target cache center and before
abilities. Empty lists leave the earlier plan untouched. Recipient selection,
foreign peers' notifications, source discovery, actual world handoff and
public listeners are unchanged.

The ten packet bodies in waypoint-779.hex come from running the unmodified
pinned Waypoints manager and packet writer: three initial links crossing all
three location kinds, a short block update versus a broken link re-track,
chunk and azimuth updates, and three removals in recipient order. The Java
test compares byte-for-byte; the dimension-plan test also checks the ordered
remove/track insertion with those same bodies. Mojang's offline codec
round-trips all ten bodies byte-for-byte.

To regenerate the fixture in a disposable copy of the pinned original:

    cp /path/to/java/tools/reference/waypoint_transition_fixture.calx src/waypoint_transition_fixture.calx
    calx build --release src/waypoint_transition_fixture.calx -o /tmp/waypoint-transition-fixture
    /tmp/waypoint-transition-fixture

After building and running the Java tests, check the fixture with a local
official bundle, without starting a server:

    python3 tools/check-vanilla-play-prefix.py --upstream /local/pinned/calcite \
      --bundle /local/server-26.4.1.jar --jdk25 /local/jdk25 --waypoint
