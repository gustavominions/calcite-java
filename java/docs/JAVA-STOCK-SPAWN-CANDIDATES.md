# Stock natural spawn candidate ownership (D315)

Native `world.distance.DistanceManager.spawn_candidates` settles its
natural-player distance graph, then traverses the persistent fastutil table,
not a coordinate sort or the order entities reached their ticking future.
`server.level.Level.spawning_chunks` restricts those keys to sendable
**ticking chunk bodies** (`CF_TICKING`, independent of entity attachment and
the later client light/send response) and horizontal center distance
strictly less than 128 blocks to a non-spectating player's actual position.
The global cap reads the complete tracker size, not this restricted list.
The native network owner shuffles that list before checking categories,
local caps, or the world border.

The Java distance manager already owns the persistent `ChunkTickTable`.
Its new `spawnCandidates` exposes an immutable ordered cut. The actual
`TicketedStockLevel.spawnCandidates` uses that cut, current uninterrupted
block body demands and present bodies, not the entity ticking list.
It retains the exact non-spectating player location on both initial entry and
movement within the same chunk; the latter changes the circle but not the
tracker's tickets. Temporary spawn holds can enlarge the tracker count
without contributing a near-player position. The new cut returns both
the tracker count and ordered candidate list; no world loading, generation,
mutation, border filtering, or random draws occur in that projection.

## Witness

`StockSpawnCandidatesOrderTest` drives the real Java distance manager
through 11 history cuts (empty, same-chunk players, overlapping and distant
areas, removal/no-removal, alternate count/proximity reads, relocation,
growth, empty shrink and return). It then feeds the real ticketed owner
binary saved-NBT bodies and settles the dispatcher and futures, including
releases that enable more jobs even when every previous FULL demand is
ready. It compares two actual holder configurations: view4/sim1 and
view8/sim2. Assertions check sendable-but-not-entity-ticking candidates,
a strict 128-block boundary, same-chunk player position changes, spectator
exclusion and a tracker-only distant hold. The eight actual level cuts
record the full ordered list, descending Fisher-Yates shuffle with seed
1103 and the final raw RNG state. Java cut sizes are 121, 0, 0, 193, 196,
191, 193, and 0. The raw Java stream is 87,345 bytes, SHA-256
`88cb4237f4b76424b6df7ada2f02eda01a3fd0a026ff1b9278a1b034a325db68`.
The direct native witness source
`java/tools/native-witnesses/spawn_candidates_witness.calx` uses the actual
native DistanceManager, Level.new/Level.pump/Level.spawning_chunks and
random.source.shuffle at source `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.
The minimal direct native tracker witness, `spawn_candidate_tracker_witness.calx`,
was separately compiled with the same pinned compiler `ff3db0faa` in debug
mode (no LTO). All 11 actual DistanceManager rows matched byte-for-byte
through growth, overlapping/removing/moving and a table re-entry, SHA-256:
`6b0963042611639fade3cc1bda3be5d1c3e25a7ab01d054602ac270fa78268c0`.
Its prefix digest is checked separately by the Java regression. The
larger direct Level witness was then built successfully with the same
pinned compiler in debug mode in an isolated bounded cache. Native
actual `Level.new/pump/spawning_chunks` and `random.source.shuffle`
agree with the Java owner on all eight actual level ordered lists,
their shuffled lists and terminal raw RNG states, in addition to the
11 tracker-history rows. The full native and Java streams are byte-for-byte
identical (87,345 bytes, digest above). The earlier release/LTO build was
stopped before producing an executable; no optimized native timing is
claimed. The default Java test checks both native digests; `--witness`
emits the literal stream for comparison.

Existing `ChunkDistanceManagerTest`, `RegionSplitPolicyTest`,
`TicketedStockReadinessTest` and `StockNativeRandomTickScanTest` also passed.

## Actual owner phase required before wiring the shared level RNG

This producer is not yet a claim of complete live spawn or random-phase
parity. The native `tick_chunks_with` first constructs a spawn state,
shuffles ordered candidates even where no categories will run, then
inhabits/tries chunks and runs weather; its outer world phase runs due
block/fluid ticks and raids first, then ages tickets/updates chunk ownership,
spawns and performs weather, broadcasts effects, runs block events,
entity ticks, then block entities. The current Java
`TicketedStockWorld.tickAt` ages tickets before
`TicketedStockSimulation.tickAt`'s due queues, block entities and weather;
it then runs some block events and `LiveItemEntities.tick`, where physical
item/orb/firework ticks precede natural spawning. Moving only the current
spawn call onto `StockLevelRandom` would change the authoritative draw
sequence in the wrong order.

The first safe owner phase refactor should extract explicit preparation,
scheduled and chunk/environment phases without exposing mutable queues,
and separate resident column activation (actual entity-sidecar reads/ID
admission, listing receipts, including non-ticking population) from entity
ticks. Preserve the level-wide due block/fluid cap and recheck, handle
ticket promotion/withdrawal, run the ordered natural-spawn consumer
against the captured candidate count/list and authoritative RNG before any
chunk random tick, then publish block changes/events, run one unchanged
entity turn and the later block-entity pass. Reset listing/cursor receipts
only when the owner accepts that actual phase. Test frozen turns,
spawn-disabled/no eligible categories (shuffle still drawn), a scheduled
callback mutating the spawn area, entities admitted by a new FULL holder,
border exclusion after shuffle, plugin caps/thunder refusal and a physical
save/reload. Require exact complete level RNG trace, ordered changes and
entity NBT/packets on a pinned native witness, not only candidate digest.

No production caller consumes this new batch yet. No RNG binding, spawn
phase reordering, gameplay, replay setting or split worker behavior is
asserted here. Existing native-spawn rules and resident/local ledgers
remain separate prerequisites.
