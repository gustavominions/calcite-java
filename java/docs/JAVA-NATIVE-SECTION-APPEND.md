# Native direct local section images

Native `Chunk.write_sections` appends each `Section.send` into a
single local byte image; `Section.write` is the ordinary unaligned
form. Both write counts then the exact block and biome palettes.
Native `BlockContainer.FullPacked.write_aligned` (D271) emits local
5--7-bit slots directly as eight-bit slots in their big-endian word
order (reversed byte offsets within each group of eight indices).
It does not create a separate widened storage.

Previously Java's local `WorldChunk` section image constructed
individual palette byte streams, cloned their packed word tables,
and copied each resulting byte array into a second growing stream.
The aligned 5--7-bit branch also constructed a whole eight-bit
`BitStorage` and copied its words. The internal `SectionWireBuffer`
now writes the exact logical image length in one independently owned
byte array: existing count shorts, exact named palette order and
VarInts, big-endian words through the bounded Java array view, and
the native direct reversed-byte slot output for aligned local blocks.
The controlled generated Sub4 representation uses its existing exact
word widening sink, without creating another word array. The same
append owner serves the public individual palette and only-biome
snapshots.

The sizing pass uses the actual existing logical widths, named
slots (including stale slots), and word counts; no packing,
relisting, promotion, global ID, storage or palette mutation is
changed. No byte array or packed words owned by a live palette
escape. All public result arrays are independently owned, and the
existing packet constructor and framing, peer, holder, validation,
network and persisted formats remain unchanged.

## Native and physical proof

Pinned compiler `d41d6e119a66983359184bdde464281da7c4debb`.
The reproducer checks the native `world/chunk.calx`,
`world/block_palette.calx` and `world/biome_palette.calx` sources.

```sh
java/tools/reference/reproduce-native-section-append.sh /path/to/pinned-calx \
  > /tmp/native-section-append.bin.gz
```

Actual native `Section.write`, `Chunk.write_sections` (calls
`Section.send`), and `BiomeContainer.write` over six real native
chunks, 326 sections, including 254-section extreme, uniform,
local 4--8-bit block widths, global, mixed biome widths, and a
detached wide 512-entry biome registry. The binary witness SHA-256
(with headers) is
`339d5aea2380c9babbb19cfff68187849f37a134e3db7bf12dad23d636ebdcf4`.
The exact original and candidate Java images match 533,575 ordinary,
554,727 aligned and 164,404 biome-only bytes (1,252,706 payload
bytes), combined SHA-256
`3bbb565e2c65ceba0c3a7c5a7c2563106abb61423c42e836f62f0d43831344be`.
Five actual canonical stock columns were physically written to
Anvil/reopened and match all those native images, including the tall
column. The wide custom registry input is a detached writer control,
not new live admission. Controlled generated Sub4 palettes produce
the same native public bytes.

Additional previous-owner/current-owner raw comparisons cover
duplicate and unused old on-disk slots, all local widths, custom
registry IDs through global promotion, noise biomes, detached
appended-property columns, and mutation of returned images.
Their exact common digest is
`6897244cf0ee4a436294380e55f6ff309249c3983be34f5c0793c2b021e07908`.

Eight focused regressions passed: ChunkPacketTest (upstream raw
packet test), WorldChunkTest, GeneratedCompactDiskTest (98 native
sections, 9 cold), PalettePackLocalTest (120 exact cases),
StockGeneratedSub4Test (728 snapshots, 672 mutation/promotion steps,
56 cold), WideFlatHandoffTest (6 native wide hashes),
NativeStockGeneratedSectionsTest (98 sections, 401,408 cells, 7 cold,
0 wrong profiles), and UniformFlatGroundTest (6 physical FULL/cold,
4 distinct native layered_lit palette images).

## Scoped A/B

Same JDK 21, CPU 8 affinity, fixed 256 MiB heap; three fresh
processes of each variant ABBAAB, 70 warmup passes per phase over
the same five stock chunk bodies and eight measured batches of 24
passes (120 complete local images/batch). Ordinary, aligned and
biome-only public snapshot functions were measured separately;
the result escapes the timed loop. Every fork produces the same
raw output SHA-256
`976b4413030f4e25469ed1878e141050cedb74d0fed3737cd5cb59349e344462`.
Every batch is recorded in
`evidence/native-section-append-java-ab.tsv`.

Median of fork medians:

| Local image | Wall A -> B | Thread CPU A -> B | Allocated bytes A -> B |
|---|---:|---:|---:|
| Ordinary | 37.712 -> 6.396 ms (5.90x) | 26.633 -> 2.757 ms (9.66x) | 106,056,432 -> 12,170,352 (-88.52%) |
| Aligned | 35.307 -> 8.285 ms (4.26x) | 34.596 -> 7.675 ms (4.51x) | 116,615,280 -> 12,634,608 (-89.17%) |
| Only biomes | 10.159 -> 1.029 ms (9.87x) | 7.584 -> 1.038 ms (7.31x) | 31,388,016 -> 3,664,368 (-88.33%) |

All append fork medians beat every original fork median for each
phase in elapsed and CPU, despite the visible host wall variation.
This is the complete local section-image writer only, not full
chunk packet generation, compression, world generation, throughput
or native-vs-Java server latency.
