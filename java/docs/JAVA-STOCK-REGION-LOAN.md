# stock region construction from filled terrain

At Calx `0a957126`, native `worldgen/region.calx::RegionChunk.of`
hands the filled terrain into the detached feature region and scans its
contiguous section rows. Uniform vector runs need only one air fact.
The Java owner now copies the complete block and generation height
arrays once and scans contiguous section rows. Exact equal-adjacent
comparison identifies uniform sections without examining their registry
facts per cell; mixed sections consult the same owner-specific air
predicate for every raw state. The source body and its fluid mark lists
remain independently owned. Unlike native storage, this does not
truncate trailing air sections or do any zero-copy ownership transfer.
No saved/live authority, cache, write fence or shape semantics changes.

The native executable `java/tools/native_stock_region_loan.calx`
constructs actual detached native nine-column regions, then dispatches
a stock flower_default configured feature. Uniform dense, mixed dense,
sparse 66-section and all-air cases include exact cave/void air, water,
leaves, generation floor/surface arrays and ordered marks. Original
Java, changed Java and native produce identical placement booleans,
subsequent RNG, center occupancy, heights, marks and raw states across
all 2,018,200 bytes (499,712 states, three positive and one negative
placement). SHA-256:

`b0cd1194a3f0a9ad1e991c95befe559f08c22045e1b11cf8509cb99aae3e2493`

`StockRegionLoanTest` also checks that every base state remains equal
to its original value and that changing the detached generation
height and marks never changes the source. The optional first
argument compares the actual native binary transcript.

The optional `--bench MODE COUNT` measures the complete construction of
40 fresh nine-column 384-height regions plus the actual same stock
flower placement. The already-filled base exists before timing. The
same JDK21, CPU5 affinity, Xms400m/Xmx400m and checked RNG/block/count
checksums were used; three warmup and five measured batches per JVM,
three fresh JVMs/version interleaved A/B/B/A/A/B, without profiler.
Reported medians are medians of fork medians (milliseconds).

| profile | wall original | wall changed | speedup | thread CPU original | thread CPU changed |
|---|---:|---:|---:|---:|---:|
| dense uniform | 75.1575 | 46.9631 | 1.60× | 70.0852 | 21.8280 |
| dense mixed | 57.7931 | 44.2210 | 1.31× | 54.8948 | 36.3598 |
| sparse | 55.0606 | 39.7416 | 1.39× | 49.7232 | 25.2524 |

Wall fork medians, original / changed:
uniform [86.6211,75.1575,60.5718] / [53.7706,46.9631,29.8208];
mixed [56.2812,57.7931,59.9863] / [34.9935,44.5144,44.2210];
sparse [50.7087,60.4063,55.0606] / [39.7416,47.7139,29.0809].
Identical checksums: -278416970590, -343243543390, -484567012190.
Shared load and allocation affect wall-time dispersion. These are
scoped Java region construction + feature results, not whole terrain
throughput or native-vs-Java server latency.
