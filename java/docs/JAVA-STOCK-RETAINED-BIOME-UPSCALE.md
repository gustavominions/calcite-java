# Retained stock biome upscale owner

Native `worldgen/biome_manager.calx::CachedChunkBiomes.upscale_chunk_scratch`
uses the actual nine neighboring quart palettes. Java's ordinary
`TerrainHandoff` previously checked equal corner cells, but recomputed all
eight Voronoi jitter streams and reread the quart palette for every mixed
block. The production handoff now gathers the 6×6×Y halo once, with the
native all-uniform early exit, exact vertical clamping and section seed. A
mixed section visits its 5³ cells, directly paints equal-corner rectangles,
and lazily samples each of its 6³ corners at most once. Already sampled
upper two quart layers carry to the next consecutive mixed section; after a
uniform section/gap they are reset. Coordinates, signed seed mixer, f64
square/add order and first-corner ties remain exact. The native small
`BiomeContainer.from_values_scratch` case (first actual block equals first
quart and ≤16 IDs) packs first-seen palette order directly, retaining the
old exact relist fallback otherwise. No global cache, additional biome
search, holder/admission or shared mutable palette. The public potentially
stateful `BiomeZoom.upscale` callback count and order are untouched. The
already-owned saved biome-only retrogen uses the same retained helper with
its existing clamped center quart source; no new migration admission.

`java/tools/native_stock_biome_upscale.calx` generates the compact pinned
`stock-biome-upscale-native.bin.gz` test resource from authentic
`SourceBiomes.chunk`, `CachedChunkBiomes.upscale_chunk`,
`upscale_single_chunk`, `BiomeContainer.write` and `pack`. Raw 666,135 bytes,
SHA-256 `9346516bc9b35a5ab0e460229bafd1391ff4f849326265c3c9f0eeba908f767e`.
`calcite.world.NativeStockBiomeUpscaleTest` checks actual Java source quarts
for six stock profiles (fixed, two Overworld multi-noise, Nether, End,
checkerboard), signed boundary and uniform/sparse/dense 2/4/16/17/68-ID
controls. All 73,728 authentic source quarts, 14 native retained columns,
180 sections, 737,280 block biome values, 106 uniform/74 mixed, 20 different
initial-quart vs first-block seeds and 122,895 native section wire bytes
(including the native single-chunk reference) match. Actual native disk
palettes and six physical cold MCA reopens, including terminal saved
biome-only migration, are exact. Concatenated native live/reference wire
SHA-256 `a5c361984942b94f6b3326d48bc30fc580b2098d6e67b4709140ed4eed56eb32`.
The ordinary stateful callback, handoff, wide-block and saved guards are
independent regressions. The raw fixture is reproducible from pinned native
source 0a957126; no asset or native binary added to the production path.

Java-only paired A/B, JDK21, CPU5, three fresh forks, four warmups and five
measured pairs each. Actual `TerrainHandoff.assemble` uses the same immutable
already-generated terrain and native retained quart inputs in A and B. All
body biome-wire and heightmap hashes match. Twelve true Overworld mixed
column handoffs/sample: pooled elapsed 60.840→44.969 ms; thread CPU
30.161→23.721 ms, 14/15 wins each; median paired 1.332× elapsed / 1.268× CPU.
Six authored stock checkerboard column handoffs: 86.706→44.124 ms,
51.740→22.209 ms CPU, 15/15 wins each, paired 2.247×/2.185×. Dense 16/68-ID
retained controls: 167.038→116.200 ms, CPU105.391→63.431 ms, paired
1.565×/1.583×. Eighteen uniform real-stock handoffs: 46.464→37.904 ms,
CPU23.029→22.429 ms; paired 1.084×/0.994×, CPU within noise. These are scoped
assembly costs, not worldgen density sampling, full server TPS or comparison
against Calx execution time.
