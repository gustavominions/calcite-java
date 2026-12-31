# Native grouped live stock heightmaps

Calx `0a957126` `world.chunk.Chunk.set_block` maintains the four live
heightmaps after the existing section edit and occupancy maintenance. It
skips their work if the old and new state masks agree, raises all four
directly for an all-counted state, and performs one descending scan for
an uncounted replacement at a map's top. The scan visits occupied
sections, applies each encountered state's exact mask to the remaining
maps, and clears unresolved maps at the dimension bottom. Partial masks
still use the existing individual heightmap update.

Java now uses that complete ordered owner for the pinned stock
`ChunkProperties` identity. Nothing changes about the edited palette,
version, occupancy, ticking, row cache, heightmap packing, public
`updateHeightmap`, loading or admission gates. The two WG maps are never
updated here. Rebound/custom properties keep their original scalar path.
No new world, holder, provider, or lighting authority is introduced.

## Exact source / cold proof

- Native source SHA-256:
  `3e29035eedf6b9950e981e9d87b1231a2fc87b458d7b2746c3e9322876d7de44`.
- Compiler revision `d41d6e119a66983359184bdde464281da7c4debb`;
  binary SHA-256
  `644faefd21d0e62ad6f3457ae21c0319bfe0119723aaee58234d850f9b91bb57`.
- Stock server JAR SHA-256
  `ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96`.
- Real `BlockStates.new` from the authored stock motion/no-leaves tags:
  12 state IDs, five distinct live height mask categories, and actual
  native `Chunk.set_block`/packed map and section source reads.
- Three vertical profiles: 1, 24 and 67 sections, including negative
  bottoms and the occupancy mask's beyond-64-section case.
- 13,056 per-edit native state/map comparisons: 2,206 same-mask, 1,520
  uncounted (911 with multiple maps requiring a scan), 2,879 all-counted,
  4,947 partial masks, and 1,504 no-change. Each edit compares its replaced
  state, canonical block read, and all six heights.
- 12 complete packed six-map snapshots, 1,507,328 cell comparisons and
  exact section counts. Nine physical Anvil FULL documents cold-read
  through the existing stock decoder, preserving all four live maps and
  the stored WG words. Further edit phases continue on the reopened
  body. The oracle restores the independently checked WG receipts for
  test continuation, not by extending the production loader.
- Native raw fixture SHA-256
  `f89d9ea3fa982aebda6da98dcd20912cc6493b3a870ada439063d6bd0de4b3c5`;
  deterministic gzip fixture SHA-256
  `d07e7597fe7041e9a08aef3c39f99320377d6517569c0c5976b994c5d664698b`.
- Reproduce at the pinned checkout:
  `python3 java/tools/reference/reproduce-stock-grouped-live-height.py . /path/to/pinned-calx /path/to/server-26.4.1.jar > grouped-height.bin`.
- `StockGroupedLiveHeightTest` also compares the original scalar edit
  owner on every native step and checks the existing custom fallback.
  `WorldChunkTest`, `ChunkPacketTest`, `ChunkAirRowsTest` and
  `SavedChunkFeedTest` pass, as does asset-backed `FeatureHeightUpdateTest`
  (37,840 classified states).

## Scoped Java-vs-Java measurements

Six fresh Java 21.0.13.1 JVM forks on CPU5, SerialGC and 384 MiB,
scalar/grouped/grouped/scalar/scalar/grouped, four warmup rounds and seven
measured rounds per stage. The benchmark calls the same actual
`WorldChunk` block mutation owner with only its old scalar or grouped
heightmap dispatch selected. The same-mask stage makes 65,536 edits; the
long removal stress stage makes 15,360 edits; the full native trace
replays all 13,056 witnessed operations five times across the three
vertical profiles. Checksums agree in all 126 measured samples.

Median of per-fork medians:

| Stage | Scalar wall ms | Grouped wall ms | Scalar CPU ms | Grouped CPU ms | Scalar allocated B | Grouped allocated B |
|---|---:|---:|---:|---:|---:|---:|
| Same-mask edits | 4.8393 | 2.0499 | 4.3827 | 2.0671 | 32 | 32 |
| Joined removal | 35.4120 | 16.7260 | 35.2753 | 10.0506 | 0 | 0 |
| Native edit trace | 45.1797 | 48.1859 | 33.2066 | 28.0227 | 2,316,120 | 2,314,920 |

The two branch-specific workloads improve CPU by 2.12× and 3.51×.
The complete native trace median CPU improves by 15.61% (1.19×), but its
wall result is mixed and slower by 6.65% on the shared VM. This is not a
whole-world generation, server tick, or Java-versus-Calx speed claim.
The grouped path is the exact native production source owner, with the
original scalar route still retained for non-stock and controlled A/B.

Raw data: [native-stock-grouped-live-height-java-ab.tsv](evidence/native-stock-grouped-live-height-java-ab.tsv).
Runner: `BenchmarkStockGroupedLiveHeight scalar|grouped`.
