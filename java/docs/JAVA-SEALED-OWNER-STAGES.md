# Four-lane sealed owner stage probe

This is a **timing-only** bench overlay, never installed in the production
classes. Exact d646bf9 production sources (same as 3c6893d), 4-worker
2x2 owner fixture, JDK 21, 1 GiB fixed heap, CPU affinity 2--5. The
normal owner benchmark showed the serial group cuts CPU/allocation
but worsens elapsed completion on the four-core fixture. This probe
locates the serial group's dominant stages, not a throughput result.

Two instrumented B trials follow one A in the same JVM with the
same prepared independent D and fresh exclusive save clones. The
timer stack attributes *exclusive* group-worker elapsed and
current-thread CPU to stage boundaries; nested retained-quart
resolution is not counted twice. Process CPU includes other JVM
threads and unrelated D, so is not the denominator here. Surface
material includes its normal lazy biome lookups, carved-fluid
queries, block writes, height/mark materialization; it deliberately
does not sample every individual surface quart request. The
instrumented elapsed/CPU numbers are not an overhead-controlled
performance comparison.

| Exclusive group-worker CPU | B1 ms | % | B2 ms | % |
| --- | ---: | ---: | ---: | ---: |
| Total | 3023.389 | 100 | 2872.126 | 100 |
| Pure pre-surface noise base | 815.202 | 26.96 | 794.836 | 27.67 |
| Surface material (incl. biome queries) | 1436.476 | 47.51 | 1388.139 | 48.33 |
| Carver mask | 259.408 | 8.58 | 241.608 | 8.41 |
| Carved-fluid context setup | 71.460 | 2.36 | 71.683 | 2.50 |
| Terrain history/join bookkeeping | 43.504 | 1.44 | 30.788 | 1.07 |
| Surface biome edge verify | 0.226 | 0.01 | 0.171 | 0.01 |
| Decoration (excl. resolved quarts) | 247.005 | 8.17 | 219.968 | 7.66 |
| Newly resolved feature quart palettes | 47.838 | 1.58 | 44.569 | 1.55 |
| Decoration history replay | 4.584 | 0.15 | 1.331 | 0.05 |
| Prefix snapshot handoff | 43.030 | 1.42 | 42.323 | 1.47 |
| Lighting and finish | 21.817 | 0.72 | 19.383 | 0.67 |
| Durable publication callback | 9.148 | 0.30 | 9.549 | 0.33 |
| Other coordination | 23.691 | 0.78 | 7.778 | 0.27 |

Group worker elapsed totals 3063.809 and 2924.406 ms. Both used
324 union terrain positions, 157 feature passes, 32 prefix snapshots;
anchor 225 actual terrain bodies and 94 passes; 331 variant
entries, 212 anchor hits, 344 actual pre-surface base generations,
332 quart transitions, zero terrain/quart refusals and no fallback
generation. Both groups reached all four READY receipts. Within
the instrumented JVM, both actual A-versus-B comparisons were
15/15 exact slot observations: five present decompressed terrain
NBT records, ten absent sidecars; all five packets identical.
All 15 owner/reopen packets matched exactly and per-column
canonical terrain and packet hashes also match the prior
uninstrumented receipt. No claim of nonempty entity/POI or arbitrary
production observation equivalence.

## Engineering conclusion

- Surface material is the largest **remaining** stage (48% CPU), but
  it executes lazy multi-noise lookups with exact history-dependent
  ties, plus mutation of distinct column contents and local surface
  caches. Blindly parallelizing the x/z loop is not justified.
  A future decomposition must preserve exact stock lookup order,
  cache hits, transition/exit leaves and mutation semantics. For
  example, prove unique closest leaf over every possible queried
  quart before precomputing any immutable lookup table; if a tied
  leaf cannot be joined exactly, retain the serial source path.
  Also isolate mutable SurfaceTile, rule/noise and aquifer contexts,
  preserve column RNG and ordered fluid marks. This is a research
  hypothesis, not an implemented speedup.
- The **pure pre-surface base** is the immediately bounded separable
  stage (~27% CPU). `SurfaceTerrain.chunk` calls
  `SurfaceBiomeEdge.verify`, then `NoiseTerrain.chunk`, before
  invoking carving and surface rules. StockNoiseMemo already
  distinguishes pure base blocks/heights/aquifer marks from
  history-dependent work, and bypasses adjustment/blend, rejecting foreign
  settings. Independent noise instances may compute upcoming
  exact base jobs ahead while the coordinator consumes strictly
  in canonical order, with owned bodies or immutable compact
  expansion, bounded residency, no saved/legacy/structure-density
  cases. Preserve the two entering/exiting resolver leaves in
  the later sequential surface/carver path. Respect the group's
  *physical* active-slot reservation even after any progressive
  lane completion; helpers must drain before these slots are
  returned, without nested pool deadlock or ordinary-job theft.
- Perfect 4-way acceleration of this stage alone under a serial
  phase model suggests about 1.26x, at most about 1.37x if entirely
  hidden by perfect pipeline overlap. These are theoretical
  bounds excluding startup, queueing, materialization and
  contention, not observed speedup claims. Lighting/finish is
  below 1% CPU and durable publication callback about 0.3%;
  prioritizing those would not address this bottleneck.

## Reproduce

See the four-lane fixture instructions for exact MAIN/TESTS compiled
classes and verified five CALCITE_TEST_* assets. With those environment
variables configured, run from the repository:

```sh
MAIN=/path/to/exact/classes TESTS=/path/to/exact/test-classes \
  bash java/tools/benchmarks/sealed-stage-profile/run.sh controlled ABB
```

The script verifies original source SHA-256, copies and patches
only temporary benchmark sources, compiles into a separate
overlay, and executes the real owner harness with the overlay
first on the classpath. It never edits the production checkout.
The source hashes, stage samples and full receipt logs are in
`tools/benchmarks/sealed-stage-profile/receipt.json`.
