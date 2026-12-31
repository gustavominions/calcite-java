# Native detached plain tree tracking

Native `worldgen/trees.calx::grow`, `record_trunk`, `record_foliage` and
`finish` have an actual complete source owner for a detached undecorated
non-Cherry tree: unique trunk positions in insertion order (linear membership
through sixteen distinct positions, then one separate set), every foliage
write in its original order, including duplicates, and the ordered trunk list
as the initial reverse-pop distance frontier. This Java owner now uses that
tracking flow instead of always building two HashSets. Native stock trees with
decorators, hanging-Cherry membership and other shapes keep their sets here.
The Java list path is narrower: only an exact authenticated authored configured
feature identity, no root placer, and fresh ordinary stock detached bodies;
no live sapling, mangrove, shared, retained/imposter, below-zero or custom
registry/inline definition uses it. The existing placement checks, write
permissions, grow RNG, bounded voxel shape and sparse fallback are unchanged.
The rare oversized shape reconstructs the original default HashSet insertion
order. No live/guest or other tree admission is inferred. The in-package
proof observation contains immutable lists and is unused by ordinary callers.

## Native actual source proof

`stock_tree_grow_lists_fixture.calx` loads the pinned stock `feature` data and
calls actual native `Grow.grow`/`finish` in fresh detached regions. The native
tracking receipts include unique trunk and repeated foliage coordinates in
exact order, independent final complete 3x3 block bodies, ordered post marks
and block/fluid tick queues, and the placement RNG tail. All 10 naturally
authored undecorated non-Cherry types (`acacia`, `azalea_tree`, `birch`,
`dark_oak`, `fancy_oak`, `jungle_bush`, `jungle_tree_no_vine`, `oak`, `pine`,
`spruce`), 23 actual placements (20 positive, 3 blocked), two signed/seam cuts
and three blocked controls: 203 unique trunk positions, 1,686 foliage writes
including 375 repeated positions, 3,391,488 complete block IDs, exact ordered
marks/queues and 23 RNG tails. Java observes the actual growth lists and
finishes the original tree; both exact sequence hashes and final state hashes
compare with native. The equal-but-independent inline oak definition remains
on its original sets; the membership threshold and original sparse ordering
have direct controls.

Native `dark_oak`, `fancy_oak`, and `oak` tree centers are materialized through
actual `decorated_chunk` and native `ChunkData.generated_for_save`, written and
cold-reopened from Anvil. The same actual Java feature placements are finished
with `FreshStockLighting.finishStorage` and cold-reopened: 3 × 16,384 blocks
and 3 × 16,384 biome cells match. Native raw sizes 12,506, 15,511 and 7,896
bytes; Java lit saves 16,333, 21,401 and 11,723 bytes. Distinct unlit/lit and
heightmap stages are not claimed raw-byte-identical.

A separate actual ordinary `Generator.full`, seed -47, taiga chunk (8,-18),
with structures disabled and the original stock template assets, produces a
real positive native tree body. Exact native physical cold Anvil raw 63,078
bytes SHA-256 `43140a2919128686ab68a28cd382d8964346ec9a2ed79e40a2fb9a02704493a6`. Java's ordinary generator and
stock lighting independently save/cold-reopen it: 98,304 block IDs, 98,304
biome IDs, 356 actual leaf cells, zero differences; 72,651-byte lit Java
raw SHA-256 `ebc5d47b162a31af7fcc0844f348e4ed9b541154a973429283daac1449a94a10`.
The original physical template/data-source checks remain in place. No
whole-playability, arbitrary feature, or complete raw native-vs-lit claim.

Native compiler `d41d6e119a66983359184bdde464281da7c4debb`, verified stock
26.4.1 jar. The uncompressed transcript is 5,967 bytes, SHA-256
`559bd08b4f89ea54033db88bb71dd144802ba669b4ea503a66dcbf78c4031efe`.
The bundled native direct tree FULL receipts and natural taiga FULL are checked
by their separate native raw hashes. Reproduce by copying the fixture to
`src/test/stock_tree_grow_lists_fixture.calx`, compiling with the pinned
native compiler and running
`reproduce-stock-tree-grow-lists.py --classpath <classes-and-resources>
--native <fixture> --assets <stock-play-assets>`. Standalone Java defaults
to direct native tree/written FULL proof; `full` includes the actual generator.

Regression tests: native Shape 57,806 ordered directed faces; leaf-state
38 order cases, 37,840 registry states; existing TreeCrownRowsTest and
ForestDecorationTest pass; **254** existing native live tree journals
(140 placed, 83,634 exact ordered writes, 64,948 edge faces) remain identical,
including 20 shelf attachments and 25,646 ordered podzol writes.

## Scoped paired benchmark

Three fresh JDK21 JVMs, CPU7, one active processor, fixed 720 MiB heap;
separate old/new classloaders within each fork, six warmups and five
alternating measured pairs. Each sample uses 30 actual stock placed trees
(10 configurations × 3 seeds), including their full placement and finish;
terrain preparation, whole-region checksum, and physical I/O are excluded
from the timer. Exact block/RNG/mark/queue checksum `b967e75b8cbd8275` in all
pairs. Median across the 15 measured samples: wall 37.145 -> 21.953 ms
(1.69x, 10/15 wins), thread CPU 19.413 -> 16.008 ms (1.21x, 13/15), allocated
15,894,024 -> 15,720,664 bytes (1.09% less, 15/15). Each fork's medians are
favorable; wall results are noisy, and earlier separate-JVM smoke timing was
inconclusive. These are scoped existing stock placement comparisons, no
world-generation throughput, overall retained heap, or Calx/TPS claim.
Reproduce with standalone `StockTreeGrowPairRunner` against independently
compiled original and changed classpaths and the same asset environment.
