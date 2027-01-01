# Native ordinary local block palette word packing

The real pinned `std.palette.PalettedContainer.pack` local branch
(CLX-132), reached through the native noncompact
`BlockContainer.pack_direct`, discovers the first-cell palette by
reading packed words, and writes a second packed stream without a
4096-value staging list. Java `RuntimePalette.packLocal` previously
materialized all remapped cell IDs and called the individual
`BitStorage.set` for every cell.

The explicit Java candidate implements the pure two-pass native
algorithm for ordinary, noncompact, local 4–8-bit block palettes of
the stock registry cardinality. It discovers each old slot once,
merges duplicate registry IDs in first-cell encounter order,
skips repeated complete input words during discovery, reuses raw
identity words only if padding is already exactly clean, transforms
repeated four-bit words once, and otherwise streams across input and
output word boundaries. The raw retained input, stale named slots,
padding and live packet palette remain untouched. Output unused bits
are zero, including partial final words. The explicit package-local
comparison selector in ordinary `ChunkSectionNbt.withPalette` uses
the same existing named-tag writer; only the pure packed-data
calculation differs. Public/default behavior remains scalar.
Global, different cardinality, biome, generated compact and Sub4
paths remain unchanged. No persistence, chunk holder, permission,
generation or registry authority changes.

## Actual native and physical evidence

Pinned world revision `0a957126`, compiler `ff3db0fa`. Native source
SHA-256:

- `src/world/block_palette.calx`:
  `0e2530fad124f70c18b9a29501638f025b3d8923d6239a3bcbb69daa27787f7f`
- compiler `std/palette.calx`:
  `b4a8443fc0f8d5fc78c7b80038271460654f404695dd13c155b06fcc4938d2e4`

The native fixture calls the actual `PalettedContainer.unpack`,
`pack`, `write`, `get_at` and ordinary `BlockContainer.full` /
`pack_direct` wrapper (where the local section has at least nine
named states). Thirteen palette sizes (2, 9, 16, 17, 31, 32, 33, 65,
127, 128, 129, 255, 256) cross widths 4 through 8, all seven input
profiles per size: identity, reversed/long repeated runs, stale
unused slots, duplicates plus dirty padding, dirty identity,
single-present value, and ordinary edits across packed-word
boundaries. Live wire bytes before/after packing, exact packed
palette and words, and all 372,736 original cell states are emitted.

Native, Java scalar and Java direct-word candidate are identical:
91 complete profiles, 2,052,168 bytes and SHA-256
`281676e4aa264cf1b64521d57141ace023a8a734c09219ebf134288628d144e6`.
The actual native stdout is retained in
`evidence/native-local-palette-words.txt`.

Java builds thirteen complete stock FULL documents (24 sections
each, 91 varied block sections and 221 uniform controls, signed
coordinates across Anvil region boundaries). The candidate uses
the actual existing named-palette writer, not reconstructed test
NBT. Scalar and candidate raw named NBT are byte-equal. The candidate
is physically written and reopened from Anvil; every varied section
has exactly the native palette/words and every cell state on cold
reopen, with unchanged full root NBT. Fallback controls explicitly
exercise global, foreign-size, biome, generated compact and edited
Sub4 palettes.

Five existing focused regressions passed: PalettePackLocalTest,
WorldChunkTest, ChunkPacketTest, SavedChunkFeedTest and
StockPaletteSaveTablesTest.

Reproduce in a private copy of the pinned native source tree:

```sh
cp /path/to/java/tools/reference/native_local_palette_words_fixture.calx \
  src/test/native_local_palette_words_fixture.calx
/path/to/calx build --release --jobs 2 \
  src/test/native_local_palette_words_fixture.calx -o local-palette-proof
./local-palette-proof /tmp/native-local-palette.bin
```

Run `calcite.world.NativeLocalPaletteWordsTest --native /tmp/native-local-palette.bin`
on the compiled Java main/test classpath. Without arguments the
test compares against the pinned native SHA and performs all cold
physical checks.

## Isolated measurements

Published candidate `ee13e93`: six fresh JVMs in ABBAAB order,
OpenJDK 21.0.13.1, one CPU (8), fixed 512 MiB heap, 10 warmup and
20 measured turns in each fork. Other compile, benchmark and
publication workers were stopped for the timed interval.

```sh
taskset -c 8 java -ea -Xms512m -Xmx512m -cp <main-and-test-classpath> \
  calcite.world.NativeLocalPaletteWordsTest --bench scalar 10 20
taskset -c 8 java -ea -Xms512m -Xmx512m -cp <main-and-test-classpath> \
  calcite.world.NativeLocalPaletteWordsTest --bench native-words 10 20
```

The pinned native correctness pass is outside measurement. Each
fresh measured turn performs all 91 stock palette packs (`pack`),
then ordinary named NBT construction, compression and writing all
13 complete FULL documents and physical cold reopening (`full`).
Input fixtures and scalar expected references are created outside
timing. Every packed array and cold FULL is checked against the
verified reference outside the timed section. Each row contains
phase, variant, turn, elapsed nanoseconds, caller thread CPU,
process CPU, caller allocation and output digest. All 240 phase
rows (120 full turns) are recorded in
`evidence/native-local-palette-words-java-ab.tsv`.

All 120 pack rows retain the independently pinned native
2,052,168-byte witness SHA-256
`281676e4aa264cf1b64521d57141ace023a8a734c09219ebf134288628d144e6`.
All 120 full rows have identical cold named NBT SHA-256
`83fca28a7ed1a2f7e6d223edf1ecde1a12e4cd0435aa2a1591c9b01dae236ed6`.
No output changed. Process CPU has 10 ms resolution in this
environment, so the pack phase is below its useful median
resolution; zero shown below is not zero processing cost.

### Paired fork medians

Each fork contains 20 measured turns. Pairs are adjacent in actual
order (1/2, 4/3, 5/6), scalar A and word-stream B. All times in ms.

| Phase/pair | Wall A -> B | Main CPU A -> B | Process CPU A -> B | Allocated bytes A -> B |
|---|---:|---:|---:|---:|
| Pack 1/2 | 1.872 -> 0.661 | 1.874 -> 0.661 | 0 -> 0 | 2,403,384 -> 710,056 |
| Pack 4/3 | 1.936 -> 0.638 | 1.913 -> 0.640 | 0 -> 0 | 2,403,384 -> 710,056 |
| Pack 5/6 | 1.898 -> 0.644 | 1.901 -> 0.646 | 0 -> 0 | 2,403,384 -> 710,056 |
| Full 1/2 | 28.617 -> 31.139 | 20.211 -> 17.936 | 25 -> 30 | 40,769,592 -> 38,670,400 |
| Full 4/3 | 33.922 -> 27.558 | 20.419 -> 18.537 | 30 -> 30 | 40,356,864 -> 38,685,376 |
| Full 5/6 | 31.858 -> 28.293 | 19.576 -> 18.474 | 30 -> 30 | 40,356,864 -> 38,670,392 |

### Pooled medians and median of fork medians

| Phase | Wall A -> B | Main CPU A -> B | Process CPU A -> B | Allocated bytes A -> B |
|---|---:|---:|---:|---:|
| Pack, pooled | 1.896 -> 0.647 | 1.898 -> 0.649 | 0 -> 0 | 2,403,384 -> 710,056 |
| Pack, fork medians | 1.898 -> 0.644 | 1.901 -> 0.646 | 0 -> 0 | 2,403,384 -> 710,056 |
| Full, pooled | 32.233 -> 29.302 | 20.194 -> 18.317 | 30 -> 30 | 40,379,328 -> 38,685,376 |
| Full, fork medians | 31.858 -> 28.293 | 20.211 -> 18.474 | 30 -> 30 | 40,356,864 -> 38,670,400 |

All 60 same-turn paired pack wall samples favor the native-word
candidate. The pooled pack speedup is 2.93x wall and 2.92x main
CPU, with 70.46% less caller allocation. Full pooled elapsed improves
9.10% and main CPU 9.30%; main CPU and allocation improve for every
paired full fork median. However, the first full pair's wall median
regresses 8.81%, process CPU is not consistently improved, and
only 37 of 60 paired full wall samples favor the candidate. Full wall
benefit is not sufficiently consistent for promotion in this run.
The public/default owner therefore remains scalar, and the direct
native-word implementation stays an explicit reference. These are
scoped Java-vs-Java measurements, not whole-server performance.
