# native aquifer band cache

Source: Calx 3184491e, `src/worldgen/terrain.calx` `check_band_uniform` and
`substance`. Only pure pinned density without a blender, ordinary non-lava
ocean fluid, and bounded local cell grids use this shortcut. On the second
query of an unresolved band, learn all 12 positions in their existing order.
Exactly equal statuses permit the same fluid without sorting neighbors,
except the water/lava scheduling edge; mixed bands return air only at least
five blocks above their maximum level, where all pair pressure gradients are
below -2 and cannot turn nonpositive density solid. Any other position uses
the old path. No vertical safe-span or dense cell-cache change is in this
variant.

## correctness

`AquiferBandCacheTest` covers 1,866,888 block and fluid-scheduling queries,
four seeds, ordered/interleaved columns, negative and near-border coordinates,
out-of-grid queries, wide-grid fallback and the exact blended callback trace.
Its raw digest matches the original perf implementation
`00a81c361e25a50db108dee3da8aa24f17f98f6e656d9c50ff04c7087e7ade43`.
The candidate classified 955 uniform and 915 mixed bands. The complete
sealed `feature-iceberg_blue` response from all compared Java and native
forks was byte equal (615,647 frame bytes including 615,576 blob bytes,
blob SHA256 `ee8e5e00fcb5cfa6ee28e796a21d1d3443724e65a6efa54e2478cca165b4ac95`,
canonical digest `cd2a637d18a3e0c1505b534bb00f665277e33e335ef05ce2abfd495f0b67fc6c`).
It matches the published Vanilla golden and the 3184491e native release.

## benchmark

Compile `AquiferBandBench.java` against each revision's classes and run
alternating fresh JDK21 processes with fixed CPU affinity/heap. The exact
witness and callback trace run before the timed section. Each process warms
three iterations and measures nine iterations of 196,608 queries using
thread CPU time, allocated bytes and wall time; compare process medians.

Observed on exact perf-hot-paths e0d639947, CPU7, JDK21, Xmx768m
(five fresh baseline and five candidate processes):

| metric | baseline | native band |
| --- | ---: | ---: |
| median thread CPU | 9.463 ms | 5.022 ms |
| median allocated bytes | 1,916,928 | 756,000 |
| median wall time | 14.746 ms | 9.140 ms |

The aquifer assay improved 1.88x thread CPU and reduced allocation 60.6%.
Full iceberg adapter response (three fresh processes each, same CPU, no
profiler) median case 1.848 s -> 1.780 s; full cold process 5.509 s ->
5.435 s. This small overall wall-time difference is **not** a strong
end-to-end speedup claim. Native 3184491e was 0.658 s case / 0.674 s cold.
A dense cell index experiment eliminated its hot-query allocation, but
the combined variant regressed case median; the additional native
vertical spans were exact but did not improve the isolated median.
Neither is included in this patch.

JFR baseline was diagnostic only: 9 of 62 sampled case stacks included
`TerrainAquifer.substance`, and `ensureNearby` accounted for about 26.2 MB
of 73.6 MB weighted case allocations. Cold startup mostly loaded structure
and registry assets; those owners were not changed. These measurements do
not establish server TPS or 10x end-to-end gains.
