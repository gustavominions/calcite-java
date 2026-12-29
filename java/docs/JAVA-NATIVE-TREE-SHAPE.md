# native bounded tree finishing shape

Calx `TreeFeature.finish` fills a native `Shape.full` voxel grid for
each tree's own bounded extent, propagates leaf distances, and visits
shape faces in an ordered scan. Java had used a second HashSet of Pos
objects for this shape, repeatedly hashing/allocating positions on
every face-line cell and every leaf neighbor.

The stock finishing owner now uses the native X/Y/Z dense shape index.
Roots, trunks and decorations become full before leaf-distance BFS;
actual foliage becomes full only afterwards. The previous trunk and
foliage collections and all feature/RNG/write order remain unchanged.
The native z-axis lines (x then y), y-axis lines (z then x), and x-axis
lines (y then z) emit positions only on an actual directed face
transition. Extents larger than one million cells retain the existing
sparse implementation, avoiding any new large allocation or admission.

The reference compiles Calx 0a957126's actual `Shape`, `update_edges`
and `update_line` with a directed-face recording callback.
`NativeTreeShapeTest` compares 57,806 individual ordered faces across
64 actual full/sparse fixture shapes including negative coordinates.
A full actual mega-pine placement, its nine stock neighboring columns,
and the real FreshStockLighting FULL output are exercised physically:
the original and changed nine-column state SHA-256 is
`440873e44bce1f78552f80e44d73afd8e9683d2117c7150c6ac7ef8abbaece7f`;
the 98,304 center states reopen byte-exact from the resulting cold
MCA. TreeLeafStatesTest and TreeCrownRowsTest also remain green.
Reproduce edge rows with
`java/tools/reference/reproduce-native-tree-shape.sh <calx-checkout> <compiler> | gzip -n -9`.

## paired real feature and biome decoration measurements

Three fresh JVM forks, separate classloaders and identical independent
owners, CPU 7, JDK 21, -Xmx720m and one active processor. Four warmup
pairs/fork and five alternating measured pairs/fork. Each workload
builds fresh plain stock terrain regions and measures complete feature
placement or decoration, not merely the isolated shape scan.

| full detached workload | original wall ms | changed wall ms | original thread CPU ms | changed thread CPU ms |
| --- | ---: | ---: | ---: | ---: |
| 16 real stock mega-pine placements | 23.622 | 18.670 | 15.166 | 11.548 |
| 8 complete old-growth pine taiga biome decorations | 63.672 | 50.591 | 32.695 | 25.512 |

Across the 15 matched pairs, median wall ratios were **1.370×** for
whole-tree placement and **1.344×** for complete flat stock biome
decoration. CPU ratios were 1.258× and 1.194× respectively.
The candidate won 10/15 tree wall and 13/15 tree CPU pairs, and
11/15 full decoration wall and 10/15 CPU pairs; one fork was noisy.
Original and changed complete nine-column block/mark checksums
were identical in every pair (8112892181211573464 for tree,
-6978274636577131189 for biome). These measured gains are for the
actual existing detached feature/biome owner, not unmeasured noise or
whole-server TPS.

Reproduce with `java/tools/bench-native-tree-shape` and independently
compiled original and changed classpaths. Compile TreeShapePairSession
against either version into SESSION, compile PairRunner separately,
supply CALCITE_TEST_FEATURE_FACTS and CALCITE_TEST_SURFACE_ASSETS, and
launch `PairRunner "SESSION:ORIGINAL_CLASSES:RESOURCES"
"SESSION:CHANGED_CLASSES:RESOURCES"` with the JVM/CPU settings above.
