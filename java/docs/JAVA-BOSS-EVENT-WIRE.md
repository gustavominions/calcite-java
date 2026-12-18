# Boss-event wire packets

Reference: ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80,
Minecraft 26.4.1 / protocol 779.

PlayBossEventPackets covers all six clientbound boss_event operations:
add, remove, change progress, rename, change color/overlay, and change
properties. The UUID and explicitly typed operation are carried separately.
Add and name take bounded NBT text-component roots without interpreting
or rendering the text. The wire layer preserves raw binary32 progress,
including NaN, and the raw unsigned properties byte; only bits 1, 2 and
4 are used by normal Calcite bars. Unknown operation, color and overlay
IDs, unexpected NBT root types, and truncated or trailing bytes fail closed.

The native fixture runs the original BossBar broadcaster with one
synthetic viewer. It exercises original update suppression on hide and
duplicate ordinary updates, separate property changes, showing the latest
state again, and repeated NaN progress events. The Java test compares all
14 bodies in order, not a count of mock packets. The original native
broadcaster decides the ordering and eligibility in the fixture; the Java
code does not implement the owner, recipients, persistence, plugin calls
or client rendering. No socket listener or production path is changed.

Mojang's pinned offline codec dispatches every operation type and round
trips all 14 packet bodies byte-for-byte, including the styled title and
NaN payload. Two pairs of packets intentionally send duplicate bodies
(the repeated NaN progress and remove).

To regenerate the synthetic wire fixture in a disposable pinned checkout:

    cp /path/to/java/tools/reference/boss_event_fixture.calx src/boss_event_fixture.calx
    calx build --release src/boss_event_fixture.calx -o /tmp/boss-event-fixture
    /tmp/boss-event-fixture

After Java build/tests, use a local official bundle to run the codec check:

    python3 tools/check-vanilla-play-prefix.py --upstream /local/pinned/calcite \
      --bundle /local/server-26.4.1.jar --jdk25 /local/jdk25 --boss-events
