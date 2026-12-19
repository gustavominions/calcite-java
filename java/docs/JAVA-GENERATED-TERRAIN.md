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

`GeneratedPostMarks` joins the supported mark effects to a verified fresh light owner. It waits for the same center column to propagate and drain light, then walks its marks bottom-up and in insertion order. Full water sources still require stock stone/deepslate walls and a magma or soul sand base. Dry brown/red mushrooms are checked only over a short list of static stock supports: a sturdy up-face center preserves the mushroom, otherwise the owner writes air with flags 276. No light-level check or generic shape engine is added. An unsupported or failed mark leaves the pass incomplete; earlier writes are not repeated and neither pending queue is yielded. On success, both queues may be taken once, still pending for the existing tick owner. This is not a full chunk status and does not save or admit a chunk.

The optional feature handoff fixture also checks two real generated marks against the native `features` frame and both resulting schedules against native `ticks`. The in-memory post-light callback executes the source-derived bubble behavior through `WorldLighting.editBlock`; the prepared tick owner collects the pending block ticks before fluid ticks. A separate fixture invalidates the second mark to check that only the supported prefix runs and that no queues are released.

The optional fixture also retains two actual dry mushroom marks from a pinned native `features` frame. Their post-results are source-derived from `src/test/flowing.calx::post_processed` and the stock support facts. A later invalid support leaves the successfully processed prefix intact and its queued block tick pending.

`ExplicitFeatureCohort` owns the 5×5 terrain behind a fixed, ordered plan of nine explicit placement passes. It produces the center 3×3 receipt once, only after it has run all nine through the real `FeatureRegion` path. A missing contributor, a failed pass, a pending block entity, an entity, or a POI edit cannot yield an entity-free receipt. The snapshots carry the latest neighbor writes and their final heightmaps into the existing fresh light initializer. They do not certify that vanilla's stock feature passes, structures, or any later chunk status ran.

The optional `ExplicitFeatureCohortTest` replays two pinned native shared feature orders, including seven actual no-op selections. It checks all nine transferred outputs in both cases: at the shared boundary, the last water write leaves the final ocean floor at 11, while the last stone write puts it at 16. The two generation heightmaps stay at 11 in both orders. Incomplete plans cannot yield snapshots, and a receipt cannot be minted twice or reopened for more writes.

The same cursor supports marked stock grass block, podzol and mycelium via the native `SnowyBlock` shape branch. It reads only the block above, tests the pinned snow tag (snow layer, snow block and powder snow), and writes only a changed `snowy` property with flags 276. Its optional fixture matches the real generated grass/podzol marks from native `features`, then checks grass becoming snowy and stale snowy podzol clearing. An unsupported later mark still withholds the queues and does not replay the completed edit. The post-effect witness is the pinned shape code and native source test, not a new native post-processing replay.

The post cursor now yields position-bound queues once. The prepared owner can stage both as pending only if neither container already exists, without unpacking or changing the generation status. The same offered queues cannot be registered again, even in another owner. This does not provide the holder, loaded-entity or sendability signals that active ticking still requires.

The optional `ExplicitEndClosureTest` follows one entity-free, complete-height End cohort through nine explicit passes, fresh light initialization and propagation, one real snowy-ground mark and pending block/fluid registration. It matches the native feature transcript for the nine output columns and native light and pending tick frames. The known stock End noise settings disable original generation mobs; the fixture does not infer live entity readiness from that setting or from an empty entity list. No tick callback, network send, status promotion or save is part of the test.


The detached stock End cohort uses the ordinary End biome source and the
stock feature schedule, not the fixed-barrens fixture. It runs nine X/Z
passes over shared fresh terrain, choosing features from each pass's nine
retained quart columns and applying biome filters with their retained
Voronoi samples. Before it constructs terrain, its own structure resolver
must find no starts in all 441 chunks of the 21×21 halo. A missing cell
waits, a nonempty one disqualifies the cohort, and no later input can reopen
it. It declines block entities, entities and POI edits without publishing
their temporary changes. This is a detached finite cohort, not the live
scheduler or a claim that its neighbor columns are finished.

`StockEndDecorationTest` also needs `CALCITE_TEST_STRUCTURE_ASSETS`. For
seed 42 at (64, 0), the native `structures` probe confirms all 441 empty
starts. The native shared structured `features` frame matches 205,708
bytes over 25 columns, with 351 chorus blocks and no post-processing
marks, ticks, entities, block entities or POI edits. The test refuses an
incomplete halo and an actual End city start at (124, 44).

The successful cohort captures a separate 3×3 of ordinary columns for a
one-time fresh light initialization. The pinned `light` probe matches the
60-byte initialized neighborhood and the 20,567-byte settled output with
4,611 drained entries. Editing a returned detached body cannot change
that input. The stock cohort only propagates and drains the center when
its holder asks: an absent or canceled request and a request for an
edge without its own 3×3 yield no lit result. A repeated center request
does not light it again. Only the same center after drain may yield
unmarked pending ticks, which match native `ticks` before unpack or any
tick callback. It does not make any chunk FULL, loaded, or entity-ready.

To repeat the stock light service trace, run the native `features` probe
with End settings, seed 42, level [0,256], source the_end, shared/final,
and nine structured ops for x=63..65 then z=-1..1. From its final blob
expand the block runs for that same 3×3 to unsigned big-endian 16-bit
states (Y/Z/X within each chunk; X/Z chunk order). The result is
1,179,648 bytes, SHA-256
`4723515007fffbf45495e09a6300161140364f9099c16f86f94242dfb35404aa`.
Build `tools/reference/fresh_light_ack_fixture.calx` under the pinned
native checkout's src and run it with `--stock-light` and those bytes
on stdin. It calls the original LightService and matches the five stock
rows in `stock-end-light-26.4.1.txt`.

`CurrentLightAcks` is a detached owner-side filter on typed terrain bodies,
not a new light scheduler or a readiness signal. The caller provides the
send count from an actual `Came`; a reply attaches to that body only when
the reply covers its arrival and the chunk has not gone. Initialized and
lit lists are kept separate and retain service order. A `SwapDiff` is not
a new `Came`. The bounded native fixture uses real `LightService.step`
messages and the unmodified arrival/current methods from `Level`; it
does not run the full Level. The eight-line transcript
(`37f2de96d24a8e16d9e689b4acdd9aceda3b12e1bd582c6977ab0f7920022760`)
checks two init-only replies, replacement, unload and reentry. In the
last case the held holder's request lets initialization and lighting
arrive together; neither makes a Java chunk FULL or entity-ready.

## Wide flat layers

The detached flat layer and palette paths already carry integer registry IDs.
`WideFlatTerrainTest` compares IDs 65,535 and 65,536 at a section boundary
with an independently run native fixture, including both generation
heightmaps, and checks every cell through a palette pack and reopen with a
synthetic enlarged registry. To reproduce the native rows, copy
`java/tools/native/wide_flat_check.calx` to `src/wide_flat_check.calx` in the
original checkout at `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`, compile
with Calx `34c6db6258fa2dc92ddef2946e2702d3eb702c76`, and compare its stdout
with the standalone Java test. No official JAR or world save is needed.
`TerrainHandoff.assembleFlat` also materializes an unlit flat column with an
explicit appended block-state table. Its wide path keeps native first-cell
palette order for small sections and writes the larger palettes in the
original order. It leaves deferred layers alone, carries both generation
heightmaps, and primes the four final heightmaps. The native witness for
`WideFlatHandoffTest` covers a solid and a fluid at 65,536, uniform wide
sections, and mixed 8-, 9- and 16-state sections. It checks the actual section
body hash, not just the decoded IDs. To regenerate it, copy
`java/tools/native/wide_flat_handoff.calx` to `src/wide_flat_handoff.calx` in
the same disposable native checkout and make `to_chunk_wide` in
`src/worldgen/generator.calx` public for the fixture. No algorithm changes
or official JAR are needed. The test hashes the unlit section bodies and
does not make them sendable. No plugin provider, custom decoration,
lighting, Anvil or stock client admission is added; the stock lighting
entry point explicitly refuses such a registry.
