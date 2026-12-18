# Respawn, vitals and configuration-independent Play controls

Pinned reference: `ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80`,
Minecraft 26.4.1 / protocol 779.

`PlayRespawnPackets` encodes and decodes clientbound `respawn`,
`set_health` and `set_experience` and serverbound `client_command`.
Respawn and the first Play login use the same `SpawnInfo` serialization.
The dimension type is a numeric registry ID and the dimension is a separate
resource key. The packet keeps the raw mask: normal death keeps neither bit,
the End credits keep attribute modifiers, and a dimension change keeps
both attribute modifiers and entity data. Previous mode and last death
position are independent optional values. XP serializes the level before
total experience, unlike the official Java packet constructor.

The recognized client actions are `PERFORM_RESPAWN`, `REQUEST_STATS`
and `REQUEST_GAMERULE_VALUES`. Invalid action indices fail with the
same packet/index diagnostic as pinned Calcite. All readers check complete
consumption. Respawn rejects invalid identifiers and negative type IDs; the
world owner still resolves a nonnegative ID against the active registry.

This code does not execute the client's request, exercise permissions, place
an entity, respawn a player, alter inventory, or switch the chunk/view
context. Existing default socket rules are unchanged. The synthetic packet
fixtures exercise wire values and boundaries, not gameplay-valid health or XP
limits. No official binaries, registry snapshots or other game data are
distributed.

`PlayRespawnPacketsTest` compares 13 bodies (10 clientbound and 3
serverbound) to the unmodified pinned Calx protocol encoders and checks
truncation, trailing bytes and invalid actions. Its separate official probe
round-trips all 13 through Mojang's codecs, verifies field semantics, and
confirms rejection of three invalid action indices.

To regenerate the synthetic fixture in a disposable copy of pinned Calcite:

    cp /path/to/java/tools/reference/respawn_wire_fixture.calx src/respawn_wire_fixture.calx
    calx build --release src/respawn_wire_fixture.calx -o /tmp/respawn-wire-fixture
    /tmp/respawn-wire-fixture

After `./build.sh test`, run the offline official check with a local bundle:

    python3 tools/check-vanilla-play-prefix.py --upstream /local/pinned/calcite \
       --bundle /local/server-26.4.1.jar --jdk25 /local/jdk25 --respawn
