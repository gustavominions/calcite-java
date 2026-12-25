# Four-lane sealed owner pilot (default off)

This extends the two-lane owner fixture, not the production scheduler.
Measured on published `perf-hot-paths` d646bf9, tree
`8d1d3b98c1c17ead0d97867430907e4353dcbbe2`; production class
bytes unchanged from 3c6893d. Same seed 42, exact 26.4.1 assets,
stock full-height Overworld, structures disabled, real exclusive
save lease and real owner queue/Anvil publication. Four adjacent
fresh positions (-33,31), (-32,31), (-33,32), (-32,32) arrive on
tick 100. Distant honestly generated saved D (160,160) arrives on
the next owner tick. Prepare D once before timing, clone the save
for every trial. Four physical worker slots and budget four,
CPU affinity 2,3,4,5 (AMD EPYC 9V74), Microsoft JDK 21.0.13.1+2-LTS,
fixed 1 GiB heap, default GC, target tick cadence 50 ms.
This is not a game server or TPS test. No cross-width normalization
against the earlier two-worker/768 MiB fixture.

The ordinary case A uses its actual production independent workers.
A single latch following each actual neighbor read establishes the
same legal empty snapshot as sealed B; no fake storage result,
artificial per-lane delay or work removal. The gate wait is measured
separately, not subtracted. B uses `withSealedFreshGroups()` with
unchanged scheduler and actual sealed durable receipts.

## Results

Independent fresh JVMs A/B/B/A with common unrelated D warmup,
two first-only measured samples per mode:

| Metric | Ordinary A median | Sealed B median | B change |
| --- | ---: | ---: | ---: |
| All five owner-ready wall | 2901.547 ms | 3579.120 ms | **+23.35% slower** |
| Process CPU | 11070 ms | 7445 ms | -32.75% |
| Java allocation | 1,255,913,008 B | 545,630,528 B | -56.56% |
| First fresh ready | 2386.395 ms | 2386.460 ms | essentially equal |
| Five-demand sample p50 | 2653.225 ms | 3555.379 ms | +34.00% |
| Five-demand sample p95 | 2901.546 ms | 3579.119 ms | +23.35% |
| Fresh completion rate | 1.393/s | 1.118/s | -19.74% |
| Independent D load start from t0 | 2357.475 ms | 2386.548 ms | +1.23% |
| Aggregate gate waits | 18.797 ms | 0 | control only |

A wall range 2601.638--3201.456 ms; B 3506.831--3651.409 ms.
Both opt-in wall samples were slower than both ordinary samples.
The paired within-JVM raw-output control, not included in these
medians: A 2901.755 ms / 11200 CPU ms, B 3002.613 ms / 4930 CPU ms.
Even as the warmed second trial, B did not improve completion wall.
The B group removes work but computes its retained union largely
on a single worker, whereas four normal workers can simultaneously
compute four independent cohorts. The first lane uses the anchor
path and still arrives approximately as early; later lanes wait
for the serial remainder. No TPS claims or reliable population
percentile claims from two samples per mode. These are owner-ready
latencies sampled at 50 ms, five demands only. D's scheduled arrival
offset is 50 ms; D start recorded independently from t0.

## Receipts

Every actual ordinary run has five loads, four neighbor reads,
four empty observations and four normal fresh publications. Every
sealed B run has one ordinary load (D), one captured group and
four READY receipts, zero stale/withdrawn or ordinary fresh
publications. Six successful trials, 30/30 owner packets equal
their reopened saved packets. Paired AB compared **all 15 physical
slot observations** exactly: five present decompressed terrain NBT
records, ten absent entity/POI slots; all five packet bodies equal.
Across all six trials the canonical NBT (compound key order only
normalized) and packet SHA-256 values agree per column. Present
terrain NBT total 148,332 bytes, packets 126,004 bytes; no nonempty
entity or POI sidecars tested. Initial fresh LastUpdate is 100 for
all four; independent D remains 42. No whole region-frame/header
or arbitrary production interleaving parity claim.

## Reproduce

The two-lane benchmark invocation remains the default; width four
is explicitly selected via JVM property.

```sh
mkdir -p "$BENCH"
javac --release 21 -cp "$MAIN:$TESTS" -d "$BENCH" tools/benchmarks/SealedOwnerTickBench.java
for mode in A B B A; do
  taskset -c 2,3,4,5 java -ea -Dcalcite.bench.width=4 -Xms1g -Xmx1g \
    -XX:ActiveProcessorCount=4 -cp "$BENCH:$MAIN:$TESTS" \
    calcite.runtime.SealedOwnerTickBench controlled "$mode"
done
# Repeat with controlled AB in a single JVM for direct raw slot comparison.
```

See the two-lane fixture documentation for the five CALCITE_TEST_*
asset variables and exact class compilation. Full metrics, actual
read membership, asset hashes, per-lane readiness and publication
receipts are in `tools/benchmarks/sealed-owner-quad-evidence.json`.

**Decision:** do not promote the serial sealed group as default.
The measurable 56.6% allocation reduction is real within this
fixture, but elapsed completion worsened on four available cores.
The next test should profile the serial group's terrain, decoration,
snapshot, lighting and save stages separately. If work is dominated
by decoration, equal-rank writer windows are disjoint; precompute
the exact serial biome history/retained-quart inputs, then test
only disjoint same-rank writes in bounded reserved slots and retain
canonical prefix handoffs/retirement. If lighting dominates, test
independent frozen halo projections in already reserved slots while
retaining durable callback and owner admission fences. Do not
blindly parallelize mutable history or submit nested blocking jobs
to the same physical pool. Any adaptive smaller group must account
for overlapping ordinary writers invalidating readsets. No live
scheduler or default change is made by this benchmark.
