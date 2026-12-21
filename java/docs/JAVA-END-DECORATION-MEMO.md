# Compact End decoration memo

The production fresh-stock End path (stock End biome source and noise
settings, 0–255 bounds, no skylight, no structures and no saved neighbors) now
omits an exactly-zero state-ID suffix from detached terrain memo entries.
Cave air and any other nonzero IDs are preserved. It expands a memo hit
straight into one private mutable feature column rather than first
allocating an intermediate expanded terrain column and then copying it.
Biome resolver history, decorator order, lighting and save/packet
publication do not change. Overworld, custom End, structured and
saved-neighbor cohorts keep their previous paths. This does **not** enable
the experimental rank-prefix batch on live tickets or change neighbor routing.

## Measurement

Two alternating cold JVM pairs on the same CPU, Java 21, 768 MiB fixed
heap, seed 42 and 25 adjacent fresh End centers. The pipeline includes
fresh generation and feature decoration, lighting, zlib framing, Anvil
terrain save/reopen and packet reconstruction. This is not a live TCP or
multi-player benchmark. Each saved row is verified after reopening but not
fed to the next fresh cohort. A world with saved/blended neighbors is a
different workload and is explicitly outside this measurement.

| Metric | Before | After |
| --- | ---: | ---: |
| Main-thread CPU, pair 1 | 2.147 s | 1.851 s |
| Main-thread CPU, pair 2 | 2.178 s | 1.830 s |
| Main-thread allocation, pair 1 | 3.655 GB | 2.217 GB |
| Main-thread allocation, pair 2 | 3.654 GB | 2.218 GB |
| Retained entries per run | 324 | 324 |
| Accounted memo bytes per run | 43,597,440 | 6,456,658 |
| Hits / misses per run | 5,301 / 324 | 5,301 / 324 |

Wall time was inconsistent (5.324 → 4.233 s and 12.248 → 13.127 s)
under shared-host contention. The CPU and cumulative allocated-byte
figures are from the same Java platform thread, not process RSS or a
server-wide result. All 25 witnesses matched per pair, including packet
and reload sections, lighting, saved ticks and metadata, entities and
POI projections. The cross-JVM witness canonicalizes only NBT compound
key order; the harness verifies exact frame and terrain save round trips
within each process.

## Reproduce

From `java/`, with release 21 compiled classes and the verified assets
from [the chunk pipeline benchmark](JAVA-CHUNK-PIPELINE-BENCH.md):

```sh
javac --release 21 -cp "$CLASSES" -d "$WORK" tools/benchmarks/StockMemoPipelineBench.java
taskset -c "$CPU" java -Xms768m -Xmx768m -XX:-UsePerfData -cp "$WORK:$CLASSES" \
  calcite.world.StockMemoPipelineBench end 42 "$SURFACE" "$CARVERS" "$FEATURES" "$STRUCTURES" "$BUNDLE"
```

Use the same seed, pin, bounds and CPU for each comparison. The reported
wall, CPU and allocations exclude clarity checks and witness hashing;
sum each measured column over all 25 centers. An alternate
`overworld 4213` configuration checks the ordinary Overworld path.
