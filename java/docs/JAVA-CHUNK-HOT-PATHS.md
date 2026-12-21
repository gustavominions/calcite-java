# Chunk hot paths: work removed, not JVM flags

This comparison separates production code, a detached generation prototype,
and the native oracle comparison. None measures multiplayer TPS. All checks
use Minecraft 26.4.1. Production remains Java 21 without preview flags,
native kernel dependencies, or relaxed durability.

## Production paths

- The light owner stops scanning when no completed chunk awaits admission.
  Writes and publication still drain first, and real admissions retain
  their order. Holder epochs and the ordered demand snapshot are reused.
- Entity-free chunk and light packets size the buffer once. Block-entity
  packets keep the bounded NBT path. Moving a viewport processes edge
  intervals instead of allocating a sorted map, preserving update order.
- Saved, non-generating bootstrap reuses read-only region handles for one
  leased snapshot. Ticketed reads still reopen as needed after generation.
- The End island sampler visits possible contributors in increasing
  distance, retaining vanilla float arithmetic and a safe upper bound.
  Stock End biome erosion ignores Y: one ID per chunk suffices. Other
  routers keep the original point path. The End compiles only reachable
  density nodes. Bulk and scalar mode tags remain distinct.
- Surface rules reuse seed jitter, not stateful biome answers. A cell with
  the same biome at all eight corners skips the distance calculation.

Local benchmarks: the idle scan removed from 144,000 checks of 576
resident chunks went from 4,635 to 17.9 ms. This isolates the avoided work.
After that change, caching the demand snapshot reduced a warmed pass of
the real 256-resident-chunk queue from 86.77 to 20.33 µs. Large raw packet
batches (8 views × 9 sends) went from 6.54 to 0.75 ms before compression.
The small flat packet through zlib did not show that gain. See
[the Anvil notes](JAVA-SAVED-COHORT-IO-PERFORMANCE.md) for saved startup.

## End generation

Seed 42, full-height End, 25 adjacent centers (64..68,-1..3), JDK 21.0.13.1
and 768 MiB heap on logical CPU 6. It includes terrain, features, lighting
and construction of packet/save objects, not disk or network. The regular
path still processes one cohort at a time. The detached benchmark batch
runs the union of passes and captures the prefix each center would see.
It does not enable batching in the server or support multi-noise,
saved/blended inputs or structures.

A six-run crossover measured 31.52 s for 8ac69cf, 7.22 s for the first
rewrite's regular path, and 3.28 s for its detached batch. A second
crossover with the bounded End plan, packed density mode, and uniform-cell
shortcut measured 6.16 s regular and 2.98 s batched. A final direct
counterbalanced retest (batch, old, old, batch) measured 3.216, 31.969,
30.924, and 3.067 seconds: 31.447 to 3.141 s by fork medians, or about
10.0× in this detached test relative to 8ac69cf. All witnesses matched:
363c1daacbc35f32a61e9ee3b0a46f5ba848d1e965e98b308e07db41ad411457.
Only NBT compound key order is normalized between processes; the
in-process test also compares exact packet bytes, ticks, entities and POIs.
See [rank-prefix batching](JAVA-RANK-PREFIX-BENCH.md) to reproduce.

## Native comparison and remaining gap

The native release adapter is pinned to
faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1. Run bench_acceptance.py with
the matching native receipt, verified Mojang --bundle and explicit
--probe biomes, terrain, and density selections. The measured subsets were
biomes/end-end-40 through -45; terrain/end-columns, end-far, end-origin
and level-end-in-overworld; density/router-end-erosion, vanilla-end-islands
and vanilla-end-islands-legacy-cached. Each timed group checks exact output
before and after timing. Final matched sweeps, 4 JVM forks and 4 native processes, medians:

| End subset | Java | Calcite native |
| --- | ---: | ---: |
| 6 biome fixtures | 22.00 ms | 16.65 ms |
| 4 base-terrain fixtures | 36.25 ms | 4.38 ms |
| 3 density fixtures | 24.63 ms | 9.84 ms |

A separate near-tie for the 6 biome fixtures did not survive the final
rerun, so no win against Calcite native is claimed. The 25-center experiment
is against the preceding Java branch, not these native adapters.
Format and full default six-family instructions
are in [performance acceptance](JAVA-PERFORMANCE-ACCEPTANCE.md).

The remaining target is the production schedule of Overworld feature
passes and neighborhood materialization. In the two-center full-height
Overworld component benchmark, generation and decoration accounted for
about 99% of wall time. Making framing, saves or lighting free would not
make that workload 10× faster. A shared production graph must reproduce
each center's rank-prefix view, stateful biome tie handling and legacy
and saved-neighbor inputs before replacing the scheduler.

The first integrated build passed 3,706 affected sealed cases. The final
router and biome change passed a further 1,750 scoped rechecks, not a new
full-corpus or playability claim.
