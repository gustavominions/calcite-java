# Stock ore placement

The vein containment pass reads radii, not coordinates. Keep all radii together and reuse its four
primitive fields and two column bounds in the active detached region. There are no thread-local or
global caches. At maximum configured vein size (64), array payload is 7,456 bytes per active region;
regions not placing veins never allocate it. A skipped sphere has radius zero (all generated spheres
have radius at least 0.5). Index order, double expressions, write order and RNG order are unchanged.

Target rules compile verified block names and tags to immutable-by-construction block type IDs or
membership bits once. Missing required tags still fail during parsing. Probabilistic matching still
consumes a draw only after the block matches. See Fabian, *Data-Oriented Design*, §§7.2, 9.5 and 16.1,
and [Algorithmica, AoS and SoA](https://en.algorithmica.org/hpc/cpu-cache/aos-soa/).

## Scope and reproduction

Linux x86-64, OpenJDK 21, logical CPU 4, base `cd06c130`, no profiler. All assets come from the
existing verified 26.4.1 inputs. Benchmark classes can be compiled against both trees' production
classes, with the same resources in the runtime classpath.

- **Placement.** Run `calcite.world.OreVeinWorkspaceBench FEATURES.gz output-file` and compare files
  with `cmp`. Then run with `bench` instead of the file, `-Xms256m -Xmx384m`. 33 stock configurations,
  2,328 calls on 12 authored mixed-rock regions per round, both RNG families. Each file contains
  1,747,918 identical bytes (every draw, success flag, chunk/heightmap, scheduled ticks, sidecars).
  Median of three independent per-fork medians (20 warmup + 21 measured rounds): thread CPU
  **17.14 → 11.48 ms**, allocation **6,630,256 → 90,528 bytes**. Workspace alone: **14.91 ms** and
  **90,528 bytes**.
- **Repeated full centers.** `StockChunkPipelineBench noise SURFACE.gz CARVER.gz FEATURES.gz 5 3 2
  STRUCTURES.gz SERVER.jar`, `-Xms350m -Xmx700m`. Add `-Dcalcite.pipelineAccounting=true` to the
  benchmark driver for per-sample thread CPU/allocated bytes on stderr. A/B/B/A independent forks: five measured
  pairs per fork after three warmup pairs. Stock seed 42, structure-free Overworld, two revisited
  centers (0,0) and (−3,5). For the complete pair, median wall **1709.54 → 1513.60 ms**, generating
  thread CPU **809.20 → 742.23 ms**, thread allocation **531,739,124 → 500,390,052 bytes**. JVM / disk
  noise exists. The center-specific canonical witnesses agreed for all 40 measured outputs.
  A separate same-JVM A/B with isolated application classloaders compared 372,073 raw output bytes
  (fresh/deflated/reloaded packet, saved document, sidecars and queues), all equal; this avoids
  conflating per-JVM compound-map iteration order with a generator difference.

The second workload includes generation, decoration, lighting, packet build/encode/deflate, writes
to temporary Anvil and reload. It is not a 25-center cold frontier, live ticket queue, or server TPS.
No multiplication of these gains by other changes is justified.

## Interaction with adjacent-center batching

A separate cold A/B/B/A with the experimental Overworld rank-prefix batch already enabled used 25
adjacent centers, seed 42 and 1 GiB fixed heap. Median total wall was **13.302 → 12.967 s**; the two
candidate forks took **12.199 and 13.735 s**, bracketing the baselines (**13.242 and 13.363 s**).
Allocation per center fell **43.64 → 42.03 MB**, but collector time rose **254 → 559 ms** (four
collections in both). All four fork witnesses matched (5,474,142 canonical bytes per run). This does
not establish an incremental throughput or GC win for the combined cold batch. Keep the two results
separate; do not promote ore into that path based solely on the placement or repeated-center result.

A separate A/B with isolated application classloaders in the same JVM confirmed **4,410,790 raw bytes**
across all 25 centers, including packets, frames, terrain documents, sidecars and reloaded packets
(plus 5,474,142 canonical validation bytes). Across independent JVMs, unnormalized compound key
order can differ. Do not use object equality or equal byte counts as substitutes for the raw comparison.
