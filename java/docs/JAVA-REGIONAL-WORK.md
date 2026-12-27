# regional chunk work (D2575, D2616)

Reference: Calx `19e1adf0a`, commits `038272f4b` (#1593) and `4c1e35322` (#1661).

The split policy is separate from entity ownership. `RegionLayout.Snapshot.playersApart(dim)`
now matches native `Layout.players_apart`: at least two regions in **the same dimension**
contain players. Ticket-only regions never make a world eligible, but all of that world's
regions (including ticket-only ones) participate once it is eligible. The separate global
owner covers unclaimed chunks. A region can merge indirectly through a ticket footprint.
`splitWorkRegions` projects the ordered region IDs; it is not a worker dispatch API.

The current whole-owner Java server still executes one owner turn per dimension. Its
`calcite.TickPhase` JFR **world** event includes `splitEligibleDimensions` from the layout
published at the previous barrier. Other phases use `-1`. This is eligibility telemetry,
not Calx's `apart-ticks` counter (which counts ticks that actually went by region).
`RegionSplitPolicyTest` exercises the eight native layout cases, independent component
search, real `TicketedStockLevel` tickets/player moves and transfers, and the JFR boundary.

## work still needed before enabling the native setting

1. **Owner loan, not whole actor migration.** Native D2575 keeps entities on a single level
   stream. `PreparedCohortService` currently runs `WholeRegions`; `TicketedStockLevel`,
   `TicketedStockSimulation` and resident owners check the construction thread. Calling
   `tick()` from multiple workers would violate those checks and share mutable queues,
   world state, player sends and persistence. `RegionActors` is not a replacement for
   those live owners: it models explicitly split entity actors, which D2575 leaves to tests.
2. **Native spawn stream lifecycle.** Production `split_spawning`/`lend_random` lazily fork
   from the current level raw seed with `mix_stafford13(seed ^ (id * GOLDEN))`, without
   advancing that level stream. Parent-stream `split_streams` is the split-entities test
   path, not spawn-only production. `RegionalSpawnRandoms` ports the global slot, lazy
   fork, immutable raw+Gaussian loans, retained-ID/retirement rules and inactive reset.
   `RegionalSpawnDraws` now ports the separate entity seed streams and stride IDs:
   advance the coordinator seed once for a wave with newly active slots, fork the
   local streams, include all (even empty/global) slots in the stride width, and
   return the highest actually used ID, including rejected constructors. Draw each
   UUID from the entity's legacy seed as `Body.made` does, retaining the post-UUID
   RNG state. The explicit `LiveNaturalSpawning` regional owner-admission seam is
   tested with two independent origin workers, including refused entities. The
   actual server ID allocator now uses one reservation-aware `StockEntityIds`
   source in live and replay cohorts; regional batches return the highest consumed
   stride before ordinary IDs resume. The explicit seeded resident constructor now
   consumes native yaw and chicken timer draws after UUID, shares its body source
   across existing supported AI/growth/despawn/grazing and staged loot draws, and
   recreates that constructor on seeded load before overlaying the saved UUID/timer.
   No extra random-state field is written to vanilla NBT. Binding the native global
   seed stream and recorded clock to default stock initialization, complete entity
   AI/random draw parity, recorder lines and live regional `LiveNaturalSpawning.tick`
   (presently `ThreadLocalRandom`) remain. This is not a production tick dispatch.
3. **Immutable worker terrain and local spawn ledgers.** Native `lay_out_spawning` and
   `terrain_loan.calx` build a stable ownership/terrain view at the barrier. Java must loan
   held block/biome/light/structure facts and count populations at the cut, admit no worker
   into `LiveResidentMobs`, and commit candidate spawns and allocated IDs in the native
   order. Native `tally_by_region` also counts plugin caps under a whole entity owner,
   independent of the setting. The native cap-provider contract is not yet bound to Java's
   `LiveNaturalSpawning` admission gate.
4. **Weather/random ticks.** `TicketedStockSimulation.randomTicks` advances shared LCG
   coordinates and uses `levelRandom` on callbacks that can mutate the world immediately.
   Native `tick_regional_weather` dispatches work with local state and explicit border
   handling; eligibility alone does not permit concurrent calls to Java hooks. Port the
   loan, border work and deterministic return protocol first. Preserve scheduled/block
   entity phases, player/tick order and the native fallback guards for plugin callbacks,
   thunder, recording, terrain availability, and minimum dispatch size.
5. **Integration and proof.** Enable `parallel-regions` only after the execution path is
   real; default off, retain setting in recordings and replay it rather than the host
   config. Add actual apart-ticks based on dispatched world work before relayout, not this
   eligibility metric. Replay D2616's forceload, one player, two separated players, merge,
   transfer, stop/restart and mixed-dimension cases on 1 and 4 workers with the setting off
   and on, comparing complete output/terrain/entity saves. The native empty startup tag
   77 is now decoded/written by the Java log codec; absent means off. The whole-owner
   replay driver refuses enabled recordings before copying their world, until the actual
   regional executor can honor the recorded mode. Verify same-build Linux and
   Windows and profile real tick CPU rather than detached orchestration alone.

## Updated source audit (D2607 / CAL-2804, 0a95712650)

Do not replace the ordinary `WholeRegions` host with the split-entity test
scheduler: native `Network.use_parallel_regions` leaves entities on the level
owner. The work that becomes regional is natural spawning and weather/random
ticks, using the topology published at the *preceding* barrier. Here is the
ordered cut that must be implemented and tested, not a second tick loop.

1. **Authoritative inputs and phase order.** The live factory now binds one
   owner-confined legacy level RNG per realm, with the initial position LCG
   equal to the low 32 bits of the seed rather than consuming its first draw;
   see [JAVA-LEVEL-RANDOM-OWNER.md](JAVA-LEVEL-RANDOM-OWNER.md). Ordinary
   `LiveNaturalSpawning.tick` previously used `ThreadLocalRandom` and
   category-major iteration; native `tick_chunks_with` creates its global
   spawn state/category mask, obtains ordered spawn-candidate chunks, shuffles
   on the level RNG, then uses chunk-major eligible categories. Inhabit
   updates and chunk selection order are observable. Java currently runs
   `TicketedStockSimulation.randomTicks` before `LiveItemEntities.tick`,
   whose natural spawning follows items/orbs/fireworks; native runs natural
   spawning before weather and both before entities. Port the real whole-level
   order, candidate list (including sendable/non-entity-ticking distinction),
   caps, seed/ID/recorded time and unhandled rules first. Do not attach the
   existing spawn loop to the authoritative RNG merely by changing a supplier
   before those ordering differences are resolved.
2. **Coordinator's spawning cut.** `lay_out_spawning` uses ordered region
   IDs plus slot zero for GLOBAL, including ticket-only and empty slots in
   stride width. `spawn_by_region` snapshots spawn state, local caps,
   player block/safe-sphere information, global blocking/hard boxes, free
   chickens, terrain and structure context on the owner. Worker input is a
   detached view; `SpawnOriginLoan` only proves a sampled height/conductor
   origin today (and currently rejects GLOBAL); it is not a general spawn
   view. Extend the real read owner with bounded immutable block, biome,
   fluid, light, structure start/reference and context lookups, body/listing
   generation receipts and explicit typed missing requests. No worker may
   call `TicketedStockLevel.editable`, `LiveResidentMobs`, storage or
   packet callbacks. Capture all active lanes or fall back before any loans
   are consumed. A global slot must be treated distinctly from a named actor.
3. **Worker spawn turn + owner publication.** Port the native `SpawnTurn`
   resumable chunk/category continuation with a worker-local copy of
   SpawnState/charges/occupancy and `RegionalSpawnRandoms` lease, plus
   `RegionalSpawnDraws` stride/seed/UUID lease. Bound the number of physical
   workers separately from chunk generation. Workers stage candidates,
   actual constructors (including rejected ID draws), read cuts and requests;
   no mutations of resident state. The coordinator joins each wave, collects
   staged reads in slot order, executes unresolved reads on the current
   owner in that order, resumes the affected slots, and returns exact final
   legacy seed+Gaussian, seed/ID receipts and candidate list. Publish in
   native slot/candidate order only after the required read cuts. Restore the
   base level RNG; never replace it with a worker's. Failure before admission
   consumes nothing; a fault after externally committed work is fail-closed,
   not a replay of the wave. Plugin spawning/cap hooks and thunder require
   the native one-pass path; no generic plugin guard bypass. Require actual
   spawn-candidate/constructor/NBT/packet/order parity, including rejected
   constructors and empty/GLOBAL lanes, one versus four workers, before
   enabling this production stage.
4. **Weather admission and ownership.** `tick_regional_weather` runs only
   with speed >0, at least eight admitted centers, multiple work owners in a
   player-split dimension, untaped level RNG, no blocking plugin callbacks or
   experimental/weather-incompatible owner state. The native plan routes
   each named work owner (including cuts, not just entity regions), admits a
   center only when its whole 3x3 FULL halo is non-loading, and includes
   foreign halo reads as at the wave start for border chunks. GLOBAL/no-owner
   centers are undispatched. A cold implementation can recheck each halo;
   do not port incremental performance shortcuts before correctness. Capture
   coherent immutable body/light/height/biome/facts+environment/guard revision
   and pin or validate all nine holders, including changes that keep FULL
   while replacing terrain/light or demoting readiness. Current
   `WorldChunk.SpawnTerrain` is insufficient. Do not fetch on workers,
   preserve the original ordered ticking list and apply the exact minimum
   dispatch check before changing any RNG stream.
5. **Weather worker replay and returned writes.** Wave seed = world seed XOR
   (game time × 0x9E3779B97F4A7C15) XOR (dimension index × 0x27D4EB2D),
   all wrapping. A dispatched center uses
   `mixStafford13(waveSeed ^ chunk.pack())`, a fresh legacy RNG at that
   seed, and position LCG initially high signed 32 bits; this differs from
   startup's low 32 bits. Its trial executes precipitation before section
   rolls, keeps exact selection/LCG cursors and local read overlay, and may
   only stage changes whose synchronous effects are proved local. Native
   `weather_hit_runs` classifies runnable, stopped, idle-with-light and
   idle-without-light; unsupported hits stop with exact state, local
   level RNG, position draw and next section/roll. A failed trial rolls back
   reads/writes/queue/drops/events and reruns from its initial chunk seed.
   A foreign write is mail with expected read state, not immediate visibility
   in the sender's view. Owner publication applies native local and across
   cut mail order, validates foreign expected state, queues navigation/light,
   flushes events and resolves redo per owner/center order (failed chunk
   restarts, deferred hit resumes with the returned full RNG+cursor).
   Undispatched centers then run on the original level and position RNG,
   not per-center forks. Keep the original stream even when all worker
   centers completed. A worker that only reports a no-op or unconditionally
   retries every center is not a regional weather implementation.
6. **Host/recording/acceptance.** Add the native property, auto CPU quota
   threshold >=3, legacy option precedence and actual dispatch counters only
   after the real cut exists. Preserve the actual mode and entropy seeds /
   draws in the input log rather than reading host settings during replay;
   the Java replay driver must continue refusing unsupported recorded split
   worlds now. Retain frozen or withdrawn work and owner/barrier state across
   layout changes; drain workers before closing save/pools. Native
   `test/cal_2804.calx`, `cal_3062.calx` and `cal_3030.calx` are the
   integration witnesses: one/two players, separated/merged/retired regions,
   ticket-only and multi-dimension cases, non-loading/readiness flips,
   global and border chunks, random gardening/weather, plugin guards and
   stop/restart, one/four physical workers. Require identical deterministic
   per-scenario native output (terrain+entities and ordered publication
   including RNG receipts), not equality of on/off RNG modes that
   intentionally fork differently. Count actual dispatched work separately
   from eligibility; a throughput/timing claim needs its own benchmark.

Until those prerequisites land, we have proved real startup RNG ownership and
bounded stock position scanning, not production split-world execution.

## Actual ordinary stock placement diagnostics

The prepared cohort's actual barrier requests the owned world's
`regionPlacement()`, maps the already admitted player identities to
their existing cohort slot ordering, and hands that read-only placement
to `WholeRegions`. The anonymous ordinary OnlineWorldFactory decorator
had inherited an empty placement, so even the diagnostic view in the
regular server never represented live ticket/player anchors. The
exclusive vanilla nonrecording factory now forwards the existing
MultiDimension owner observation. No new ticket is created, no entity
or recipient moves between execution owners, and no region worker is
enabled. Recorded factories still return the previous empty diagnostic
placement; `WholeRegions.ownership()` remains the whole owner.

`StockRegionPlacementTcpTest` exercises two actual synthetic
authenticated encrypted loopback players, separated by 32 chunks in
the Nether, and one actual physically saved Overworld forced ticket
(radius one). The already owned real player positions/realm and
existing ticket are observed at the actual completed barrier. After
both players are playing, precisely one dimension is split-eligible;
retiring one peer returns to zero. One run compared all 29 actual
world-phase JFR events with the previous barrier's calculated layout,
including both transitions. The test compares the entire observed
variable-length sequence, not a fixed timing/count assertion.
Other phases have diagnostic value -1. Both players drain their
healthy saves, and the physical forced ticket row is unchanged.

`OnlineRegionPlacementGateTest` proves the existing forced anchor
through the actual ordinary factory and confirms the actual recorded
factory's previous empty view. The old ordinary factory returns an
empty placement despite that physical anchor. The existing
`RegionSplitPolicyTest` also passes its eight source-native cases and
4,000 independent component comparisons. This is a prerequisite
for #1800/D2616's real regional scheduling, not activation of the
parallel scheduler, native apart-ticks or a throughput/TPS claim.
