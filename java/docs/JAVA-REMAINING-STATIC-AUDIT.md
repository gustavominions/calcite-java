# Remaining work from static inspection

## Session close

The main Java sources compile with `javac --release 21`. No parity suite or
live-client tests were run for this session. The findings below were collected
while changes were in progress and some call sites have since been wired.

Legacy density/biome blending and live station menus remain incomplete. Full
offline session replay, native plugin loading, and complete command execution
also remain open. The prepared blending graph is experimental and has no live
consumer yet. Recheck the remaining items against the current source before
running the platform and live-session gates.

This is a source audit of the working tree on 20 December 2026. The tree was
being edited during inspection. Recheck the named call sites after integration.
No build, test, replay, or live session was run for this audit. The priorities
below describe implementation and verification work, not measured failures.

## P0 · Runtime reachability

* **Gameplay plugin decisions.** The online observer in
  [OnlineServer](../src/main/java/calcite/OnlineServer.java) handles lifecycle,
  presence, chat and tick notifications. Its callbacks currently inherit the
  permissive `AfterTick` defaults for placement, break, held selection,
  consumption and spawn decisions. The call sites in
  [PreparedCohortService](../src/main/java/calcite/runtime/PreparedCohortService.java)
  exist, but the trusted Java host does not override those decisions there.
  [PluginCohortCallbacks](../src/main/java/calcite/plugin/PluginCohortCallbacks.java)
  and [CalciteV1EndpointSession](../src/main/java/calcite/plugin/CalciteV1EndpointSession.java)
  have no construction sites in the main Java source outside their declarations.
  Bind the supported event adapters before committing actions, then verify
  cancellation, ordering, callback failure, and unchanged state in a live cohort.
* **Scheduled functions.** [OnlineWorldFactory](../src/main/java/calcite/OnlineWorldFactory.java)
  supplies a no-op `dueFunctions` consumer to each ticketed spec.
  [TicketedStockWorld](../src/main/java/calcite/runtime/TicketedStockWorld.java)
  advances the timeline through that consumer. The only observed load of
  [SavedScheduledFunctions](../src/main/java/calcite/world/SavedScheduledFunctions.java)
  is the local clock preview in `SavedWorldStart.localClockStart`, which rejects
  nonempty queues. Connect saved schedules to the online owner and preserve
  queue ordering and persistence across restart.
* **Random block ticks.** [LiveSimulationHooks](../src/main/java/calcite/runtime/LiveSimulationHooks.java)
  constructs `LiveRandomBlockTicks` and exposes `randomTick`. The environment
  is bound in `TicketedStockWorld.spawnSky`, but no call to `randomTick` was
  found in the main source. Connect section selection and random tick execution
  to the normal level turn, including tick-rate rules and deterministic tests.
  Scheduled block and fluid ticks already have a separate path through
  `TicketedStockSimulation`.
* **Fluid presentation.** `OnlineWorldFactory.open` supplies no-op `event`,
  `sound`, and `blockChanged` methods to `LiveFluidWorld.Effects`.
  Block edits have their own publication path, but the effects adapter does
  not forward those fluid notifications. Connect the applicable audience and
  check client visibility alongside edits and disconnection.

## P1 · Completeness and failure boundaries

* **Commands.** [StockCommandTree](../src/main/java/calcite/command/StockCommandTree.java)
  builds the ordinary pinned command tree. The online `command` callback in
  `OnlineServer` routes through a bounded set of executors, including
  [StockPlayerCommands](../src/main/java/calcite/runtime/StockPlayerCommands.java)
  and [StockWorldCommands](../src/main/java/calcite/runtime/StockWorldCommands.java).
  Enumerate advertised executable leaves against actual dispatch and distinguish
  syntax support from world effects. Check permission and error responses with
  two authenticated clients.
* **Recipes and item data.** [StockCraftingRecipes](../src/main/java/calcite/runtime/StockCraftingRecipes.java)
  counts rejected ordinary recipes during loading. `unsupportedOrdinaryRecipes()`
  had no caller in main source at inspection. Report the rejected recipes and
  complete the needed cases. [StockItemData](../src/main/java/calcite/world/StockItemData.java)
  explicitly rejects several component shapes. Inventory persistence and network
  projections need round trips for supported nested data and explicit handling
  of unsupported saved data.
* **World generation.** [StockWorldGeneration](../src/main/java/calcite/world/StockWorldGeneration.java)
  selects the stock noise, flat and debug generators.
  [StructureStarts](../src/main/java/calcite/world/StructureStarts.java) and
  [TreeDecoration](../src/main/java/calcite/world/TreeDecoration.java) retain
  unsupported branches, and [StockTemplateJoins](../src/main/java/calcite/world/StockTemplateJoins.java)
  can reject unported neighbor shapes in strict mode. Inventory which pinned
  assets reach each branch before prioritizing fixes. Verify generation into
  an existing world, cancellation, edits and reload across chunk boundaries.
* **Recovery and checkpoints.** The online rescue journal is opt-in through
  `--rescue-journal`. [SavedWorldStart](../src/main/java/calcite/world/SavedWorldStart.java)
  and [StockWorldRescue](../src/main/java/calcite/world/StockWorldRescue.java)
  connect journal records to owned writes. Exercise interrupted multi-file
  checkpoints, full disks, journal rotation, isolated player failures, and
  restart from a private recovery copy. Confirm the behavior both with and
  without journaling. Static inspection cannot establish crash durability.
* **Scope of server scheduling.** [RegionActors](../src/main/java/calcite/runtime/RegionActors.java)
  and [WholeRegions](../src/main/java/calcite/runtime/WholeRegions.java) exist,
  but the online entry path uses `PreparedCohortService` and
  `TicketedStockWorld`. Do not count isolated region scheduler or plugin adapter
  tests as evidence that the online path uses them. Verify ownership, fairness,
  disconnect isolation and shutdown on the actual entry path.

## P2 · Evidence and release gates

* Follow [JAVA-COVERAGE-INVENTORY](JAVA-COVERAGE-INVENTORY.md) for the sealed
  40-probe, 85,976-case corpus. Keep the native Calcite and Vanilla axes
  separate, including the 385 Windows-only cases and Linux-only cases.
  Portable cases require evidence from both platforms. Retain input hashes,
  runtime fingerprints and native build receipts.
* Run the authenticated two-client session suite described in
  [JAVA-REPLAY-SUITE](JAVA-REPLAY-SUITE.md) after writing is complete. Include
  simultaneous admission, movement and visibility, edits, inventory, plugin
  decisions, disconnect and writer failure, autosave, dimension transfer and
  restart. Record actual outcomes and remaining restrictions.
* Update measured status only after the corresponding replay. Benchmark TPS,
  latency, memory and GC after functional parity, under matched workloads.
