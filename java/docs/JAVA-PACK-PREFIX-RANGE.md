# native pack prefix index

Calx `0a957126`, `pack/resources.calx::first_at_least` and
`stacks_every`: each captured pack is sorted by resource path, then
namespace, and a directory listing binary-searches to the first path
at least its exact prefix. The old Java query scanned every file in
every pack for every registry/tag directory. It also retained a tree
node per captured resource. The physical winning-resource enumeration
walked the complete override map, losing the native sorted order and
including .mcmeta companions when the query's suffix was empty.

Capture retains an immutable flat sorted entry list after the existing
overlay winner selection. A filtered view shares that index. Every
listing visits only its contiguous prefix range, applies the same
suffix and companion exclusion as native, and preserves the same
independent namespace/path filter algebra. The winner-only route
needn't keep lower stack lists. The physical selected pack owner keeps
its existing immutable exact winner lookup plus one sorted key list:
directory lookups use the same bounded prefix search, with no second
pack filter/winner walk, and return sorted immutable results with
defensive value copies. Explicit direct companion lookup still works.

`pack_prefix_range_fixture.calx` runs actual native folder, overlay and
filter readers and both listing paths on two authored packs. Ten
queries cover equal paths across namespaces, nested paths, prefix
neighbors, suffixes, no matches, companions, selected/old overlays
and cross-rule namespace/path filtering. Java compares 23 native
stack rows and 20 winners exactly, and compares actual
`ServerDataPacks` winning list order and decoded tag fragments.
The previous physical owner demonstrably returned a different list
order and included a companion in an empty-suffix listing.

The larger independent exhaustive comparison covers 90,144 distinct
captured entries across three packs, 36 queries, 5,809 visible stack
rows and 1,959 winners. Every identity, reference, layer, and ordered
winner agrees. The authored query ranges contain 6,375 entries per
pass across all groups/packs, rather than 90,144 * 36 full scans.

## scoped listing performance

Direct A/B of the existing stack and winner listing methods, not
worldgen, whole-server TPS, or boot I/O. Original source from Java
`01ba2f1`; the candidate changes only the listing/index methods and
filter short-circuiting. Both execute the same generated 90,144-file,
36-query input, one stack and one winner query per directory/suffix,
checking the same output checksum `8dabb1dc2fac015b`.
JDK 21.0.13.1, CPU affinity 7, SerialGC, Xms/Xmx256m,
ActiveProcessorCount=1. Eighteen warmup and eleven timed sweeps in
each new JVM; alternating fresh forks A/B/B/A/A/B/B/A/A/B.

| fork | original median ms | candidate median ms |
| --- | ---: | ---: |
| 1 | 158.028 | 6.846 |
| 2 | 754.434 | 9.950 |
| 3 | 495.860 | 13.806 |
| 4 | 606.250 | 9.161 |
| 5 | 478.028 | 8.866 |
| median of forks | 495.860 | 9.161 |

About 54.1x on this selective query workload. The shared machine was
busy: absolute times varied widely. Even the fastest original fork
median was 11.45x the slowest candidate fork median. This comparison
does not measure a full boot, runtime ticks, the benchmarked terrain
profile, or the additional physical winning-key index's gain.

Reproduction: use `PackPrefixRangeTest --bench` against the two
compiled implementations, with the same JVM flags and affinity.
The test compares the entire native fixture and independent larger
reference when invoked without arguments.

    python3 java/tools/reference/pack_prefix_range_inputs.py "$inputs" > "$result"
    cp java/tools/reference/pack_prefix_range_fixture.calx "$calx_checkout/src/"
    (cd "$calx_checkout" && "$calx" build --release src/pack_prefix_range_fixture.calx -o "$fixture")
    "$fixture" "$inputs" >> "$result"
    cmp "$result" java/src/test/resources/calcite/pack/pack-prefix-native.tsv

No data-pack admission, file/ZIP rules, new lookups, underlying file
access, registry IDs, plugin behavior, or client authority is added.
