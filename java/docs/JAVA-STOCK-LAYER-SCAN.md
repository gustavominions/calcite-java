# stock count-on-every-layer column scan

The detached stock placement owner follows native `on_ground` in
`src/worldgen/features.calx` (Calx `0a957126`): resolve the held column
once, walk its section-major rows directly, carry the air/water/lava
classification through section boundaries, skip empty sections, and never
count bedrock as a floor. No heightmap, placement ordering, feature RNG,
region ownership, or custom-state admission is changed. Unavailable and
non-stock registry columns use the existing scalar path.

`StockLayerPlacementTest` executes the actual registered
`nether_sprouts`, `warped_forest_vegetation`, and
`crimson_forest_vegetation` callers, including their filter/offset/provider
chains. `java/tools/native_stock_layer_placement.calx` executes the
matching inline stock definitions with native `Catalog` and
`place_placed`, actual stock registries and motion-heightmap tags, and
the same deterministic 3×3 terrain. The terrain includes air, cave air,
water, lava, slab, bedrock, nylium, empty intervening sections and mixed
column heights. Native, original Java, and changed Java agree on all
12 runs at heights 128, 384 and 1056 (positive and negative at 1056),
including negative y, more than 64 sections, and final RNG words:
3,323 changed cells, 53,312 exact bytes, SHA-256
`d973c499489f4e7688de9c5754e68e5c870dc2b7c893e2eba8be970bc1dd8122`.

The optional Java `--bench HEIGHT COUNT` mode invokes the same stock
registered warped vegetation caller on non-nylium ground (the actual
filter rejects every feature, so repeated trials don't mutate terrain).
JDK 21, CPU8 affinity, Xms256m/Xmx400m, equal warmup and measured counts,
three fresh JVMs per version in A/B/B/A/A/B order, no profiler:

| height | placements | original median | changed median | speedup |
|---:|---:|---:|---:|---:|
| 128 | 3000 | 115.6568 ms | 24.3960 ms | 4.74× |
| 1056 | 400 | 528.1177 ms | 61.6237 ms | 8.57× |

Individual elapsed samples (milliseconds) for the original and changed
paths, respectively: 128: [80.7575,127.2557,115.6568] and
[21.0682,24.6190,24.3960]; 1056: [579.6789,377.4054,528.1177] and
[42.1729,67.4026,61.6237]. Each fork retained the same RNG checksum,
37,149,912,806 and −14,133,547,906 respectively. These are scoped Java
caller timings, not live server tick times, universal terrain speedups,
or a timed comparison with Calx.
