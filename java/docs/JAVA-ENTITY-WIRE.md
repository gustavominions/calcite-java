# Post-join entity tracking codecs

Pinned reference: `ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80`,
Minecraft 26.4.1 / protocol 779. These are clientbound packet bodies, not an
entity tracker or a public listener.

`PlayEntityPackets` covers adding entities, setting or adding motion, packed
head/body angles, linear and stepped delta moves, absolute and stepped position
synchronization, teleport, passenger lists, leash links, removal and bundle delimiters.
`PackedVelocity` handles LpVec3's one-byte zero, six-byte body and extended
scale, including the original quantization, clamp and NaN treatment.
`PlayEntityMetadata` supports a registry-neutral subset of the serializers,
including flags, integers/longs, floats, text and optional text, rotations,
packed block positions and optional living references. Registry-dependent item
stacks, particles, variant payloads and other unported serializers are rejected
rather than inferred.

Decoder checks include complete packet consumption, mandatory metadata
terminator, duplicate slots, supported types, bounded collections, and no
negative path durations. Collection ceilings are local defensive limits, not
claims about vanilla's limits. The codecs do not allocate entity IDs, choose
viewers, perform physics, or deliver packets automatically.

For an entity the owner already chose to pair, `pairingRelationships` produces
its own passengers (the initial snapshot where present), the passengers of
its vehicle, and its holder's leash link, in that order. It is only the
relationship tail inside an existing pairing bundle. Holder zero on an
explicit link clears a leash. The in-memory Calx trace
`tools/reference/riding_pairing_fixture.calx` retains the pinned dispatch
bodies in `src/test/resources/wire/riding-pairing-779.tsv`.

The pinned Calx fixture compiler generated 18 frames in
`src/test/resources/wire/entity-tracking-779.hex`, including both identical
bundle delimiters. The original source fixture is
`tools/reference/entity_tracking_fixture.calx`. Every frame matches the Java
encoder; malformed or truncated bodies are rejected. Mojang's official
26.4.1 codec also accepted all packets (17 distinct bodies). The official
LpVec3 differential independently compares 4,352 vectors byte-for-byte and as decoded
vector triples, including signed zero, epsilon, half-step-scale transitions,
large values and nonfinite inputs.

After `./build.sh test`, rerun with a local official bundle and JDK 25:

    python3 tools/check-vanilla-play-prefix.py --upstream /local/pinned/calcite \
       --bundle /local/server-26.4.1.jar --jdk25 /local/jdk25 --entities

No Mojang binaries, captured game data, or production credentials are included.
