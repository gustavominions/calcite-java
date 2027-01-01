# native sparse old terrain edges

The ordinary saved source now follows Calx `worldgen.blending.old_chunk_of`:
only the 16 prescribed old columns (north/west interior and east/south
last-block boundaries) are extracted. The previous Java bridge expanded
all 256 columns across the dimension before the blender used those edges.
For the stock 384-block dimension the transient block image drops from
98,304 ints / 393,216 bytes to 6,144 ints / 24,576 bytes (93.75% less,
excluding object overhead). All saved block containers still pass their
existing complete palette decoding and validation before extracting a
column; duplicate sections and malformed indices anywhere remain refused.

The native primed WORLD_SURFACE_WG owner reads just the same 16 cells from
a valid saved map or computes just those columns on an invalid/missing
pre-terrain map. FULL continues to ignore its saved WG map. Missing block
sections remain air, the existing biome path still requires blocks for
blending sources, and reads outside world bounds remain unchanged. No
ticket, plugin, provider, generation admission, source ownership or
asynchronous save policy changes.

## evidence

Linux / Java 21, published prior Java baseline `21615d1`, native Calx
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`, official pinned 26.4.1 server
bundle. The isolated candidate was tested against the published baseline
classes.

- `NativeSparseOldEdgesTest`: 12 actual cold old sources covering
  local/global packed palettes, valid/invalid/missing WG maps, biome-only
  sections and signed coordinates. 20 target cuts / 500 quart-edge
  samples / 10,000 density values / 20,000 biome queries produce the exact
  previous dense-reader SHA-256
  `28a78a2b6b0e4bbafe75aebb1954ddeb4007cafacf890bfac63ef8045d477db0`.
  All three cold malformed controls remain refused (invalid interior
  palette index, duplicate section, noncompound block palette).
- `LegacyBlendColumnTest`: 80 exact native edges and 400 native f32
  densities; five cold physical sources; actual carver retrogen retains
  all 81,920 above-zero blocks and creates 16,384 below-zero non-air cells.
- `StockBlendDensityTest`: 37,840 native ground/surface facts and
  4,250 actual scalar native density results; ordinary blended carver
  changes 5,505 blocks and retains all 98,304 cold resulting states.
- `LegacyBlendLookupTest`: 193 cold source columns, four regions, five
  signed targets; exact 705,740-byte previous lookup trace.
- `HeldBlendingReceiptTest`: recompiled the existing
  `native_held_blending_receipt.calx` against the pinned native source
  and regenerated the exact 34,172-byte native Scheduler.blended /
  PackedRest stream with SHA-256
  `ec99436db295a6394694d90c8108dfbf2104617e4ce5913a3716010c4f4f0332`.
  Actual four old FULL sources, 64 packed f32 height words, one native
  matched old save after ordinary stock new FULL generation, physical
  cold reopen and twelve unchanged retired/unheld/stale slot checks.

## scoped preparation cost

`NativeSparseOldEdgesTest bench` on single CPU 7, Java 21, fixed
350 MiB heap / SerialGC, six warmup and 24 measured preparations in each
fresh JVM. Every preparation reopens the already read cold source
documents as a new Region, requests the same target and computes the
same offset/density outputs. The six processes ran in A/B/B/A/A/B order;
all sums were -988,474,248. The three paired trials all favored the
sparse reader on wall, CPU and allocated bytes.

| measurement (median of 3 JVMs) | dense A | sparse B |
|---|---:|---:|
| wall, ms | 721.169 | 264.460 |
| current thread CPU, ms | 338.513 | 124.723 |
| current thread allocated bytes | 134,418,800 | 28,077,992 |

This is 2.73x wall, 2.71x CPU and 79.11% fewer tracked allocations for
the scoped old-source preparation, not a throughput claim about the
whole generator or Calx-vs-Java server.

These are scoped ordinary CPU old-terrain source and save receipts. They
do not complete native GPU execution, general provider generation,
whole-server performance or a whole upstream functional revision.
