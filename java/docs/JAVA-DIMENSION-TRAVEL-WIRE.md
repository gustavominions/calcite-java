# Ordinary dimension travel packet plan

Pinned reference: ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80,
Minecraft 26.4.1 / protocol 779. PlayDimensionTransition is a pure
packet plan for an already authorized absolute teleport, not a player
movement implementation or a production listener.

Same-level travel emits only the pending player_position at this point;
the ordinary movement owner updates its chunk view later. The scoped
cross-level path uses two groups:

1. respawn with both keep bits, target difficulty, permission event,
   commands, then one removal per old visible entity, in owner-supplied order.
2. Absolute player position, new cache center, abilities, target level
   metadata, inventory including its committed menu state, held slot, active
   effects without blending, then post effects.

There is no login, configuration switch, extra health/XP, or chunk batch
inside either group. Pinned Calcite refreshes health and XP on a subsequent
actual player tick. Target dimension instance and its registry type ID are
distinct; named resolution shares the same pinned mapping as login. The
flat bit still comes from the Overworld and both global positions (last death
and the effective default spawn) may name another dimension.

The owner supplies the movement, chunk/view reset, authoritative state and
transport ordering. This bounded path excludes relative teleports,
death/credits, open menus, dimension hooks, boss bars, visible
entities pairing on entry, and command-provider timing. It doesn't
substitute blank data for those paths. An optional [locator-bar packet
boundary](JAVA-WAYPOINT-WIRE.md) accepts already selected links without
creating any tracking state. The PlayMobEffectPackets
codec independently handles effect updates/removals with raw flags and
duration fields; a real world supplies valid effect registry IDs.

PlayDimensionTransitionTest compares 22 ordered bodies with the pinned
Calx witness. It also checks unknown/inactive/duplicate destination handling,
negative chunk floor, same-level behavior, active effects and weather order.
The witness uses real registry/type/clock lookups, pinned wire encoders and
the original private methods' ordering for this fixture; it does not launch
the original server or observe a real player transitioning. The Mojang codec
accepts all 22 bodies; 21 round-trip byte-for-byte and the multi-clock packet
is compared semantically because Mojang's internal map can reorder its
clock keys. No vendor data is distributed.

In a disposable copy of the pinned original source, with the verified
official local bundle at server-26.4.1.jar:

    cp /path/to/java/tools/reference/dimension_travel_fixture.calx src/dimension_travel_fixture.calx
    calx build --release src/dimension_travel_fixture.calx -o /tmp/dimension-travel-fixture
    /tmp/dimension-travel-fixture

In the Java project (using a previously generated [pinned registry snapshot](JAVA-VANILLA-REGISTRIES.md)):

    CALCITE_TEST_REGISTRY_SNAPSHOT=/local/registry-wire-779.bin ./build.sh test
    python3 tools/check-vanilla-play-prefix.py --upstream /local/pinned/calcite \
      --bundle /local/server-26.4.1.jar --jdk25 /local/jdk25 \
      --dimension-travel /local/registry-wire-779.bin
