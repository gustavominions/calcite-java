# generated terrain handoff

`TerrainHandoff.assemble` takes a detached stock terrain column and the nine quart columns chosen by its caller. It builds an ordinary `WorldChunk` without repeating biome-source sampling. The quart lookup clamps Y after Voronoi corner selection. The handoff preserves generated block palette order, both `_WG` heightmaps, the center quart data and ordered fluid post-processing offsets, and primes the four final heightmaps from the installed blocks.

The in-memory test uses the pinned native 26.4.1 `surface`, `terrain` and `chunk` probes. It checks all 8,192 block biomes across two checkerboard columns, including a negative chunk coordinate; an Overworld column at (-2, 3) spanning Y -16 through 15; and the ordinary section bytes, section counts, six heightmaps and 72 pending fluid offsets for that column.

The result is explicitly **unlit**. No decoration, fluid updates, lighting, chunk status promotion, Anvil writes or live chunk admission are done here. The saved-world feed still requires a saved full, lit chunk.

The next barrier, `WorldLighting.initializeFreshNeighborhood`, accepts a complete fresh 3×3 **after** features. It derives sky sources from the final blocks, tells the light engine the occupied sections in X/Z order, and drains once. Every fresh column remains disabled. The existing parked Void path uses that barrier before its separate center propagation; a general terrain column is not automatically sent through either phase.

The in-memory light test checks the pinned native `light` packet bytes, point values and flags before and after separate center propagation, with and without a sky. It also checks the propagation work count in the latter phase. No save or listener is involved.

`FeatureRegion.handoff` transfers a decorated column after all contributing feature passes. It keeps the final blocks, biome data, all six heightmaps, ordered post-processing marks and separate pending block and fluid tick queues. As in native protochunks, saved tick delays start at zero; only the later tick owner can unpack them at its current game time. The transfer currently rejects columns with block entities or entities. It does not run post-processing, advance statuses, or register the column with the live world.

The optional `GeneratedFeatureHandoffTest` uses `CALCITE_TEST_FEATURE_FACTS`, `CALCITE_TEST_SURFACE_ASSETS` and `CALCITE_TEST_CARVER_ASSETS`. It places springs, scheduled granite, soul sand and glowstone in memory. Native fixtures verify the column outcome, light before and after separate center propagation, and when both tick queues become due. The queue comparison does not run those ticks' block or fluid effects.

`StockWaterPostProcess.apply` handles one marked stock full water source. It runs the existing fluid tick immediately against the caller's block owner, then applies the liquid block's stock bubble-column update when supported underneath. Flowing water and non-water marks are declined without writes. The caller still owns ordinary block side effects and must keep unsupported marks out of this path; this does not run a full post-processing batch, enable ticking, or publish a chunk.

The in-memory witness uses the immediate water-spread and magma cases in pinned `src/test/flowing.calx::post_processed`, with write order from `world/flowing.calx` and `world/block_updates.calx`. It checks first-pass writes only, not the later scheduled effects. This is source-derived validation, not a new native executable replay.
