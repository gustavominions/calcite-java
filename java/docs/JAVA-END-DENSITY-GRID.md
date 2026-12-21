# End base-terrain grid specialization

The pinned End final density is add(squeeze(grid(source, 8, 4, 8)), +0).
For an unblended aligned chunk the path now computes 3 × 3 × (height/4+1)
corner samples and fills a primitive output array. This removes per-block
density graph dispatch and cache probes, not the actual noise or grid
interpolation. The original float expression order, including multiply
by zero and add +0, is retained. Other settings, dimensions, blend
callbacks, out-of-bounds coordinates, and public generic density probes
retain their previous routes.

EndChunkDensityGridTest compares raw float bits with the original generic
volume path: 2,359,296 samples, multiple seeds including Long.MIN_VALUE,
negative and far positions, full-size and partial-height volumes. The
four native End terrain fixtures are also exact. The check does not
generalize to edited data packs or other interpolation operators.

ABBA on OpenJDK 21.0.13.1, pinned logical CPU 6, six direct generated
chunks per sweep, 24 timed samples per build, all block, height and mark
witnesses matching:

| Direct Java terrain | Before | After | Speedup |
| --- | ---: | ---: | ---: |
| End center group | 2.271 ms/chunk | 0.462 ms/chunk | 4.92× |
| Outer End group | 2.318 ms/chunk | 0.567 ms/chunk | 4.09× |

The four-case framed adapter also includes many one-column sampling
requests and serialized output. With four forks and matching goldens,
the Java branch was 23.51 ms/sweep versus 4.29 ms/sweep for native
Calcite on CPU 4. Direct chunk speedup is not a native victory, nor a
claim about live ticks, world generation with structures, or gameplay.

With more warmup (28 sweeps) on CPU 6, four fresh JVMs per implementation
measured 11.01 ms for Java and 4.47 ms for Calcite. Timing is sensitive to
warmup and placement; both paired comparisons still favor the native
adapter. For the larger, **non-batched** 25-center end-to-end Java
component run (through construction of save and packet objects, no I/O),
four cold JVMs on CPU 4 measured 5.92 → 5.04 s, with matching witnesses.

Reproduce the direct groups by compiling tools/benchmarks/EndChunkWarm.java
against the chosen build and using EndChunkWarm inner and EndChunkWarm
outer. Output is wall and owner-thread CPU in microseconds per chunk.
The last line is an exact SHA-256 witness over blocks, heights and marks.

Do not enable the experimental one-column specialization: it preserved
bit-level output but did not improve the matched benchmark. Reusing
unblended corner samples between successive column requests is a separate
candidate and needs owner-scoped state and an equality test before use.

## End structure-owner columns

StructureStarts owns a detached, bounded 64-slot corner-column table for
unblended stock End. It keeps only exact old float results, using a
33-bit validity mask per slot. The table is lazy, per owner, and does not
reach placement clones, public single-column queries, or other dimensions.
Eviction and fallback never change the output. This version uses the
one-column loop only with the owning sampler, where reuse pays for it.

EndColumnOwnerTest checks 239,616 raw float samples and 1,152 block
columns. The separately matched release Calcite checked 39 focused cases
(terrain, structures and features). EndOwnerColumnsBench simulates
End City-style groups of four corner queries, comparing its fast and
slow modes on equal data. CPU6 ABBA, 32 timed sweeps per mode: clustered
86.29 → 26.52 µs of owner CPU per column; dispersed 114.36 → 38.46 µs.
The separate starts-end_city reference case matched exactly and improved
20.61 → 9.51 ms in four paired Java forks. The native adapter was still
faster (0.112 ms); this is only that one case, not full structure throughput.

## Fused base-block materialization

For the same pinned aligned chunks and only without blending or a density
adjustment callback, the base fill now consumes the 3 × 3 × Y corner array
directly. It no longer writes and scans an intermediate float per voxel.
The interpolation retains the previous arithmetic order. Since the aligned
stock End band has no fluids, it writes only positive solid blocks and
updates both heightmaps together. Float density export, adjusted terrain,
out-of-range inputs, and other settings keep their existing paths.

On this pinned graph the output material depends only on whether SQUEEZE
is positive. Clamping makes positive inputs at most 1; the cubic term
cannot cancel half of a positive normal input. For subnormals the cubic
term rounds to zero and only the smallest positive input rounds to zero
when halved. Raw NaN and both signed zeros remain nonsolid.
`EndFusedGridMaterialTest` verifies both signs of every subnormal and
zero, deterministic raw-bit samples and edge values, and 5,308,416 blocks
plus heights and marks against the unfused path. The separate float export
test still matches 2,359,296 raw float samples. A focused comparison
matched 48 reference fixtures: four terrain, five surface, four carvers,
three structures and 32 features.

With the existing `EndChunkWarm` harness (fixed 512 MiB heap, OpenJDK
21.0.13.1, CPU 2, two fresh forks per variant in ABBA order, 11 warmup
and 12 timed sweeps per fork), median owner-thread CPU per generated
chunk was 492.45 → 292.60 µs for central End and 467.58 → 317.33 µs for
outer End. Blocks, heightmaps, and fluid-mark digests matched.

In a separate same-host process-pipe comparison (CPU 1, 512 MiB, six
rotated-order forks per version, 36 warmup and 16 timed sweeps), all four
fixed End terrain cases matched the goldens before and after timing.
Median sweep: 12.86 ms prior Java, 10.73 ms fused Java, 4.35 ms release
Calcite (source `faf2c24c`). Wall time varied across forks; this is not a
native win. The 25-center non-batch Java component benchmark (CPU 2,
768 MiB, ABBA) measured 5.56 → 5.16 s with the same canonical packet/save
witness. It includes generation, lighting and object construction, not
external clients or disk I/O, and has no native counterpart in this run.

## Height-only structure queries

When a structure needs the highest occupied Y rather than the entire
stock End column, walk the same cached density planes from the top and
stop at the first solid block. Corner interpolation and the SQUEEZE
test retain the old float operations. Out-of-range coordinates use
the full-column path; structures that actually read blocks still get
their full columns. `EndFirstSolidTest` matches 3,360 columns across five
seeds, with empty/clipped levels, both heightmaps, and grid boundaries.

`EndFirstBench` (CPU 7, four paired JVMs) measured 7.081 → 3.676 µs near
the center, 36.613 → 32.034 µs on scattered outer inputs, and 18.500 →
16.747 µs on void inputs. Ordered digests matched in all groups. Thread
allocation fell from 1,056 to 0 bytes/query after sampler warmup. These
are calls to the structure-height route, not whole structure generation.
An independently compiled integrated build matched the release Calcite
and goldens for 11 structure and four terrain cases. The framed End City
case measured 9.90 → 9.20 ms versus 0.114 ms for release Calcite on CPU 6
(six rotating forks, 24 warmup sweeps, 12 timed sweeps). The framed
change was small and varied across forks; the native gap remains.

## End City rejection

End City uses the height of the lowest of four corners only if all of
them reach Y=60. The stock End resolver now stops once a corner fails
that test, and does not visit height cells below the cutoff to distinguish
two equally rejected sites. For accepted sites it still obtains the
same four exact heights and returns the minimum. The general structure
height query is unchanged, and unsupported coordinates follow it.
The standalone test checks 1,536 exact accept/reject decisions and
41 rejected layouts with unchanged subsequent RNG output.

Four Java 21 forks on CPU 7 (ten warmup and ten timed sweeps) measured
11.04 → 9.27 ms on the pinned End City reference; release Calcite took
0.113 ms. A separate fixed sample of 25 placement candidates in the
central void measured 7.88 → 3.71 ms (native 0.075 ms), with exact empty
structure results. The latter is a rejection-path workload, not a
claim about production throughput.
