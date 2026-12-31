# compiled tree decorators

Calx decodes the 11 variants in `src/worldgen/trees.calx:read_decorators` once.
The Java standing/fallen owners now keep immutable typed values in source list order.
Directions, chances, radii and providers are decoded at construction. A creaking
heart retains its local facts' precompiled log tag matcher instead of re-expanding
the tag on each neighbor. World reads, placement writes and RNG calls remain in
their original order. No results or per-tree working storage are shared.

**Correctness.** Against the unchanged Java parent (213a506), the restored owner
produced the same 1,056,038 bytes across 18 real placements: nine stock families,
two seeds each, 162 chunks and 2,654,208 block states. The trace contains each
RNG tail, emitted chunk, ordered block/fluid ticks, marks, heights and emitted
block entities. SHA-256: `2a1f7dcefb24ff7cfab3e51752a771b012aaf4e38754b5c82477c3dc8d9c62db`.
The new test also mutates an attached-log provider and direction list between
independently constructed fallen trees: the old owner stays byte-identical,
the new owner produces different output, and malformed input is rejected.
Separate existing tests passed: ForestDecorationTest (nine pinned reference
hashes), NativeTreeShapeTest (57,806 ordered native faces plus physical FULL
cold mega pine), TreeLeafStatesTest and TreeCrownRowsTest. The 18 new traces are
a Java A/B regression, not a new run of native Calx.

**Measurement.** JDK 21, Linux, CPU 7, fresh forks in ABBAAB order; 27 real
placements per measurement (nine stock families, three seeds), after three warm
batches. Feature parsing and construction of the 3x3 input windows are outside
the timed section. The same next-RNG / state checksum was consumed each time.

| fork | old/new | wall ms | thread CPU ms | bytes allocated |
|---|---|---:|---:|---:|
| 1 | old | 202.498 | 59.079 | 46,116,440 |
| 2 | new | 288.315 | 79.970 | 13,923,880 |
| 3 | new | 83.445 | 31.700 | 13,925,320 |
| 4 | old | 88.107 | 36.328 | 46,115,832 |
| 5 | old | 95.135 | 35.087 | 45,471,456 |
| 6 | new | 79.585 | 35.656 | 13,768,856 |

The stable result is **69.81% less median per-thread allocation**. Timing was
noisy, including a slower first new fork; not a demonstrated wall speedup,
Java-versus-Calx comparison, or whole-server performance result. Reproduce with
`StockTreeDecoratorPlansTest bench` in two separate classpaths, selecting the
same pinned feature facts / surface exports and processor per fork. For direct
byte comparison, pass a trace output path instead of `bench` and compare files.
