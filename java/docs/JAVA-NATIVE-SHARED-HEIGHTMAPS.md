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

## Isolated measurement of actual flat cohorts

The published candidate `5174b67` was measured after `b070758`,
with no intervening heightmap source changes. Six fresh JVMs in
ABBAAB order, same OpenJDK 21.0.13.1, CPU 8 affinity, fixed 512 MiB
heap, ten warmup and twenty measured turns per fork. Other workers
were stopped for the timed interval.

The benchmark adds a package-local explicit heightmap-only selector
to the existing `UniformFlatGround` owner; its ordinary constructor
and all existing public/default selectors remain scalar. The same
actual flat prototype construction and `begin/advance/take` cohort
path runs three stock 24-section profiles: normal bedrock/dirt/grass,
a higher dry stone/grass surface, and all-air. Two nine-column
cohorts per profile give 54 siblings per turn. Each sibling's all-six
256-column heights and raw maps are checked before changes. One
third of the siblings remain unchanged, one third receive held
final priming and ordinary edits, one third receive all-six priming
and mixed larger edits spanning section seams. Edits use the actual
stock world chunk mutation owner, including no-ops, same-mask
replacement, insertion, height removal, leaves and fluids.

The `copy` phase times the actual cohort materialization and all
initial logical height reads. The `full` phase includes that phase,
exact initial packed word checks, actual held prime/edit operations,
all 54 ordinary complete named FULL NBT writes and physical Anvil
cold reopens through the existing stock decoder. Prototype creation
and reference establishment are outside timings. Complete cold raw
NBT and all six persisted heightmaps are compared outside the
timed section, including the four actual decoder live maps. The
independent pinned native heightmap witness above passed before the
benchmark. No source/decoder/holder authority changes are involved.

```sh
taskset -c 8 java -ea -Xms512m -Xmx512m -cp <main-and-test-classpath> \
  calcite.world.NativeSharedHeightmapsBench scalar 10 20
taskset -c 8 java -ea -Xms512m -Xmx512m -cp <main-and-test-classpath> \
  calcite.world.NativeSharedHeightmapsBench shared 10 20
```

Across 120 measured turns (6,480 physical FULL documents), all exact
initial packed words produce SHA-256
`1d7e20ad575b6c385e1f074605bb8f77226be18d392827135b952ddf2dcc55f7`
and all cold FULL named bytes produce SHA-256
`36ebf19f6842b994948a83ea8b3a2600258a2c1ee19452d2bca9f4f3d595caf3`.
Every logical initial height query also matches the reference; the
exact cold output and four live loaded maps agree. All 240 phase
rows are in `evidence/native-shared-heightmaps-java-ab.tsv`.
The process CPU clock has 10 ms granularity, so copy-phase process
CPU p50 zero does not represent zero work.

### Per-fork p50/p95

All times below are ms; allocation is caller-thread bytes. Each
adjacent A/B comparison is (1 vs 2), (4 vs 3), (5 vs 6) in the actual
interleaved order. p95 is nearest-rank on the measured rows.

| Phase/fork | Variant | Wall p50/p95 | Main CPU p50/p95 | Process CPU p50/p95 | Allocation p50/p95 |
|---|---|---:|---:|---:|---:|
| copy 1 | scalar | 1.808/7.897 | 1.507/2.004 | 0.000/10.000 | 3,197,336/3,197,336 |
| copy 2 | shared | 1.975/7.930 | 1.546/2.224 | 0.000/10.000 | 2,527,304/2,527,304 |
| copy 3 | shared | 1.488/6.347 | 1.466/1.899 | 0.000/10.000 | 2,527,304/2,527,304 |
| copy 4 | scalar | 2.275/6.559 | 1.920/2.313 | 0.000/10.000 | 3,197,336/3,197,336 |
| copy 5 | scalar | 2.170/7.086 | 1.857/2.326 | 0.000/20.000 | 3,197,336/3,197,336 |
| copy 6 | shared | 1.887/7.409 | 1.856/2.309 | 0.000/10.000 | 2,527,304/2,527,304 |
| full 1 | scalar | 64.360/76.486 | 29.028/33.665 | 60.000/80.000 | 33,292,896/33,458,064 |
| full 2 | shared | 66.153/80.137 | 29.826/35.957 | 65.000/80.000 | 32,872,128/32,872,216 |
| full 3 | shared | 64.943/81.274 | 29.886/34.747 | 65.000/80.000 | 32,864,264/32,864,376 |
| full 4 | scalar | 59.910/84.705 | 28.770/34.154 | 60.000/80.000 | 33,407,692/33,454,960 |
| full 5 | scalar | 62.359/82.095 | 30.418/35.086 | 65.000/90.000 | 33,422,376/33,456,128 |
| full 6 | shared | 69.216/85.784 | 32.772/42.404 | 70.000/90.000 | 32,819,504/32,929,616 |


### Pooled p50/p95

| Phase | Variant | Wall p50/p95 | Main CPU p50/p95 | Process CPU p50/p95 | Allocation p50/p95 |
|---|---|---:|---:|---:|---:|
| copy | scalar | 2.145/7.509 | 1.779/2.313 | 0.000/10.000 | 3,197,336/3,197,336 |
| copy | shared | 1.838/7.930 | 1.603/2.251 | 0.000/10.000 | 2,527,304/2,527,304 |
| full | scalar | 61.673/82.095 | 29.451/34.779 | 60.000/80.000 | 33,422,376/33,458,064 |
| full | shared | 66.436/82.517 | 30.717/37.093 | 70.000/80.000 | 32,861,780/32,872,216 |

Copy/read pooled p50 wall improved 2.145 -> 1.838 ms, main CPU
1.779 -> 1.603 ms and caller allocation 3,197,336 -> 2,527,304 bytes
(-20.96%). The copy p95 wall regresses slightly (7.509 -> 7.930 ms).
Full pooled p50 wall regresses 61.673 -> 66.436 ms (+7.72%), main CPU
29.451 -> 30.717 ms, process CPU 60 -> 70 ms, while allocation
falls 33,422,376 -> 32,861,780 bytes. Full p95 elapsed is
82.095 -> 82.517 ms, and main CPU p95 is 34.779 -> 37.093 ms.

All three adjacent full fork median pairs regress elapsed:
64.360 -> 66.153, 59.910 -> 64.943, 62.359 -> 69.216 ms.
Main-thread and process CPU also regress in every pair; only
20/60 same-turn paired full wall samples favor shared storage.
Therefore the explicit layout remains a reference; **do not**
select it by default. Reduced copy allocation and faster
isolated reads are insufficient when the actual copy/prime/edit/
cold physical operation gets slower. This is a scoped Java-vs-Java
measurement, not a whole-server performance claim.
