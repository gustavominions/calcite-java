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
