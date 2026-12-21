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
