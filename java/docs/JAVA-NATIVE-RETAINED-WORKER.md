# Stock retained READ, private imposter terrain and section-change handoff

The real native single-worker trace from [the earlier source investigation](JAVA-NATIVE-RETAINED-STAGE-BLOCKER.md) now has a Java **detached generation owner**, through
`StockWorldGeneration.beginDetachedRetained(center, saved)`. This is the detached worker; the separately implemented [stock level section receiver](JAVA-NATIVE-RETAINED-SECTION-RECEIVER.md) awaits live scheduler integration. Ticketed generation, generic/replay, historical retrogen and shared worker admission are unchanged.

On a canonical structure-free ordinary Overworld source this entry takes one physical current lit FULL outside the final 3×3, within the previously admitted terrain closure. STARTS stays empty, and the native scheduler's READ waits, TERRAIN, already-complete DECORATE and FINISH run in source order. No disk/storage demand is added. Only a complete stock body with empty structure/entity metadata and section-compatible typed ordinary dungeon block entities (or an empty list) is accepted. The old section block-biome palettes and sampled quarts serve different native consumers; only the actual READ supplies the latter. The shape requires valid mark offsets and saved tick rows, but does not run them: `into_imposter` drops marks, ticks, light and status. The original save remains intact.

The chest and spawner remain in the imposter's private pending map even though the physical tags say `keepPacked=0`. A supported typed lookup may promote a private row. An actual change to block-entity data still refuses. Ordinary feature setters into the imposter are black-holed as in Calx. Bulk ore section writes are **not** black-holed: they update the private section, and the worker returns every ordered set under its contributing decoration. They are not ordinary block updates or authorization to change an MCA. The caller cannot take the finished columns via generic `Cohort.take()` and drop the edit stream. The typed result retains its exact original input for a later compare and does not authorize writes.

## Actual native and physical evidence

Native Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler `ff3db0faa92327a95489169732761d34c24ce9a7`, official 26.4.1 assets. The optional `--section-sets` on the original native witness emits its actual `Made.Decorated.sets`; it verifies no changed block-entity data or decoration warnings in this input. The original mode remains available. Witness executable SHA-256 `80d01b1a1572ba312d25caa9d9882c78b6c0e19e903d2752f455f6e5015aa28b`.

Seed 0, existing (3,1), requested (6,1). The existing physical FULL (62,144 bytes) contains a dungeon chest and spawner. All 417 planned positions match the source trace: 1 READ, 72 STARTS markers, 25 BIOMES, 225 TERRAIN (one actual saved imposter), 93 DECORATE, 1 FINISH. The 344 real advances include the READ; 1,536 saved quart IDs match raw SHA-256 `690be8dcd88916184866bde3951d3407145004a785bf05bffd6056fe031b6ce1`.

| native receipt | result |
| --- | ---: |
| ordered section writes | 900 across 6 decoration turns |
| distinct changed positions | 881 (19 revisited) |
| native pre-light FULL | 35,895 bytes, exact |
| native lit FULL | 50,357 bytes, exact |
| native lit packet | 44,324 bytes, exact |
| refreshed source and generated center | 2 physical MCA slots cold-reopened, exact |

The six ordered native batches contain 217, 359, 75, 52, 164 and 33 records, representing four stock section state IDs. Java compares all source coordinates and states, not just a count or the final section. The independent native transcript has SHA-256 `f8d7631aed25c969c206a348aec51d241527d87f8a2a6691369120a6ad47a1a8`. Fixed biome, publication-halo input, duplicate BE position, foreign loot and a mismatching saved source do not acquire ownership. Existing all-fresh regression: 344 stages and 47,684-byte native unlit FULL still exact.

Run `calcite.world.StockRetainedReadTest` with assertions and the verified `CALCITE_TEST_PLAY_ASSETS` from the repository root or `java/`. Compile `java/tools/native_stock_retained_stage.calx` in the pinned tree as before; give the original five inputs and add `--section-sets` to emit the independently comparable tuples. No live terrain mutation, new chunk demand, provider/guest, active mob or additional publication capability is implied. The source-bound `generated_sets` held/pending receiver is now separately implemented over the actual ticket owner. Actual online integration still requires wiring each native decoration completion at its own barrier; eagerly saving the neighbour or silently deferring all events to FINISH is not equivalent.
