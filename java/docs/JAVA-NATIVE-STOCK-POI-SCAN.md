# Native stock POI section scan

The actual native `world.poi.scan` returns the sections in bottom-up
order. For each section, `may_have_pois` is true when an actual point
is present or the palette is global; a global section with no point
still has `may=true`. The point traversal is `SectionPos.blocksInside`:
X fastest, then Y, then Z, and each new record has the native type's
maximum free tickets.

The existing Java stock disk reconciliation previously ran
`RuntimePalette.counts()` (including cell traversal, boxed count
objects and sorting) to discover any POI, then traversed the
section's cells once more. Its missing-section terrain scan also
visited all cells of dark/non-POI palettes. The read-only source
now maps the actual named local slots to the pinned POI types:
a wholly non-POI palette is skipped, a uniform POI visits all
cells, a mixed nibble row is read from its packed word, and wider
local or global cells are read in the same Z/Y/X order. A named
but unused POI is only a conservative possibility: actual packed
cell occurrences alone produce records. No mutable counters,
palette/store changes or answer cache are added.

The native read-only `Scanned` shape feeds the existing reconciliation
and missing-section scan. The latter's global-empty section handling,
previous record lookup, table capacity, free ticket retention,
dirty/valid status, stale source checks, canonical checkpoint proof,
actual save and journal ownership, and edit rules are unchanged.
The strict healthy-existing-row validation and terrain edit
before/after comparison are not replaced. No new POI admission,
marker, entity, movement, permission or external behavior.

## Native and physical proof

Pinned compiler `d41d6e119a66983359184bdde464281da7c4debb`.
The source hashes of `world/poi.calx`, `storage/poi.calx`,
`world/chunk.calx` and the pinned facts are checked by the reproducer:

```sh
java/tools/reference/reproduce-native-stock-poi-scan.sh /path/to/pinned-calx \
  > /tmp/native-stock-poi-scan.bin.gz
```

Native actual `poi.scan`, `Pois.load/check` and `PoiChunk.write`
on six stock native Chunk bodies of four bounds, covering 326
sections, 4,946 ordered actual records and six empty-but-may-have
sections. All 21 ordinary stock POI types occur through real state
facts. Includes local/global, uniform, sparse, wide and a named
but now unused point. The 254-section signed-height case is included.
The binary witness SHA-256 is
`f1dffe5c8c5506c3cc1f580f06a618be85d473b3a8fd2b0d8d6fedd019f71153`.

Java compares every native record and may flag with the original
scalar read, the mapped source, explicit controlled generated Sub4
and the independently decoded cold terrain. Six actual Anvil terrain
rows; five real missing/invalid sidecar repairs via the existing
physical plan/write route, then cold reread with no new repair.
The clean missing/global-empty case does not become dirty and
doesn't create a file. Existing invalid records retain their native
lookup/free ticket state; already valid sections remain untouched.
Both the original production reconcile and new source match all
263,998 native prior/after sidecar bytes, SHA-256
`193fb66742e633a886d7ab287e89c100f2e61fa98371c9fcaabaeed5a3187fea`.
Terrain bytes and the sidecar before a planned write are identical.

Six focused suites passed: StockPoiUpdatesTest (ordinary native
edit/removal/replacement, stale refusal), StockPoiSectionPresenceTest
(native global empty/dirty omission, malformed strict edit refusal and
extension retention), StockPoiCapacityTest (native retained 64-slot
order and free/valid rows), StockPoiRegionCheckpointTest (16 real
canonical repairs across three signed regions and physical prefix
retry), GeneratedPoiAnvilTest (107 native records and exact region
header), FreshPoiChangesTest (29 native ordered survivors and valid
emptied section).

## Scoped A/B

Same JDK 21, CPU 8 affinity, fixed 256 MiB heap, three independent
fresh JVMs of each variant ABBAAB. Phase 0 writes the actual fresh
slot-table destination, not an allocation-elided list count: original
count/scan inserts directly; mapped scan feeds the same slot table.
Same six bodies/326 sections, 30 warmup passes and eight measured
batches of 12 passes. Phase 1 executes the actual production
`StockPoiUpdates.load` using the same physical prior sidecar files
and already parsed terrain documents, no writes timed: five warmup
passes and eight measured batches of two passes.

Every fork has identical native slot write order and actual
repaired plan bytes, combined digest
`c18ff607935facebb01e9358aef62a8d9740f824781b8b15547fbac37976fe3b`.
Raw per-batch measurements:
`evidence/native-stock-poi-scan-java-ab.tsv`.

Median of fork medians:

| Phase | Elapsed original -> mapped | Thread CPU original -> mapped | Allocation original -> mapped |
|---|---:|---:|---:|
| Fresh-slot scan | 71.820 -> 26.581 ms (2.70x) | 35.629 -> 14.225 ms (2.50x) | 20,113,200 -> 10,779,120 (-46.41%) |
| Physical read + reconcile plan | 105.063 -> 97.133 ms | 48.449 -> 43.853 ms | 30,733,172 -> 29,173,464 (-5.07%) |

Every mapped fork median beat every scalar fork median in the
first phase for wall and CPU. In the complete physical read/plan
phase the timings overlap between forks; the allocation benefit
is consistent but there is no repeatable end-to-end speed claim.
This is a Java-vs-Java existing local POI source scan, not a
whole-server, world-generation, ticket, storage-throughput, or
Calx-vs-Java performance claim.
