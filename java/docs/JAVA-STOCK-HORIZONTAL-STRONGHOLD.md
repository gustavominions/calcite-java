# stock horizontal stronghold biome reservoir

Native `BiomeSource.find_horizontal_multi` handles the bounded stock
point-pure multi-noise climate source by filling its six climate
channels for a horizontal search area, then visiting its quarts in
Z-major/X-minor order. The last-leaf R-tree selection is stateful. The
first allowed biome consumes no random value; each subsequent match
replaces the previous choice with probability 1/found. No-match
searches still visit every leaf. The selected result is the block
position of that quart. The stronghold ring source searches within
112 blocks; its existing fallback and fixed-biome special case are
separate.

Java previously had the scalar reservoir only. The explicit
`StockHorizontalBiome` source plane uses the already proved stock
point-pure climate roots. It fills a bounded private, raw f32 prefix
for all six channels before the original order of quantization,
last-leaf selection and random decisions; each used prefix is fully
overwritten. It uses the existing Java compiled sampler, not a GPU,
native SIMD or a second climate implementation. Each plane belongs
to the same verified resolver/router, and its scratch never supplies
a value from an earlier job. Named pinned ordinary Overworld climate
roots only; outside world/height/radius, foreign resolver, unknown
names, written/custom and other climate sources decline without a
sample or random draw. The original scalar/fixed paths are unchanged.

`StructurePlacements.withNativeHorizontalPlane` is an explicit internal
comparison lane selected before computing rings. The ordinary
production caller remains scalar. No new structure start, generation
or placement admission, provider, secret/seed mode or registry changes
are implied.

## actual native source proof

`java/tools/native_stock_horizontal_biome.calx` executes the actual
native `find_horizontal_multi` with the original 26.4.1 data and the
actual `Worker.ring_searches`, ring jobs and `starts_one` for the
first returned stronghold.

* Search receipt: 72 TSV rows, SHA-256
  `14badc11061c3c1763a0dce35a0516bb6f12812cfc14d7086cc35946d56f1bde`.
  36 exact admitted Java stock planes (normal, amplified and large
  biomes; two signed seeds), 12 actual native-handled Nether cases
  reproduced by the existing scalar fallback, 16 native declines.
  All 64 exact native next-RNG values, actual ordinal of the last
  leaf, and following biome/leaf agree with both supported owners.
  Includes actual preferred tag, all-allowed, no-match/empty, signed
  and world-edge positions and radius controls. Foreign owner,
  unknown name and out-of-bounds Java refusals leave both the leaf
  and RNG untouched.
* Actual native stronghold rings: 27,778 raw bytes, SHA-256
  `eae73585372bf94ae82182ae8d2592e0e3fc8d53a12f0cde0baee2f798bbcc70`.
  Entire ordered 128-position lists for normal and large_biomes
  seed 42 agree, plus the actual first native start of each ring
  with 252 total piece compounds. The Java explicit structure
  owner saves the two exact native starts into current
  STRUCTURE_STARTS documents in real private MCA files, then closes
  and reopens them, preserving physical bytes and native start NBT.
  No structure is actually placed.

Run `NativeStockHorizontalBiomeTest` with
`CALCITE_TEST_PLAY_ASSETS` pointing to the existing pinned stock
data. Reproduce the fixtures by compiling the native tool with the
original pinned compiler d41d6e11 and running it in the native source
tree where `oracle/jars/server-26.4.1.jar` is present:
`native_stock_horizontal_biome search` writes TSV to stdout and
`native_stock_horizontal_biome rings` writes the raw native ring
and start receipt.

## scoped cost comparison; default retained

`java/tools/BenchmarkStockHorizontalBiome.java` compares twelve identical
112-block searches with the actual stock preferred tag, same seed,
centers and retained resolver/random continuation. Three fresh JDK21
forks per normal/large_biomes, CPU5, interleaved ABBAABBA after six
warm rounds. Every returned position and next-RNG receipt matches.
The raw per-run observations are in
`java/docs/evidence/native-stock-horizontal-abba.tsv`.

| preset | former scalar median wall | plane median wall | former CPU | plane CPU |
| --- | ---: | ---: | ---: | ---: |
| normal | 144.313 ms | 133.719 ms | 143.407 ms | 131.881 ms |
| large_biomes | 183.237 ms | 154.334 ms | 178.744 ms | 154.054 ms |

These are medians of fork medians, not whole-server ticks or a Calx
throughput comparison. A normal fork regressed in wall and CPU; a
large_biomes CPU fork slightly regressed; allocated bytes rose by
about 0.62% in both (normal 3,499,008 to 3,520,688 bytes per measured
cohort). No consistent performance win is claimed, and the actual
default remains the previous scalar source. No additional A/B run
is inferred from a correctness test.
