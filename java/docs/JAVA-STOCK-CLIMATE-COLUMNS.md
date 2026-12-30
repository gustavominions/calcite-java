# Native stock climate columns

Native `worldgen/biome_source.calx::chunk_fixed_in` fills XZ-only climate
channels once per quart column, uses the Y broadcast of depth, and keeps
exact low-depth leaf proofs. Java's existing caller-owned 2048-slot climate
cache already stored the five horizontal quantized fields, but still ran
all the depth spline/noise work for every Y. For the immutable stock climate
graph the Overworld, Amplified and Large Biomes depth root is exactly the
original Y-gradient plus an XZ-only offset. The existing stock node axis
classifier proves the offset is independent of Y, and the actual
`DensityGradient` is retained, not rederived from samples. The already
computed raw f32 offset is retained along with the five fields at the same
signed XZ cache key. On a hit, the original Y-gradient, f32 add and quantize
run in their original order. No post-quantization addition, reassociation,
interpolation, fresh-state estimate or contextual terrain/legacy blend
activation. Unproved roots, unusual wrapped quarts and direct raw climate
calls keep the original reference path.

The named stock packed preset's ordinary `Resolver.chunk` also ports native
`col_same_leaf` and `col_low_leaf` receipts. They live within one column job
and only apply at or below its proved depth bound; the checked native
last-vs-cached distance comparator preserves the previous leaf on ties. The
original section/X/Y/Z search order remains, as do single-point queries and
the written/wide list search path. No new source/registry or generation
admission. The separate native 4×4 chunk-wide volume-batch owner is not
claimed by this narrower exact broadcast and low-depth port.

`java/tools/native_stock_climate_columns.calx` exports actual native stock
`SourceBiomes.chunk`, `at`, leaf history and `sampler.sample(depth)` from
Calx `0a957126` and the pinned official jar. The compressed standalone test
resource expands to 228,288 bytes, SHA-256
`ec7e73e65bfa907c7e3cc44aab3bb41b80f940ea3b033e91b179890eca90dc9d`.
`NativeStockClimateColumnsTest`: 56 complete chunks across seven stock
settings and two seeds, 54,272 quart outputs, 896 subsequent live point
queries and actual final leaf IDs, 896 native raw f32 depths and 29,184
additional raw Java reference column depths. Independent scalar search
history, signed world edges, direct-map collision/return and partial
vertical columns match. Existing `ClimateColumnCacheTest` (90,426 exact
cached/direct targets and biome results), `PackedClimateTreeTest` (49,152
leaf choices), `NativeStockBiomeUpscaleTest` (73,728 source quarts,
737,280 full block biomes) and `NativeSurfaceHandoffTest` (565,248 states,
4,608 heights, 8,832 biome entries and 505 marks) remain exact. The native
adapter check `java/tools/verify-native-stock-climate-columns.py` covers ten
complete multi-noise surface/carver/decoration frames, 24 operations,
1,006,272 bytes exactly.

Scoped Java-only A/B: pinned CPU6, JDK21, three fresh JVM pairs, four warmups
and five measured pairs per fork. Identical stock source, seeds, and output
hashes. The actual `Resolver.quartPalettes` workload builds 36 stock columns
(Overworld/Amplified/Large Biomes, 55,296 quarts per sample): pooled elapsed
222.994→42.577 ms; thread CPU 152.811→28.591 ms; 15/15 wins both; median
paired 5.013× elapsed / 5.418× CPU. The complete existing fresh unstructured
stock `FreshWorldTerrain.generate` workload includes two new full owners,
six Overworld/Amplified columns and exact raw blocks, heights, quarts and
fluid marks. Pooled elapsed 664.983→600.345 ms, CPU444.269→410.445 ms,
10/15 elapsed / 12/15 CPU wins; median paired 1.074×/1.076×. Treat the full
workload's wall result as mixed evidence, not a universal server speedup.
These are same-Java-owner measurements, not Calx-vs-Java TPS or GPU execution.
