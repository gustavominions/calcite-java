# Native shared and lazy stock heightmaps

Native `world.chunk.Chunk.of` and `of_mixed` allocate only the
four maintained final heightmaps initially; the two WG maps are
zero-bit until explicitly set or primed. `share` moves the exact
packed six-map set into an immutable `SharedHeights` image. It also
records absolute uniform heights where all 256 values agree and a
relative u16 WORLD_SURFACE row for shared lookups. `own_heightmaps`
copies all six maps before a write, clearing the shared query
caches. `hm_slot_eq` considers a lazy zero map equal to a materialized
raw all-zero map, but not to a map with dirty packed padding.
`heightmap_longs` emits canonical dimension-width zero words for
an unallocated WG map.

Java now has an **explicit, non-default** stock-only comparison
layout, `StockHeightmaps`, implementing those in-memory owners.
`WorldChunk` routes every existing height query, raw word image,
prime, direct replacement, live height edit, and height equality
through the selected layout. Candidate `copyUniformGround` shares
only the immutable exact heightmap image; sections and palettes
retain the existing individually owned copy semantics. A first
height write detaches the complete map set, preserving exact bits
including dirty padding, and unaffected sibling copies are never
mutated. Nonzero uniform maps retain their exact packed arrays
alongside the query cache, just as native does. Public word
images remain defensive copies. The shared WORLD_SURFACE row
also supplies the existing stock map-pixel and spawn-terrain
snapshot reads. No WG persistence/held-map policy, region storage,
chunk holder, loading, block-state semantics, scheduler, provider,
or authority behavior changes. Ordinary Java constructors and
arbitrary/rebound properties retain the scalar packed layout.

## Actual native source and cold proof

Pinned world revision `0a957126`, compiler `ff3db0fa`.
`src/world/chunk.calx` SHA-256
`3e29035eedf6b9950e981e9d87b1231a2fc87b458d7b2746c3e9322876d7de44`.
Actual stock 26.4.1 server JAR SHA-256
`ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96`.

The native fixture uses real authored stock motion/no-leaves tag
facts and actual `Chunk.new`, `share`, `copy`, `set_heightmap`,
`set_block`, `prime_heightmaps`, `prime_finals_flat`,
`height`, `heights`, `heightmap_longs` and `same_as`.
Ten signed vertical profiles cover 1, 2, 4, 8, 16, 24, 32, 67,
128 and 254 sections, every packed height width from 5 through
12 bits. Each profile checks fresh lazy maps, immutable
multi-sibling sharing, dirty raw uniform and mixed words, same-as
with lazy vs full zero, empty/no-op/real block edits, independent
shared-copy detach, absent WG priming, live and WG priming, and
direct flat final priming after sharing. The complete six-map
snapshots contain 230,400 absolute height queries (every native
`height` also checked against `heights`), all corresponding packed
map words, equality decisions and 130 ordinary edit old/new
receipts.

Native, Java scalar and Java candidate have exactly identical
1,204,960-byte witnesses, SHA-256
`be718c61c283263ce90350e7406a6d75f4871e5543235b2e5008b9781a42b7e5`.
Actual native stdout is retained in
`evidence/native-shared-heightmaps.txt`, SHA-256
`7b6b01db66bfb6059f8ec80a641706c9df3fa2f978b4c67705ec6dd591a2c8c1`.

Java checks that the explicit candidate starts with four physical
map slots, materializes the first WG only on a successful explicit
set, preserves the absent second WG on an empty prime, and
materializes the second WG on nonempty priming. Copies share the
same immutable image until writes/priming detach. A no-op block
edit leaves an exact sibling shared; invalid Java packed input
preserves the existing owner. Both layout equality directions,
dirty padding, immutable returned word images, surface snapshots
and ordinary map-pixel reads agree. Nonstock/rebound properties
remain scalar.

Twelve real stock FULL Anvil documents per Java variant at signed
coordinates preserve the six heightmap arrays exactly, including
dirty raw padding. Candidate and scalar documents have byte-equal
entire cold named NBT, unchanged logical terrain and biome cells.
The existing production stock decoder continues to load only the
four live maps. The test explicitly restores the two independently
verified raw WG arrays for continued in-memory comparisons, and
constructs the explicit candidate from the same existing cold
palette data. No production decoder or persistence policy changes.
A fresh copy from that cold body also shares the exact maps and
retains all queries and raw words.

Seven focused existing suites passed: WorldChunkTest,
StockGroupedLiveHeightTest (13,056 native edits, nine cold bodies),
ChunkPacketTest, SavedChunkFeedTest, SpawnTerrainTest,
SavedMapRendererTest and asset-backed UniformFlatGroundTest
(six cold FULL cases and 54 copied uniform owners).

Reproduce in a private copy of the pinned native source tree:

```sh
cp /path/to/java/tools/reference/native_shared_heightmaps_fixture.calx \
  src/test/native_shared_heightmaps_fixture.calx
/path/to/calx build --release --jobs 2 \
  src/test/native_shared_heightmaps_fixture.calx -o shared-heights-proof
./shared-heights-proof /path/to/server-26.4.1.jar /tmp/native-heights.bin
```

Run `calcite.world.NativeSharedHeightmapsTest --native /tmp/native-heights.bin`
on the compiled Java main/test classpath. Without arguments the
test checks the pinned native SHA-256 as well as the paired scalar
and candidate outputs and cold documents.

No timing was performed. The candidate is opt-in for a later
isolated comparison; a meaningful ordinary copy/edit/query and
full chunk operation gain, not merely fewer heightmap arrays,
is required before considering any default change.
