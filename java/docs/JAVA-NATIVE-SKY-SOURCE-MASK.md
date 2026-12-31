# Native stock sky-source active-column scan

The pinned `world/light.calx` `SkySources.fill_from` walks sections from the highest occupied one, outer Y then active columns. It carries the preceding upper state's light properties, drops each of the 256 columns from a four-word active mask when a downward edge closes, and resets the remaining upper properties to air across an empty section. A structurally uniform section either closes at its upper edge, one edge below when the state self-occludes, or passes through the entire section.

Both existing Java stock source owners now share that traversal: synchronous fill of the held body, and the actual immutable palette-cut worker. The narrow package-private palette accessor is read-only at this owner and separate from the already copied worker palette cut. Uniformity means the actual palette has zero bits, never an inferred first voxel or approximate heightmap. Stock light and geometry identity gate the branch; custom/foreign light tables retain the prior column traversal. Existing incremental source update and replacement/cut acceptance, propagation, saved light, holder admission, world rules and publication remain unchanged.

## Exact source and physical evidence

Run `java/tools/reference/reproduce-native-sky-source-mask.sh /path/to/pinned-calx` from the pinned native checkout; the helper checks both source hashes and runs actual native `SkySources.fill_from` and `update`. The fixture uses 39 real palettes across four vertical ranges, including 254 sections, air gaps, uniform solid/water/torch/slabs, mixed shallow/deep and sparse shapes. 117 complete native source vectors (30,069 lowest/highest thresholds) SHA-256 `f1109b38c2542fcc70b38eb63d1bf9a705e64bc002a8a15ff4e4972de263bc6b`.

`StockSkySourceMaskTest` matches every native threshold, including incremental edits and full refills, checks actual copied palette-cut acceptance and changed-cut refusal, and covers the unchanged custom-state fallback. It writes 18 actual physical source columns, cold-decodes them, checks their source vectors again, and runs the actual held regional light owner with two worker neighborhoods. Both lit centers are saved, cold-read, edited, republished and cold-read again. The original Java source and the new source produce the identical raw physical light/packet/document transcript SHA-256 `f49ae77e33d600a85a4a11fc356567b79af724426759869c7713eba680d715ef`.

Six existing regressions passed: `SkyLightSourcesTest` (24,043 edits, 315 fills, 129,041 vanilla thresholds), `WideLightStatesTest`, `WideFullLightingStorageTest`, `LightArrivalBatchTest`, `LightChunkReplacementTest`, and `SavedLightingWorldTest` (435,400 exact native bytes over physical cross-region light edits).

## Scoped benchmark

JDK 21, CPU 8 affinity, 3+3 fresh JVMs in A/B/B/A/A/B order, 120 warmup passes over twelve representative 24-section stock palettes, eight measured 20-pass batches per fork (240 actual source scans per batch). Same prebuilt original bodies and immutable cuts; no propagation or disk timing. Every fork had identical source vector digest `e6191959f0aa7d4ac3d275e8c411fd3ab723eed700d0a18b0db7b514908aeb98`; all three candidate fork medians beat all three baseline fork medians for elapsed and CPU in each path.

| measured batch median of fork medians | baseline | active mask |
|---|---:|---:|
| held fill, elapsed | 18.691 ms | 5.311 ms |
| held fill, thread CPU | 18.584 ms | 4.768 ms |
| detached prepare, elapsed | 16.075 ms | 5.373 ms |
| detached prepare, thread CPU | 16.102 ms | 5.048 ms |

The held source improves 3.52x elapsed/3.90x CPU; the detached worker source improves 2.99x elapsed/3.19x CPU. This is a bounded allocation tradeoff: the active mask scan adds about 1,013 bytes of short-lived scratch per column, increasing the batch allocations (held 688→243,888 bytes; worker 255,408→498,608). Source-only Java-vs-Java measurements; no whole-generation or whole-server speed claim. The reproducible timing is `StockSkySourceMaskTest --bench`.
