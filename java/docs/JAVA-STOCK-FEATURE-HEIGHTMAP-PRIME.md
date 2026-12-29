# detached feature heightmap priming

The ordinary stock `FeatureRegion.Chunk` now follows native
`worldgen/region.calx::prime_missing` at revision `0a957126`.
On the first write, missing final maps are populated during one
downward section-major walk of the held stock column, rather than
four complete per-column scans. Each column keeps the masks still
required; the topmost hit resolves a map, and a column with no
remaining masks is retired. Empty sections are skipped. Already
primed maps receive their ordinary incremental update; no existing
height value, write order or region authority changes. Top removal
and non-priming reads skip empty stock sections as well. Appended
state registries retain their scalar walk.

The independent native probe `java/tools/native_stock_feature_heightmaps.calx`
runs the exact configured stock `forest_rock` feature through
`Catalog` and `place_placed`, with the native stock heightmap facts.
`StockFeatureHeightmapsTest` runs the real corresponding Java feature
and the same physical edits to the detached owner. Five terrain
profiles include sparse, dense, entirely empty, negative-y, and
more-than-64-section dimensions, with leaves, fluids, slabs and
ordinary solid blocks, partial priming, top replacement/removal,
and untouched columns. Native, original Java, and the changed
Java agree on 40,960 final map entries and 33 physical block changes,
including post-placement RNG. All 164,456 bytes match; SHA-256
`57629990d9e987bff71e22240337ab3244e288f3369b3437b4301b45c3a85cec`.

Optional `StockFeatureHeightmapsTest --bench HEIGHT BATCHES [dense]`
times actual stock forest-rock placement into batches of 24 fresh
centers (setup excluded, unchanged neighbor columns shared). JDK 21,
CPU7 affinity, Xms320m/Xmx400m, equal warmup and sample batches,
three fresh JVMs per version, A/B/B/A/A/B, no profiler:

| terrain | height | original median | changed median | scoped speedup |
|---|---:|---:|---:|---:|
| sparse | 384 | 7.5357 ms | 0.8085 ms | 9.32× |
| sparse | 1056 | 28.1665 ms | 1.0740 ms | 26.23× |
| dense | 128 | 0.1868 ms | 0.1891 ms | no material difference |

The dense control's difference is about 2.3 microseconds per batch,
well inside observed dispersion. Raw original / changed
fork medians (milliseconds), respectively:
384 [7.2217,7.6378,7.5357] / [0.7605,0.8085,0.9566];
1056 [24.0938,28.1665,34.1628] / [1.0730,1.1258,1.0740];
dense128 [0.1868,0.1597,0.2546] / [0.1891,0.1958,0.1399].
Every relevant fork retained the same combined RNG and height checksum
(32,500,924,041 for sparse and 41,280,184,420 for dense).
These measurements are on this detached caller, not native-vs-Java
timing, full server latency, or whole-world generation speed.
