# Data-oriented performance pass

The Java 21 generation path now reuses stock biome search results by horizontal
climate and depth interval, batches exact corner distance calculations within
quart cells, and packs surface fluid marks by column. Heightmap searches stop
once both requested heights are known. Custom and blended paths retain their
existing handling. Biome ties continue to prefer the previous leaf and then
the original tree traversal order.

## Measured result

A clean Java 21 build at 68a3478aa ran the eight pinned feature cases against
Calx faf2c24c on Windows 11. The standard bench_hot_paths.py run used three
warmup rounds, five measured rounds per process and three forks. The median
round was **861.853 ms Java** and **441.946 ms Calx**, or **0.513×** native
throughput. These round trips include adapter overhead and do not measure
server TPS. Parity and a twofold improvement over the starting revision have
not been reached. The starting revision daae5fa63 measured 985.508 ms against
436.322 ms in a separate two-fork run, so cross-run comparisons are indicative.
The surface change was separately paired at 903.373 versus 860.758 ms over
three forks.

## Correctness

Clean-build tests covered 9,994,240 raw density floats, 1,179,648 scalar
versus bulk corner choices, 129,024 climate targets and leaf histories,
6,144 additional randomized biome decisions, and 45 material/carver chunks.
The eight sealed native feature hashes matched. An instrumented comparison
matched 4,704,984 ordered RNG events, with SHA-256
699bd709b2cd508837b1c9a2659138c3d1c6c2f2b55c7525e9219ada685125ee.

## Experiments

Dense aquifer cell storage, a direct-mapped surface noise cache, retained
cross-chunk corner caches, transposed surface storage and a primitive
FindTop interpreter did not show a reliable end-to-end improvement and
were reverted. The existing rank-prefix experiment remains restricted to
history-independent biomes. Extending it to stock Overworld needs a proof
that history-sensitive biome resolution and per-center snapshots remain exact.

## Reproduction

Use the pinned Calx receipt and verified assets described in
[performance acceptance](JAVA-PERFORMANCE-ACCEPTANCE.md). Compile with
Java 21 and invoke tools/bench_hot_paths.py with --probe features and the eight
case filters from the pinned reference profile. Use --warmup 3 --rounds 5
--forks 3 and record the report. Run the standalone tests
BiomeDepthGroupTest, ColumnCornerBulkTest, StockXzBiomeTargetTest,
StockFindTopTest, FixedSurfaceTest, StockMaterialTest and
OverworldDenseGridTest with the verified surface and carver assets.
